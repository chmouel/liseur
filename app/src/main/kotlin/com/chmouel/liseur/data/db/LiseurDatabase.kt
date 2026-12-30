package com.chmouel.liseur.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.room.migration.Migration
import com.chmouel.liseur.data.calibre.CredentialCipher
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.chmouel.liseur.domain.VocabularyMerge
import com.chmouel.liseur.vocabulary.VocabularyDao
import com.chmouel.liseur.vocabulary.VocabularyOccurrence
import com.chmouel.liseur.vocabulary.VocabularyReview
import com.chmouel.liseur.vocabulary.VocabularyWord

@Database(
    entities = [
        ReadingProgress::class,
        BookEvaluation::class,
        EvaluationSync::class,
        EvaluationPoll::class,
        RetainedEvaluation::class,
        MetadataOverrideRevision::class,
        MetadataOverrideSync::class,
        MetadataOverridePoll::class,
        FurthestPosition::class,
        PeakDelivery::class,
        Book::class,
        LibraryFolder::class,
        RemoteServer::class,
        BookAnnotation::class,
        BookTypography::class,
        BookScreen::class,
        BookReadingMode::class,
        ReadingSession::class,
        SyncPeerState::class,
        BookFingerprintRow::class,
        WorkAlias::class,
        WorkAmbiguity::class,
        SeriesExtra::class,
        AnnotationSync::class,
        KosyncPeer::class,
        KosyncMissingDocument::class,
        UploadRefusal::class,
        SessionRefusal::class,
        SessionTransmission::class,
        StarterCatalogProgress::class,
        BookOrbitBinding::class,
        BookOrbitCfiRecord::class,
        BookOrbitLocalCfi::class,
        BookOrbitPositionAgreement::class,
        BookOrbitPositionTraversal::class,
        BookOrbitPositionTraversalItem::class,
        BookOrbitStatusAgreement::class,
        RemoteStatsDay::class,
        RemoteStatsWindow::class,
        GlossaryEntry::class,
        BookAiPreferences::class,
        BookMetadata::class,
        SessionImportSource::class,
        VocabularyWord::class,
        VocabularyOccurrence::class,
        VocabularyReview::class,
        VocabularyWordSync::class,
        VocabularyReviewSync::class,
        VocabularyStagedReview::class,
        BookOrbitAnnotationAgreement::class,
    ],
    version = 94,
    autoMigrations = [
        AutoMigration(from = 80, to = 81),
        AutoMigration(from = 88, to = 89),
        AutoMigration(from = 89, to = 90),
        AutoMigration(from = 90, to = 91),
        AutoMigration(from = 91, to = 92, spec = LiseurDatabase.RefreshAudiobooks::class),
        AutoMigration(from = 92, to = 93),
        AutoMigration(from = 93, to = 94),
    ],
    exportSchema = true,
)
abstract class LiseurDatabase : RoomDatabase() {
    class RefreshAudiobooks : AutoMigrationSpec {
        override fun onPostMigrate(connection: SQLiteConnection) {
            // The server may already have sent audio flags to an app that did not store them.
            connection.execSQL("UPDATE remote_server SET catalog_cursor = NULL")
        }
    }

    internal val bookOrbitPositionMutex = kotlinx.coroutines.sync.Mutex()
    internal val bookOrbitTraversalMutex = kotlinx.coroutines.sync.Mutex()
    internal val bookOrbitStatusMutex = kotlinx.coroutines.sync.Mutex()
    internal val bookOrbitAnnotationMutex = kotlinx.coroutines.sync.Mutex()

    abstract fun bookEvaluationDao(): BookEvaluationDao
    abstract fun bookMetadataOverrideDao(): BookMetadataOverrideDao

    abstract fun readingProgressDao(): ReadingProgressDao
    abstract fun furthestPositionDao(): FurthestPositionDao
    abstract fun readingSessionDao(): ReadingSessionDao
    abstract fun syncPeerStateDao(): SyncPeerStateDao

    abstract fun workIdentityDao(): WorkIdentityDao
    abstract fun bookDao(): BookDao
    abstract fun seriesOrderDao(): SeriesOrderDao
    abstract fun libraryFolderDao(): LibraryFolderDao
    abstract fun remoteServerDao(): RemoteServerDao
    abstract fun kosyncPeerDao(): KosyncPeerDao
    abstract fun kosyncMissingDocumentDao(): KosyncMissingDocumentDao
    abstract fun annotationDao(): BookAnnotationDao
    abstract fun annotationSyncDao(): AnnotationSyncDao
    abstract fun typographyDao(): BookTypographyDao
    abstract fun bookScreenDao(): BookScreenDao
    abstract fun bookReadingModeDao(): BookReadingModeDao
    abstract fun seriesExtraDao(): SeriesExtraDao
    abstract fun uploadRefusalDao(): UploadRefusalDao
    abstract fun sessionRefusalDao(): SessionRefusalDao
    abstract fun sessionTransmissionDao(): SessionTransmissionDao
    abstract fun starterCatalogProgressDao(): StarterCatalogProgressDao
    abstract fun bookOrbitBindingDao(): BookOrbitBindingDao
    abstract fun bookOrbitCfiDao(): BookOrbitCfiDao
    abstract fun bookOrbitLocalCfiDao(): BookOrbitLocalCfiDao
    abstract fun bookOrbitPositionAgreementDao(): BookOrbitPositionAgreementDao
    abstract fun bookOrbitPositionTraversalDao(): BookOrbitPositionTraversalDao
    abstract fun bookOrbitStatusAgreementDao(): BookOrbitStatusAgreementDao
    abstract fun bookOrbitAnnotationAgreementDao(): BookOrbitAnnotationAgreementDao
    abstract fun remoteStatsDao(): RemoteStatsDao
    abstract fun bookAiPreferencesDao(): BookAiPreferencesDao
    abstract fun glossaryDao(): GlossaryDao
    abstract fun bookMetadataDao(): BookMetadataDao

    abstract fun sessionImportSourceDao(): SessionImportSourceDao
    abstract fun vocabularyDao(): VocabularyDao
    abstract fun vocabularySyncDao(): VocabularySyncDao

    companion object {
        val MIGRATION_85_86 = object : Migration(85, 86) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE sync_peer_state ADD COLUMN pending_hlc TEXT")
                connection.execSQL("ALTER TABLE sync_peer_state ADD COLUMN drive_imported_reset_revision INTEGER")
                connection.execSQL(
                    "UPDATE sync_peer_state SET drive_imported_reset_revision = -1 - " +
                        "COALESCE((SELECT local_revision FROM reading_progress WHERE book_url = sync_peer_state.book_url), 0) " +
                        "WHERE substr(peer_id, 1, 6) = 'drive:'",
                )
            }
        }

        val MIGRATION_84_85 = object : Migration(84, 85) {
            override fun migrate(connection: SQLiteConnection) {
                val cols = connection.columnsOf("reading_sessions")
                if ("remote_session_id" !in cols) {
                    connection.execSQL("ALTER TABLE reading_sessions ADD COLUMN remote_session_id TEXT")
                }
                if ("origin_device_id" !in cols) {
                    connection.execSQL("ALTER TABLE reading_sessions ADD COLUMN origin_device_id TEXT")
                }
                connection.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_reading_sessions_remote_session_id` " +
                        "ON `reading_sessions` (`remote_session_id`)",
                )
            }
        }

        val MIGRATION_83_84 = object : Migration(83, 84) {
            override fun migrate(connection: SQLiteConnection) {
                if ("vocabulary_cursor_seq" !in connection.columnsOf("remote_server")) {
                    connection.execSQL(
                        "ALTER TABLE remote_server ADD COLUMN vocabulary_cursor_seq INTEGER NOT NULL DEFAULT 0",
                    )
                }

                val wordCols = connection.columnsOf("vocabulary_words")
                if ("ownerAccount" !in wordCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_words ADD COLUMN ownerAccount TEXT NOT NULL DEFAULT ''",
                    )
                }
                if ("definitionUpdatedAt" !in wordCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_words ADD COLUMN definitionUpdatedAt INTEGER NOT NULL DEFAULT 0",
                    )
                }
                if ("notesUpdatedAt" !in wordCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_words ADD COLUMN notesUpdatedAt INTEGER NOT NULL DEFAULT 0",
                    )
                }
                if ("baselineDueAt" !in wordCols) {
                    connection.execSQL("ALTER TABLE vocabulary_words ADD COLUMN baselineDueAt INTEGER")
                }
                if ("baselineReviewedAt" !in wordCols) {
                    connection.execSQL("ALTER TABLE vocabulary_words ADD COLUMN baselineReviewedAt INTEGER")
                }
                if ("baselineStreak" !in wordCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_words ADD COLUMN baselineStreak INTEGER NOT NULL DEFAULT 0",
                    )
                }
                if ("baselineIntervalMinutes" !in wordCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_words ADD COLUMN baselineIntervalMinutes INTEGER NOT NULL DEFAULT 0",
                    )
                }
                if ("baselineRepetitions" !in wordCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_words ADD COLUMN baselineRepetitions INTEGER NOT NULL DEFAULT 0",
                    )
                }
                // Backfill imported SRS baseline for existing words whose repetitions
                // outnumber their stored review rows (e.g. legacy JSON imports).
                connection.execSQL(
                    """
                    UPDATE vocabulary_words
                    SET baselineDueAt = dueAt,
                        baselineReviewedAt = reviewedAt,
                        baselineStreak = streak,
                        baselineIntervalMinutes = intervalMinutes,
                        baselineRepetitions = repetitions
                    WHERE baselineDueAt IS NULL
                      AND repetitions > (SELECT count(*) FROM vocabulary_reviews r WHERE r.wordId = vocabulary_words.id)
                    """.trimIndent(),
                )
                connection.execSQL("DROP INDEX IF EXISTS `index_vocabulary_words_normalized_language`")
                connection.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_vocabulary_words_normalized_language_ownerAccount` " +
                        "ON `vocabulary_words` (`normalized`, `language`, `ownerAccount`)",
                )

                val occCols = connection.columnsOf("vocabulary_occurrences")
                if ("workId" !in occCols) {
                    connection.execSQL("ALTER TABLE vocabulary_occurrences ADD COLUMN workId TEXT")
                }
                if ("occurrenceKey" !in occCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_occurrences ADD COLUMN occurrenceKey TEXT NOT NULL DEFAULT ''",
                    )
                }
                if ("sentenceEdited" !in occCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_occurrences ADD COLUMN sentenceEdited INTEGER NOT NULL DEFAULT 0",
                    )
                }
                if ("sentenceUpdatedAt" !in occCols) {
                    connection.execSQL(
                        "ALTER TABLE vocabulary_occurrences ADD COLUMN sentenceUpdatedAt INTEGER NOT NULL DEFAULT 0",
                    )
                }
                // Backfill deterministic provisional occurrenceKey for existing rows.
                val occRows = mutableListOf<Pair<Long, String>>()
                val selectOcc = connection.prepare(
                    "SELECT id, bookUrl, bookTitle, locationKey FROM vocabulary_occurrences WHERE occurrenceKey = ''",
                )
                try {
                    while (selectOcc.step()) {
                        val id = selectOcc.getLong(0)
                        val bookUrl = selectOcc.getText(1)
                        val bookTitle = selectOcc.getText(2)
                        val locationKey = selectOcc.getText(3)
                        occRows += id to VocabularyMerge.provisionalOccurrenceKey(bookUrl, bookTitle, locationKey)
                    }
                } finally {
                    selectOcc.close()
                }
                for ((id, key) in occRows) {
                    val updateOcc = connection.prepare(
                        "UPDATE vocabulary_occurrences SET occurrenceKey = ? WHERE id = ?",
                    )
                    try {
                        updateOcc.bindText(1, key)
                        updateOcc.bindLong(2, id)
                        updateOcc.step()
                    } finally {
                        updateOcc.close()
                    }
                }
                connection.execSQL("DROP INDEX IF EXISTS `index_vocabulary_occurrences_wordId_bookUrl_locationKey`")
                connection.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_vocabulary_occurrences_wordId_occurrenceKey` " +
                        "ON `vocabulary_occurrences` (`wordId`, `occurrenceKey`)",
                )

                val revCols = connection.columnsOf("vocabulary_reviews")
                if ("syncId" !in revCols) {
                    connection.execSQL("ALTER TABLE vocabulary_reviews ADD COLUMN syncId TEXT")
                }
                connection.execSQL("DROP INDEX IF EXISTS `index_vocabulary_reviews_syncId`")
                connection.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_vocabulary_reviews_wordId_syncId` " +
                        "ON `vocabulary_reviews` (`wordId`, `syncId`)",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_vocabulary_reviews_syncId` " +
                        "ON `vocabulary_reviews` (`syncId`)",
                )

                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vocabulary_word_sync` (
                        `peer_id` TEXT NOT NULL,
                        `language` TEXT NOT NULL,
                        `normalized` TEXT NOT NULL,
                        `rev` INTEGER NOT NULL DEFAULT 0,
                        `generation` INTEGER NOT NULL DEFAULT 0,
                        `seq` INTEGER NOT NULL DEFAULT 0,
                        `synced_word_id` INTEGER,
                        `lifecycle` TEXT NOT NULL DEFAULT 'SYNCED',
                        `acked_fingerprint` TEXT NOT NULL DEFAULT '',
                        `acked_base_json` TEXT,
                        `pending_json` TEXT,
                        `pending_rev` INTEGER,
                        `pending_fingerprint` TEXT,
                        `pending_base_json` TEXT,
                        `pending_intent` TEXT,
                        `pending_word_id` INTEGER,
                        `refused_fingerprint` TEXT,
                        `refused_reason` TEXT,
                        PRIMARY KEY(`peer_id`, `language`, `normalized`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vocabulary_review_sync` (
                        `peer_id` TEXT NOT NULL,
                        `review_id` TEXT NOT NULL,
                        `local_review_id` INTEGER,
                        `language` TEXT NOT NULL,
                        `normalized` TEXT NOT NULL,
                        `word_generation` INTEGER NOT NULL DEFAULT 0,
                        `seq` INTEGER NOT NULL DEFAULT 0,
                        `acked_deleted` INTEGER NOT NULL DEFAULT 0,
                        `pending_json` TEXT,
                        `pending_deleted` INTEGER NOT NULL DEFAULT 0,
                        `refused_reason` TEXT,
                        PRIMARY KEY(`peer_id`, `review_id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_vocabulary_review_sync_peer_id_local_review_id` " +
                        "ON `vocabulary_review_sync` (`peer_id`, `local_review_id`)",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_vocabulary_review_sync_peer_id_language_normalized` " +
                        "ON `vocabulary_review_sync` (`peer_id`, `language`, `normalized`)",
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vocabulary_staged_review` (
                        `peer_id` TEXT NOT NULL,
                        `review_id` TEXT NOT NULL,
                        `language` TEXT NOT NULL,
                        `normalized` TEXT NOT NULL,
                        `word_generation` INTEGER NOT NULL,
                        `rating` TEXT NOT NULL,
                        `reviewed_at` INTEGER NOT NULL,
                        `interval_minutes` INTEGER NOT NULL,
                        `due_at` INTEGER NOT NULL,
                        `seq` INTEGER NOT NULL,
                        PRIMARY KEY(`peer_id`, `review_id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_vocabulary_staged_review_peer_id_language_normalized` " +
                        "ON `vocabulary_staged_review` (`peer_id`, `language`, `normalized`)",
                )
            }
        }

        val MIGRATION_82_83 = object : Migration(82, 83) {
            override fun migrate(connection: SQLiteConnection) {
                if ("adopted" !in connection.columnsOf("metadata_override_sync")) {
                    connection.execSQL(
                        "ALTER TABLE metadata_override_sync ADD COLUMN adopted INTEGER NOT NULL DEFAULT 0",
                    )
                    // A text value with no request left to send is one the
                    // server already holds: either this device wrote it and
                    // the write was accepted, or it took the value from the
                    // server. Both are followed when the server drops the
                    // field, and the pull only clears what it knows it
                    // adopted, so those rows are marked here. A request
                    // still waiting to go out keeps its value.
                    connection.execSQL(
                        "UPDATE metadata_override_sync SET adopted = 1 " +
                            "WHERE sent_json IS NULL " +
                            "AND field IN ('title', 'author', 'description')",
                    )
                }
            }
        }

        val MIGRATION_81_82 = object : Migration(81, 82) {
            override fun migrate(connection: SQLiteConnection) {
                val cols = connection.columnsOf("books")
                val additions = listOf(
                    "file_title" to "TEXT",
                    "catalog_title" to "TEXT",
                    "user_title" to "TEXT",
                    "title_override" to "INTEGER NOT NULL DEFAULT 0",
                    "file_author" to "TEXT",
                    "catalog_author" to "TEXT",
                    "user_author" to "TEXT",
                    "author_override" to "INTEGER NOT NULL DEFAULT 0",
                    "user_description" to "TEXT",
                    "description_override" to "INTEGER NOT NULL DEFAULT 0",
                    "user_cover_path" to "TEXT",
                    "user_cover_sha256" to "TEXT",
                    "cover_override" to "INTEGER NOT NULL DEFAULT 0",
                )
                for ((name, type) in additions) {
                    if (name !in cols) {
                        connection.execSQL("ALTER TABLE books ADD COLUMN $name $type")
                    }
                }
                connection.execSQL(
                    """
                    UPDATE books SET
                        file_title = CASE WHEN remote_uuid IS NULL AND file_title IS NULL THEN title ELSE file_title END,
                        file_author = CASE WHEN remote_uuid IS NULL AND file_author IS NULL THEN author ELSE file_author END,
                        catalog_title = CASE WHEN remote_uuid IS NOT NULL AND catalog_title IS NULL THEN title ELSE catalog_title END,
                        catalog_author = CASE WHEN remote_uuid IS NOT NULL AND catalog_author IS NULL THEN author ELSE catalog_author END
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS metadata_override_revision (
                        book_url TEXT NOT NULL,
                        field TEXT NOT NULL,
                        revision INTEGER NOT NULL,
                        retired_revision INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL,
                        PRIMARY KEY(book_url, field)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS metadata_override_sync (
                        peer_id TEXT NOT NULL,
                        book_url TEXT NOT NULL,
                        field TEXT NOT NULL,
                        work_id TEXT NOT NULL,
                        acked_revision INTEGER NOT NULL,
                        sent_json TEXT,
                        sent_revision INTEGER,
                        polled_at INTEGER NOT NULL DEFAULT 0,
                        remote_cover_sha256 TEXT,
                        remote_cover_updated_at INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(peer_id, book_url, field)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS metadata_override_poll (
                        peer_id TEXT NOT NULL,
                        started_at INTEGER NOT NULL,
                        PRIMARY KEY(peer_id)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_79_80 = object : Migration(79, 80) {
            override fun migrate(connection: SQLiteConnection) {
                val cols = connection.columnsOf("book_typography")
                if ("top_margin" !in cols) {
                    connection.execSQL("ALTER TABLE book_typography ADD COLUMN top_margin REAL")
                }
                if ("bottom_margin" !in cols) {
                    connection.execSQL("ALTER TABLE book_typography ADD COLUMN bottom_margin REAL")
                }
                if ("sync_vertical_margins" !in cols) {
                    connection.execSQL(
                        "ALTER TABLE book_typography ADD COLUMN sync_vertical_margins " +
                            "INTEGER NOT NULL DEFAULT 1",
                    )
                }
            }
        }

        val MIGRATION_78_79 = object : Migration(78, 79) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("""
                    CREATE TABLE IF NOT EXISTS book_evaluation (
                        book_url TEXT NOT NULL, field TEXT NOT NULL, value TEXT,
                        title TEXT NOT NULL, author TEXT NOT NULL,
                        revision INTEGER NOT NULL, retired_revision INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL, PRIMARY KEY(book_url, field)
                    )
                """.trimIndent())
                connection.execSQL("""
                    CREATE TABLE IF NOT EXISTS evaluation_sync (
                        peer_id TEXT NOT NULL, book_url TEXT NOT NULL, field TEXT NOT NULL,
                        work_id TEXT NOT NULL, acked_revision INTEGER NOT NULL,
                        sent_json TEXT, sent_revision INTEGER, polled_at INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(peer_id, book_url, field)
                    )
                """.trimIndent())
                connection.execSQL("""
                    CREATE TABLE IF NOT EXISTS evaluation_poll (
                        peer_id TEXT NOT NULL PRIMARY KEY, started_at INTEGER NOT NULL
                    )
                """.trimIndent())
                connection.execSQL("""
                    CREATE TABLE IF NOT EXISTS retained_evaluation (
                        book_url TEXT NOT NULL PRIMARY KEY, original_url TEXT NOT NULL,
                        identifiers TEXT NOT NULL
                    )
                """.trimIndent())
            }
        }

        /**
         * Carries an explicit reading status and the coverage of a
         * recording beside the position (ADR-0066).
         */
        val MIGRATION_75_76 = object : Migration(75, 76) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `coverage` TEXT")
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `acked_status_revision` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `pending_coverage` TEXT",
                )
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `has_pending_status` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `pending_status_choice` TEXT",
                )
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `pending_status_seq` INTEGER",
                )
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `pending_status_updated_at` INTEGER",
                )
                connection.execSQL("ALTER TABLE `sync_peer_state` ADD COLUMN `status_sent_op` TEXT")
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `status_sent_revision` INTEGER",
                )
                // Status revisions arrived with a default of zero and
                // nothing backfilled them, so a choice made before then
                // looks owed to nobody and is never sent. One is the
                // first revision that can be delivered.
                connection.execSQL(
                    "UPDATE `reading_progress` SET `status_revision` = 1 " +
                        "WHERE `finished_override` != 0 AND `status_revision` = 0",
                )
            }
        }

        /**
         * The coverage a peak was recorded with, kept beside the peak
         * because the current position's coverage stops describing it
         * once the reader turns back.
         */
        val MIGRATION_76_77 = object : Migration(76, 77) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `peak_coverage` TEXT")
            }
        }

        /**
         * Keeps the status revision monotonic, so a choice left behind
         * with an account is retired by a marker of its own rather than
         * by rewriting the counter an op id derives from.
         */
        val MIGRATION_77_78 = object : Migration(77, 78) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `reading_progress` ADD COLUMN `status_retired_revision` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** Marks sessions restored from a backup so they are never uploaded to liseur-sync. */
        val MIGRATION_74_75 = object : Migration(74, 75) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `reading_sessions` ADD COLUMN `imported_at` INTEGER")
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_import_source` (`archived_url` TEXT NOT NULL, " +
                        "`started_at` INTEGER NOT NULL, `session_id` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`archived_url`, `started_at`), " +
                        "FOREIGN KEY(`session_id`) REFERENCES `reading_sessions`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_session_import_source_session_id` " +
                        "ON `session_import_source` (`session_id`)",
                )
            }
        }

        /** Remembers an unread reset by revision, so reading on does not hide that it is still owed. */
        val MIGRATION_73_74 = object : Migration(73, 74) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `reading_progress` ADD COLUMN `unread_reset_revision` INTEGER")
                connection.execSQL(
                    "UPDATE `reading_progress` SET `unread_reset_revision` = `local_revision` " +
                        "WHERE `finished_override` = 2 AND `total_progression` = 0.0",
                )
            }
        }

        /** Keeps every format a catalog offers, and which one the reader prefers per catalog. */
        val MIGRATION_72_73 = object : Migration(72, 73) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `download_formats` TEXT")
                connection.execSQL("ALTER TABLE `remote_server` ADD COLUMN `preferred_format` TEXT")
            }
        }

        /** Reads contributors again, now that their declared names and every role are honoured. */
        val MIGRATION_71_72 = object : Migration(71, 72) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "UPDATE `books` SET `file_metadata_checked` = 0 WHERE `url` IN " +
                        "(SELECT `book_url` FROM `book_metadata` WHERE `source` = 'file' AND `contributors` IS NOT NULL)",
                )
            }
        }

        val MIGRATION_70_71 = object : Migration(70, 71) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `book_metadata` (`book_url` TEXT NOT NULL, `source` TEXT NOT NULL, " +
                        "`subtitle` TEXT, `description` TEXT, `publishers` TEXT, `imprints` TEXT, `published` TEXT, " +
                        "`languages` TEXT, `subjects` TEXT, `contributors` TEXT, `identifiers` TEXT, " +
                        "`page_count` INTEGER, `file_size_bytes` INTEGER, `accessibility` TEXT, " +
                        "PRIMARY KEY(`book_url`, `source`), FOREIGN KEY(`book_url`) REFERENCES `books`(`url`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                connection.execSQL(
                    "ALTER TABLE `books` ADD COLUMN `file_metadata_checked` INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `books` ADD COLUMN `link_generation` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATION_69_70 = object : Migration(69, 70) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE sync_peer_state ADD COLUMN pending_seq INTEGER")
            }
        }

        val MIGRATION_68_69 = object : Migration(68, 69) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS `book_ai_preferences` (`book_url` TEXT NOT NULL, `translation_direction` TEXT NOT NULL, `narration_direction` TEXT NOT NULL, PRIMARY KEY(`book_url`))")
            }
        }

        val MIGRATION_67_68 = object : Migration(67, 68) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE work_alias ADD COLUMN furthest_floor INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL("ALTER TABLE peak_delivery ADD COLUMN sent_op TEXT")
            }
        }

        val MIGRATION_66_67 = object : Migration(66, 67) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `translation_glossary` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`book_url` TEXT NOT NULL, `term` TEXT NOT NULL, `aliases` TEXT NOT NULL, " +
                        "`translation` TEXT NOT NULL, `note` TEXT NOT NULL, `target` TEXT NOT NULL, " +
                        "`enabled` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL)",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_translation_glossary_book_url` ON `translation_glossary` (`book_url`)",
                )
            }
        }

        val MIGRATION_65_66 = object : Migration(65, 66) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN peak_progression REAL")
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN peak_locator TEXT")
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN peak_revision INTEGER")
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN peak_at INTEGER")
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN peak_edition TEXT")
                // Old rows do not prove which device authored the position. Keep
                // the observation, but leave peak_revision null to prevent uploads.
                connection.execSQL("""
                    UPDATE reading_progress SET
                        peak_progression = total_progression,
                        peak_locator = locator_json,
                        peak_at = COALESCE(read_at, updated_at),
                        peak_edition = COALESCE(
                            (SELECT sha256 FROM book_fingerprint
                                WHERE book_fingerprint.book_url = reading_progress.book_url),
                            (SELECT MIN(edition_sha) FROM work_alias
                                WHERE work_alias.book_url = reading_progress.book_url
                                    AND (confirmed = 1 OR confidence = 'high')
                                GROUP BY book_url HAVING COUNT(DISTINCT edition_sha) = 1))
                    WHERE total_progression BETWEEN 0 AND 1
                """.trimIndent())
                connection.execSQL("""
                    CREATE TABLE IF NOT EXISTS furthest_position (
                        peer_id TEXT NOT NULL, work_id TEXT NOT NULL,
                        edition TEXT NOT NULL, origin TEXT NOT NULL,
                        progression REAL NOT NULL, seq INTEGER NOT NULL, payload TEXT NOT NULL,
                        PRIMARY KEY(peer_id, work_id, edition, origin)
                    )
                """.trimIndent())
                connection.execSQL("""
                    CREATE TABLE IF NOT EXISTS peak_delivery (
                        peer_id TEXT NOT NULL, book_url TEXT NOT NULL, work_id TEXT NOT NULL,
                        revision INTEGER NOT NULL, acknowledged INTEGER NOT NULL,
                        PRIMARY KEY(peer_id, book_url, work_id),
                        FOREIGN KEY(book_url) REFERENCES reading_progress(book_url) ON DELETE CASCADE
                    )
                """.trimIndent())
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_peak_delivery_book_url ON peak_delivery(book_url)")
            }
        }
        /** Adds the measured reading speed used for time-left estimates. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE reading_progress ADD COLUMN reading_speed REAL",
                )
            }
        }

        /** Adds the calibre-web account and the remote side of a book. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `calibre_server` (
                        `id` INTEGER NOT NULL,
                        `base_url` TEXT NOT NULL,
                        `username` TEXT NOT NULL,
                        `password_cipher` TEXT NOT NULL,
                        `user_id` INTEGER,
                        `kobo_token` TEXT,
                        `can_download` INTEGER NOT NULL,
                        `added_at` INTEGER NOT NULL,
                        `catalog_synced_at` INTEGER,
                        `position_synced_at` INTEGER,
                        `sync_token` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL("ALTER TABLE books ADD COLUMN local_uri TEXT")
                connection.execSQL("ALTER TABLE books ADD COLUMN remote_uuid TEXT")
                connection.execSQL("ALTER TABLE books ADD COLUMN remote_book_id INTEGER")
                connection.execSQL("ALTER TABLE books ADD COLUMN cover_url TEXT")
                connection.execSQL("ALTER TABLE books ADD COLUMN remote_updated_at INTEGER")
                // Everything already in the library is a file on the device.
                connection.execSQL(
                    "ALTER TABLE books ADD COLUMN download_state TEXT NOT NULL DEFAULT 'DOWNLOADED'",
                )
            }
        }

        /** Remembers which catalog link a book is downloaded from. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN download_href TEXT")
            }
        }

        /** Remembers how a reading position stands with the server. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN status TEXT")
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN synced_at INTEGER")
            }
        }

        /** Adds highlights, notes and bookmarks. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `annotations` (
                        `id` TEXT NOT NULL,
                        `book_id` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `locator_json` TEXT NOT NULL,
                        `text` TEXT,
                        `note` TEXT,
                        `tint` TEXT,
                        `chapter` TEXT,
                        `position` INTEGER,
                        `total_progression` REAL,
                        `created_at` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_annotations_book_id` " +
                        "ON `annotations` (`book_id`)",
                )
            }
        }

        /** Records when a book was downloaded, for sorting by it. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN downloaded_at INTEGER")
            }
        }

        /** Notes the file's timestamp, so a swapped file can be spotted. */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN file_modified_at INTEGER")
            }
        }

        /** Records when a book was marked read. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN finished_at INTEGER")
            }
        }

        /**
         * Puts the Kobo sync token behind the same Keystore key as the
         * password. It is a bearer credential that never expires, so it
         * had no business sitting in the database in the clear.
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(connection: SQLiteConnection) {
                val plain = connection.prepare(
                    "SELECT id, kobo_token FROM calibre_server WHERE kobo_token IS NOT NULL",
                ).use { statement ->
                    buildList {
                        while (statement.step()) {
                            add(statement.getLong(0) to statement.getText(1))
                        }
                    }
                }
                for ((id, token) in plain) {
                    connection.prepare(
                        "UPDATE calibre_server SET kobo_token = ? WHERE id = ?",
                    ).use { statement ->
                        statement.bindText(1, CredentialCipher.encrypt(token))
                        statement.bindLong(2, id)
                        statement.step()
                    }
                }
            }
        }

        /**
         * Gives reading positions what they need to be reconciled with a
         * server without guessing: a revision counter instead of a wall
         * clock, the last state both sides agreed on, and a durable place
         * to land what the server reported before its token moves past it.
         *
         * The backfill treats an already-synced row as agreed at its
         * current position, which is what it is. Rows never synced get no
         * baseline, so the first sync establishes one rather than
         * inventing a disagreement.
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(connection: SQLiteConnection) {
                val added = listOf(
                    "local_revision INTEGER NOT NULL DEFAULT 0",
                    "acked_revision INTEGER NOT NULL DEFAULT 0",
                    "agreed_progression REAL",
                    "agreed_status TEXT",
                    "agreed_account TEXT",
                    "pending_progression REAL",
                    "pending_status TEXT",
                    "pending_updated_at INTEGER",
                    "pending_account TEXT",
                    "owner_account TEXT",
                    "remote_updated_at INTEGER",
                )
                for (column in added) {
                    connection.execSQL("ALTER TABLE reading_progress ADD COLUMN $column")
                }
                // Everything already here counts as one local write. A row
                // the server has confirmed is level; one it has not is a
                // revision behind, which is exactly what dirty means.
                connection.execSQL(
                    """
                    UPDATE reading_progress SET
                        local_revision = 1,
                        acked_revision = CASE WHEN synced_at IS NULL THEN 0 ELSE 1 END,
                        agreed_progression =
                            CASE WHEN synced_at IS NULL THEN NULL ELSE total_progression END,
                        agreed_status = CASE WHEN synced_at IS NULL THEN NULL ELSE status END
                    """.trimIndent(),
                )
            }
        }

        /**
         * Adds the record of a book having been marked read, or put back
         * on the pile, by hand.
         *
         * Only the unambiguous case is filled in: a book marked read while
         * its position is nowhere near the end can only have been said so
         * outright. A book at the end with no mark is left alone, because
         * that is just as likely to be a book finished on another device
         * as one deliberately put back.
         */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE reading_progress " +
                        "ADD COLUMN finished_override INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    """
                    UPDATE reading_progress SET finished_override = 1
                    WHERE COALESCE(total_progression, 0) < 0.97
                      AND book_url IN (
                          SELECT url FROM books WHERE finished_at IS NOT NULL
                      )
                    """.trimIndent(),
                )
            }
        }

        /**
         * Remembers which work each file actually contains, so that a
         * file replaced at the same path can be told apart from the same
         * book downloaded again.
         */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN work_id TEXT")
            }
        }

        /** Lets a book be set apart from the shared reading settings. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS book_typography (
                        book_url TEXT NOT NULL PRIMARY KEY,
                        font TEXT NOT NULL,
                        font_size REAL NOT NULL,
                        line_height REAL,
                        page_margins REAL
                    )
                    """.trimIndent(),
                )
            }
        }

        /** Lets a book be archived without deleting anything. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN archived_at INTEGER")
            }
        }

        /**
         * Makes room for a second kind of server.
         *
         * The account table stops being about calibre-web in particular:
         * it gains the kind of server it describes, somewhere to keep an
         * API key, and a place for an account id that is not a number.
         * The login and password become optional, because Komga does not
         * use either.
         *
         * Everything already stored is a calibre-web account, and is
         * carried over saying so, down to the user id being copied into
         * the new text column as well as staying where it was. That
         * matters more than it looks: `accountKey` is built from the
         * user id and is already written into `owner_account` on every
         * row that has ever synced, so a value that came out differently
         * here would make the reader's own reading look like somebody
         * else's.
         */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `remote_server` (
                        `id` INTEGER NOT NULL,
                        `kind` TEXT NOT NULL,
                        `base_url` TEXT NOT NULL,
                        `username` TEXT,
                        `password_cipher` TEXT,
                        `api_key_cipher` TEXT,
                        `account_id` TEXT,
                        `user_id` INTEGER,
                        `kobo_token` TEXT,
                        `can_download` INTEGER NOT NULL,
                        `added_at` INTEGER NOT NULL,
                        `catalog_synced_at` INTEGER,
                        `position_synced_at` INTEGER,
                        `sync_token` TEXT,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    INSERT INTO remote_server (
                        id, kind, base_url, username, password_cipher, api_key_cipher,
                        account_id, user_id, kobo_token, can_download, added_at,
                        catalog_synced_at, position_synced_at, sync_token
                    )
                    SELECT id, 'CALIBRE', base_url, username, password_cipher, NULL,
                           CAST(user_id AS TEXT), user_id, kobo_token, can_download, added_at,
                           catalog_synced_at, position_synced_at, sync_token
                    FROM calibre_server
                    """.trimIndent(),
                )
                connection.execSQL("DROP TABLE calibre_server")
                // What Komga counts as the length of a book. Needed to
                // put a position back when a locator will not go.
                connection.execSQL("ALTER TABLE books ADD COLUMN remote_page_count INTEGER")
            }
        }

        /**
         * Adds the record of time actually spent reading.
         *
         * Nothing is backfilled. Positions say where a reader got to,
         * never how long it took them, and inventing durations from the
         * one timestamp there is would put a number on the screen that
         * nobody's reading ever produced.
         */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reading_sessions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `book_url` TEXT NOT NULL,
                        `started_at` INTEGER NOT NULL,
                        `ended_at` INTEGER,
                        `last_checkpoint_at` INTEGER NOT NULL,
                        `duration_ms` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reading_sessions_book_url` " +
                        "ON `reading_sessions` (`book_url`)",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_reading_sessions_started_at` " +
                        "ON `reading_sessions` (`started_at`)",
                )
            }
        }

        /**
         * Gives every sync partner its own copy of what it has agreed
         * with this device.
         *
         * One server meant one baseline, and `reading_progress` held it.
         * A dedicated sync server can now run alongside the catalog
         * server, and a baseline is a fact about a pair: sharing one
         * between two partners would have each quietly overwrite the
         * other's idea of what was settled.
         *
         * What is already agreed is carried across rather than
         * rediscovered — starting the connected account from nothing
         * would make every book look as though both sides had moved, and
         * ask about a conflict that does not exist. The old columns stay
         * where they are for now: they are still what the calibre-web
         * and Komga paths read, and copying rather than moving means a
         * release can be rolled back without taking anybody's place in a
         * book with it.
         */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_peer_state` (
                        `book_url` TEXT NOT NULL,
                        `peer_id` TEXT NOT NULL,
                        `acked_revision` INTEGER NOT NULL DEFAULT 0,
                        `agreed_progression` REAL,
                        `agreed_status` TEXT,
                        `pending_progression` REAL,
                        `pending_status` TEXT,
                        `pending_updated_at` INTEGER,
                        `has_pending` INTEGER NOT NULL DEFAULT 0,
                        `remote_updated_at` INTEGER,
                        `synced_at` INTEGER,
                        PRIMARY KEY(`book_url`, `peer_id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_peer_state_peer_id` " +
                        "ON `sync_peer_state` (`peer_id`)",
                )
                // A book only has a partner if some account is named on
                // it. The pending state is attributed to the account that
                // reported it, which may not be the one the baseline was
                // agreed with, so the two are carried across separately.
                connection.execSQL(
                    """
                    INSERT INTO sync_peer_state (
                        book_url, peer_id, acked_revision,
                        agreed_progression, agreed_status,
                        pending_progression, pending_status, pending_updated_at,
                        has_pending, remote_updated_at, synced_at
                    )
                    SELECT book_url,
                           COALESCE(owner_account, agreed_account),
                           acked_revision,
                           agreed_progression,
                           agreed_status,
                           CASE WHEN pending_account IS NOT NULL
                                     AND pending_account = COALESCE(owner_account, agreed_account)
                                THEN pending_progression END,
                           CASE WHEN pending_account IS NOT NULL
                                     AND pending_account = COALESCE(owner_account, agreed_account)
                                THEN pending_status END,
                           CASE WHEN pending_account IS NOT NULL
                                     AND pending_account = COALESCE(owner_account, agreed_account)
                                THEN pending_updated_at END,
                           CASE WHEN pending_account IS NOT NULL
                                     AND pending_account = COALESCE(owner_account, agreed_account)
                                THEN 1 ELSE 0 END,
                           remote_updated_at,
                           synced_at
                    FROM reading_progress
                    WHERE COALESCE(owner_account, agreed_account) IS NOT NULL
                    """.trimIndent(),
                )
                // A partner that reported something about a book this
                // device has never agreed with anyone about is still a
                // partner, and its report is the whole reason the row
                // needs to exist.
                connection.execSQL(
                    """
                    INSERT OR IGNORE INTO sync_peer_state (
                        book_url, peer_id, acked_revision,
                        agreed_progression, agreed_status,
                        pending_progression, pending_status, pending_updated_at,
                        has_pending, remote_updated_at, synced_at
                    )
                    SELECT book_url, pending_account, acked_revision,
                           NULL, NULL,
                           pending_progression, pending_status, pending_updated_at,
                           1, remote_updated_at, synced_at
                    FROM reading_progress
                    WHERE pending_account IS NOT NULL
                    """.trimIndent(),
                )
            }
        }

        /**
         * Adds the dedicated sync server.
         *
         * Its own table rather than another `remote_server` row: it holds
         * no books, it is connected to as well as a catalog server rather
         * than instead of one, and it is the only partner a book that
         * never came from a server can have.
         */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_account` (
                        `id` INTEGER NOT NULL,
                        `base_url` TEXT NOT NULL,
                        `username` TEXT NOT NULL,
                        `token_cipher` TEXT NOT NULL,
                        `insights_token_cipher` TEXT,
                        `device_name` TEXT NOT NULL,
                        `cursor_seq` INTEGER NOT NULL DEFAULT 0,
                        `added_at` INTEGER NOT NULL,
                        `synced_at` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_fingerprint` (
                        `book_url` TEXT NOT NULL,
                        `sha256` TEXT NOT NULL,
                        `partial_md5` TEXT NOT NULL,
                        `file_size` INTEGER NOT NULL,
                        `file_modified_at` INTEGER,
                        `computed_at` INTEGER NOT NULL,
                        PRIMARY KEY(`book_url`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `work_alias` (
                        `book_url` TEXT NOT NULL,
                        `peer_id` TEXT NOT NULL,
                        `work_id` TEXT NOT NULL,
                        `confidence` TEXT NOT NULL,
                        `confirmed` INTEGER NOT NULL DEFAULT 0,
                        `edition_sha` TEXT,
                        `resolved_at` INTEGER NOT NULL,
                        PRIMARY KEY(`book_url`, `peer_id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `work_ambiguity` (
                        `book_url` TEXT NOT NULL,
                        `peer_id` TEXT NOT NULL,
                        `work_ids` TEXT NOT NULL,
                        `noticed_at` INTEGER NOT NULL,
                        PRIMARY KEY(`book_url`, `peer_id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `sync_account` ADD COLUMN `device_id` TEXT")
                connection.execSQL(
                    "ALTER TABLE `sync_account` ADD COLUMN `device_key` TEXT NOT NULL DEFAULT ''",
                )
            }
        }

        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `reading_sessions` ADD COLUMN `start_progression` REAL",
                )
                connection.execSQL(
                    "ALTER TABLE `reading_sessions` ADD COLUMN `end_progression` REAL",
                )
                connection.execSQL(
                    "ALTER TABLE `reading_sessions` ADD COLUMN `uploaded_at` INTEGER",
                )
            }
        }

        /**
         * Remembers which books have been asked where they stand.
         *
         * Deliberately starts everybody at no: the one-off question was
         * only ever asked for books named by a fresh resolve, so a book
         * whose doubtful match was confirmed by hand never got it, and
         * whatever the other device read beforehand sits behind the
         * cursor. Asking once more per book is cheap and budgeted, and
         * it is what heals those books.
         */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `work_alias` ADD COLUMN `seeded` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `work_alias` ADD COLUMN `source_sent` INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** Adds resumable v2 reading-pace evidence without trusting v1 speed. */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `reading_progress` " +
                        "ADD COLUMN `reading_seconds_per_position` REAL",
                )
                connection.execSQL(
                    "ALTER TABLE `reading_progress` " +
                        "ADD COLUMN `reading_pace_samples` INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `reading_progress` " +
                        "ADD COLUMN `reading_pace_elapsed_ms` INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `reading_progress` " +
                        "ADD COLUMN `reading_pace_evidence` REAL NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * Adds where a book sits in its series.
         *
         * `series_checked` starts at 0 for every existing row, including
         * ones that will turn out to have no series at all: it records
         * that the file has been looked at, not that a series was found,
         * which is what stops a standalone book being reopened on every
         * launch for ever.
         */
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `series_name` TEXT")
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `series_index` REAL")
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `file_series_name` TEXT")
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `file_series_index` REAL")
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `series_id` TEXT")
                connection.execSQL(
                    "ALTER TABLE `books` ADD COLUMN `series_checked` INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_books_series_name` " +
                        "ON `books` (`series_name`)",
                )
                connection.execSQL(
                    "CREATE TABLE IF NOT EXISTS `series_extra` (" +
                        "`series_id` TEXT NOT NULL, " +
                        "`summary` TEXT, " +
                        "`status` TEXT, " +
                        "`total_book_count` INTEGER, " +
                        "`fetched_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`series_id`))",
                )
            }
        }

        /**
         * Adds the reader's own filing of a book into a series.
         *
         * `catalog_series_name` arrives empty and stays empty until the
         * next catalog walk fills it in. Nothing reads it before then
         * except the undo, which falls back to what the file said —
         * which is what an un-refreshed library has anyway.
         *
         * Every column is added only if it is not already there, and
         * that includes two that version 26 was supposed to have. 26 was
         * never released, and it was not one shape: devices carrying a
         * build from the middle of the series work have a `books` table
         * without `file_series_name`. Room only checks the columns when
         * the version moves, so those devices ran happily until this
         * migration and would then have failed the check on the way out
         * of it, for a column this migration never touched. Repairing
         * what we find is the only way past that, and it costs one
         * PRAGMA on an upgrade that happens once.
         */
        val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(connection: SQLiteConnection) {
                val existing = connection.columnsOf("books")
                fun add(name: String, type: String) {
                    if (name !in existing) {
                        connection.execSQL("ALTER TABLE `books` ADD COLUMN `$name` $type")
                    }
                }
                add("file_series_name", "TEXT")
                add("file_series_index", "REAL")
                add("catalog_series_name", "TEXT")
                add("catalog_series_index", "REAL")
                add("user_series_name", "TEXT")
                add("user_series_index", "REAL")
                add("series_override", "INTEGER NOT NULL DEFAULT 0")
                if ("file_series_name" !in existing) {
                    // A book with no server behind it was only ever
                    // described by its own file, so what it says now is
                    // what the file said. Recovering it matters because
                    // it is what a book falls back to when the reader
                    // undoes their own filing.
                    connection.execSQL(
                        "UPDATE `books` SET `file_series_name` = `series_name`, " +
                            "`file_series_index` = `series_index` " +
                            "WHERE `remote_uuid` IS NULL",
                    )
                }
            }
        }

        /**
         * Splits the series override in two, so a book can be moved
         * within a series without freezing the series' name.
         *
         * The old `series_override` is kept and narrowed to mean the
         * name; only `series_index_override` is added. Rewriting it into
         * two new columns would mean dropping the old one, and
         * `ALTER TABLE … DROP COLUMN` wants SQLite 3.35 — this app runs
         * from API 26, where most devices cannot, and the alternative is
         * rebuilding `books` with its indices and its data.
         *
         * Version 27 is unreleased and 26→27 was itself a repair, so the
         * column guard runs again over everything canonical v27 owes
         * before anything else happens.
         */
        val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(connection: SQLiteConnection) {
                val existing = connection.columnsOf("books")
                fun add(name: String, type: String) {
                    if (name !in existing) {
                        connection.execSQL("ALTER TABLE `books` ADD COLUMN `$name` $type")
                    }
                }
                add("file_series_name", "TEXT")
                add("file_series_index", "REAL")
                add("catalog_series_name", "TEXT")
                add("catalog_series_index", "REAL")
                add("user_series_name", "TEXT")
                add("user_series_index", "REAL")
                add("series_override", "INTEGER NOT NULL DEFAULT 0")
                add("series_index_override", "INTEGER NOT NULL DEFAULT 0")

                if ("file_series_name" !in existing) {
                    // As in 26→27: a book with no server behind it was
                    // only ever described by its own file. Skipped on a
                    // row filed by hand, where `series_name` holds the
                    // reader's answer and copying it here would forge a
                    // provenance the file never gave — after which the
                    // refresh would find its own value already in place
                    // and agree with itself forever.
                    connection.execSQL(
                        "UPDATE `books` SET `file_series_name` = `series_name`, " +
                            "`file_series_index` = `series_index` " +
                            "WHERE `remote_uuid` IS NULL AND `series_override` = 0",
                    )
                }

                // `catalog_series_*` is deliberately not recovered.
                // `remote_uuid` says the book came from a server, not
                // that the server is where its series came from: the
                // merge falls back field by field, so a linked book can
                // carry a name the catalog gave beside an index the file
                // gave, or a series the catalog never mentioned. A wrong
                // value here is worse than an empty one, because the
                // merge will trust it. The next refresh knows.

                if ("series_index_override" !in existing) {
                    // Filing a book by hand has always set its number
                    // too, so every existing override is an index
                    // override as well. Only on the way in: a device
                    // that already carries the column has been through
                    // an earlier build of this migration and may hold
                    // index-only overrides this would flatten.
                    connection.execSQL(
                        "UPDATE `books` SET `series_index_override` = `series_override`",
                    )
                }
            }
        }

        /**
         * liseur-sync becomes a book server: the standalone sync-only
         * account folds into `remote_server` as a new kind, and its
         * table goes away.
         *
         * A device that had only the sync account ends up with it as the
         * connected server, cursor and per-book agreements carried over
         * under the same peer key. A device that also had a catalog
         * server connected keeps that server — the connected account is
         * never silently changed — and the sync account's leftover
         * agreements go with it, as they do whenever a peer is removed.
         */
        val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `liseur_token_cipher` TEXT",
                )
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `sync_cursor_seq` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )

                val promoted = run {
                    val statement = connection.prepare(
                        """
                        INSERT INTO `remote_server` (
                            `id`, `kind`, `base_url`, `username`,
                            `password_cipher`, `api_key_cipher`, `account_id`,
                            `user_id`, `kobo_token`, `can_download`, `added_at`,
                            `catalog_synced_at`, `position_synced_at`, `sync_token`,
                            `liseur_token_cipher`, `sync_cursor_seq`
                        )
                        SELECT 1, 'LISEUR_SYNC', s.`base_url`, s.`username`,
                            NULL, NULL, s.`device_id`,
                            NULL, NULL, 0, s.`added_at`,
                            NULL, s.`synced_at`, NULL,
                            s.`token_cipher`, s.`cursor_seq`
                        FROM `sync_account` s
                        WHERE NOT EXISTS (SELECT 1 FROM `remote_server`)
                        """.trimIndent(),
                    )
                    try {
                        statement.step()
                        // sqlite3_changes() is the only count available
                        // through this API; the insert touches at most
                        // one row, so nonzero means the sync account was
                        // promoted.
                        connection.prepare("SELECT changes()").use { it.step(); it.getLong(0) > 0 }
                    } finally {
                        statement.close()
                    }
                }

                if (promoted) {
                    // The peer key joins the peer's own spelling, so
                    // existing rows move to it rather than being
                    // relearned. A token pasted in by hand never told us
                    // its device id; those accounts keep the login-based
                    // spelling, which `RemoteServer.accountKey`
                    // reproduces for a null `account_id`.
                    val oldKey =
                        "(SELECT 'liseursync|' || s.`base_url` || '|' || s.`username` " +
                            "FROM `sync_account` s)"
                    val newKey =
                        "(SELECT 'liseursync|' || s.`base_url` || '|' || s.`device_id` " +
                            "FROM `sync_account` s)"
                    val hasDeviceId =
                        "(SELECT s.`device_id` FROM `sync_account` s) IS NOT NULL"
                    for (table in listOf("sync_peer_state", "work_alias", "work_ambiguity")) {
                        connection.execSQL(
                            "UPDATE `$table` SET `peer_id` = $newKey " +
                                "WHERE `peer_id` = $oldKey AND $hasDeviceId",
                        )
                    }
                } else {
                    // A catalog server stayed connected; the sync
                    // account being dropped takes its agreements with
                    // it, exactly as a disconnect would.
                    val oldKey =
                        "(SELECT 'liseursync|' || s.`base_url` || '|' || s.`username` " +
                            "FROM `sync_account` s)"
                    for (table in listOf("sync_peer_state", "work_alias", "work_ambiguity")) {
                        connection.execSQL(
                            "DELETE FROM `$table` WHERE `peer_id` = $oldKey",
                        )
                    }
                }

                connection.execSQL("DROP TABLE `sync_account`")
            }
        }

        /**
         * Room for liseur-sync's stable account id (ADR-0016 follow-up):
         * what tells "same account, rotated token" apart from "another
         * person signed in" once the server reports it.
         */
        val MIGRATION_29_30 = object : Migration(29, 30) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `liseur_account_id` TEXT",
                )
            }
        }

        /**
         * Caches liseur-sync series-claim metadata beside the local
         * override, so offline edits and catalog refreshes can reconcile
         * instead of racing two separate answers on screen.
         */
        val MIGRATION_30_31 = object : Migration(30, 31) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `catalog_folder_id` TEXT")
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `catalog_series_source` TEXT")
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `user_series_updated_at` INTEGER")
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `can_manage_library` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `can_admin` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * Lets a single book keep the screen awake, or let it sleep,
         * against whatever the app-wide setting says.
         */
        val MIGRATION_31_32 = object : Migration(31, 32) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_screen` (
                        `book_url` TEXT NOT NULL,
                        `keep_screen_on` INTEGER NOT NULL,
                        PRIMARY KEY(`book_url`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /** Makes existing manual series choices retry safely instead of letting a pull replace them. */
        val MIGRATION_32_33 = object : Migration(32, 33) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `books` ADD COLUMN `series_claim_pending` INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `books` ADD COLUMN `series_claim_reset` INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `books` ADD COLUMN `personal_series_updated_at` INTEGER",
                )
                // Version 32 has no acknowledgement state. A timestamp means the reader made
                // a local claim, so preserve it as a set claim rather than risk deleting it.
                connection.execSQL(
                    "UPDATE `books` SET `series_claim_pending` = 1 " +
                        "WHERE `user_series_updated_at` IS NOT NULL",
                )
            }
        }

        /**
         * Lets a single book be read by scrolling, or by turning pages,
         * against whatever the app-wide setting says.
         */
        val MIGRATION_33_34 = object : Migration(33, 34) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_reading_mode` (
                        `book_url` TEXT NOT NULL,
                        `scroll` INTEGER NOT NULL,
                        PRIMARY KEY(`book_url`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * Records whether the connected account may add a book to the
         * server's library (ADR-0023). Off for every existing row: an
         * account that has the permission learns so the next time it
         * talks to the server, and offering the action on a guess would
         * mean offering one that fails.
         */
        val MIGRATION_34_35 = object : Migration(34, 35) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `can_upload` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * Records whether the connected account may delete a book from
         * the server's library (ADR-0025). Off for every existing row,
         * and unlike [MIGRATION_34_35] it stays off until the reader
         * signs in again: a token minted before the scope existed does
         * not carry it, and the app cannot widen one without the
         * account password it never keeps.
         */
        val MIGRATION_35_36 = object : Migration(35, 36) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `can_delete` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * Records how big the server says each book's file is, so that a
         * bulk download can price itself before it starts. Null for
         * every existing row; the next catalog refresh fills in what the
         * server is willing to say.
         */
        val MIGRATION_36_37 = object : Migration(36, 37) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE `books` ADD COLUMN `size_bytes` INTEGER")
            }
        }

        /** Keeps each pending progression paired with the locator that supplied it. */
        /**
         * Records how much of a sitting was reading rather than the
         * book being left open.
         *
         * Rows already in the table keep a null, which is what makes
         * this safe rather than merely additive: a session id is derived
         * from its contents, and a sitting that reached the server
         * before this column existed must be re-sent byte for byte or
         * the server sees the same id with a different payload and
         * refuses the whole batch it arrived in. Null means the old
         * spelling; only sittings recorded from here on carry the
         * measurement.
         */
        /**
         * Annotation sync (liseur-sync ADR-0028).
         *
         * `annotations.updated_at` holds epoch **microseconds**, not
         * millis: microseconds are the precision the server compares
         * `client_ts` at, and a stamp the local column cannot hold
         * exactly would make every synced annotation look edited the
         * moment it arrived. Existing rows take their creation time,
         * because a stamp that changes on every push is a stamp that
         * makes every retry a new payload.
         */
        /**
         * Where a book that a finished catalog walk did not find is
         * noted, so that absence can be seen twice before it is
         * believed. Existing rows start unmarked: nothing has been
         * missed yet, and pruning on the strength of an assumption is
         * the very thing this column exists to stop.
         */
        val MIGRATION_40_41 = object : Migration(40, 41) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `books` ADD COLUMN `catalog_missing_since` INTEGER",
                )
            }
        }

        /** Adds the kosync partner (ADR-0014). */
        val MIGRATION_41_42 = object : Migration(41, 42) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `kosync_peer` (
                        `id` INTEGER NOT NULL,
                        `base_url` TEXT NOT NULL,
                        `username` TEXT NOT NULL,
                        `key_cipher` TEXT NOT NULL,
                        `added_at` INTEGER NOT NULL,
                        `position_synced_at` INTEGER,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * Gives a connection a catalog address of its own, so that
         * having no catalog can be said rather than inferred (ADR-0015).
         *
         * Backfilled from `base_url` rather than left null. Every
         * account already on a phone catalogs from its base URL, and a
         * null would tell each of them it has no catalog at all — their
         * libraries would simply stop refreshing on upgrade.
         */
        val MIGRATION_42_43 = object : Migration(42, 43) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `catalog_url` TEXT",
                )
                connection.execSQL(
                    "UPDATE `remote_server` SET `catalog_url` = `base_url`",
                )
            }
        }

        /**
         * Remembers that a server would not take a book (ADR pending).
         *
         * Nothing is backfilled: before this table there was nowhere to
         * record a refusal, so every phone starts with none and the
         * first refusal after the upgrade is the first one written. The
         * cascade is what keeps a deleted book from leaving a row behind
         * for a later import of the same file to trip over.
         */
        val MIGRATION_43_44 = object : Migration(43, 44) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `upload_refusal` (
                        `book_url` TEXT NOT NULL,
                        `account_key` TEXT NOT NULL,
                        `refused_at` INTEGER NOT NULL,
                        `kind` TEXT NOT NULL,
                        `reason` TEXT,
                        `content_sha256` TEXT,
                        `seen_at` INTEGER,
                        PRIMARY KEY(`book_url`, `account_key`),
                        FOREIGN KEY(`book_url`) REFERENCES `books`(`url`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS " +
                        "`index_upload_refusal_account_key_seen_at` " +
                        "ON `upload_refusal` (`account_key`, `seen_at`)",
                )
            }
        }

        /**
         * Records whether the connected token may ask for reading
         * statistics (ADR-0021). Off for every existing row, and for the
         * same reason as [MIGRATION_35_36]: a token minted before the
         * scope existed does not carry it, and the app cannot widen one
         * without an account password it never keeps. The next
         * introspection corrects a token that does hold it.
         */
        val MIGRATION_44_45 = object : Migration(44, 45) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `can_read_insights` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        val MIGRATION_39_40 = object : Migration(39, 40) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `annotations` ADD COLUMN `updated_at` INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "UPDATE `annotations` SET `updated_at` = `created_at` * 1000",
                )
                connection.execSQL(
                    "ALTER TABLE `remote_server` ADD COLUMN `annotation_cursor_seq` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE `work_alias` ADD COLUMN `annotations_reconciled_at` " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `annotation_sync` (
                        `id` TEXT NOT NULL,
                        `peer_id` TEXT NOT NULL,
                        `book_id` TEXT NOT NULL,
                        `work_id` TEXT NOT NULL,
                        `rev` INTEGER NOT NULL,
                        `seq` INTEGER NOT NULL,
                        `acked_fingerprint` TEXT,
                        `pending_kind` TEXT,
                        `pending_json` TEXT,
                        `pending_rev` INTEGER NOT NULL,
                        `pending_fingerprint` TEXT,
                        `rejected_fingerprint` TEXT,
                        `retry_not_before` INTEGER NOT NULL,
                        PRIMARY KEY(`id`, `peer_id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_annotation_sync_book_id` " +
                        "ON `annotation_sync` (`book_id`)",
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_annotation_sync_work_id` " +
                        "ON `annotation_sync` (`work_id`)",
                )
            }
        }

        val MIGRATION_38_39 = object : Migration(38, 39) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `reading_sessions` ADD COLUMN `idle_ms` INTEGER",
                )
            }
        }

        val MIGRATION_37_38 = object : Migration(37, 38) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `reading_progress` ADD COLUMN `pending_locator_json` TEXT",
                )
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `pending_locator_json` TEXT",
                )
                connection.execSQL(
                    "ALTER TABLE `sync_peer_state` ADD COLUMN `pending_edition_sha` TEXT",
                )
            }
        }

        /**
         * Remembers a book taken off the shelf whose file was kept.
         *
         * Without this the only way to be rid of a duplicate entry was
         * to delete the book itself (issue #147), because anything left
         * in a watched folder comes back on the next scan.
         */
        val MIGRATION_45_46 = object : Migration(45, 46) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN hidden_at INTEGER")
            }
        }

        /**
         * Adds the record of sittings one server refused by name, so a
         * refused batch sets aside the one sitting it was about instead
         * of marking the whole batch as sent.
         */
        val MIGRATION_46_47 = object : Migration(46, 47) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `session_refusal` (
                        `peer_id` TEXT NOT NULL,
                        `session_id` INTEGER NOT NULL,
                        `wire_session_id` TEXT NOT NULL,
                        `code` TEXT,
                        `refused_at` INTEGER NOT NULL,
                        PRIMARY KEY(`peer_id`, `session_id`),
                        FOREIGN KEY(`session_id`) REFERENCES `reading_sessions`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_session_refusal_session_id` " +
                        "ON `session_refusal` (`session_id`)",
                )
            }
        }

        val MIGRATION_47_48 = object : Migration(47, 48) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE reading_sessions ADD COLUMN legacy_evidence_unknown INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL("UPDATE reading_sessions SET legacy_evidence_unknown = 1")
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS session_transmission (
                        peer_id TEXT NOT NULL,
                        session_id INTEGER NOT NULL,
                        device_id TEXT NOT NULL,
                        payload TEXT NOT NULL,
                        PRIMARY KEY(peer_id, session_id),
                        FOREIGN KEY(session_id) REFERENCES reading_sessions(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_session_transmission_session_id ON session_transmission(session_id)",
                )
            }
        }

        /**
         * Tells the moment a book was read from the moment this device
         * heard about it.
         *
         * `updated_at` still means what it always did — when this device
         * last wrote the row — but the shelf used to order by it, and a
         * pull writes it with the local clock. So importing a year of
         * reading from another phone filed every book as read just now,
         * and the next batch to arrive shuffled them all again.
         *
         * The backfill can tell the two apart because both pull paths
         * set `synced_at` and `updated_at` to the same instant in one
         * statement, while a page turn here moves only `updated_at` and
         * an acknowledgement moves only `synced_at`. Equality therefore
         * holds exactly for a row whose position last came from a pull,
         * which is the row carrying an import timestamp. Anything else
         * keeps a null `read_at` and falls back to `updated_at`, which
         * for those rows is the truth already.
         *
         * Deliberately conservative: it repairs only what it can prove.
         * Two kinds of pulled row are left alone rather than guessed at,
         * because the evidence for them is gone.
         *
         * `retireAccountState` clears `synced_at` on every row when an
         * account is dropped, so a device that has switched accounts has
         * no equality left to test and keeps the shelf it has. And
         * `setStatusOnly` — someone marking a book read elsewhere
         * without opening it — moves `remote_updated_at` past
         * `updated_at` without touching the position, which the
         * `remote_updated_at <= updated_at` guard then rejects. Filing
         * such a row under the time somebody pressed a button is worse
         * than leaving it where it is.
         *
         * Both cases keep exactly today's behaviour, and both correct
         * themselves the next time the book is read or its position
         * pulled again. The alternative is inventing a reading time out
         * of a timestamp that does not record one.
         */
        val MIGRATION_48_49 = object : Migration(48, 49) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE reading_progress ADD COLUMN read_at INTEGER")
                connection.execSQL(
                    """
                    UPDATE reading_progress
                    SET read_at = remote_updated_at
                    WHERE remote_updated_at IS NOT NULL
                      AND remote_updated_at > 0
                      AND remote_updated_at <= updated_at
                      AND synced_at IS NOT NULL
                      AND synced_at = updated_at
                    """.trimIndent(),
                )
            }
        }

        /**
         * Separates a note body's own dates from the mark-wide sync stamp.
         *
         * Existing rows cannot say whether `updated_at` moved because the
         * reader edited the note, recoloured the mark, or a peer changed
         * another field. Keeping only the note creation date avoids showing
         * old false "Edited" stamps as fact.
         */
        val MIGRATION_49_50 = object : Migration(49, 50) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE annotations ADD COLUMN note_created_at INTEGER")
                connection.execSQL("ALTER TABLE annotations ADD COLUMN note_updated_at INTEGER")
                connection.execSQL(
                    """
                    UPDATE annotations
                    SET note_created_at = created_at
                    WHERE note IS NOT NULL AND TRIM(note) != ''
                    """.trimIndent(),
                )
            }
        }

        /**
         * Remembers how many books a starter shelf was asked for.
         *
         * Null on every existing row, and deliberately so. The card
         * that asks the question arrives in this same version, so no
         * row that predates it was ever made by one: a Custom catalog
         * on a version 50 database was typed into the Book server form
         * by hand and has never been capped. Backfilling a number from
         * an address would cap it now, and — because a capped walk
         * reports the shelf whole — reconcile everything past the cap
         * as deleted on the refresh after that.
         *
         * A size is written down only when the free-books card makes
         * the connection.
         */
        val MIGRATION_50_51 = object : Migration(50, 51) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE remote_server ADD COLUMN shelf_limit INTEGER")
            }
        }

        /**
         * Retires the dedicated Grimmory connection before its server kind
         * disappears from the app.
         *
         * The Komga compatibility API and Grimmory's OPDS catalog issue
         * different book identities, so changing the kind in place would
         * duplicate the shelf and risk attaching reading state to the wrong
         * entry. Remote-only identities and their local state leave because
         * this app can never discover those identities again. Downloaded books
         * keep their stable URL and reading data but lose the server link, and
         * the separately configured KOReader peer remains available for a
         * later Custom connection.
         */
        val MIGRATION_51_52 = object : Migration(51, 52) {
            override fun migrate(connection: SQLiteConnection) {
                val grimmory = connection.prepare(
                    """
                    SELECT base_url, username, COALESCE(account_id, '-1')
                    FROM remote_server
                    WHERE kind = 'GRIMMORY'
                    """.trimIndent(),
                ).use { statement ->
                    if (!statement.step()) {
                        null
                    } else {
                        Triple(
                            statement.getText(0),
                            statement.getText(1),
                            statement.getText(2),
                        )
                    }
                } ?: return

                val remoteOnly =
                    "SELECT url FROM books WHERE remote_uuid IS NOT NULL AND local_uri IS NULL"
                connection.execSQL(
                    "DELETE FROM reading_progress WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM reading_sessions WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM sync_peer_state WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM book_fingerprint WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM work_alias WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM work_ambiguity WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM book_typography WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM book_screen WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL(
                    "DELETE FROM book_reading_mode WHERE book_url IN ($remoteOnly)",
                )
                connection.execSQL("DELETE FROM books WHERE url IN ($remoteOnly)")

                connection.execSQL(
                    """
                    UPDATE books SET
                        -- Keep the old id on downloaded rows until the
                        -- first Custom OPDS refresh can replace it with
                        -- the catalog's namespaced identity.
                        remote_uuid = CASE
                            WHEN local_uri IS NOT NULL THEN remote_uuid
                            ELSE NULL
                        END,
                        remote_book_id = NULL,
                        cover_url = NULL,
                        download_href = NULL,
                        remote_updated_at = NULL,
                        remote_page_count = NULL,
                        catalog_series_name = NULL,
                        catalog_series_index = NULL,
                        catalog_folder_id = NULL,
                        catalog_series_source = NULL,
                        catalog_missing_since = NULL,
                        series_name = CASE
                            WHEN series_override = 1 THEN user_series_name
                            ELSE file_series_name
                        END,
                        series_index = CASE
                            WHEN series_override = 1 THEN CASE
                                WHEN user_series_name IS NOT NULL
                                     AND series_index_override = 1
                                    THEN user_series_index
                                ELSE NULL
                            END
                            WHEN file_series_name IS NULL THEN NULL
                            WHEN series_index_override = 1 THEN user_series_index
                            ELSE file_series_index
                        END,
                        series_id = NULL
                    WHERE remote_uuid IS NOT NULL
                    """.trimIndent(),
                )
                connection.execSQL("DELETE FROM series_extra")

                val accountKey =
                    "grimmory|${grimmory.first}|${grimmory.second}|${grimmory.third}"
                connection.prepare(
                    "DELETE FROM upload_refusal WHERE account_key = ?",
                ).use { statement ->
                    statement.bindText(1, accountKey)
                    statement.step()
                }
                connection.execSQL(
                    """
                    UPDATE remote_server
                    SET kind = 'CUSTOM',
                        base_url = RTRIM(base_url, '/') || '/api/v1/opds',
                        catalog_url = RTRIM(base_url, '/') || '/api/v1/opds'
                    WHERE kind = 'GRIMMORY'
                    """.trimIndent(),
                )
            }
        }

        /** Stores where a Gutenberg starter shelf can resume loading more books. */
        val MIGRATION_52_53 = object : Migration(52, 53) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `starter_catalog_progress` (
                        `account_key` TEXT NOT NULL,
                        `catalog_url` TEXT NOT NULL,
                        `queue_json` TEXT NOT NULL,
                        `seen_json` TEXT NOT NULL,
                        `exhausted` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`account_key`, `catalog_url`)
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * Gives a BookOrbit account a renewable session and remembers
         * which file each of its books is read as.
         *
         * The session columns are the first kind whose credential
         * expires and rotates, so both halves of it are stored: the
         * access token that a synchronous path can hand out, the refresh
         * token that survives a restart, and an epoch that says which
         * published connection they belong to. A row that predates this
         * migration has no BookOrbit account (the kind string was added
         * in the same release), so the defaults are honest.
         */
        val MIGRATION_53_54 = object : Migration(53, 54) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE remote_server ADD COLUMN orbit_access_cipher TEXT")
                connection.execSQL("ALTER TABLE remote_server ADD COLUMN orbit_refresh_cipher TEXT")
                connection.execSQL(
                    "ALTER TABLE remote_server ADD COLUMN orbit_access_expires INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL("ALTER TABLE remote_server ADD COLUMN orbit_session_id INTEGER")
                connection.execSQL(
                    "ALTER TABLE remote_server ADD COLUMN orbit_epoch INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_orbit_binding` (
                        `account_key` TEXT NOT NULL,
                        `book_url` TEXT NOT NULL,
                        `book_id` INTEGER NOT NULL,
                        `file_id` INTEGER,
                        `file_format` TEXT,
                        `file_size` INTEGER,
                        `file_name` TEXT,
                        `revision` INTEGER NOT NULL DEFAULT 0,
                        `state` TEXT NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`account_key`, `book_url`)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_54_55 = object : Migration(54, 55) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_orbit_cfi` (
                        `account_key` TEXT NOT NULL,
                        `book_url` TEXT NOT NULL,
                        `book_id` INTEGER NOT NULL,
                        `file_id` INTEGER NOT NULL,
                        `binding_revision` INTEGER NOT NULL,
                        `raw_cfi` TEXT NOT NULL,
                        PRIMARY KEY(`account_key`, `book_url`),
                        FOREIGN KEY(`account_key`, `book_url`)
                            REFERENCES `book_orbit_binding`(`account_key`, `book_url`)
                            ON UPDATE CASCADE ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_55_56 = object : Migration(55, 56) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_orbit_local_cfi` (
                        `account_key` TEXT NOT NULL,
                        `book_url` TEXT NOT NULL,
                        `book_id` INTEGER NOT NULL,
                        `file_id` INTEGER NOT NULL,
                        `binding_revision` INTEGER NOT NULL,
                        `local_revision` INTEGER NOT NULL,
                        `locator_json` TEXT NOT NULL,
                        `raw_cfi` TEXT NOT NULL,
                        PRIMARY KEY(`account_key`, `book_url`),
                        FOREIGN KEY(`account_key`, `book_url`)
                            REFERENCES `book_orbit_binding`(`account_key`, `book_url`)
                            ON UPDATE CASCADE ON DELETE CASCADE,
                        FOREIGN KEY(`book_url`)
                            REFERENCES `reading_progress`(`book_url`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_book_orbit_local_cfi_book_url` " +
                        "ON `book_orbit_local_cfi` (`book_url`)",
                )
            }
        }

        val MIGRATION_56_57 = object : Migration(56, 57) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `book_orbit_position_agreement` (
                            `account_key` TEXT NOT NULL,
                            `book_url` TEXT NOT NULL,
                            `book_id` INTEGER NOT NULL,
                            `file_id` INTEGER NOT NULL,
                            `binding_revision` INTEGER NOT NULL,
                            `connection_epoch` INTEGER NOT NULL,
                            `base_url` TEXT NOT NULL,
                            `agreed_local_revision` INTEGER,
                            `agreed_locator_json` TEXT,
                            `agreed_remote_cfi` TEXT,
                            `agreed_remote_percentage` REAL,
                            `agreed_remote_saved` INTEGER,
                            `candidate_cfi` TEXT,
                            `candidate_percentage` REAL,
                            `candidate_saved` INTEGER,
                            `candidate_updated_at` TEXT,
                            `outgoing_bytes` BLOB,
                            `sent_local_revision` INTEGER,
                            `sent_locator_json` TEXT,
                            `preflight_cfi` TEXT,
                            `preflight_percentage` REAL,
                            `preflight_saved` INTEGER,
                            `attempt_state` TEXT,
                            PRIMARY KEY(`account_key`, `book_url`),
                            FOREIGN KEY(`account_key`, `book_url`)
                                REFERENCES `book_orbit_binding`(`account_key`, `book_url`)
                                ON UPDATE CASCADE ON DELETE CASCADE
                        )
                        """.trimIndent(),
                )
            }
        }

        val MIGRATION_57_58 = object : Migration(57, 58) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE book_orbit_position_agreement " +
                        "ADD COLUMN attempt_generation INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_orbit_position_traversal` (
                        `account_key` TEXT NOT NULL,
                        `connection_epoch` INTEGER NOT NULL,
                        `base_url` TEXT NOT NULL,
                        `after_url` TEXT,
                        `succeeded` INTEGER NOT NULL,
                        `failure` TEXT,
                        `finished` INTEGER NOT NULL,
                        PRIMARY KEY(`account_key`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_orbit_position_traversal_item` (
                        `account_key` TEXT NOT NULL,
                        `book_url` TEXT NOT NULL,
                        `book_id` INTEGER NOT NULL,
                        `file_id` INTEGER NOT NULL,
                        `binding_revision` INTEGER NOT NULL,
                        PRIMARY KEY(`account_key`, `book_url`),
                        FOREIGN KEY(`account_key`)
                            REFERENCES `book_orbit_position_traversal`(`account_key`)
                            ON UPDATE CASCADE ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_58_59 = object : Migration(58, 59) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE reading_progress ADD COLUMN status_revision INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "ALTER TABLE reading_progress ADD COLUMN position_revision INTEGER NOT NULL DEFAULT 0",
                )
                connection.execSQL(
                    "UPDATE reading_progress SET position_revision = local_revision",
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_orbit_status_agreement` (
                        `account_key` TEXT NOT NULL,
                        `book_url` TEXT NOT NULL,
                        `book_id` INTEGER NOT NULL,
                        `binding_revision` INTEGER NOT NULL,
                        `connection_epoch` INTEGER NOT NULL,
                        `base_url` TEXT NOT NULL,
                        `agreed_local_status_revision` INTEGER NOT NULL DEFAULT 0,
                        `agreed_local_override` INTEGER NOT NULL DEFAULT 0,
                        `agreed_remote_status` TEXT,
                        `agreed_remote_source` TEXT,
                        `outgoing_bytes` BLOB,
                        `sent_status` TEXT,
                        `sent_local_status_revision` INTEGER,
                        `sent_local_override` INTEGER,
                        `preflight_remote_status` TEXT,
                        `preflight_remote_source` TEXT,
                        `attempt_state` TEXT,
                        `attempt_generation` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`account_key`, `book_url`),
                        FOREIGN KEY(`account_key`, `book_url`)
                            REFERENCES `book_orbit_binding`(`account_key`, `book_url`)
                            ON UPDATE CASCADE ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
            }
        }

        /**
         * The digest of the bytes an upload sent, for a BookOrbit book
         * that was adopted from this device rather than downloaded.
         * Nullable and absent for every existing row: nothing before this
         * version was ever uploaded to BookOrbit.
         */
        val MIGRATION_59_60 = object : Migration(59, 60) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE book_orbit_binding ADD COLUMN local_sha256 TEXT")
            }
        }

        /** Keeps other devices' reading from the last proven snapshot for the widgets. */
        val MIGRATION_60_61 = object : Migration(60, 61) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `remote_stats_day` (
                        `account_key` TEXT NOT NULL,
                        `date` TEXT NOT NULL,
                        `zone` TEXT NOT NULL,
                        `residual_ms` INTEGER NOT NULL,
                        PRIMARY KEY(`account_key`, `date`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `remote_stats_window` (
                        `account_key` TEXT NOT NULL,
                        `range_id` TEXT NOT NULL,
                        `from_date` TEXT NOT NULL,
                        `today` TEXT NOT NULL,
                        `zone` TEXT NOT NULL,
                        `residual_sessions` INTEGER NOT NULL,
                        `work_ids` TEXT NOT NULL,
                        `combined_streak` INTEGER NOT NULL,
                        PRIMARY KEY(`account_key`, `range_id`)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_61_62 = object : Migration(61, 62) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN browse_server_id INTEGER")
            }
        }

        val MIGRATION_62_63 = object : Migration(62, 63) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE remote_stats_day ADD COLUMN refreshed_at INTEGER NOT NULL DEFAULT 0")
                connection.execSQL("ALTER TABLE remote_stats_window ADD COLUMN refreshed_at INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_63_64 = object : Migration(63, 64) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE books ADD COLUMN identity_author TEXT")
            }
        }

        val MIGRATION_87_88 = object : Migration(87, 88) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE evaluation_sync ADD COLUMN applied_write_id TEXT")
            }
        }

        val MIGRATION_86_87 = object : Migration(86, 87) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `book_orbit_annotation_agreement` (
                        `account_key` TEXT NOT NULL,
                        `book_url` TEXT NOT NULL,
                        `kind` TEXT NOT NULL,
                        `remote_id` INTEGER NOT NULL,
                        `local_id` TEXT NOT NULL,
                        `file_id` INTEGER NOT NULL,
                        `last_cfi` TEXT,
                        `last_text` TEXT,
                        `last_note` TEXT,
                        `last_color` TEXT,
                        `pending_op` TEXT,
                        `pending_payload` TEXT,
                        `updated_at` INTEGER NOT NULL,
                        PRIMARY KEY(`account_key`, `book_url`, `kind`, `remote_id`)
                    )
                    """.trimIndent(),
                )
                connection.execSQL("CREATE INDEX IF NOT EXISTS `index_book_orbit_annotation_agreement_book_url_local_id` ON `book_orbit_annotation_agreement` (`book_url`, `local_id`)")
            }
        }

        val MIGRATION_64_65 = object : Migration(64, 65) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_annotations_book_id_id ON annotations (book_id, id)")
            }
        }

        val MIGRATIONS: Array<Migration> get() = arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12,
            MIGRATION_12_13,
            MIGRATION_13_14,
            MIGRATION_14_15,
            MIGRATION_15_16,
            MIGRATION_16_17,
            MIGRATION_17_18,
            MIGRATION_18_19,
            MIGRATION_19_20,
            MIGRATION_20_21,
            MIGRATION_21_22,
            MIGRATION_22_23,
            MIGRATION_23_24,
            MIGRATION_24_25,
            MIGRATION_25_26,
            MIGRATION_26_27,
            MIGRATION_27_28,
            MIGRATION_28_29,
            MIGRATION_29_30,
            MIGRATION_30_31,
            MIGRATION_31_32,
            MIGRATION_32_33,
            MIGRATION_33_34,
            MIGRATION_34_35,
            MIGRATION_35_36,
            MIGRATION_36_37,
            MIGRATION_37_38,
            MIGRATION_38_39,
            MIGRATION_39_40,
            MIGRATION_40_41,
            MIGRATION_41_42,
            MIGRATION_42_43,
            MIGRATION_43_44,
            MIGRATION_44_45,
            MIGRATION_45_46,
            MIGRATION_46_47,
            MIGRATION_47_48,
            MIGRATION_48_49,
            MIGRATION_49_50,
            MIGRATION_50_51,
            MIGRATION_51_52,
            MIGRATION_52_53,
            MIGRATION_53_54,
            MIGRATION_54_55,
            MIGRATION_55_56,
            MIGRATION_56_57,
            MIGRATION_57_58,
            MIGRATION_58_59,
            MIGRATION_59_60,
            MIGRATION_60_61,
            MIGRATION_61_62,
            MIGRATION_62_63,
            MIGRATION_63_64,
            MIGRATION_64_65,
            MIGRATION_65_66,
            MIGRATION_66_67,
            MIGRATION_67_68,
            MIGRATION_68_69,
            MIGRATION_69_70,
            MIGRATION_70_71,
            MIGRATION_71_72,
            MIGRATION_72_73,
            MIGRATION_73_74,
            MIGRATION_74_75,
            MIGRATION_75_76,
            MIGRATION_76_77,
            MIGRATION_77_78,
            MIGRATION_78_79,
            MIGRATION_79_80,
            MIGRATION_81_82,
            MIGRATION_82_83,
            MIGRATION_83_84,
            MIGRATION_84_85,
            MIGRATION_85_86,
            MIGRATION_86_87,
            MIGRATION_87_88,
        )
    }
}

/** Which columns a table actually has, whatever the version number claims. */
private fun SQLiteConnection.columnsOf(table: String): Set<String> {
    val names = mutableSetOf<String>()
    val statement = prepare("PRAGMA table_info(`$table`)")
    try {
        while (statement.step()) names += statement.getText(1)
    } finally {
        statement.close()
    }
    return names
}
