package com.chmouel.liseur.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Replays every released schema forward through the migrations.
 *
 * Twelve schemas are exported and, until now, none of them were ever
 * opened again. A migration that drops a column takes the reading
 * positions in it with it, on an upgrade, on someone else's phone —
 * which is precisely where it cannot be found out about afterwards.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        LiseurDatabase::class.java,
    )

    @Test
    fun `audiobook upgrade refreshes catalog cards without resetting reading sync`() {
        helper.createDatabase(TEST_DB, 91).use { db ->
            db.execSQL(
                """INSERT INTO remote_server
                    (id, kind, base_url, can_download, can_manage_library, can_upload, can_delete,
                     can_read_insights, can_admin, added_at, catalog_cursor, sync_cursor_seq)
                    VALUES (1, 'LISEUR_SYNC', 'https://books.test', 1, 0, 0, 0, 0, 0, 1, 'previous', 42)""",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query("SELECT catalog_cursor, sync_cursor_seq FROM remote_server").use {
                assertTrue(it.moveToFirst())
                assertTrue(it.isNull(0))
                assertEquals(42L, it.getLong(1))
            }
        }
    }

    @Test
    fun `every released version migrates all the way up`() {
        for (from in 1 until LATEST) {
            helper.createDatabase(TEST_DB, from).close()
            helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
                .close()
        }
    }

    @Test
    fun `book details upgrade leaves every book to be read again and cascades its metadata`() {
        helper.createDatabase(TEST_DB, 70).use { db ->
            db.execSQL(
                "INSERT INTO books (url, title, added_at, download_state, series_checked, " +
                    "series_override, series_claim_pending, series_claim_reset, series_index_override) " +
                    "VALUES ('file:one', 'One', 1, 'DOWNLOADED', 1, 0, 0, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query("SELECT file_metadata_checked FROM books WHERE url = 'file:one'").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("INSERT INTO book_metadata (book_url, source, subtitle) VALUES ('file:one', 'file', 'Sub')")
            db.execSQL("INSERT INTO book_metadata (book_url, source, subtitle) VALUES ('file:one', 'catalog', 'Cat')")
            db.execSQL("DELETE FROM books WHERE url = 'file:one'")
            db.query("SELECT COUNT(*) FROM book_metadata").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
        }
    }

    @Test
    fun `contributor upgrade reads again only books whose file named contributors`() {
        helper.createDatabase(TEST_DB, 71).use { db ->
            for (url in listOf("file:named", "file:bare", "file:none")) {
                db.execSQL(
                    "INSERT INTO books (url, title, added_at, download_state, series_checked, " +
                        "series_override, series_claim_pending, series_claim_reset, series_index_override, " +
                        "file_metadata_checked, link_generation) " +
                        "VALUES ('$url', 'T', 1, 'DOWNLOADED', 1, 0, 0, 0, 0, 1, 0)",
                )
            }
            db.execSQL(
                "INSERT INTO book_metadata (book_url, source, contributors) " +
                    "VALUES ('file:named', 'file', '[{\"role\":\"contributor\",\"name\":\"A\"}]')",
            )
            db.execSQL("INSERT INTO book_metadata (book_url, source, subtitle) VALUES ('file:bare', 'file', 'Sub')")
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query("SELECT url, file_metadata_checked FROM books ORDER BY url").use {
                val checked = buildMap { while (it.moveToNext()) put(it.getString(0), it.getInt(1)) }
                assertEquals(mapOf("file:bare" to 1, "file:named" to 0, "file:none" to 1), checked)
            }
        }
    }

    @Test
    fun `pending sequence upgrade retains existing pending reading`() {
        helper.createDatabase(TEST_DB, 69).use { db ->
            db.execSQL("""
                INSERT INTO sync_peer_state (
                    book_url, peer_id, acked_revision, pending_progression,
                    pending_locator_json, pending_edition_sha, pending_updated_at, has_pending
                ) VALUES ('book', 'peer', 0, 0.8, '{"href":"chapter"}', 'sha-a', 1000, 1)
            """.trimIndent())
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query("SELECT pending_progression, pending_locator_json, pending_edition_sha, pending_updated_at, has_pending, pending_seq FROM sync_peer_state").use {
                assertTrue(it.moveToFirst())
                assertEquals(0.8, it.getDouble(0), 0.0)
                assertEquals("""{"href":"chapter"}""", it.getString(1))
                assertEquals("sha-a", it.getString(2))
                assertEquals(1000L, it.getLong(3))
                assertEquals(1, it.getInt(4))
                assertTrue(it.isNull(5))
            }
        }
    }

    @Test
    fun `reading survives every upgrade from the version that first stored it`() {
        // Version 1 already had reading_progress. A position written then
        // has to still be there now, or an upgrade silently sent someone
        // back to the first page of everything.
        helper.createDatabase(TEST_DB, 1).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at)
                VALUES ('calibre:uuid-1', '{"at":0.42}', 0.42, 1000)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT total_progression, locator_json FROM reading_progress " +
                        "WHERE book_url = 'calibre:uuid-1'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0.42, cursor.getDouble(0), 1e-9)
                    assertEquals("""{"at":0.42}""", cursor.getString(1))
                }
            }
    }

    @Test
    fun `upgrade retains the observed peak when the first local save goes backwards`() = runTest {
        val locator = """{"href":"chapter7.xhtml","locations":{"cssSelector":"#original"}}"""
        helper.createDatabase(TEST_DB, 65).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_progress (
                    book_url, locator_json, total_progression, updated_at, read_at,
                    local_revision, acked_revision, owner_account, remote_updated_at
                ) VALUES ('book', ?, 0.7, 1000, 500, 7, 7, 'original-peer', 500)
                """.trimIndent(),
                arrayOf(locator),
            )
            old.execSQL("""
                INSERT INTO book_fingerprint
                    (book_url, sha256, partial_md5, file_size, computed_at)
                VALUES ('book', 'original-edition', 'md5', 100, 900)
            """.trimIndent())
        }
        helper.runMigrationsAndValidate(TEST_DB, 66, true, LiseurDatabase.MIGRATION_65_66).close()
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val db = Room.databaseBuilder(context, LiseurDatabase::class.java, TEST_DB)
            .addMigrations(LiseurDatabase.MIGRATION_66_67, LiseurDatabase.MIGRATION_67_68, LiseurDatabase.MIGRATION_68_69, LiseurDatabase.MIGRATION_69_70, LiseurDatabase.MIGRATION_70_71, LiseurDatabase.MIGRATION_71_72, LiseurDatabase.MIGRATION_72_73, LiseurDatabase.MIGRATION_73_74, LiseurDatabase.MIGRATION_74_75, LiseurDatabase.MIGRATION_75_76, LiseurDatabase.MIGRATION_76_77, LiseurDatabase.MIGRATION_77_78, LiseurDatabase.MIGRATION_78_79, LiseurDatabase.MIGRATION_79_80, LiseurDatabase.MIGRATION_81_82, LiseurDatabase.MIGRATION_82_83, LiseurDatabase.MIGRATION_83_84, LiseurDatabase.MIGRATION_84_85, LiseurDatabase.MIGRATION_85_86, LiseurDatabase.MIGRATION_86_87, LiseurDatabase.MIGRATION_87_88)
            .build()
        try {
            val dao = db.readingProgressDao()
            val migrated = dao.get("book")!!
            assertEquals(0.7, migrated.peakProgression!!, 0.0)
            assertEquals(locator, migrated.peakLocator)
            assertEquals(500L, migrated.peakAt)
            assertEquals("original-edition", migrated.peakEdition)
            assertNull(migrated.peakRevision)
            assertEquals("original-peer", migrated.ownerAccount)
            assertEquals(500L, migrated.remoteUpdatedAt)
            assertEquals(7L, migrated.localRevision)

            dao.recordLocal("book", """{"href":"chapter3.xhtml"}""", 0.31, null, "reading", 2000)
            val lower = dao.get("book")!!
            assertEquals(0.31, lower.totalProgression!!, 0.0)
            assertEquals(0.7, lower.peakProgression!!, 0.0)
            assertEquals(locator, lower.peakLocator)
            assertEquals(500L, lower.peakAt)
            assertNull(lower.peakRevision)

            dao.recordLocal("book", """{"href":"chapter8.xhtml"}""", 0.8, null, "reading", 3000)
            val higher = dao.get("book")!!
            assertEquals(0.8, higher.peakProgression!!, 0.0)
            assertEquals(higher.localRevision, higher.peakRevision)
            assertEquals(3000L, higher.peakAt)
        } finally {
            db.close()
        }
    }

    @Test
    fun `upgrade backfills only valid fractions including zero and one`() {
        helper.createDatabase(TEST_DB, 65).use { old ->
            for ((id, fraction) in listOf("zero" to "0", "one" to "1",
                "missing" to "NULL", "negative" to "-0.1", "overflow" to "1.1")) {
                old.execSQL("""
                    INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at)
                    VALUES ('$id', '{"href":"original.xhtml"}', $fraction, 1234)
                """.trimIndent())
            }
            old.execSQL("""
                INSERT INTO work_alias
                    (book_url, peer_id, work_id, confidence, confirmed, edition_sha, resolved_at)
                VALUES ('one', 'peer', 'work', 'high', 0, 'catalog-edition', 1200)
            """.trimIndent())
        }
        helper.runMigrationsAndValidate(TEST_DB, 66, true, LiseurDatabase.MIGRATION_65_66).use { db ->
            db.query("""
                SELECT book_url, peak_progression, peak_locator, peak_at, peak_revision, peak_edition
                FROM reading_progress
            """.trimIndent()).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    if (id == "zero" || id == "one") {
                        assertEquals(if (id == "zero") 0.0 else 1.0, cursor.getDouble(1), 0.0)
                        assertEquals("""{"href":"original.xhtml"}""", cursor.getString(2))
                        assertEquals(1234L, cursor.getLong(3))
                        if (id == "one") assertEquals("catalog-edition", cursor.getString(5))
                    } else {
                        assertTrue(cursor.isNull(1))
                        assertTrue(cursor.isNull(2))
                        assertTrue(cursor.isNull(3))
                    }
                    assertTrue(cursor.isNull(4))
                }
            }
        }
    }

    @Test
    fun `the glossary table arrives empty and keeps a book's entries`() {
        helper.createDatabase(TEST_DB, 66).close()
        helper.runMigrationsAndValidate(TEST_DB, 67, true, LiseurDatabase.MIGRATION_66_67).close()
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val db = Room.databaseBuilder(context, LiseurDatabase::class.java, TEST_DB)
            .addMigrations(LiseurDatabase.MIGRATION_67_68, LiseurDatabase.MIGRATION_68_69, LiseurDatabase.MIGRATION_69_70, LiseurDatabase.MIGRATION_70_71, LiseurDatabase.MIGRATION_71_72, LiseurDatabase.MIGRATION_72_73, LiseurDatabase.MIGRATION_73_74, LiseurDatabase.MIGRATION_74_75, LiseurDatabase.MIGRATION_75_76, LiseurDatabase.MIGRATION_76_77, LiseurDatabase.MIGRATION_77_78, LiseurDatabase.MIGRATION_78_79, LiseurDatabase.MIGRATION_79_80, LiseurDatabase.MIGRATION_81_82, LiseurDatabase.MIGRATION_82_83, LiseurDatabase.MIGRATION_83_84, LiseurDatabase.MIGRATION_84_85, LiseurDatabase.MIGRATION_85_86, LiseurDatabase.MIGRATION_86_87, LiseurDatabase.MIGRATION_87_88)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.glossaryDao()
            runBlocking {
                assertTrue(dao.all("book").isEmpty())
                dao.upsert(GlossaryEntry(bookUrl = "book", term = "bob", translation = "Robert", updatedAt = 1))
                dao.upsert(GlossaryEntry(bookUrl = "book", term = "Ann", updatedAt = 1))
                dao.upsert(GlossaryEntry(bookUrl = "other", term = "Cid", updatedAt = 1))
                assertEquals(setOf("Ann", "bob"), dao.all("book").map { it.term }.toSet())
                val ann = dao.all("book").single { it.term == "Ann" }
                dao.upsert(ann.copy(enabled = false))
                assertEquals(false, dao.all("book").single { it.term == "Ann" }.enabled)
                dao.delete(ann.id)
                assertEquals(listOf("bob"), dao.all("book").map { it.term })
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `existing schema-67 glossary entries survive opening the database`() {
        helper.createDatabase(TEST_DB, 67).use { db ->
            db.execSQL(
                """
                INSERT INTO translation_glossary (
                    book_url, term, aliases, translation, note, target, enabled, updated_at
                ) VALUES ('book', 'bob', '', 'Robert', '', '', 1, 1)
                """.trimIndent(),
            )
        }
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val db = Room.databaseBuilder(context, LiseurDatabase::class.java, TEST_DB)
            .addMigrations(LiseurDatabase.MIGRATION_67_68, LiseurDatabase.MIGRATION_68_69, LiseurDatabase.MIGRATION_69_70, LiseurDatabase.MIGRATION_70_71, LiseurDatabase.MIGRATION_71_72, LiseurDatabase.MIGRATION_72_73, LiseurDatabase.MIGRATION_73_74, LiseurDatabase.MIGRATION_74_75, LiseurDatabase.MIGRATION_75_76, LiseurDatabase.MIGRATION_76_77, LiseurDatabase.MIGRATION_77_78, LiseurDatabase.MIGRATION_78_79, LiseurDatabase.MIGRATION_79_80, LiseurDatabase.MIGRATION_81_82, LiseurDatabase.MIGRATION_82_83, LiseurDatabase.MIGRATION_83_84, LiseurDatabase.MIGRATION_84_85, LiseurDatabase.MIGRATION_85_86, LiseurDatabase.MIGRATION_86_87, LiseurDatabase.MIGRATION_87_88)
            .allowMainThreadQueries()
            .build()
        try {
            val entry = runBlocking { db.glossaryDao().all("book").single() }
            assertEquals("bob", entry.term)
            assertEquals("Robert", entry.translation)
        } finally {
            db.close()
        }
    }

    @Test
    fun `pace upgrade leaves reading and sync state untouched`() {
            helper.createDatabase(TEST_DB, 24).use { old ->
                old.execSQL(
                    """
                    INSERT INTO reading_progress (
                        book_url, locator_json, total_progression, reading_speed, updated_at,
                        status, local_revision, acked_revision,
                        agreed_progression, agreed_status,
                        pending_progression, pending_status, pending_account
                    ) VALUES (
                        'calibre:uuid-1', '{"exact":"place"}', 0.42, 9.0, 1000,
                        'Reading', 7, 5,
                        0.40, 'Reading',
                        0.60, 'Reading', 'peer'
                    )
                    """.trimIndent(),
                )
            }

            helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
                .use { db ->
                    db.query(
                        """
                        SELECT locator_json, total_progression, reading_speed,
                               local_revision, acked_revision,
                               agreed_progression, pending_progression, pending_account,
                               reading_seconds_per_position, reading_pace_samples,
                               reading_pace_elapsed_ms, reading_pace_evidence
                        FROM reading_progress WHERE book_url = 'calibre:uuid-1'
                        """.trimIndent(),
                    ).use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals("""{"exact":"place"}""", cursor.getString(0))
                        assertEquals(0.42, cursor.getDouble(1), 1e-9)
                        assertEquals(9.0, cursor.getDouble(2), 1e-9)
                        assertEquals(7, cursor.getInt(3))
                        assertEquals(5, cursor.getInt(4))
                        assertEquals(0.40, cursor.getDouble(5), 1e-9)
                        assertEquals(0.60, cursor.getDouble(6), 1e-9)
                        assertEquals("peer", cursor.getString(7))
                        assertTrue(cursor.isNull(8))
                        assertEquals(0, cursor.getInt(9))
                        assertEquals(0, cursor.getLong(10))
                        assertEquals(0.0, cursor.getDouble(11), 0.0)
                    }
                }
    }

    @Test
    fun `a book from before sizes were kept arrives with none`() {
        // The column has to land empty rather than at zero: zero is a
        // size, and a shelf of them would price a bulk download at
        // nothing at all.
        helper.createDatabase(TEST_DB, 36).use { old ->
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_override, series_claim_pending,
                    series_claim_reset, series_index_override
                ) VALUES (
                    'calibre:sized', 'Red Rising', 'Pierce Brown', NULL, NULL, 1, 2,
                    'REMOTE', 0, 0, 0, 0, 0
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT size_bytes FROM books WHERE url = 'calibre:sized'")
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertTrue(cursor.isNull(0))
                    }
            }
    }

    @Test
    fun `pending sync state survives schema 38 with empty locator fields`() {
        helper.createDatabase(TEST_DB, 37).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_progress (
                    book_url, locator_json, total_progression, updated_at,
                    pending_progression, pending_status, pending_account
                ) VALUES ('file:///book.epub', '{"href":"chapter"}', 0.2, 1000,
                          0.7, 'Reading', 'komga-peer')
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO sync_peer_state (
                    book_url, peer_id, pending_progression, pending_status, has_pending
                ) VALUES ('file:///book.epub', 'sync-peer', 0.8, 'Reading', 1)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT pending_progression, pending_locator_json " +
                        "FROM reading_progress WHERE book_url = 'file:///book.epub'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0.7, cursor.getDouble(0), 0.0)
                    assertTrue(cursor.isNull(1))
                }
                db.query(
                    "SELECT pending_progression, pending_locator_json, pending_edition_sha " +
                        "FROM sync_peer_state WHERE book_url = 'file:///book.epub'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0.8, cursor.getDouble(0), 0.0)
                    assertTrue(cursor.isNull(1))
                    assertTrue(cursor.isNull(2))
                }
            }
    }

    @Test
    fun `a book survives every upgrade`() {
        helper.createDatabase(TEST_DB, 1).use { old ->
            old.execSQL(
                """
                INSERT INTO books (url, title, author, cover_path, source, added_at, last_opened_at)
                VALUES ('file:///b', 'Morning Star', 'Pierce Brown', NULL, NULL, 1, 2)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT title, author FROM books WHERE url = 'file:///b'").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("Morning Star", cursor.getString(0))
                    assertEquals("Pierce Brown", cursor.getString(1))
                }
            }
    }

    @Test
    fun `a book keeps its series across the upgrade that adds one`() {
        // Series arrives at 26 filled in from the sources, so an
        // existing book must come through with room for it and nothing
        // of its own lost.
        helper.createDatabase(TEST_DB, 25).use { old ->
            old.execSQL(
                """
                INSERT INTO books
                  (url, title, author, cover_path, source, added_at, last_opened_at, download_state)
                VALUES
                  ('file:///eye', 'The Eye of the World', 'Robert Jordan', NULL, NULL, 1, 2, 'DOWNLOADED')
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT title, series_name, series_index, file_series_name, " +
                        "file_series_index, series_id, series_checked " +
                        "FROM books WHERE url = 'file:///eye'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("The Eye of the World", cursor.getString(0))
                    assertTrue("series is unknown, not empty", cursor.isNull(1))
                    assertTrue(cursor.isNull(2))
                    assertTrue(cursor.isNull(3))
                    assertTrue(cursor.isNull(4))
                    assertTrue(cursor.isNull(5))
                    // Nothing has been looked at yet, so the backfill
                    // still has this book to visit.
                    assertEquals(0, cursor.getInt(6))
                }
            }
    }

    @Test
    fun `a connected calibre account survives becoming a generic server`() {
        // The account row is renamed and widened at 16. Anyone upgrading
        // is by definition on calibre-web, and has to stay connected —
        // and keep the same account key, since that key is already
        // written into every row they have ever synced.
        helper.createDatabase(TEST_DB, 15).use { old ->
            old.execSQL(
                """
                INSERT INTO calibre_server (
                    id, base_url, username, password_cipher, user_id, kobo_token,
                    can_download, added_at, catalog_synced_at, position_synced_at, sync_token
                ) VALUES (1, 'https://books.example', 'ada', 'cipher', 7, 'tok', 1, 100, 200, 300, 'sync')
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT kind, base_url, username, password_cipher, api_key_cipher, " +
                        "account_id, user_id, kobo_token, can_download, sync_token FROM remote_server",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("CALIBRE", cursor.getString(0))
                    assertEquals("https://books.example", cursor.getString(1))
                    assertEquals("ada", cursor.getString(2))
                    assertEquals("cipher", cursor.getString(3))
                    assertTrue(cursor.isNull(4))
                    assertEquals("7", cursor.getString(5))
                    assertEquals(7, cursor.getInt(6))
                    assertEquals("tok", cursor.getString(7))
                    assertEquals(1, cursor.getInt(8))
                    assertEquals("sync", cursor.getString(9))
                }
            }
    }

    @Test
    fun `what the connected account agreed becomes that account's own baseline`() {
        // Splitting the baseline out per partner must carry the existing
        // one across. Starting the connected account from nothing would
        // make every book look as though both sides had moved and ask
        // about a conflict that never happened.
        helper.createDatabase(TEST_DB, 17).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_progress (
                    book_url, locator_json, total_progression, updated_at,
                    local_revision, acked_revision,
                    agreed_progression, agreed_status, agreed_account,
                    pending_progression, pending_status, pending_updated_at, pending_account,
                    owner_account, remote_updated_at, synced_at
                ) VALUES (
                    'calibre:uuid-1', '{}', 0.5, 1000,
                    4, 3,
                    0.4, 'Reading', 'https://books.example|ada|7',
                    0.6, 'Reading', 900, 'https://books.example|ada|7',
                    'https://books.example|ada|7', 800, 700
                )
                """.trimIndent(),
            )
            // Nobody has ever agreed anything about this one; a partner
            // has simply said something that is still unsettled.
            old.execSQL(
                """
                INSERT INTO reading_progress (
                    book_url, locator_json, total_progression, updated_at,
                    local_revision, acked_revision,
                    pending_progression, pending_status, pending_updated_at, pending_account
                ) VALUES (
                    'komga:book-2', '{}', NULL, 1000,
                    0, 0,
                    0.2, 'Reading', 950, 'https://komga.example|ada|u1'
                )
                """.trimIndent(),
            )
            // Read only here, agreed with nobody: no partner, no row.
            old.execSQL(
                """
                INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at)
                VALUES ('file:///local', '{}', 0.3, 1000)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT peer_id, acked_revision, agreed_progression, agreed_status, " +
                        "pending_progression, has_pending, remote_updated_at " +
                        "FROM sync_peer_state WHERE book_url = 'calibre:uuid-1'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("https://books.example|ada|7", cursor.getString(0))
                    assertEquals(3, cursor.getInt(1))
                    assertEquals(0.4, cursor.getDouble(2), 1e-9)
                    assertEquals("Reading", cursor.getString(3))
                    assertEquals(0.6, cursor.getDouble(4), 1e-9)
                    assertEquals(1, cursor.getInt(5))
                    assertEquals(800, cursor.getLong(6))
                }

                db.query(
                    "SELECT peer_id, agreed_progression, pending_progression, has_pending " +
                        "FROM sync_peer_state WHERE book_url = 'komga:book-2'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("https://komga.example|ada|u1", cursor.getString(0))
                    assertTrue(cursor.isNull(1))
                    assertEquals(0.2, cursor.getDouble(2), 1e-9)
                    assertEquals(1, cursor.getInt(3))
                }

                db.query(
                    "SELECT COUNT(*) FROM sync_peer_state WHERE book_url = 'file:///local'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                }

                // The old columns are still what the calibre-web and
                // Komga paths read, so copying must not have moved them.
                db.query(
                    "SELECT agreed_progression FROM reading_progress " +
                        "WHERE book_url = 'calibre:uuid-1'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0.4, cursor.getDouble(0), 1e-9)
                }
            }
    }

    @Test
    fun `a half-built version 26 is repaired on the way to 27`() {
        // Version 26 was never released and was not one shape: a build
        // from the middle of the series work left a books table without
        // the file_series columns. Room only looks at the columns when
        // the version moves, so the first upgrade after that is where it
        // would be found out.
        helper.createDatabase(TEST_DB, 26).use { old ->
            old.execSQL("ALTER TABLE books DROP COLUMN file_series_name")
            old.execSQL("ALTER TABLE books DROP COLUMN file_series_index")
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_name, series_index
                ) VALUES (
                    'file:///books/a.epub', 'A Book', 'An Author', NULL, NULL, 1, NULL,
                    'DOWNLOADED', 1, 'The Expanse', 3.0
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT file_series_name, file_series_index, series_override FROM books " +
                        "WHERE url = 'file:///books/a.epub'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    // A local book was only ever described by its file,
                    // so what it says is what the file said.
                    assertEquals("The Expanse", cursor.getString(0))
                    assertEquals(3.0, cursor.getDouble(1), 1e-9)
                    assertEquals(0, cursor.getInt(2))
                }
            }
    }

    @Test
    fun `filing a book by hand is carried into the split flag`() {
        // Filing a book by hand has always set its number as well, so
        // every override that exists is an index override too.
        helper.createDatabase(TEST_DB, 27).use { old ->
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_name, series_index,
                    user_series_name, user_series_index, series_override
                ) VALUES
                ('file:///books/filed.epub', 'Filed', NULL, NULL, NULL, 1, NULL,
                 'DOWNLOADED', 1, 'My Shelf', 2.0, 'My Shelf', 2.0, 1),
                ('file:///books/unnumbered.epub', 'Unnumbered', NULL, NULL, NULL, 1, NULL,
                 'DOWNLOADED', 1, 'My Shelf', NULL, 'My Shelf', NULL, 1),
                ('file:///books/nowhere.epub', 'Nowhere', NULL, NULL, NULL, 1, NULL,
                 'DOWNLOADED', 1, NULL, NULL, NULL, NULL, 1),
                ('file:///books/plain.epub', 'Plain', NULL, NULL, NULL, 1, NULL,
                 'DOWNLOADED', 1, 'The Expanse', 3.0, NULL, NULL, 0)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT url, series_override, series_index_override FROM books " +
                        "ORDER BY url",
                ).use { cursor ->
                    val flags = buildMap {
                        while (cursor.moveToNext()) {
                            put(cursor.getString(0), cursor.getInt(1) to cursor.getInt(2))
                        }
                    }
                    assertEquals(1 to 1, flags["file:///books/filed.epub"])
                    assertEquals(1 to 1, flags["file:///books/unnumbered.epub"])
                    // "In no series" is still an answer, and it is still
                    // an answer about the number.
                    assertEquals(1 to 1, flags["file:///books/nowhere.epub"])
                    assertEquals(0 to 0, flags["file:///books/plain.epub"])
                }
            }
    }

    @Test
    fun `a version 27 missing its override columns is repaired on the way to 28`() {
        // 26 to 27 was itself a repair, and 27 is unreleased too, so a
        // dev device can be sitting on a books table that never grew the
        // override columns at all.
        helper.createDatabase(TEST_DB, 27).use { old ->
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_name, series_index,
                    series_override
                ) VALUES (
                    'file:///books/a.epub', 'A Book', NULL, NULL, NULL, 1, NULL,
                    'DOWNLOADED', 1, 'The Expanse', 3.0, 0
                )
                """.trimIndent(),
            )
            old.execSQL("ALTER TABLE books DROP COLUMN user_series_name")
            old.execSQL("ALTER TABLE books DROP COLUMN user_series_index")
            old.execSQL("ALTER TABLE books DROP COLUMN series_override")
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT user_series_name, series_override, series_index_override " +
                        "FROM books WHERE url = 'file:///books/a.epub'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    // Nothing can be recovered: a database that never
                    // had the columns cannot say which books had been
                    // filed by hand, so it says none had, and they fall
                    // back to the catalog and the file as before.
                    assertTrue(cursor.isNull(0))
                    assertEquals(0, cursor.getInt(1))
                    assertEquals(0, cursor.getInt(2))
                }
            }
    }

    @Test
    fun `a version 27 missing its file series columns recovers only local books`() {
        helper.createDatabase(TEST_DB, 27).use { old ->
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_name, series_index,
                    remote_uuid, user_series_name, user_series_index, series_override
                ) VALUES
                ('file:///books/local.epub', 'Local', NULL, NULL, NULL, 1, NULL,
                 'DOWNLOADED', 1, 'The Expanse', 3.0, NULL, NULL, NULL, 0),
                ('file:///books/filed.epub', 'Filed', NULL, NULL, NULL, 1, NULL,
                 'DOWNLOADED', 1, 'My Shelf', 1.0, NULL, 'My Shelf', 1.0, 1)
                """.trimIndent(),
            )
            old.execSQL("ALTER TABLE books DROP COLUMN file_series_name")
            old.execSQL("ALTER TABLE books DROP COLUMN file_series_index")
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT url, file_series_name FROM books ORDER BY url",
                ).use { cursor ->
                    val names = buildMap {
                        while (cursor.moveToNext()) {
                            put(cursor.getString(0), cursor.getString(1))
                        }
                    }
                    assertEquals("The Expanse", names["file:///books/local.epub"])
                    // On a book filed by hand, series_name holds the
                    // reader's answer. Copying it into the file's column
                    // would forge a provenance the file never gave, and
                    // the next refresh would find it and agree.
                    assertEquals(null, names["file:///books/filed.epub"])
                }
            }
    }

    @Test
    fun `an index override already set is not flattened by the backfill`() {
        // A dev device that has been through an earlier build of this
        // migration may hold a book that was dragged but never refiled:
        // an index override with no name override. Re-running the
        // backfill over it would clear it.
        helper.createDatabase(TEST_DB, 27).use { old ->
            old.execSQL("ALTER TABLE books ADD COLUMN series_index_override INTEGER NOT NULL DEFAULT 0")
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_name, series_index,
                    user_series_index, series_override, series_index_override
                ) VALUES (
                    'file:///books/dragged.epub', 'Dragged', NULL, NULL, NULL, 1, NULL,
                    'DOWNLOADED', 1, 'The Expanse', 2.0, 2.0, 0, 1
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT series_override, series_index_override FROM books " +
                        "WHERE url = 'file:///books/dragged.epub'",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                    assertEquals(1, cursor.getInt(1))
                }
            }
    }

    @Test
    fun `a sync-only account becomes the connected liseur-sync server`() {
        // Version 28 kept liseur-sync in its own `sync_account` row.
        // Promoting it must carry the cursor — the only irreplaceable
        // state — and rekey everything the peer agreed to the account
        // key the row will have as a server.
        helper.createDatabase(TEST_DB, 28).use { old ->
            old.execSQL(
                """
                INSERT INTO sync_account (
                    id, base_url, username, token_cipher, insights_token_cipher,
                    device_name, device_id, device_key, cursor_seq, added_at, synced_at
                ) VALUES (
                    1, 'https://sync.example', 'ada', 'cipher', 'insights-cipher',
                    'Phone', 'dev-1', 'device-key', 41, 100, 900
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO sync_peer_state (
                    book_url, peer_id, acked_revision, agreed_progression, agreed_status,
                    pending_progression, pending_status, pending_updated_at, has_pending,
                    remote_updated_at, synced_at
                ) VALUES (
                    'content://sd/book.epub', 'liseursync|https://sync.example|ada',
                    3, 0.4, 'reading', NULL, NULL, NULL, 0, NULL, 800
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO work_alias (
                    book_url, peer_id, work_id, confidence, confirmed, seeded,
                    source_sent, edition_sha, resolved_at
                ) VALUES (
                    'content://sd/book.epub', 'liseursync|https://sync.example|ada',
                    'w-1', 'high', 1, 1, 0, NULL, 700
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT kind, base_url, username, account_id, liseur_token_cipher, " +
                        "sync_cursor_seq, position_synced_at, can_download FROM remote_server",
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("LISEUR_SYNC", cursor.getString(0))
                    assertEquals("https://sync.example", cursor.getString(1))
                    assertEquals("ada", cursor.getString(2))
                    assertEquals("dev-1", cursor.getString(3))
                    assertEquals("cipher", cursor.getString(4))
                    assertEquals(41, cursor.getLong(5))
                    assertEquals(900, cursor.getLong(6))
                    // Unknown until the token is asked what it may do.
                    assertEquals(0, cursor.getInt(7))
                }
                // The peer's agreements moved to the device-id spelling,
                // which is what the account key now resolves to.
                db.query("SELECT peer_id, acked_revision FROM sync_peer_state").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("liseursync|https://sync.example|dev-1", cursor.getString(0))
                    assertEquals(3, cursor.getLong(1))
                }
                db.query("SELECT peer_id, work_id FROM work_alias").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("liseursync|https://sync.example|dev-1", cursor.getString(0))
                    assertEquals("w-1", cursor.getString(1))
                }
            }
    }

    @Test
    fun `a sync account without a device id keeps its login-spelled peer key`() {
        // A token pasted in by hand never said which device it was; the
        // account key falls back to the login, so the agreements stay
        // under the spelling they already had.
        helper.createDatabase(TEST_DB, 28).use { old ->
            old.execSQL(
                """
                INSERT INTO sync_account (
                    id, base_url, username, token_cipher, insights_token_cipher,
                    device_name, device_id, device_key, cursor_seq, added_at, synced_at
                ) VALUES (
                    1, 'https://sync.example', 'ada', 'cipher', NULL,
                    'Phone', NULL, 'device-key', 7, 100, NULL
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO sync_peer_state (
                    book_url, peer_id, acked_revision, agreed_progression, agreed_status,
                    pending_progression, pending_status, pending_updated_at, has_pending,
                    remote_updated_at, synced_at
                ) VALUES (
                    'content://sd/book.epub', 'liseursync|https://sync.example|ada',
                    2, 0.5, 'reading', NULL, NULL, NULL, 0, NULL, NULL
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT kind, sync_cursor_seq FROM remote_server").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("LISEUR_SYNC", cursor.getString(0))
                    assertEquals(7, cursor.getLong(1))
                }
                db.query("SELECT peer_id FROM sync_peer_state").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("liseursync|https://sync.example|ada", cursor.getString(0))
                }
            }
    }

    @Test
    fun `a connected catalog server is never traded for the sync account`() {
        // Both accounts existed. The connected one stays connected —
        // silently switching someone's library is not an upgrade — and
        // the sync account's agreements go with it, as they do whenever
        // a peer is removed.
        helper.createDatabase(TEST_DB, 28).use { old ->
            old.execSQL(
                """
                INSERT INTO remote_server (
                    id, kind, base_url, username, password_cipher, api_key_cipher,
                    account_id, user_id, kobo_token, can_download, added_at,
                    catalog_synced_at, position_synced_at, sync_token
                ) VALUES (
                    1, 'KOMGA', 'https://books.example', 'ada', NULL, 'key-cipher',
                    'u-1', NULL, NULL, 1, 50, NULL, NULL, NULL
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO sync_account (
                    id, base_url, username, token_cipher, insights_token_cipher,
                    device_name, device_id, device_key, cursor_seq, added_at, synced_at
                ) VALUES (
                    1, 'https://sync.example', 'ada', 'cipher', NULL,
                    'Phone', 'dev-1', 'device-key', 41, 100, NULL
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO sync_peer_state (
                    book_url, peer_id, acked_revision, agreed_progression, agreed_status,
                    pending_progression, pending_status, pending_updated_at, has_pending,
                    remote_updated_at, synced_at
                ) VALUES (
                    'content://sd/book.epub', 'liseursync|https://sync.example|ada',
                    3, 0.4, 'reading', NULL, NULL, NULL, 0, NULL, NULL
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT kind, base_url FROM remote_server").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("KOMGA", cursor.getString(0))
                }
                db.query("SELECT COUNT(*) FROM sync_peer_state").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                }
                db.query(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='sync_account'",
                ).use { cursor ->
                    assertTrue(!cursor.moveToFirst())
                }
            }
    }

    /**
     * A sitting that reached the server before idle time was measured
     * has to keep the payload it was sent with. Its id is derived from
     * its contents, so a null that became a number would arrive as the
     * same id saying something else — refused, and every sitting sharing
     * its batch refused with it.
     */
    @Test
    fun `sittings from before idle time was measured keep their old spelling`() {
        helper.createDatabase(TEST_DB, 38).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_sessions
                    (book_url, started_at, ended_at, last_checkpoint_at, duration_ms,
                     start_progression, end_progression, uploaded_at)
                VALUES ('file:book', 1000, 5000, 5000, 3000, 0.1, 0.2, NULL)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT idle_ms FROM reading_sessions WHERE book_url = 'file:book'")
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertTrue(cursor.isNull(0))
                    }
            }
    }

    @Test
    fun `annotations gain a change stamp taken from when they were made`() {
        // The stamp is what liseur-sync sends as `client_ts`, and the
        // server recognises a repeated write by comparing whole
        // payloads. A mark restored at zero would claim 1970 and
        // disagree with every device that already has it, so the
        // migration has to give the ones already here something true.
        helper.createDatabase(TEST_DB, 39).use { old ->
            old.execSQL(
                """
                INSERT INTO annotations (id, book_id, kind, locator_json, created_at)
                VALUES ('mark-1', 'file:book', 'HIGHLIGHT', '{"href":"/c1.xhtml"}', 1700000000000)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT updated_at FROM annotations WHERE id = 'mark-1'").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(1700000000000L * 1000, cursor.getLong(0))
                }
            }
    }

    @Test
    fun `a book already on the shelf is not suspected of having gone`() {
        // The column decides whether a book absent from a catalog walk
        // is deleted or merely watched. A row restored with anything but
        // null would be one walk away from deletion the moment the app
        // is upgraded, which is the opposite of what it is for.
        helper.createDatabase(TEST_DB, 40).use { old ->
            old.execSQL(
                """
                INSERT INTO books (url, title, author, cover_path, source, added_at,
                                   last_opened_at, download_state, series_checked,
                                   series_override, series_index_override,
                                   series_claim_pending, series_claim_reset)
                VALUES ('komga:b1', 'A Book', NULL, NULL, NULL, 0, NULL, 'REMOTE', 0, 0, 0, 0, 0)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT catalog_missing_since FROM books WHERE url = 'komga:b1'")
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertTrue(cursor.isNull(0))
                    }
            }
    }

    @Test
    fun `an account already on a phone keeps its catalog across the custom-server upgrade`() {
        // `catalog_url` is what every catalog path reads after 43. Left
        // null on an existing row, that row would say it catalogs
        // nothing, and every calibre-web, Komga, Grimmory and
        // liseur-sync library already on a phone would quietly stop
        // refreshing the moment the reader updated.
        helper.createDatabase(TEST_DB, 42).use { old ->
            old.execSQL(
                """
                INSERT INTO remote_server (
                    id, kind, base_url, username, password_cipher, api_key_cipher,
                    account_id, user_id, kobo_token, can_download, can_manage_library,
                    can_upload, can_delete, can_admin, added_at, catalog_synced_at,
                    position_synced_at, sync_token, liseur_token_cipher, liseur_account_id
                ) VALUES (
                    1, 'KOMGA', 'https://books.example', 'reader', NULL, NULL,
                    'u1', NULL, NULL, 1, 0, 0, 0, 0, 1000, NULL, NULL, NULL, NULL, NULL
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT catalog_url, base_url FROM remote_server WHERE id = 1")
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals("https://books.example", cursor.getString(0))
                        assertEquals("https://books.example", cursor.getString(1))
                    }
            }
    }

    /**
     * A refusal belongs to a book, and dies with it. Otherwise deleting
     * a book and importing the same file again would land on a row
     * saying the server had already turned it down — which is exactly
     * how a reader ends up unable to send a book with no explanation.
     *
     * The cascade is enforced by the database rather than remembered at
     * a call site, so no future deletion path can forget it.
     */
    @Test
    fun `a deleted book takes its refusals with it`() {
        helper.createDatabase(TEST_DB, 43).use { old ->
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_override, series_claim_pending,
                    series_claim_reset, series_index_override
                ) VALUES (
                    'file:///a.epub', 'Born to Run', 'McDougall', NULL, NULL, 1, 2,
                    'LOCAL', 0, 0, 0, 0, 0
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.execSQL("PRAGMA foreign_keys = ON")
                db.execSQL(
                    """
                    INSERT INTO upload_refusal (
                        book_url, account_key, refused_at, kind, reason, content_sha256, seen_at
                    ) VALUES ('file:///a.epub', 'sync|me', 10, 'server_refused', NULL, 'aa', NULL)
                    """.trimIndent(),
                )
                db.execSQL("DELETE FROM books WHERE url = 'file:///a.epub'")
                db.query("SELECT COUNT(*) FROM upload_refusal").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                }
            }
    }

    /**
     * Nothing is backfilled: before this table there was nowhere to
     * record a refusal, so every phone starts with none and the first
     * refusal after the upgrade is the first one written. A phone that
     * arrived here with rows in it would be suppressing offers nobody
     * ever made.
     */
    @Test
    fun `an upgraded phone starts with nothing refused`() {
        helper.createDatabase(TEST_DB, 43).close()

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT COUNT(*) FROM upload_refusal").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0, cursor.getInt(0))
                }
            }
    }

    /**
     * A phone paired before the scope was recorded arrives pessimistic
     * (ADR-0021). It has to: a token minted without `read-insights`
     * cannot be widened from here, and assuming it holds the scope would
     * put the statistics screen back where it was — asking, being
     * refused, and saying nothing about it.
     */
    @Test
    fun `an upgraded phone is not assumed to hold the statistics scope`() {
        helper.createDatabase(TEST_DB, 44).use { old ->
            old.execSQL(
                """
                INSERT INTO remote_server (
                    id, kind, base_url, catalog_url, username, password_cipher,
                    api_key_cipher, account_id, user_id, kobo_token, can_download,
                    can_manage_library, can_upload, can_delete, can_admin, added_at,
                    catalog_synced_at, position_synced_at, sync_token,
                    liseur_token_cipher, sync_cursor_seq, annotation_cursor_seq
                ) VALUES (
                    1, 'LISEUR_SYNC', 'https://sync.example', 'https://sync.example',
                    'me', NULL, NULL, 'dev', NULL, NULL, 1, 0, 0, 0, 0, 1,
                    NULL, NULL, NULL, NULL, 0, 0
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT can_read_insights FROM remote_server WHERE id = 1")
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals(0, cursor.getInt(0))
                    }
            }
    }

    /**
     * Upgrading does not take anything off the shelf. Every book that
     * was showing before is still showing after, because being off the
     * shelf is a thing the reader does and nothing else.
     */
    @Test
    fun `a book from before is still on the shelf after upgrading`() {
        helper.createDatabase(TEST_DB, 45).use { old ->
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    download_state, series_checked, series_override, series_claim_pending,
                    series_claim_reset, series_index_override
                ) VALUES (
                    'file:///kept', 'Golden Son', 'Pierce Brown', NULL, NULL, 1, 2,
                    'LOCAL', 0, 0, 0, 0, 0
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT hidden_at FROM books WHERE url = 'file:///kept'")
                    .use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertTrue(cursor.isNull(0))
                    }
            }
    }

    @Test
    fun `preexisting sessions have explicitly unknown transmission evidence`() {
        helper.createDatabase(TEST_DB, 47).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_sessions
                    (id, book_url, started_at, ended_at, last_checkpoint_at, duration_ms)
                VALUES (1, 'file:///book', 1, 2, 2, 1)
                """.trimIndent(),
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query("SELECT legacy_evidence_unknown FROM reading_sessions WHERE id = 1").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM session_transmission").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
        }
    }

    @Test
    fun `imported reading keeps the time it was read, and local reading does not move`() {
        // Both pull paths write updated_at and synced_at with the same
        // instant; a page turn here moves only updated_at. That is what
        // tells an imported position from one read on this device, and
        // only the imported one may be refiled under the other device's
        // clock.
        helper.createDatabase(TEST_DB, 48).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_progress
                    (book_url, locator_json, total_progression, updated_at, synced_at,
                     remote_updated_at, local_revision, acked_revision)
                VALUES ('liseur-sync:imported', '{}', 0.5, 5000, 5000, 1000, 1, 1)
                """.trimIndent(),
            )
            // Read here after the last pull: updated_at moved on its own.
            old.execSQL(
                """
                INSERT INTO reading_progress
                    (book_url, locator_json, total_progression, updated_at, synced_at,
                     remote_updated_at, local_revision, acked_revision)
                VALUES ('liseur-sync:read-here', '{}', 0.5, 9000, 5000, 1000, 2, 1)
                """.trimIndent(),
            )
            // A peer whose clock runs ahead of ours is not to be trusted
            // over our own record of when we wrote the row down.
            old.execSQL(
                """
                INSERT INTO reading_progress
                    (book_url, locator_json, total_progression, updated_at, synced_at,
                     remote_updated_at, local_revision, acked_revision)
                VALUES ('liseur-sync:clock-ahead', '{}', 0.5, 5000, 5000, 9999, 1, 1)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query(
                "SELECT book_url, read_at FROM reading_progress ORDER BY book_url",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("liseur-sync:clock-ahead", cursor.getString(0))
                assertTrue(cursor.isNull(1))

                assertTrue(cursor.moveToNext())
                assertEquals("liseur-sync:imported", cursor.getString(0))
                assertEquals(1000L, cursor.getLong(1))

                assertTrue(cursor.moveToNext())
                assertEquals("liseur-sync:read-here", cursor.getString(0))
                assertTrue(cursor.isNull(1))
            }
        }
    }

    @Test
    fun `a position whose provenance was erased keeps the shelf it has`() {
        // The backfill repairs what it can prove and leaves the rest
        // exactly as it is. Guessing would be worse than the bug.
        helper.createDatabase(TEST_DB, 48).use { old ->
            // Dropping an account clears synced_at on every row, so
            // there is no equality left to test against.
            old.execSQL(
                """
                INSERT INTO reading_progress
                    (book_url, locator_json, total_progression, updated_at, synced_at,
                     remote_updated_at, local_revision, acked_revision)
                VALUES ('liseur-sync:retired', '{}', 0.5, 5000, NULL, 1000, 1, 1)
                """.trimIndent(),
            )
            // Somebody marked this read elsewhere without opening it,
            // which moved remote_updated_at past updated_at while
            // leaving the position where it was. The time a button was
            // pressed is not the time anybody read anything.
            old.execSQL(
                """
                INSERT INTO reading_progress
                    (book_url, locator_json, total_progression, updated_at, synced_at,
                     remote_updated_at, local_revision, acked_revision)
                VALUES ('liseur-sync:status-only', '{}', 0.5, 5000, 5000, 7000, 1, 1)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query(
                "SELECT book_url FROM reading_progress WHERE read_at IS NOT NULL",
            ).use { cursor ->
                assertEquals(0, cursor.count)
            }
        }
    }

    @Test
    fun `annotation note dates split from mark update dates on upgrade`() {
        helper.createDatabase(TEST_DB, 49).use { old ->
            old.execSQL(
                """
                INSERT INTO annotations
                    (id, book_id, kind, locator_json, text, note, tint, chapter,
                     position, total_progression, created_at, updated_at)
                VALUES
                    ('note-1', 'book', 'NOTE', '{}', 'passage', 'words', 'YELLOW', 'One',
                     1, 0.25, 1000, 3000000),
                    ('highlight-1', 'book', 'HIGHLIGHT', '{}', 'passage', NULL, 'BLUE', 'One',
                     2, 0.50, 2000, 4000000)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query(
                """
                SELECT id, note_created_at, note_updated_at
                FROM annotations
                ORDER BY id
                """.trimIndent(),
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("highlight-1", cursor.getString(0))
                assertTrue(cursor.isNull(1))
                assertTrue(cursor.isNull(2))
                assertTrue(cursor.moveToNext())
                assertEquals("note-1", cursor.getString(0))
                assertEquals(1000, cursor.getLong(1))
                assertTrue(cursor.isNull(2))
            }
        }
    }

    @Test
    fun `no catalog that predates the card is given a size`() {
        // The card that asks how many books to fetch arrives in this
        // same version, so nothing on a version 50 database was made by
        // one. Every row there is a catalog somebody typed in by hand,
        // including one that happens to point at the address the card
        // now offers, and none of them has ever been capped.
        //
        // Null is what the walk reads as "fetch the whole thing".
        // Backfilling a number from an address would cap a catalog its
        // owner never asked to cap, and then reconcile everything past
        // the cap as deleted.
        helper.createDatabase(TEST_DB, 50).use { old ->
            for ((id, url) in listOf(
                1 to "https://www.gutenberg.org/ebooks/search.opds/?sort_order=downloads",
                2 to "https://www.gutenberg.org/ebooks/search.opds?sort_order=downloads",
                3 to "https://www.gutenberg.org/ebooks/search.opds/?sort_order=release_date",
                4 to "https://books.example/opds/",
            )) {
                old.execSQL(
                    """
                    INSERT INTO remote_server
                        (id, kind, base_url, can_download, can_manage_library, can_upload,
                         can_delete, can_read_insights, can_admin, added_at)
                    VALUES ($id, 'CUSTOM', '$url', 1, 0, 0, 0, 0, 0, 1000)
                    """.trimIndent(),
                )
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT id, shelf_limit FROM remote_server ORDER BY id").use {
                    val sized = buildMap {
                        while (it.moveToNext()) {
                            put(it.getInt(0), if (it.isNull(1)) null else it.getInt(1))
                        }
                    }
                    assertEquals(
                        mapOf(1 to null, 2 to null, 3 to null, 4 to null),
                        sized,
                    )
                }
            }
    }

    @Test
    fun `removing grimmory retires its catalog and keeps downloaded reading`() {
        helper.createDatabase(TEST_DB, 51).use { old ->
            old.execSQL(
                """
                INSERT INTO remote_server (
                    id, kind, base_url, catalog_url, username, password_cipher,
                    account_id, can_download, can_manage_library, can_upload,
                    can_delete, can_read_insights, can_admin, added_at
                ) VALUES (
                    1, 'GRIMMORY', 'https://books.example', 'https://books.example',
                    'ada', 'cipher', 'user-1', 1, 0, 0, 0, 0, 0, 1000
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO books (
                    url, title, author, cover_path, source, added_at, last_opened_at,
                    local_uri, remote_uuid, remote_book_id, cover_url, download_href,
                    download_state, series_name, series_index, file_series_name,
                    file_series_index, series_id, series_checked, catalog_series_name,
                    catalog_series_index, series_override, series_claim_pending,
                    series_claim_reset, series_index_override
                ) VALUES
                    (
                        'grimmory:remote', 'Remote', NULL, NULL, NULL, 1, NULL,
                        NULL, 'remote', 1, '/cover', '/file', 'REMOTE',
                        'Catalog Series', 1, NULL, NULL, 'series-1', 0,
                        'Catalog Series', 1, 0, 0, 0, 0
                    ),
                    (
                        'grimmory:downloaded', 'Downloaded', NULL, NULL, NULL, 1, 2,
                        'file:///downloaded.epub', 'downloaded', 2, '/cover', '/file',
                        'DOWNLOADED', 'Catalog Series', 2, 'File Series', 3, 'series-1',
                        0, 'Catalog Series', 2, 0, 0, 0, 0
                    )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at)
                VALUES
                    ('grimmory:remote', '{"at":0.2}', 0.2, 100),
                    ('grimmory:downloaded', '{"at":0.6}', 0.6, 200)
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO annotations (id, book_id, kind, locator_json, created_at)
                VALUES
                    ('mark-1', 'grimmory:remote', 'BOOKMARK', '{"at":0.2}', 100),
                    ('mark-2', 'grimmory:downloaded', 'BOOKMARK', '{"at":0.6}', 200)
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO reading_sessions
                    (book_url, started_at, ended_at, last_checkpoint_at, duration_ms,
                     legacy_evidence_unknown)
                VALUES
                    ('grimmory:remote', 1, 2, 2, 1, 0),
                    ('grimmory:downloaded', 1, 2, 2, 1, 0)
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO sync_peer_state (book_url, peer_id)
                VALUES
                    ('grimmory:remote', 'kosync|peer'),
                    ('grimmory:downloaded', 'kosync|peer')
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO work_alias
                    (book_url, peer_id, work_id, confidence, confirmed, resolved_at)
                VALUES ('grimmory:remote', 'peer', 'work-1', 'strong', 0, 1)
                """.trimIndent(),
            )
            old.execSQL(
                "INSERT INTO series_extra (series_id, fetched_at) VALUES ('series-1', 1)",
            )
            old.execSQL(
                """
                INSERT INTO upload_refusal
                    (book_url, account_key, refused_at, kind)
                VALUES (
                    'grimmory:downloaded',
                    'grimmory|https://books.example|ada|user-1',
                    1,
                    'permanent'
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO kosync_peer (id, base_url, username, key_cipher, added_at)
                VALUES (1, 'https://books.example/api/koreader', 'ada', 'cipher', 1)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT kind, base_url, catalog_url, username, password_cipher " +
                        "FROM remote_server",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("CUSTOM", it.getString(0))
                    assertEquals("https://books.example/api/v1/opds", it.getString(1))
                    assertEquals("https://books.example/api/v1/opds", it.getString(2))
                    assertEquals("ada", it.getString(3))
                    assertEquals("cipher", it.getString(4))
                    assertFalse(it.moveToNext())
                }
                db.query("SELECT COUNT(*) FROM books WHERE url = 'grimmory:remote'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
                db.query(
                    """
                    SELECT remote_uuid, local_uri, series_name, series_index
                    FROM books WHERE url = 'grimmory:downloaded'
                    """.trimIndent(),
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("downloaded", it.getString(0))
                    assertEquals("file:///downloaded.epub", it.getString(1))
                    assertEquals("File Series", it.getString(2))
                    assertEquals(3.0, it.getDouble(3), 0.0)
                }
                db.query(
                    "SELECT COUNT(*) FROM reading_progress WHERE book_url LIKE 'grimmory:%'",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(1, it.getInt(0))
                }
                db.query("SELECT id FROM annotations").use {
                    assertTrue(it.moveToFirst())
                    val ids = buildSet {
                        do {
                            add(it.getString(0))
                        } while (it.moveToNext())
                    }
                    assertEquals(setOf("mark-1", "mark-2"), ids)
                }
                db.query(
                    "SELECT COUNT(*) FROM reading_sessions WHERE book_url = 'grimmory:remote'",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
                db.query(
                    "SELECT COUNT(*) FROM reading_sessions WHERE book_url = 'grimmory:downloaded'",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(1, it.getInt(0))
                }
                db.query("SELECT book_url FROM sync_peer_state").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("grimmory:downloaded", it.getString(0))
                    assertFalse(it.moveToNext())
                }
                for (table in listOf("work_alias", "series_extra", "upload_refusal")) {
                    db.query("SELECT COUNT(*) FROM $table").use {
                        assertTrue(it.moveToFirst())
                        assertEquals(0, it.getInt(0))
                    }
                }
                db.query("SELECT base_url, username FROM kosync_peer").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("https://books.example/api/koreader", it.getString(0))
                    assertEquals("ada", it.getString(1))
                }
            }
    }

    @Test
    fun `bookorbit attempt generation starts at zero without changing the retained attempt`() {
        helper.createDatabase(TEST_DB, 57).use { old ->
            old.execSQL(
                """
                INSERT INTO book_orbit_binding (
                    account_key, book_url, book_id, file_id, file_format, revision, state, updated_at
                ) VALUES ('orbit', 'bookorbit:one', 12, 34, 'epub', 2, 'DOWNLOADED', 1)
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO book_orbit_position_agreement (
                    account_key, book_url, book_id, file_id, binding_revision,
                    connection_epoch, base_url, attempt_state, outgoing_bytes, sent_local_revision
                ) VALUES (
                    'orbit', 'bookorbit:one', 12, 34, 2,
                    7, 'https://books.example', 'UNCERTAIN', X'010203', 9
                )
                """.trimIndent(),
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query(
                "SELECT attempt_generation, attempt_state, hex(outgoing_bytes), sent_local_revision " +
                    "FROM book_orbit_position_agreement WHERE account_key = 'orbit'",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(0L, it.getLong(0))
                assertEquals("UNCERTAIN", it.getString(1))
                assertEquals("010203", it.getString(2))
                assertEquals(9L, it.getLong(3))
                assertFalse(it.moveToNext())
            }
            db.query("SELECT COUNT(*) FROM book_orbit_position_traversal").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
        }
    }

    @Test
    fun `status revision is added without invalidating the agreed position`() {
        helper.createDatabase(TEST_DB, 58).use { old ->
            old.execSQL(
                """
                INSERT INTO reading_progress (
                    book_url, locator_json, total_progression, updated_at, local_revision,
                    finished_override
                ) VALUES (
                    'bookorbit:one', '{"href":"chapter.xhtml"}', 0.42, 100, 9, 1
                )
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO book_orbit_binding (
                    account_key, book_url, book_id, file_id, file_format, revision, state, updated_at
                ) VALUES ('orbit', 'bookorbit:one', 12, 34, 'epub', 2, 'DOWNLOADED', 1)
                """.trimIndent(),
            )
            old.execSQL(
                """
                INSERT INTO book_orbit_position_agreement (
                    account_key, book_url, book_id, file_id, binding_revision,
                    connection_epoch, base_url, agreed_local_revision, agreed_locator_json
                ) VALUES (
                    'orbit', 'bookorbit:one', 12, 34, 2,
                    7, 'https://books.example', 9, '{"href":"chapter.xhtml"}'
                )
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT local_revision, status_revision, position_revision " +
                        "FROM reading_progress WHERE book_url = 'bookorbit:one'",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(9L, it.getLong(0))
                    // The explicit choice is given a revision of its own, so
                    // it is owed to a sync partner rather than stranded.
                    assertEquals(1L, it.getLong(1))
                    assertEquals(9L, it.getLong(2))
                }
                db.query(
                    "SELECT agreed_local_revision, agreed_locator_json " +
                        "FROM book_orbit_position_agreement WHERE account_key = 'orbit'",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(9L, it.getLong(0))
                    assertEquals("""{"href":"chapter.xhtml"}""", it.getString(1))
                }
                db.query("SELECT COUNT(*) FROM book_orbit_status_agreement").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(0, it.getInt(0))
                }
            }
    }

    @Test
    fun `binding gains an empty upload digest and keeps its choice`() {
        helper.createDatabase(TEST_DB, 59).use { old ->
            old.execSQL(
                """
                INSERT INTO book_orbit_binding (
                    account_key, book_url, book_id, file_id, file_format, revision, state, updated_at
                ) VALUES ('orbit', 'bookorbit:one', 12, 34, 'epub', 2, 'SELECTED', 1)
                """.trimIndent(),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query(
                    "SELECT file_id, revision, state, local_sha256 FROM book_orbit_binding " +
                        "WHERE account_key = 'orbit' AND book_url = 'bookorbit:one'",
                ).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(34L, it.getLong(0))
                    assertEquals(2L, it.getLong(1))
                    assertEquals("SELECTED", it.getString(2))
                    assertTrue(it.isNull(3))
                }
            }
    }

    @Test
    fun `an upgraded phone starts with no other-device reading for its widgets`() {
        helper.createDatabase(TEST_DB, 60).close()

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                for (table in listOf("remote_stats_day", "remote_stats_window")) {
                    db.query("SELECT COUNT(*) FROM $table").use {
                        assertTrue(it.moveToFirst())
                        assertEquals(0, it.getInt(0))
                    }
                }
            }
    }

    @Test
    fun `an upgraded library has every book outside any saved catalog`() {
        helper.createDatabase(TEST_DB, 61).use { db ->
            db.execSQL(
                "INSERT INTO books (url, title, added_at, download_state, series_checked, " +
                    "series_override, series_claim_pending, series_claim_reset, series_index_override) " +
                    "VALUES ('file:one', 'One', 1, 'DOWNLOADED', 0, 0, 0, 0, 0)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT browse_server_id FROM books WHERE url = 'file:one'").use {
                    assertTrue(it.moveToFirst())
                    assertTrue(it.isNull(0))
                }
            }
    }

    @Test
    fun `author identity upgrade keeps legacy authors and work ids`() {
        helper.createDatabase(TEST_DB, 63).use { db ->
            db.execSQL(
                "INSERT INTO books (url, title, author, work_id, added_at, download_state, series_checked, " +
                    "series_override, series_claim_pending, series_claim_reset, series_index_override) " +
                    "VALUES ('file:one', 'A Test Book', 'الكاتب', 'a test book — الكاتب', " +
                    "1, 'DOWNLOADED', 0, 0, 0, 0, 0)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS)
            .use { db ->
                db.query("SELECT author, work_id, identity_author FROM books WHERE url = 'file:one'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("الكاتب", it.getString(0))
                    assertEquals("a test book — الكاتب", it.getString(1))
                    assertTrue(it.isNull(2))
                }
            }
    }

    @Test
    fun `annotation backup index upgrade preserves marks and supports keyset pages`() {
        helper.createDatabase(TEST_DB, 64).use { db ->
            db.execSQL("INSERT INTO annotations (id, book_id, kind, locator_json, created_at) VALUES ('note', 'book', 'BOOK_NOTE', '', 1)")
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, *LiseurDatabase.MIGRATIONS).use { db ->
            db.query("SELECT id FROM annotations").use {
                assertTrue(it.moveToFirst())
                assertEquals("note", it.getString(0))
            }
            db.query("EXPLAIN QUERY PLAN SELECT * FROM annotations WHERE (book_id, id) > ('book', 'a') ORDER BY book_id, id LIMIT 32").use {
                val plans = mutableListOf<String>()
                while (it.moveToNext()) plans += it.getString(3)
                assertTrue(plans.any { plan -> "index_annotations_book_id_id" in plan })
                assertTrue(plans.none { plan -> "TEMP B-TREE" in plan })
            }
        }
    }

    @Test
    fun `migration 74 to 75 adds imported_at as null and keeps sessions`() {
        helper.createDatabase(TEST_DB, 74).use { db ->
            db.execSQL(
                "INSERT INTO reading_sessions (id, book_url, started_at, ended_at, last_checkpoint_at, duration_ms, start_progression, end_progression, idle_ms, uploaded_at, legacy_evidence_unknown) " +
                    "VALUES (1, 'book:1', 100, 200, 200, 90, 0.1, 0.2, 10, NULL, 0)",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 75, true, LiseurDatabase.MIGRATION_74_75).use { db ->
            db.query("SELECT book_url, started_at, ended_at, duration_ms, imported_at FROM reading_sessions WHERE id = 1").use {
                assertTrue(it.moveToFirst())
                assertEquals("book:1", it.getString(0))
                assertEquals(100L, it.getLong(1))
                assertEquals(200L, it.getLong(2))
                assertEquals(90L, it.getLong(3))
                assertTrue(it.isNull(4))
            }
        }
    }

    @Test
    fun `reading status upgrade keeps every position and leaves its status unsaid`() {
        helper.createDatabase(TEST_DB, 75).use { db ->
            db.execSQL(
                "INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at, finished_override) " +
                    "VALUES ('book:1', '{}', 0.4, 100, 1)",
            )
            db.execSQL(
                "INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at, finished_override) " +
                    "VALUES ('book:2', '{}', 0.6, 100, 0)",
            )
            db.execSQL(
                "INSERT INTO sync_peer_state (book_url, peer_id, acked_revision) " +
                    "VALUES ('book:1', 'peer', 7)",
            )
        }
        helper.runMigrationsAndValidate(
            TEST_DB,
            LATEST,
            true,
            LiseurDatabase.MIGRATION_75_76,
            LiseurDatabase.MIGRATION_76_77,
            LiseurDatabase.MIGRATION_77_78,
            LiseurDatabase.MIGRATION_78_79,
            LiseurDatabase.MIGRATION_79_80,
            LiseurDatabase.MIGRATION_81_82, LiseurDatabase.MIGRATION_82_83, LiseurDatabase.MIGRATION_83_84, LiseurDatabase.MIGRATION_84_85, LiseurDatabase.MIGRATION_85_86, LiseurDatabase.MIGRATION_86_87, LiseurDatabase.MIGRATION_87_88,
        ).use { db ->
            db.query(
                "SELECT total_progression, finished_override, coverage, status_revision " +
                    "FROM reading_progress ORDER BY book_url",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(0.4, it.getDouble(0), 0.0)
                assertEquals(1, it.getInt(1))
                assertTrue(it.isNull(2))
                // A choice made before status revisions existed is owed
                // to a partner, so it gets the first one there is.
                assertEquals(1L, it.getLong(3))
                assertTrue(it.moveToNext())
                assertEquals(0.6, it.getDouble(0), 0.0)
                assertEquals(0, it.getInt(1))
                assertEquals(0L, it.getLong(3))
            }
            db.query(
                "SELECT acked_revision, acked_status_revision, pending_coverage, has_pending_status " +
                    "FROM sync_peer_state",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(7L, it.getLong(0))
                assertEquals(0L, it.getLong(1))
                assertTrue(it.isNull(2))
                assertEquals(0, it.getInt(3))
            }
        }
    }

    @Test
    fun `a peak from before gains no coverage and keeps the place it recorded`() {
        // Every peak recorded so far came from a place read here, which is
        // an ebook's, so the marker can honestly arrive empty.
        helper.createDatabase(TEST_DB, 76).use { db ->
            db.execSQL(
                "INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at, " +
                    "coverage, peak_progression, peak_locator, peak_revision, peak_at) " +
                    "VALUES ('book:1', '{}', 0.5, 100, 'partial', 0.998, '{}', 3, 90)",
            )
        }
        helper.runMigrationsAndValidate(
            TEST_DB,
            LATEST,
            true,
            LiseurDatabase.MIGRATION_76_77,
            LiseurDatabase.MIGRATION_77_78,
            LiseurDatabase.MIGRATION_78_79,
            LiseurDatabase.MIGRATION_79_80,
            LiseurDatabase.MIGRATION_81_82, LiseurDatabase.MIGRATION_82_83, LiseurDatabase.MIGRATION_83_84, LiseurDatabase.MIGRATION_84_85, LiseurDatabase.MIGRATION_85_86, LiseurDatabase.MIGRATION_86_87, LiseurDatabase.MIGRATION_87_88,
        ).use { db ->
            db.query(
                "SELECT peak_progression, peak_revision, coverage, peak_coverage FROM reading_progress",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(0.998, it.getDouble(0), 0.0)
                assertEquals(3L, it.getLong(1))
                assertEquals("partial", it.getString(2))
                assertTrue(it.isNull(3))
            }
        }
    }

    @Test
    fun `a status revision survives retirement and gains a retirement marker`() {
        helper.createDatabase(TEST_DB, 77).use { db ->
            db.execSQL(
                "INSERT INTO reading_progress (book_url, locator_json, total_progression, updated_at, " +
                    "finished_override, status_revision) " +
                    "VALUES ('book:1', '{}', 1.0, 100, 1, 4)",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, LiseurDatabase.MIGRATION_77_78, LiseurDatabase.MIGRATION_78_79, LiseurDatabase.MIGRATION_79_80, LiseurDatabase.MIGRATION_81_82, LiseurDatabase.MIGRATION_82_83, LiseurDatabase.MIGRATION_83_84, LiseurDatabase.MIGRATION_84_85, LiseurDatabase.MIGRATION_85_86, LiseurDatabase.MIGRATION_86_87, LiseurDatabase.MIGRATION_87_88).use { db ->
            db.query(
                "SELECT status_revision, status_retired_revision FROM reading_progress",
            ).use {
                assertTrue(it.moveToFirst())
                // An op id derives from the revision, so it keeps counting
                // up; nothing counts as retired until something retires it.
                assertEquals(4L, it.getLong(0))
                assertEquals(0L, it.getLong(1))
            }
        }
    }

    @Test
    fun `a book's own typography gains unset vertical margins that stay synced`() {
        helper.createDatabase(TEST_DB, 79).use { db ->
            db.execSQL(
                "INSERT INTO book_typography (book_url, font, font_size, line_height, page_margins) " +
                    "VALUES ('book:1', 'serif', 1.2, 1.5, 1.2)",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, LATEST, true, LiseurDatabase.MIGRATION_79_80, LiseurDatabase.MIGRATION_81_82, LiseurDatabase.MIGRATION_82_83, LiseurDatabase.MIGRATION_83_84, LiseurDatabase.MIGRATION_84_85, LiseurDatabase.MIGRATION_85_86, LiseurDatabase.MIGRATION_86_87, LiseurDatabase.MIGRATION_87_88).use { db ->
            db.query(
                "SELECT page_margins, top_margin, bottom_margin, sync_vertical_margins FROM book_typography",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(1.2, it.getDouble(0), 0.0)
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertEquals(1L, it.getLong(3))
            }
        }
    }

    @Test
    fun migrate81To82() {
        helper.createDatabase(TEST_DB, 81).use { db ->
            db.execSQL(
                "INSERT INTO books (url, title, author, added_at, download_state, series_checked, " +
                    "series_override, series_claim_pending, series_claim_reset, series_index_override, " +
                    "file_metadata_checked, link_generation) " +
                    "VALUES ('file:local', 'Local title', 'Local author', 1, 'DOWNLOADED', 0, 0, 0, 0, 0, 1, 0)",
            )
            db.execSQL(
                "INSERT INTO books (url, title, author, remote_uuid, added_at, download_state, series_checked, " +
                    "series_override, series_claim_pending, series_claim_reset, series_index_override, " +
                    "file_metadata_checked, link_generation) " +
                    "VALUES ('calibre:remote', 'Remote title', 'Remote author', 'remote-1', 1, 'DOWNLOADED', 0, 0, 0, 0, 0, 1, 0)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 82, true, LiseurDatabase.MIGRATION_81_82).use { db ->
            db.query(
                "SELECT url, file_title, file_author, catalog_title, catalog_author, " +
                    "title_override, author_override, description_override, cover_override " +
                    "FROM books ORDER BY url",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("calibre:remote", it.getString(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertEquals("Remote title", it.getString(3))
                assertEquals("Remote author", it.getString(4))
                assertEquals(0, it.getInt(5))
                assertEquals(0, it.getInt(6))
                assertEquals(0, it.getInt(7))
                assertEquals(0, it.getInt(8))

                assertTrue(it.moveToNext())
                assertEquals("file:local", it.getString(0))
                assertEquals("Local title", it.getString(1))
                assertEquals("Local author", it.getString(2))
                assertTrue(it.isNull(3))
                assertTrue(it.isNull(4))
                assertEquals(0, it.getInt(5))
                assertEquals(0, it.getInt(6))
                assertEquals(0, it.getInt(7))
                assertEquals(0, it.getInt(8))
                assertFalse(it.moveToNext())
            }
            for (table in listOf("metadata_override_revision", "metadata_override_sync", "metadata_override_poll")) {
                db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = '$table'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(table, it.getString(0))
                }
            }
        }
    }

    @Test
    fun migrate82To83() {
        helper.createDatabase(TEST_DB, 82).use { db ->
            db.execSQL(
                "INSERT INTO metadata_override_sync " +
                    "(peer_id, book_url, field, work_id, acked_revision, sent_json, sent_revision, polled_at, " +
                    "remote_cover_sha256, remote_cover_updated_at) " +
                    "VALUES ('peer', 'book', 'title', 'work', 3, NULL, NULL, 7, NULL, 0)",
            )
            // A text value with nothing left to send is one the server
            // already holds, so the migration marks it as adopted and the
            // pull can clear it when the server resets it.
            db.execSQL(
                "INSERT INTO metadata_override_sync " +
                    "(peer_id, book_url, field, work_id, acked_revision, sent_json, sent_revision, polled_at, " +
                    "remote_cover_sha256, remote_cover_updated_at) " +
                    "VALUES ('peer', 'book', 'author', 'work', 0, NULL, NULL, 7, NULL, 0)",
            )
            // One still waiting to be sent is this device's own, and one for
            // a cover says nothing about a text value.
            db.execSQL(
                "INSERT INTO metadata_override_sync " +
                    "(peer_id, book_url, field, work_id, acked_revision, sent_json, sent_revision, polled_at, " +
                    "remote_cover_sha256, remote_cover_updated_at) " +
                    "VALUES ('peer', 'book', 'description', 'work', 0, '{}', 4, 7, NULL, 0)",
            )
            db.execSQL(
                "INSERT INTO metadata_override_sync " +
                    "(peer_id, book_url, field, work_id, acked_revision, sent_json, sent_revision, polled_at, " +
                    "remote_cover_sha256, remote_cover_updated_at) " +
                    "VALUES ('peer', 'book', 'cover', 'work', 0, NULL, NULL, 7, NULL, 0)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 83, true, LiseurDatabase.MIGRATION_82_83).use { db ->
            db.query(
                "SELECT field, acked_revision, adopted FROM metadata_override_sync ORDER BY field",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("author", it.getString(0))
                assertEquals(0L, it.getLong(1))
                assertEquals(1, it.getInt(2))

                assertTrue(it.moveToNext())
                assertEquals("cover", it.getString(0))
                assertEquals(0L, it.getLong(1))
                assertEquals(0, it.getInt(2))

                assertTrue(it.moveToNext())
                assertEquals("description", it.getString(0))
                assertEquals(0L, it.getLong(1))
                assertEquals(0, it.getInt(2))

                assertTrue(it.moveToNext())
                assertEquals("title", it.getString(0))
                assertEquals(3L, it.getLong(1))
                assertEquals(1, it.getInt(2))
                assertFalse(it.moveToNext())
            }
        }
    }

    @Test
    fun `83 to 84 backfills vocabulary baseline and occurrence keys and creates sync tables`() {
        helper.createDatabase(TEST_DB, 83).use { db ->
            db.execSQL(
                "INSERT INTO vocabulary_words (id, word, normalized, language, definition, translationLanguage, " +
                    "notes, addedAt, dueAt, reviewedAt, streak, intervalMinutes, repetitions, definitionEdited, searchText) " +
                    "VALUES (1, 'Legacy', 'legacy', 'en', 'Old', NULL, '', 100, 500, 400, 3, 1440, 3, 0, 'legacy old')",
            )
            db.execSQL(
                "INSERT INTO vocabulary_words (id, word, normalized, language, definition, translationLanguage, " +
                    "notes, addedAt, dueAt, reviewedAt, streak, intervalMinutes, repetitions, definitionEdited, searchText) " +
                    "VALUES (2, 'Fresh', 'fresh', 'en', 'New', NULL, '', 100, 200, 150, 1, 30, 1, 0, 'fresh new')",
            )
            db.execSQL(
                "INSERT INTO vocabulary_reviews (id, wordId, rating, reviewedAt, intervalMinutes, dueAt, firstReview) " +
                    "VALUES (10, 2, 'GOOD', 150, 30, 200, 1)",
            )
            db.execSQL(
                "INSERT INTO vocabulary_occurrences (id, wordId, bookUrl, bookTitle, locationKey, locator, sentence, lastSeenAt, encounters, searchSentence) " +
                    "VALUES (20, 1, 'file:///book.epub', 'Dune', 'ch1', NULL, 'A legacy.', 100, 1, 'a legacy')",
            )
            db.execSQL(
                "INSERT INTO vocabulary_occurrences (id, wordId, bookUrl, bookTitle, locationKey, locator, sentence, lastSeenAt, encounters, searchSentence) " +
                    "VALUES (21, 1, 'file:///book.epub', 'A|B', 'C', NULL, NULL, 101, 1, '')",
            )
            db.execSQL(
                "INSERT INTO vocabulary_occurrences (id, wordId, bookUrl, bookTitle, locationKey, locator, sentence, lastSeenAt, encounters, searchSentence) " +
                    "VALUES (22, 1, 'file:///book.epub', 'A', 'B|C', NULL, NULL, 102, 1, '')",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 84, true, LiseurDatabase.MIGRATION_83_84).use { db ->
            db.query("SELECT id, baselineDueAt, baselineRepetitions, ownerAccount FROM vocabulary_words ORDER BY id").use {
                assertTrue(it.moveToFirst())
                assertEquals(1L, it.getLong(0))
                assertFalse(it.isNull(1))
                assertEquals(500L, it.getLong(1))
                assertEquals(3, it.getInt(2))
                assertEquals("", it.getString(3))

                assertTrue(it.moveToNext())
                assertEquals(2L, it.getLong(0))
                assertTrue(it.isNull(1))
                assertEquals(0, it.getInt(2))
                assertFalse(it.moveToNext())
            }
            db.query("SELECT id, occurrenceKey FROM vocabulary_occurrences WHERE id IN (20, 21, 22) ORDER BY id").use {
                assertTrue(it.moveToFirst())
                assertEquals(20L, it.getLong(0))
                assertTrue(it.getString(1).isNotEmpty())

                assertTrue(it.moveToNext())
                assertEquals(21L, it.getLong(0))
                val key21 = it.getString(1)
                assertTrue(key21.isNotEmpty())

                assertTrue(it.moveToNext())
                assertEquals(22L, it.getLong(0))
                val key22 = it.getString(1)
                assertTrue(key22.isNotEmpty())
                assertNotEquals(key21, key22)
                assertFalse(it.moveToNext())
            }
        }
    }

    @Test
    fun `migration 85 to 86 preserves peer state and initializes drive provenance`() {
        helper.createDatabase(TEST_DB, 85).use { db ->
            db.execSQL(
                "INSERT INTO reading_progress (book_url, locator_json, updated_at, local_revision) " +
                    "VALUES ('file:///book.epub', '{}', 1000, 7)",
            )
            db.execSQL(
                "INSERT INTO sync_peer_state (book_url, peer_id, acked_revision, has_pending) " +
                    "VALUES ('file:///book.epub', 'drive:account', 7, 1)",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 86, true, LiseurDatabase.MIGRATION_85_86).use { db ->
            db.query("SELECT acked_revision, has_pending, pending_hlc, drive_imported_reset_revision FROM sync_peer_state").use {
                assertTrue(it.moveToFirst())
                assertEquals(7L, it.getLong(0))
                assertEquals(1, it.getInt(1))
                assertTrue(it.isNull(2))
                assertEquals(-8L, it.getLong(3))
            }
        }
    }

    @Test
    fun `migration 86 to 87 creates book_orbit_annotation_agreement`() {
        helper.createDatabase(TEST_DB, 86).use {
            it.execSQL(
                "INSERT INTO reading_progress (book_url, locator_json, updated_at, local_revision) " +
                    "VALUES ('file:///book.epub', '{}', 1000, 7)",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 87, true, LiseurDatabase.MIGRATION_86_87).use { db ->
            db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'book_orbit_annotation_agreement'").use {
                assertTrue(it.moveToFirst())
            }
            db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_book_orbit_annotation_agreement_book_url_local_id'").use {
                assertTrue(it.moveToFirst())
            }
            db.query("SELECT account_key, book_url, kind, remote_id, local_id, file_id, updated_at FROM book_orbit_annotation_agreement").use {
                assertFalse(it.moveToFirst())
            }
        }
    }

    @Test
    fun `migration 84 to 85 adds remote session identity and origin device columns with unique index`() = runTest {
        helper.createDatabase(TEST_DB, 84).use { db ->
            db.execSQL(
                "INSERT INTO reading_sessions (id, book_url, started_at, ended_at, last_checkpoint_at, " +
                    "duration_ms, start_progression, end_progression, idle_ms, legacy_evidence_unknown) " +
                    "VALUES (1, 'file:///book.epub', 1000, 2000, 2000, 1000, 0.1, 0.2, 0, 0)",
            )
            db.execSQL(
                "INSERT INTO reading_sessions (id, book_url, started_at, ended_at, last_checkpoint_at, " +
                    "duration_ms, start_progression, end_progression, idle_ms, legacy_evidence_unknown) " +
                    "VALUES (2, 'file:///book.epub', 3000, 4000, 4000, 1000, 0.2, 0.3, 0, 0)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 85, true, LiseurDatabase.MIGRATION_84_85).use { db ->
            // Existing local rows retain NULL remote_session_id and NULL origin_device_id (multiple NULLs allowed).
            db.query("SELECT id, remote_session_id, origin_device_id FROM reading_sessions ORDER BY id").use {
                assertTrue(it.moveToFirst())
                assertEquals(1L, it.getLong(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertTrue(it.moveToNext())
                assertEquals(2L, it.getLong(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertFalse(it.moveToNext())
            }

            // UNIQUE index on remote_session_id enforces idempotent INSERT OR IGNORE.
            db.execSQL(
                "INSERT OR IGNORE INTO reading_sessions (book_url, started_at, ended_at, last_checkpoint_at, " +
                    "duration_ms, start_progression, end_progression, idle_ms, legacy_evidence_unknown, " +
                    "remote_session_id, origin_device_id) " +
                    "VALUES ('file:///book.epub', 5000, 6000, 6000, 900, 0.3, 0.4, 100, 0, 'sess-uuid-1', 'dev-other')",
            )
            db.execSQL(
                "INSERT OR IGNORE INTO reading_sessions (book_url, started_at, ended_at, last_checkpoint_at, " +
                    "duration_ms, start_progression, end_progression, idle_ms, legacy_evidence_unknown, " +
                    "remote_session_id, origin_device_id) " +
                    "VALUES ('file:///book.epub', 5000, 6000, 6000, 900, 0.3, 0.4, 100, 0, 'sess-uuid-1', 'dev-other')",
            )
            db.query("SELECT COUNT(*) FROM reading_sessions WHERE remote_session_id = 'sess-uuid-1'").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        }

        // Verify DAO queries: awaitingUpload / awaitingUploadTo exclude origin_device_id IS NOT NULL,
        // while observeAll / observeTotalDuration include both local and pulled remote sessions.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val roomDb = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sessionDao = roomDb.readingSessionDao()
            val identityDao = roomDb.workIdentityDao()
            val bookUrl = "file:///book.epub"
            identityDao.upsert(
                WorkAlias(
                    bookUrl = bookUrl,
                    peerId = "peer-1",
                    workId = "work-1",
                    confidence = WorkAlias.HIGH,
                    confirmed = true,
                    resolvedAt = 1L,
                ),
            )
            sessionDao.insert(
                ReadingSession(
                    bookUrl = bookUrl,
                    startedAt = 1_000L,
                    endedAt = 2_000L,
                    lastCheckpointAt = 2_000L,
                    durationMs = 1_000L,
                    startProgression = 0.1,
                    endProgression = 0.2,
                    idleMs = 0L,
                    remoteSessionId = "local-sess-1",
                    originDeviceId = null,
                ),
            )
            val pulled = ReadingSession(
                bookUrl = bookUrl,
                startedAt = 3_000L,
                endedAt = 5_000L,
                lastCheckpointAt = 5_000L,
                durationMs = 1_800L,
                startProgression = 0.2,
                endProgression = 0.4,
                idleMs = 200L,
                remoteSessionId = "remote-sess-1",
                originDeviceId = "dev-tablet",
            )
            assertTrue(sessionDao.insertIgnoringConflicts(pulled) > 0L)
            assertEquals(-1L, sessionDao.insertIgnoringConflicts(pulled))

            val uploadable = sessionDao.awaitingUpload(100)
            assertEquals(1, uploadable.size)
            assertEquals("local-sess-1", uploadable.single().remoteSessionId)

            val uploadableToPeer = sessionDao.awaitingUploadTo("peer-1", 100)
            assertEquals(1, uploadableToPeer.size)
            assertEquals("local-sess-1", uploadableToPeer.single().remoteSessionId)

            assertNull(
                com.chmouel.liseur.data.liseursync.SessionUploads.toJson(
                    session = pulled,
                    deviceKey = "dev-local",
                    workId = "work-1",
                    editionSha = null,
                ),
            )

            // Combined local + remote totals include both sessions without double counting.
            assertEquals(2, sessionDao.allOnce().size)
            assertEquals(2_800L, sessionDao.allOnce().sumOf { it.durationMs })
        } finally {
            roomDb.close()
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"

        /** Kept in step with the `version` on [LiseurDatabase]. */
        const val LATEST = 92
    }
}
