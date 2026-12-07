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

    @Test
    fun migrate_2_to_3_adds_controls_with_defaults() {
        helper.createDatabase(TEST_DB_2_3, 2).apply {
            execSQL(
                "INSERT INTO global_settings (id, layout, direction, fit, split, followSystemBrightness, " +
                    "brightness, warm, warmStrength, invert, grayscale) " +
                    "VALUES (0, 'Webtoon', 'Rtl', 'Width', 'Off', 0, 0.3, 1, 0.7, 1, 0)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB_2_3, 3, true)

        db.query(
            "SELECT layout, direction, fit, split, followSystemBrightness, brightness, warm, warmStrength, " +
                "invert, grayscale, tapZones, menuButton, tapHintShown FROM global_settings WHERE id = 0",
        ).use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("Webtoon", c.getString(0))
            assertEquals("Rtl", c.getString(1))
            assertEquals("Width", c.getString(2))
            assertEquals("Off", c.getString(3))
            assertEquals(0, c.getInt(4))
            assertEquals(0.3f, c.getFloat(5))
            assertEquals(1, c.getInt(6))
            assertEquals(0.7f, c.getFloat(7))
            assertEquals(1, c.getInt(8))
            assertEquals(0, c.getInt(9))
            assertEquals("Default", c.getString(10))
            assertEquals(0, c.getInt(11))
            assertEquals(0, c.getInt(12))
        }
        db.close()
    }

    @Test
    fun migrate_3_to_4_adds_library_sort() {
        helper.createDatabase(TEST_DB_3_4, 3).apply {
            execSQL(
                "INSERT INTO global_settings (id, layout, direction, fit, split, followSystemBrightness, " +
                    "brightness, warm, warmStrength, invert, grayscale, tapZones, menuButton, tapHintShown) " +
                    "VALUES (0, 'Webtoon', 'Rtl', 'Width', 'Off', 0, 0.3, 1, 0.7, 1, 0, 'Kindle', 1, 1)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB_3_4, 4, true)

        db.query("SELECT librarySort, tapZones, menuButton, layout FROM global_settings WHERE id = 0").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("Recent", c.getString(0))
            assertEquals("Kindle", c.getString(1))
            assertEquals(1, c.getInt(2))
            assertEquals("Webtoon", c.getString(3))
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-test-1-2"
        const val TEST_DB_2_3 = "migration-test-2-3"
        const val TEST_DB_3_4 = "migration-test-3-4"
    }
}
