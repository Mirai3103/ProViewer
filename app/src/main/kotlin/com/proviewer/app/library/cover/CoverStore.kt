package com.proviewer.app.library.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import com.proviewer.app.engine.NativeBook
import com.proviewer.app.engine.PageRenderer
import com.proviewer.app.engine.UploadStrategy
import com.proviewer.app.library.db.LibraryDao
import com.proviewer.app.library.scan.ChapterKind
import com.proviewer.app.open.openImageFolder
import com.proviewer.app.reader.FitMode
import com.proviewer.app.reader.PageRegion
import com.proviewer.app.reader.fitSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import uniffi.proviewer_core.Engine
import uniffi.proviewer_core.EngineException
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/** What a library tile needs a cover for. [chapterSize] / [chapterModified] key the cache entry. */
data class CoverRequest(
    val seriesUri: String,
    val coverImageUri: String?,
    val chapterUri: String?,
    val chapterSize: Long,
    val chapterModified: Long,
    val kind: ChapterKind?,
    val widthPx: Int,
)

/**
 * Cover thumbnails cached as WEBP files under `cacheDir/covers`, named
 * `<sha1(source uri)>-<size>-<mtime>-<bucket>.webp`. The source is the series' cover image when it
 * has one, else page 0 of the first chapter (an archive opened by fd, or an image folder read through the
 * engine's entry reader; never copied).
 *
 * A single [Mutex] is held across the whole lookup, render and write of one [cover] call (and
 * across [invalidate]'s deletions), so at most one cover is in flight: concurrent identical
 * requests render once (the later ones hit the cache after taking the lock) and a grid of tiles
 * never has more than one archive open. [paused] is awaited before queueing for the lock and
 * re-checked after taking it, so a store that was paused while waiting never starts a render.
 * The work itself runs on [io]. Files are written to a temp name and renamed into place, so a
 * half-written file is never seen as a hit.
 */
class CoverStore(
    private val context: Context,
    private val engine: Engine,
    private val dao: LibraryDao,
    private val io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) {
    /** True while a reader session is open; [cover] waits for it to turn false. */
    val paused = MutableStateFlow(false)

    private val dir = File(context.cacheDir, "covers")
    private val invalidations = CoroutineScope(SupervisorJob() + io)
    private val mutex = Mutex()
    private val pendingInvalid = ConcurrentLinkedQueue<String>()

    /** Number of covers actually produced (cache misses that wrote a file). Test seam. */
    internal val renders = AtomicInteger()

    /** The cached (or freshly made) cover file, or null when there is none or it failed. */
    suspend fun cover(request: CoverRequest): File? {
        while (true) {
            paused.first { !it }
            val outcome = mutex.withLock {
                // Paused while queueing for the lock: give the lock back and wait again.
                if (paused.value) return@withLock null
                Result.success(produce(request))
            }
            if (outcome != null) return outcome.getOrThrow()
        }
    }

    /** Runs under the mutex, on [io]; every failure but cancellation yields null. */
    private suspend fun produce(request: CoverRequest): File? = withContext(io) {
        try {
            coverOnIo(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "cover failed for ${request.seriesUri}", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "out of memory making cover for ${request.seriesUri}", e)
            null
        }
    }

    /**
     * Drops the cache files of the given chapters. The uris are recorded at once and deleted under
     * the mutex on [io], never interleaving with a write; any [cover] call made afterwards drains
     * them first, so it can never be served a stale file.
     */
    fun invalidate(chapterUris: Collection<String>) {
        if (chapterUris.isEmpty()) return
        pendingInvalid.addAll(chapterUris)
        invalidations.launch { mutex.withLock { drainInvalidations() } }
    }

    private fun drainInvalidations() {
        while (true) {
            val uri = pendingInvalid.poll() ?: return
            val prefix = "${sha1(uri)}-"
            dir.listFiles { f -> f.name.startsWith(prefix) }?.forEach { it.delete() }
        }
    }

    private suspend fun coverOnIo(r: CoverRequest): File? {
        val imageUri = r.coverImageUri
        val source = imageUri ?: r.chapterUri?.takeIf { r.kind != null } ?: return null
        drainInvalidations()
        val bucket = (r.widthPx.coerceAtLeast(1) + BUCKET - 1) / BUCKET * BUCKET
        val prefix = "${sha1(source)}-"
        val version = "$prefix${r.chapterSize}-${r.chapterModified}-"
        val name = "$version$bucket.webp"
        dir.mkdirs()
        val target = File(dir, name)
        if (target.isFile && target.length() > 0) return target

        val bitmap = (if (imageUri != null) decodeImage(imageUri, bucket) else renderChapter(source, r.kind, bucket))
            ?: return null
        try {
            val tmp = File(dir, "$name.${UUID.randomUUID()}.tmp")
            try {
                FileOutputStream(tmp).use { out ->
                    check(bitmap.compress(webpFormat(), QUALITY, out)) { "webp compress failed" }
                }
                check(tmp.renameTo(target)) { "rename failed" }
                renders.incrementAndGet()
                // Older versions (other size/mtime) of the same source are dropped; other buckets stay.
                dir.listFiles { f ->
                    f.name.startsWith(prefix) && f.name.endsWith(".webp") && !f.name.startsWith(version)
                }?.forEach { it.delete() }
            } finally {
                tmp.delete()
            }
        } finally {
            bitmap.recycle()
        }
        return target
    }

    private fun decodeImage(uri: String, bucket: Int): Bitmap {
        val maxW = bucket
        val maxH = bucket * 3 / 2
        val src = ImageDecoder.createSource(context.contentResolver, Uri.parse(uri))
        return ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = minOf(1.0, maxW.toDouble() / w, maxH.toDouble() / h)
            decoder.setTargetSize(
                (w * scale).toInt().coerceAtLeast(1),
                (h * scale).toInt().coerceAtLeast(1),
            )
        }
    }

    /**
     * Page 0 of the chapter at [uri] (an archive by fd, or an image folder through the engine's
     * entry reader), rendered fitted into the bucket; null when an archive is not seekable.
     */
    private suspend fun renderChapter(uri: String, kind: ChapterKind?, bucket: Int): Bitmap? {
        val book = (if (kind == ChapterKind.ImageFolder) openFolder(Uri.parse(uri)) else openFd(Uri.parse(uri)))
            ?: return null
        try {
            dao.setPageCount(uri, book.pageCount)
            val info = book.pageInfo(0)
            val pageW = info.width.toInt()
            val pageH = info.height.toInt()
            val out = fitSize(pageW, pageH, bucket, bucket * 3 / 2, FitMode.Screen)
            val image = PageRenderer(book, UploadStrategy.Software)
                .render(0, PageRegion(0, 0, pageW, pageH, out.width, out.height))
            // A software image owns just its bitmap, which the caller recycles after compressing.
            return image.bitmap.also { if (it == null) image.release() }
        } finally {
            book.close()
        }
    }

    private fun openFolder(uri: Uri): NativeBook =
        NativeBook(openImageFolder(context.contentResolver, engine, uri, ""), copiedFile = null)

    /** Opens the archive through its fd; null when the provider has no fd or it is not seekable. */
    private fun openFd(uri: Uri): NativeBook? {
        val pfd = try {
            context.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: Exception) {
            Log.w(TAG, "no fd for $uri", e)
            null
        } ?: return null
        val fd = pfd.detachFd()
        val handle = try {
            engine.openFd(fd) // takes ownership of the fd
        } catch (e: EngineException.NotSeekable) {
            return null // the engine closed the fd
        }
        return NativeBook(handle, copiedFile = null)
    }

    private fun webpFormat(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "CoverStore"
        const val BUCKET = 64
        const val QUALITY = 85
    }
}
