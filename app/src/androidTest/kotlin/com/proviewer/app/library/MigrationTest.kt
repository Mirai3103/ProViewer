package com.proviewer.app.library

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.proviewer.app.library.db.LibraryDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LibraryDb::class.java,
    )

    @Test
    fun migrate_1_to_2_keeps_progress() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                "INSERT INTO progress (uri, title, page, webtoonFraction, `read`, updatedAt) " +
                    "VALUES ('content://x/book.cbz', 'Book', 7, 0.5, 1, 1234)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true)

        db.query("SELECT uri, title, page, webtoonFraction, `read`, updatedAt, pageCount FROM progress").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("content://x/book.cbz", c.getString(0))
            assertEquals("Book", c.getString(1))
            assertEquals(7, c.getInt(2))
            assertEquals(0.5f, c.getFloat(3))
            assertEquals(1, c.getInt(4))
            assertEquals(1234L, c.getLong(5))
            assertTrue("pageCount is NULL after the migration", c.isNull(6))
        }
        for (table in listOf("reading_settings", "global_settings")) {
            db.query("SELECT COUNT(*) FROM $table").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-test-1-2"
    }
}
