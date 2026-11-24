package com.proviewer.app.library

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import com.proviewer.app.library.db.SeriesSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A series cover at a fixed 2:3 ratio. The file comes from the cover cache (rendered at low
 * priority, only while composed, i.e. for tiles on or near the screen) and is decoded on IO;
 * until then, or without a cover, a placeholder shows the title's first letter. [contentDescription]
 * is null where the title is already next to the image.
 */
@Composable
internal fun CoverImage(
    series: SeriesSummary,
    vm: LibraryViewModel,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    // The cover is requested at the pixel width the tile actually has, once it is measured.
    var widthPx by remember { mutableIntStateOf(0) }
    val bitmap: ImageBitmap? by produceState<ImageBitmap?>(
        initialValue = null,
        series.uri,
        series.firstChapterUri,
        series.coverImageUri,
        widthPx,
    ) {
        if (widthPx <= 0) return@produceState
        value = vm.cover(series, widthPx)?.let { file ->
            withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
        }
    }
    Box(
        modifier = modifier
            .onSizeChanged { widthPx = it.width }
            .aspectRatio(2f / 3f)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text(
                text = firstLetter(series.title),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The title's first letter (a whole code point, so an emoji is not cut in half), upper-cased. */
private fun firstLetter(title: String): String {
    val t = title.trim()
    return if (t.isEmpty()) "?" else String(Character.toChars(t.codePointAt(0))).uppercase()
}
