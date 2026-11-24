package com.proviewer.app.library.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Map-backed fake file system: a uri is the slash-joined path, "" is the granted root. */
private class Tree {
    val kids = HashMap<String, MutableList<DocEntry>>()
    val listed = ArrayList<String>()

    fun lister() = ChildLister { dir ->
        listed += dir.uri
        kids[dir.uri].orEmpty()
    }

    fun entry(path: String): DocEntry {
        val parent = path.substringBeforeLast('/', "")
        return kids.getValue(parent).first { it.uri == path }
    }
}

private class DirScope(val tree: Tree, val path: String) {
    private fun prefix() = if (path.isEmpty()) "" else "$path/"

    fun file(name: String, size: Long = 10, mtime: Long = 1) {
        tree.kids.getOrPut(path) { mutableListOf() } += DocEntry("${prefix()}$name", name, false, size, mtime)
    }

    fun dir(name: String, mtime: Long = 1, block: DirScope.() -> Unit = {}) {
        val uri = "${prefix()}$name"
        tree.kids.getOrPut(path) { mutableListOf() } += DocEntry(uri, name, true, 0, mtime)
        tree.kids.getOrPut(uri) { mutableListOf() }
        DirScope(tree, uri).block()
    }
}

private fun tree(block: DirScope.() -> Unit): Tree = Tree().also { DirScope(it, "").block() }

class FolderClassifierTest {
    private fun classify(t: Tree, top: String, maxDepth: Int = 4) =
        FolderClassifier(t.lister(), maxDepth).classifyTopLevel(t.entry(top))

    @Test
    fun series_of_archives_and_image_folders() {
        val t = tree {
            dir("One Piece") {
                file("Chapter 010.cbz")
                file("Chapter 001.cbz")
                dir("Chapter 002") { file("01.jpg"); file("02.jpg") }
            }
        }
        val r = classify(t, "One Piece")
        assertEquals(1, r.size)
        val s = r[0]
        assertEquals("One Piece", s.title)
        assertEquals("One Piece", s.uri)
        assertFalse(s.standalone)
        assertNull(s.coverImageUri)
        assertEquals(listOf("Chapter 001", "Chapter 002", "Chapter 010"), s.chapters.map { it.title })
        assertEquals(
            listOf(ChapterKind.Archive, ChapterKind.ImageFolder, ChapterKind.Archive),
            s.chapters.map { it.kind },
        )
    }

    @Test
    fun archive_at_root_is_standalone() {
        val t = tree { file("Oneshot.cbz", size = 99, mtime = 7) }
        val r = classify(t, "Oneshot.cbz")
        assertEquals(1, r.size)
        val s = r[0]
        assertTrue(s.standalone)
        assertEquals("Oneshot", s.title)
        assertEquals(1, s.chapters.size)
        assertEquals(s.uri, s.chapters[0].uri)
        assertEquals(ChapterKind.Archive, s.chapters[0].kind)
        assertEquals(99L, s.chapters[0].size)
        assertEquals(7L, s.chapters[0].lastModified)
    }

    @Test
    fun non_archive_file_at_root_is_nothing() {
        val t = tree { file("notes.txt"); file("pic.jpg") }
        assertTrue(classify(t, "notes.txt").isEmpty())
        assertTrue(classify(t, "pic.jpg").isEmpty())
    }

    @Test
    fun image_folder_at_root_is_standalone() {
        val t = tree { dir("Pics") { file("1.jpg"); file("2.jpg") } }
        val r = classify(t, "Pics")
        assertEquals(1, r.size)
        assertTrue(r[0].standalone)
        assertEquals("Pics", r[0].title)
        assertEquals(1, r[0].chapters.size)
        assertEquals(ChapterKind.ImageFolder, r[0].chapters[0].kind)
        assertEquals(r[0].uri, r[0].chapters[0].uri)
    }

    @Test
    fun single_direct_image_is_series_cover() {
        val t = tree {
            dir("S") { file("cover.jpg"); file("Ch1.cbz") }
            dir("T") { file("folder.png"); file("Ch1.cbz") }
        }
        val s = classify(t, "S").single()
        assertFalse(s.standalone)
        assertEquals("S/cover.jpg", s.coverImageUri)
        assertEquals(listOf("Ch1"), s.chapters.map { it.title })
        assertEquals("T/folder.png", classify(t, "T").single().coverImageUri)
    }

    @Test
    fun two_direct_images_make_a_chapter() {
        val t = tree {
            dir("Chapter 5") {
                file("01.jpg"); file("02.jpg")
                dir("extra") { file("a.jpg") }
            }
        }
        val r = classify(t, "Chapter 5")
        assertEquals(1, r.size)
        assertTrue(r[0].standalone)
        assertEquals(ChapterKind.ImageFolder, r[0].chapters.single().kind)
    }

    @Test
    fun single_image_without_subfolders_is_a_one_page_chapter() {
        val t = tree { dir("One") { file("1.jpg") } }
        val r = classify(t, "One").single()
        assertTrue(r.standalone)
        assertEquals(ChapterKind.ImageFolder, r.chapters.single().kind)
    }

    @Test
    fun single_image_folder_is_walked_before_becoming_a_chapter() {
        val t = tree {
            dir("Berserk") {
                file("cover.jpg")
                dir("Vol 01") {
                    dir("Ch 1") { file("01.jpg"); file("02.jpg") }
                    dir("Ch 2") { file("01.jpg"); file("02.jpg") }
                }
            }
        }
        val r = classify(t, "Berserk").single()
        assertEquals("Vol 01", r.title)
        assertFalse(r.standalone)
        assertEquals(listOf("Ch 1", "Ch 2"), r.chapters.map { it.title })
    }

    @Test
    fun single_image_folder_falls_back_to_chapter_when_walk_finds_nothing() {
        val t = tree { dir("P") { file("1.jpg"); dir("notes") { file("a.txt") } } }
        val r = classify(t, "P").single()
        assertTrue(r.standalone)
        assertEquals("P", r.title)
        assertEquals(ChapterKind.ImageFolder, r.chapters.single().kind)
    }

    @Test
    fun subfolder_with_one_image_and_subfolders_is_not_a_candidate() {
        val t = tree {
            dir("S") {
                dir("Ch1") { file("1.jpg"); file("2.jpg") }
                dir("Vol 2") {
                    file("cover.jpg")
                    dir("Ch5") { file("a.jpg"); file("b.jpg") }
                }
            }
        }
        val r = classify(t, "S")
        assertEquals(listOf("S", "Vol 2"), r.map { it.title })
        assertEquals(listOf("Ch1"), r[0].chapters.map { it.title })
        assertEquals(listOf("Ch5"), r[1].chapters.map { it.title })
    }

    @Test
    fun series_non_candidate_subfolders_are_still_walked() {
        val t = tree {
            dir("One Piece") {
                file("Chapter 001.cbz")
                dir("SBS") { dir("sbs1") { file("a.jpg"); file("b.jpg") } }
            }
        }
        val r = classify(t, "One Piece")
        assertEquals(listOf("One Piece", "SBS"), r.map { it.title })
        assertEquals(listOf("Chapter 001"), r[0].chapters.map { it.title })
        assertEquals(listOf("sbs1"), r[1].chapters.map { it.title })
    }

    @Test
    fun folder_with_two_images_does_not_list_its_subfolders() {
        val t = tree { dir("C") { file("1.jpg"); file("2.jpg"); dir("extra") { file("a.jpg") } } }
        classify(t, "C")
        assertEquals(listOf("C"), t.listed)
    }

    @Test
    fun nested_series_found_up_to_depth_4() {
        val t = tree {
            dir("A") { dir("B") { dir("C") { dir("S") { file("c1.cbz") } } } }
            dir("X") { dir("B") { dir("C") { dir("D") { dir("S") { file("c1.cbz") } } } } }
        }
        val r = classify(t, "A")
        assertEquals(1, r.size)
        assertEquals("S", r[0].title)
        assertEquals("A/B/C/S", r[0].uri)
        assertFalse(r[0].standalone)
        assertTrue(classify(t, "X").isEmpty())
    }

    @Test
    fun walk_returns_multiple_series_in_natural_order() {
        val t = tree {
            dir("Lib") {
                dir("S10") { file("c.cbz") }
                dir("S2") { file("c.cbz") }
            }
        }
        assertEquals(listOf("S2", "S10"), classify(t, "Lib").map { it.title })
    }

    @Test
    fun empty_and_unreadable_folders_skipped() {
        val t = tree {
            dir("Docs") { file("readme.txt") }
            dir("Empty")
        }
        assertTrue(classify(t, "Docs").isEmpty())
        assertTrue(classify(t, "Empty").isEmpty())
    }

    @Test
    fun lister_exceptions_propagate() {
        val entry = DocEntry("D", "D", true, 0, 0)
        assertThrows(java.io.IOException::class.java) {
            FolderClassifier({ throw java.io.IOException("denied") }).classifyTopLevel(entry)
        }
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            FolderClassifier({ throw kotlinx.coroutines.CancellationException("cancelled") }).classifyTopLevel(entry)
        }
    }

    @Test
    fun hidden_and_macosx_are_skipped() {
        val t = tree {
            dir("Lib") {
                dir(".hidden") { file("c.cbz") }
                dir("__MACOSX") { file("c.cbz") }
                dir("Real") { file("._x.cbz"); file("ch.cbz") }
                file(".nomedia")
            }
            dir(".top") { file("c.cbz") }
            dir("Only") { file("._x.cbz") }
        }
        val r = classify(t, "Lib")
        assertEquals(listOf("Real"), r.map { it.title })
        assertEquals(listOf("ch"), r[0].chapters.map { it.title })
        assertTrue(classify(t, ".top").isEmpty())
        assertTrue(classify(t, "Only").isEmpty())
        assertFalse(t.listed.any { it.contains(".hidden") || it.contains("__MACOSX") })
    }

    @Test
    fun size_and_mtime_of_image_folder() {
        val t = tree {
            dir("S") {
                dir("Ch1", mtime = 5) {
                    file("1.jpg", size = 100, mtime = 3)
                    file("2.jpg", size = 200, mtime = 9)
                    file("note.txt", size = 1000, mtime = 50)
                }
                dir("Ch2", mtime = 20) {
                    file("1.jpg", size = 7, mtime = 3)
                    file("2.jpg", size = 8, mtime = 4)
                }
            }
        }
        val ch = classify(t, "S").single().chapters
        assertEquals(300L, ch[0].size)
        assertEquals(9L, ch[0].lastModified)
        assertEquals(15L, ch[1].size)
        assertEquals(20L, ch[1].lastModified)
    }

    @Test
    fun each_directory_is_listed_once() {
        val t = tree {
            dir("S") {
                dir("Ch1") { file("1.jpg") }
                dir("Ch2") { file("1.jpg") }
                file("a.cbz")
            }
        }
        classify(t, "S")
        assertEquals(t.listed.size, t.listed.toSet().size)
    }

    @Test
    fun sequence_yields_first_series_before_listing_later_siblings() {
        val t = tree {
            dir("Manga") {
                dir("G1") {
                    dir("A") { file("1.cbz") }
                    dir("B") { file("1.cbz") }
                }
                dir("G2") {
                    dir("C") { file("1.cbz") }
                }
            }
        }
        val seq = FolderClassifier(t.lister()).classifyTopLevelSequence(t.entry("Manga"))
        val first = seq.iterator().next()
        assertEquals("Manga/G1/A", first.uri)
        assertFalse("Manga/G2/C" in t.listed)
        assertEquals(listOf("A", "B", "C"), seq.map { it.title }.toList())
        assertEquals(listOf("A", "B", "C"), classify(t, "Manga").map { it.title })
    }
}
