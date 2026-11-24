package com.proviewer.app.library

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.proviewer.app.TestTree
import com.proviewer.app.library.scan.FolderClassifier
import com.proviewer.app.library.scan.NaturalOrder
import com.proviewer.app.library.scan.SafTree
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SafTreeTest {

    private lateinit var context: Context
    private lateinit var tree: SafTree

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TestTree.reset()
        tree = SafTree(context.contentResolver)
    }

    @After
    fun tearDown() {
        TestTree.reset()
    }

    @Test
    fun lists_fixture_children_with_metadata() {
        val root = tree.rootEntry(TestTree.treeUri("fixture"))
        val kids = tree.children(root).sortedWith(compareBy(NaturalOrder) { it.name })
        assertEquals(
            listOf(".hidden", "Alpha", "Empty", "Loose Pics", "Oneshot.cbz", "Strip"),
            kids.map { it.name },
        )
        val oneshot = kids.first { it.name == "Oneshot.cbz" }
        assertFalse(oneshot.isDir)
        assertEquals(File(context.cacheDir, "tree-corpus/double-spread.cbz").length(), oneshot.size)
        assertTrue(oneshot.lastModified > 0)
        assertTrue(kids.first { it.name == "Alpha" }.isDir)
        assertTrue(oneshot.uri.contains("/document/"))
    }

    @Test
    fun classifier_over_saf_tree() {
        val root = tree.rootEntry(TestTree.treeUri("fixture"))
        val classifier = FolderClassifier(tree)
        val series = tree.children(root)
            .flatMap { classifier.classifyTopLevel(it) }
            .sortedWith(compareBy(NaturalOrder) { it.title })
        assertEquals(listOf("Alpha", "Loose Pics", "Oneshot", "Strip"), series.map { it.title })
        val alpha = series.first { it.title == "Alpha" }
        assertNotNull(alpha.coverImageUri)
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 10"), alpha.chapters.map { it.title })
        assertTrue(series.first { it.title == "Loose Pics" }.standalone)
        assertTrue(series.first { it.title == "Oneshot" }.standalone)
        assertFalse(alpha.standalone)
    }

    @Test
    fun own_authority_counts_as_granted() {
        val access = FolderAccess(context)
        assertTrue(access.isGranted(TestTree.treeUri("fixture")))
        val foreign = android.provider.DocumentsContract.buildTreeDocumentUri(
            "com.example.foreign.${UUID.randomUUID()}",
            "primary:Comics",
        )
        assertFalse(access.isGranted(foreign))
    }

    @Test
    fun mutate_adds_and_removes_entries_and_reset_restores() {
        val root = tree.rootEntry(TestTree.treeUri("fixture"))
        TestTree.mutate {
            add("Newbie.cbz", "two-page.cbz")
            remove("Strip")
        }
        val names = tree.children(root).map { it.name }
        assertTrue("Newbie.cbz" in names)
        assertFalse("Strip" in names)
        TestTree.reset()
        val after = tree.children(root).map { it.name }
        assertFalse("Newbie.cbz" in after)
        assertTrue("Strip" in after)
    }
}
