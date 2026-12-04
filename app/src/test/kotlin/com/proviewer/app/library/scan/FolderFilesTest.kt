package com.proviewer.app.library.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderFilesTest {
    private fun list(t: Tree, dir: String, maxDepth: Int = 4) =
        listFolderFiles(t.lister(), t.entry(dir), maxDepth)

    @Test
    fun nested_names_are_relative_paths() {
        val t = tree {
            dir("Ch") {
                file("01.jpg", size = 11)
                dir("extra") { file("a.jpg", size = 22) }
                file("notes.txt", size = 33)
            }
        }
        val files = list(t, "Ch")
        assertEquals(setOf("01.jpg", "extra/a.jpg", "notes.txt"), files.map { it.name }.toSet())
        assertEquals(mapOf("01.jpg" to 11L, "extra/a.jpg" to 22L, "notes.txt" to 33L), files.associate { it.name to it.size })
        assertEquals("Ch/extra/a.jpg", files.first { it.name == "extra/a.jpg" }.uri)
    }

    @Test
    fun depth_matches_folder_source() {
        val t = tree {
            dir("Ch") {
                dir("a") { dir("b") { dir("c") { dir("d") { file("ok.jpg"); dir("e") { file("no.jpg") } } } } }
            }
        }
        val names = list(t, "Ch").map { it.name }
        assertTrue("a/b/c/d/ok.jpg" in names)
        assertFalse(names.any { it.endsWith("no.jpg") })
        // A directory past the depth limit is never even listed.
        assertFalse(t.listed.any { it.endsWith("/e") })
    }

    @Test
    fun junk_is_skipped() {
        val t = tree {
            dir("Ch") {
                file("01.jpg")
                file(".DS_Store")
                dir(".hidden") { file("x.jpg") }
                dir("__MACOSX") { file("y.jpg") }
            }
        }
        val names = list(t, "Ch").map { it.name }
        assertEquals(listOf("01.jpg"), names)
        // Junk directories are pruned without being listed.
        assertFalse(t.listed.any { it.endsWith(".hidden") || it.endsWith("__MACOSX") })
    }
}
