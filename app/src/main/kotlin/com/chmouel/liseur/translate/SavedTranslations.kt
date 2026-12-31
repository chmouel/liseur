package com.chmouel.liseur.translate

import android.util.Log
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A sentence page translation translated, kept for the book it was read in. */
@Entity(
    tableName = "translated_sentences",
    primaryKeys = ["book_url", "key"],
    indices = [Index("used_at"), Index("saved_at")],
)
data class TranslatedSentence(
    @ColumnInfo(name = "book_url") val bookUrl: String,
    /** SHA-256 of the service, model, languages, context and sentence it answers. */
    val key: String,
    val translation: String,
    @ColumnInfo(name = "used_at") val usedAt: Long,
    @ColumnInfo(defaultValue = "0") val retained: Boolean = false,
    @ColumnInfo(name = "saved_at", defaultValue = "0") val savedAt: Long = 0,
)

/** A saved row and the length of its translation, oldest first, for trimming to the character budget. */
data class SavedLength(val id: Long, val length: Long)

data class CachedAnswer(val key: String, val translation: String)

@Dao
interface TranslatedSentenceDao {
    @Query("SELECT translation FROM translated_sentences WHERE book_url = :bookUrl AND `key` = :key")
    suspend fun find(bookUrl: String, key: String): String?

    @Query("SELECT `key`, translation FROM translated_sentences WHERE book_url = :bookUrl AND `key` IN (:keys)")
    suspend fun findAll(bookUrl: String, keys: List<String>): List<CachedAnswer>

    @Query("UPDATE translated_sentences SET used_at = :now WHERE book_url = :bookUrl AND `key` = :key")
    suspend fun touch(bookUrl: String, key: String, now: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: TranslatedSentence)

    @Query("SELECT COUNT(*) FROM translated_sentences")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM translated_sentences WHERE retained = 0")
    suspend fun cacheCount(): Int

    @Query("SELECT COALESCE(SUM(LENGTH(translation)), 0) FROM translated_sentences WHERE retained = 0")
    suspend fun cacheCharacters(): Long

    @Query("SELECT COALESCE(SUM(LENGTH(CAST(translation AS BLOB))), 0) FROM translated_sentences WHERE retained = 1")
    suspend fun keptBytes(): Long

    @Query("SELECT COUNT(*) FROM translated_sentences")
    fun counted(): Flow<Int>

    @Query("SELECT COALESCE(SUM(LENGTH(translation)), 0) FROM translated_sentences")
    suspend fun characters(): Long

    @Query(
        "SELECT rowid AS id, LENGTH(translation) AS length FROM translated_sentences " +
            "WHERE retained = 0 ORDER BY used_at, rowid LIMIT :limit",
    )
    suspend fun oldest(limit: Int): List<SavedLength>

    @Query("DELETE FROM translated_sentences WHERE rowid IN (:ids)")
    suspend fun drop(ids: List<Long>)

    @Query(
        "DELETE FROM translated_sentences WHERE rowid IN " +
            "(SELECT rowid FROM translated_sentences WHERE retained = 0 ORDER BY used_at, rowid LIMIT :count)",
    )
    suspend fun dropOldest(count: Int)

    @Query("SELECT DISTINCT book_url FROM translated_sentences")
    suspend fun books(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM translated_sentences WHERE book_url = :url)")
    suspend fun hasSentences(url: String): Boolean

    @Query("DELETE FROM translated_sentences WHERE book_url IN (:bookUrls)")
    suspend fun forget(bookUrls: List<String>): Int

    @Query("DELETE FROM translated_sentences WHERE retained = 0 OR :includeRetained")
    suspend fun clear(includeRetained: Boolean)
}

/** A book left translated, and the languages, so it opens translated again. */
@Entity(tableName = "page_translation_modes")
data class PageTranslationModeRow(
    @PrimaryKey @ColumnInfo(name = "book_url") val bookUrl: String,
    /** Null when the service works the language out. */
    val source: String?,
    val target: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Dao
interface PageTranslationModeDao {
    @Query("SELECT * FROM page_translation_modes WHERE book_url = :bookUrl")
    suspend fun find(bookUrl: String): PageTranslationModeRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: PageTranslationModeRow)

    @Query("DELETE FROM page_translation_modes WHERE book_url = :bookUrl")
    suspend fun forget(bookUrl: String)

    @Query("SELECT book_url FROM page_translation_modes")
    suspend fun books(): List<String>

    @Query("DELETE FROM page_translation_modes WHERE book_url IN (:bookUrls)")
    suspend fun forget(bookUrls: List<String>): Int
}

/**
 * Kept apart from `liseur.db`: the backup rules name that file only, so
 * a cache that can always be asked for again stays out of backups.
 */
@Database(
    entities = [
        TranslatedSentence::class, PageTranslationModeRow::class, KeptTranslation::class, EditionBlock::class,
    ],
    version = 7,
    exportSchema = true,
)
abstract class TranslationCacheDatabase : RoomDatabase() {
    abstract fun sentences(): TranslatedSentenceDao

    abstract fun modes(): PageTranslationModeDao

    abstract fun keptTranslations(): KeptTranslationDao

    companion object {
        const val NAME = "translations.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `page_translation_modes` (`book_url` TEXT NOT NULL, " +
                        "`source` TEXT, `target` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`book_url`))",
                )
            }
        }

        /**
         * Version 3 adds the cross-device sentence cache's bookkeeping
         * (ADR-0052). Sentences saved before the upgrade keep the last
         * time they were read as their save, so they are shared once
         * rather than never; sentences pulled from a peer keep 0, which
         * is what keeps them from being pushed back.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE translated_sentences ADD COLUMN saved_at INTEGER NOT NULL DEFAULT 0",
                )
                db.execSQL("UPDATE translated_sentences SET saved_at = used_at")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_translated_sentences_saved_at` " +
                        "ON translated_sentences (`saved_at`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `translation_sync_state` (`peer_id` TEXT NOT NULL, " +
                        "`book_url` TEXT NOT NULL, `work_id` TEXT NOT NULL DEFAULT '', " +
                        "`pushed_saved_at` INTEGER NOT NULL DEFAULT 0, " +
                        "`pushed_rowid` INTEGER NOT NULL DEFAULT 0, " +
                        "`pull_cursor` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`peer_id`, `book_url`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `translation_rekey_moves` (`from_key` TEXT NOT NULL, " +
                        "`to_key` TEXT NOT NULL, PRIMARY KEY(`from_key`, `to_key`))",
                )
            }
        }

        /** Version 4 adds the clears owed to the account (ADR-0050). */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `translation_account_clears` (`peer_id` TEXT NOT NULL, " +
                        "`work_id` TEXT NOT NULL, `generation` INTEGER NOT NULL DEFAULT 0, " +
                        "PRIMARY KEY(`peer_id`, `work_id`))",
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `kept_translations` (`book_url` TEXT NOT NULL, `source` TEXT, " +
                        "`target` TEXT NOT NULL, `identity` TEXT NOT NULL, `generation` INTEGER NOT NULL, " +
                        "`total` INTEGER NOT NULL, `done` INTEGER NOT NULL, `failed` INTEGER NOT NULL, " +
                        "`state` TEXT NOT NULL, `reason` TEXT, `started_at` INTEGER NOT NULL, " +
                        "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`book_url`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `kept_failures` (`book_url` TEXT NOT NULL, `key` TEXT NOT NULL, " +
                        "PRIMARY KEY(`book_url`, `key`), FOREIGN KEY(`book_url`) REFERENCES `kept_translations`(`book_url`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE kept_translations ADD COLUMN fingerprint TEXT")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE translated_sentences ADD COLUMN retained INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE translated_sentences SET retained = 1 WHERE book_url IN (SELECT book_url FROM kept_translations)")
                db.execSQL("DROP TABLE kept_failures")
                db.execSQL("DELETE FROM kept_translations")
                db.execSQL("ALTER TABLE kept_translations ADD COLUMN configuration TEXT")
                db.execSQL("ALTER TABLE kept_translations ADD COLUMN archive TEXT")
                db.execSQL("CREATE TABLE edition_blocks (book_url TEXT NOT NULL, `key` TEXT NOT NULL, translation TEXT NOT NULL, " +
                    "PRIMARY KEY(book_url, `key`), FOREIGN KEY(book_url) REFERENCES kept_translations(book_url) ON DELETE CASCADE)")
                db.execSQL("DROP TABLE translation_sync_state")
                db.execSQL("DROP TABLE translation_rekey_moves")
                db.execSQL("DROP TABLE translation_account_clears")
            }
        }

        val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
    }
}

/**
 * The sentences page translation has translated, saved on this phone so
 * a page read again is not asked for again. At most [maxSentences], and
 * [maxCharacters] of translated text, the least recently read going first.
 * Also the books left translated ([modeFor]).
 *
 * A clear, and the removal of a book, are fenced: a reply asked before
 * either is not saved after it. Reads take no lock; every write goes
 * through [writes].
 */
class SavedTranslations(
    private val database: TranslationCacheDatabase,
    /** Which of these book URLs the library still holds. */
    private val present: suspend (List<String>) -> List<String>,
    /** The files the database takes up, to say how much room it uses. */
    private val files: () -> List<File> = { emptyList() },
    private val now: () -> Long = System::currentTimeMillis,
    private val maxSentences: Int = MAX_SENTENCES,
    private val maxCharacters: Long = MAX_CHARACTERS,
    /** Where the books' modes are written, one after the other; it outlives any reader. */
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    data class Stats(val sentences: Int, val bytes: Long, val keptSentences: Int = 0, val keptBytes: Long = 0)

    private val dao = database.sentences()
    private val modes = database.modes()
    private val keptDao = database.keptTranslations()
    private val generations = AtomicLong()
    val kept: Flow<List<KeptTranslation>> = keptDao.observe()
    private val writes = Mutex()
    private val cleared = AtomicLong()
    private val epochs = ConcurrentHashMap<String, Long>()
    private var evictions = 0L

    private var puts = 0
    private val resized = MutableStateFlow(0)

    // One queue for every book and every handle: a reader closed after Stop
    // and the same book opened again see its changes in the order they came.
    private val modeChanges = Channel<ModeChange>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (change in modeChanges) {
                try {
                    change.apply()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    change.failed(e)
                }
            }
        }
    }

    /** How many sentences are saved and the room they take, again after each clear. Silent if unreadable. */
    val stats: Flow<Stats> = combine(dao.counted(), keptDao.observe(), resized) { count, _, _ ->
        val cacheCount = dao.cacheCount()
        val keptBytes = dao.keptBytes()
        Stats(cacheCount, (files().filter { it.exists() }.sumOf { it.length() } - keptBytes).coerceAtLeast(0),
            count - cacheCount, keptBytes)
    }.flowOn(Dispatchers.IO).catch { e ->
        if (e is CancellationException) throw e
        Log.w(TAG, "Could not count saved translations: ${e.javaClass.simpleName}")
    }

    /**
     * The book at [bookUrl]'s saved sentences, for one opening of it. The
     * book is registered so a sweep fences it even before it has a row.
     */
    fun forBook(bookUrl: String): PageTranslationCache = BookCache(bookUrl, epochs.computeIfAbsent(bookUrl) { 0L })

    /** Whether the book at [bookUrl] is left translated, for one opening of it; fenced like [forBook]. */
    fun modeFor(bookUrl: String): PageTranslationModes = BookMode(bookUrl, epochs.computeIfAbsent(bookUrl) { 0L })

    internal suspend fun begin(
        bookUrl: String, source: String?, target: String, identity: String, total: Int,
        preview: WholeBookPreview? = null,
    ): KeptTranslation =
        writes.withLock {
            require(total >= 0)
            database.withTransaction {
                val old = keptDao.find(bookUrl)
                if (preview?.resumed == true &&
                    (old?.state != "paused" || preview.retentionStamp != stamp(bookUrl, old))
                ) {
                    // Deleted or replaced since the resume was asked: end quietly, never bring it back.
                    throw CancellationException("Translation deleted")
                }
                if (preview != null) checkPreview(preview, old)
                val generation = maxOf(now(), generations.incrementAndGet(), (old?.generation ?: 0) + 1)
                generations.set(generation)
                if (old != null && (preview?.replacesPaused == true ||
                        !old.canReuse(source, target, identity, preview?.configuration, preview?.archive))) {
                    check(old.state != "paused" ||
                        (preview != null && !preview.resumed && preview.replacesPaused && preview.replacementConfirmed)
                    ) { "Replacing paused translation requires confirmation" }
                    keptDao.clearBlocks(bookUrl)
                }
                KeptTranslation(bookUrl, source, target, identity, generation, total, 0, 0,
                    "running", CACHE_ONLY.takeIf { preview?.cacheOnly == true }, now(), now(), preview?.sourceFingerprint ?: old?.fingerprint,
                    preview?.configuration, preview?.archive).also { job ->
                    keptDao.put(job)
                    // Commit the approved hits and the running job together, before the first request.
                    preview?.cachedKeys?.chunked(500)?.forEach { keys ->
                        keptDao.snapshot(bookUrl, keys)
                        if (keptDao.countBlocks(bookUrl, keys) != keys.size) throw StaleEstimate()
                    }
                }
            }
        }

    internal suspend fun retentionStamp(bookUrl: String): RetentionStamp = writes.withLock {
        stamp(bookUrl, keptDao.find(bookUrl))
    }

    internal suspend fun evictionRevision(): Long = writes.withLock { evictions }

    private fun stamp(url: String, job: KeptTranslation?) = RetentionStamp(
        cleared.get(), epochs[url] ?: 0L, job?.generation, job?.state, job?.reason,
        job?.identity?.let(::pageIdentityService),
    )

    private fun checkPreview(preview: WholeBookPreview, old: KeptTranslation?) {
        val current = stamp(preview.bookUrl, old)
        if (preview.retentionStamp != current ||
            (preview.evictionRevision != null && preview.evictionRevision != evictions)
        ) throw StaleEstimate()
        if (preview.waitUntil() > now()) throw RetryPending()
    }

    internal suspend fun block(bookUrl: String, rawKey: String, reuse: Boolean): String? {
        val key = hash(rawKey)
        return (if (reuse) keptDao.block(bookUrl, key) else null) ?: dao.find(bookUrl, key)
    }

    internal suspend fun blocks(
        bookUrl: String, rawKeys: List<String>, reuse: Boolean, cachedKeys: MutableSet<String>? = null,
    ): List<String?> {
        val keys = rawKeys.map { hash(it) }
        val cached = dao.findAll(bookUrl, keys)
        if (cachedKeys != null) cached.mapTo(cachedKeys) { it.key }
        val checkpoints = if (reuse) keptDao.blocks(bookUrl, keys) else emptyList()
        val byKey = (cached + checkpoints).associate { it.key to it.translation }
        return keys.map { byKey[it] }
    }

    internal suspend fun saveBlock(bookUrl: String, generation: Long, rawKey: String, text: String, done: Int) =
        checkpoint(bookUrl, generation, done, 0) {
            keptDao.putBlock(EditionBlock(bookUrl, hash(rawKey), text))
            KeptWriteResult.SAVED
        }

    private suspend fun checkpoint(
        bookUrl: String, generation: Long, done: Int, failed: Int, write: suspend () -> KeptWriteResult,
    ): KeptWriteResult = writes.withLock {
        database.withTransaction {
            val record = keptDao.find(bookUrl)
            if (record == null || record.generation != generation || record.state != "running") {
                return@withTransaction KeptWriteResult.INVALIDATED
            }
            require(done >= 0 && failed >= 0 && done.toLong() + failed <= record.total)
            val result = write()
            keptDao.put(record.copy(done = done, failed = failed, updatedAt = now()))
            result
        }
    }

    suspend fun pause(bookUrl: String, generation: Long, reason: String): KeptWriteResult =
        finish(bookUrl, generation, "paused", reason)

    internal suspend fun pauseBeforeBegin(preview: WholeBookPreview, reason: String): KeptWriteResult = writes.withLock {
        database.withTransaction {
            val record = keptDao.find(preview.bookUrl)
            // A replacement owns no checkpoints until begin commits. Leave the prior job intact.
            if (preview.replacesPaused) return@withTransaction KeptWriteResult.INVALIDATED
            val current = stamp(preview.bookUrl, record)
            // An explicit stop can follow a timeout for the same starter.
            val stopAfterTimeout = reason == "paused" && current.reason == "timeout" &&
                preview.retentionStamp?.copy(reason = "timeout") == current
            if (record == null || record.state != "paused" || retryDeadline(record.reason) > now() ||
                (preview.retentionStamp != current && !stopAfterTimeout)
            ) {
                return@withTransaction KeptWriteResult.INVALIDATED
            }
            // Explicit intent also fences the cancelled starter and its late automatic pause.
            val generation = if (reason == "paused") record.generation + 1 else record.generation
            keptDao.put(record.copy(generation = generation, reason = pauseReason(preview.cacheOnly, reason), updatedAt = now()))
            KeptWriteResult.SAVED
        }
    }

    suspend fun complete(bookUrl: String, generation: Long): KeptWriteResult =
        finish(bookUrl, generation, "done", null)

    private suspend fun finish(bookUrl: String, generation: Long, state: String, reason: String?): KeptWriteResult =
        writes.withLock {
            database.withTransaction {
                val record = keptDao.find(bookUrl)
                if (record == null || record.generation != generation || record.state != "running") {
                    return@withTransaction KeptWriteResult.INVALIDATED
                }
                if (state == "done") {
                    require(record.done == record.total)
                    keptDao.clearBlocks(bookUrl)
                }
                val next = if (reason == null) null else pauseReason(record.reason == CACHE_ONLY, reason)
                keptDao.put(record.copy(state = state, reason = next, updatedAt = now()))
                KeptWriteResult.SAVED
            }
        }

    suspend fun remove(bookUrl: String, generation: Long? = null) = writes.withLock {
        if (generation == null || keptDao.find(bookUrl)?.generation == generation) keptDao.forget(listOf(bookUrl))
    }

    suspend fun reconcileRunning(live: Set<String>) = writes.withLock {
        database.withTransaction {
            keptDao.all().filter { it.state == "running" && it.bookUrl !in live }.forEach {
                keptDao.put(it.copy(state = "paused", reason = pauseReason(it.reason == CACHE_ONLY, "interrupted"), updatedAt = now()))
            }
        }
    }

    /**
     * Paused jobs that would go on by themselves wait for a new check
     * instead: a key or server address changed since the reader approved
     * them, and a resume skips the confirmation.
     */
    suspend fun requireCheck() = writes.withLock {
        database.withTransaction {
            keptDao.all().filter { it.state == "paused" && resumable(it.reason, now = Long.MAX_VALUE) }.forEach {
                val deadline = retryDeadline(it.reason)
                keptDao.put(it.copy(reason = if (deadline > now()) "settings_changed:$deadline" else "settings_changed"))
            }
        }
    }

    suspend fun keptRecords(): List<KeptTranslation> = keptDao.all()

    suspend fun getKept(bookUrl: String): KeptTranslation? = keptDao.find(bookUrl)

    /** Keeps within the limits and drops the books gone from the library: once at start. */
    suspend fun tidy() {
        quietly("trim") { writes.withLock { trim() } }
        sweep()
    }

    /**
     * Drops what was saved for books the library no longer has, and
     * fences every open handle on them, saved rows or not. Asked outside
     * any transaction of the caller's, it sees only removals already
     * committed: one rolled back leaves its book, and its sentences, where
     * they were. Whole under the lock, so an older sweep never acts on
     * what a newer one has already settled.
     */
    suspend fun sweep() = quietly("sweep") {
        val emptied = writes.withLock {
            val books = (dao.books() + modes.books() + keptDao.all().map { it.bookUrl } + epochs.keys).distinct()
            if (books.isEmpty()) return@withLock false
            val kept = books.chunked(BATCH).flatMap { present(it) }.toSet()
            val gone = books.filterNot { it in kept }
            gone.forEach { epochs.merge(it, 1L, Long::plus) }
            val removed = gone.chunked(BATCH).sumOf {
                database.withTransaction {
                    modes.forget(it)
                    keptDao.invalidate(it)
                    keptDao.forget(it)
                    dao.forget(it)
                }
            }
            // Removed books stay fenced, so they are gone again on every later sweep with nothing left to delete.
            removed > 0 && dao.count() == 0
        }
        // Settings offer no Clear once nothing is saved, so the room the last book took is given back here.
        if (emptied) compact()
    }

    suspend fun clear(includeRetained: Boolean = false) {
        writes.withLock {
            cleared.incrementAndGet()
            try { dao.clear(includeRetained) } finally { cleared.incrementAndGet() }
        }
        compact()
    }

    internal suspend fun hasSentences(bookUrl: String) = dao.hasSentences(bookUrl)

    suspend fun clearBook(bookUrl: String) {
        writes.withLock {
            cleared.incrementAndGet()
            try { dao.forget(listOf(bookUrl)) } finally { cleared.incrementAndGet() }
        }
        resized.value++
    }

    private suspend fun compact() {
        try {
            // Once the rows are gone settings offer no Clear, so a caller leaving does not stop this halfway.
            withContext(NonCancellable + Dispatchers.IO) {
                // Outside any transaction: VACUUM refuses to run in one.
                val db = database.openHelper.writableDatabase
                db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
                db.execSQL("VACUUM")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not compact saved translations: ${e.javaClass.simpleName}")
        }
        resized.value++
    }

    // Upkeep runs unattended on the application scope: a store it cannot reach is left for next time.
    private suspend fun quietly(what: String, work: suspend () -> Unit) {
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not $what saved translations: ${e.javaClass.simpleName}")
        }
    }

    internal suspend fun lookup(bookUrl: String, key: String): PageTranslationCache.Lookup {
        val stamp = cleared.get()
        val hashed = hash(key)
        val found = dao.find(bookUrl, hashed)
        if (found != null) dao.touch(bookUrl, hashed, now())
        return PageTranslationCache.Lookup(found, stamp, false)
    }

    internal suspend fun save(
        bookUrl: String,
        epoch: Long,
        key: String,
        translation: String,
        stamp: Long,
        inLibrary: suspend () -> Boolean = { true },
    ) {
        writes.withLock {
            if (cleared.get() != stamp || (epochs[bookUrl] ?: 0L) != epoch) return
            if (!inLibrary()) return
            val at = now()
            dao.put(TranslatedSentence(bookUrl, hash(key), translation, at, savedAt = at))
            // Counting is cheap, so the sentence cap holds after every save; summing the characters waits.
            if (++puts % TRIM_EVERY == 0 || dao.count() > maxSentences) trim()
        }
    }

    // Called holding [writes].
    private suspend fun trim() {
        val over = dao.cacheCount() - maxSentences
        if (over > 0) {
            evictions++
            dao.dropOldest(over)
        }
        var excess = dao.cacheCharacters() - maxCharacters
        while (excess > 0) {
            val oldest = dao.oldest(BATCH)
            if (oldest.isEmpty()) break
            // The exact rows measured: a lookup may reorder them meanwhile.
            val dropped = mutableListOf<Long>()
            var freed = 0L
            for (row in oldest) {
                dropped += row.id
                freed += row.length
                if (freed >= excess) break
            }
            evictions++
            dao.drop(dropped)
            excess -= freed
        }
    }

    private interface ModeChange {
        suspend fun apply()

        fun failed(e: Exception)
    }

    private inner class BookMode(private val bookUrl: String, private val epoch: Long) : PageTranslationModes {
        @Volatile private var found = false

        private suspend fun inLibrary() = found || present(listOf(bookUrl)).isNotEmpty().also { found = it }

        // Through the queue, so a Stop asked just before is already applied.
        override suspend fun saved(): PageTranslationModes.Mode? {
            val answer = CompletableDeferred<PageTranslationModes.Mode?>()
            modeChanges.trySend(
                object : ModeChange {
                    override suspend fun apply() {
                        answer.complete(modes.find(bookUrl)?.let { PageTranslationModes.Mode(it.source, it.target) })
                    }

                    override fun failed(e: Exception) {
                        Log.w(TAG, "Could not read a translated book: ${e.javaClass.simpleName}")
                        answer.complete(null)
                    }
                },
            )
            return answer.await()
        }

        override fun remember(mode: PageTranslationModes.Mode) {
            modeChanges.trySend(
                object : ModeChange {
                    override suspend fun apply() = writes.withLock {
                        if ((epochs[bookUrl] ?: 0L) != epoch || !inLibrary()) return@withLock
                        modes.put(PageTranslationModeRow(bookUrl, mode.source, mode.target, now()))
                    }

                    override fun failed(e: Exception) {
                        Log.w(TAG, "Could not keep a book translated: ${e.javaClass.simpleName}")
                    }
                },
            )
        }

        override fun forget(onFailed: () -> Unit) {
            modeChanges.trySend(
                object : ModeChange {
                    override suspend fun apply() = writes.withLock { modes.forget(bookUrl) }

                    override fun failed(e: Exception) {
                        Log.w(TAG, "Could not stop a book translating: ${e.javaClass.simpleName}")
                        onFailed()
                    }
                },
            )
        }
    }

    private inner class BookCache(private val bookUrl: String, private val epoch: Long) : PageTranslationCache {
        // Made after a sweep already took its book away, nothing would fence it: so the book
        // is looked for once, under the lock, and a later removal is the epoch's to catch.
        @Volatile private var found = false

        private suspend fun inLibrary() = found || present(listOf(bookUrl)).isNotEmpty().also { found = it }

        // A saved sentence that cannot be read or written is one asked again: never a failed page.
        override suspend fun get(key: String): PageTranslationCache.Lookup = try {
            lookup(bookUrl, key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not read a saved translation: ${e.javaClass.simpleName}")
            PageTranslationCache.Lookup(null, MISSED)
        }

        override suspend fun put(key: String, value: String, stamp: Long) {
            if (stamp == MISSED) return
            try {
                save(bookUrl, epoch, key, value, stamp, ::inLibrary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not save a translation: ${e.javaClass.simpleName}")
            }
        }
    }

    companion object {
        const val MAX_SENTENCES = 50_000

        /** About 20 MB of Latin text, 60 MB at most for scripts that take three bytes a character. */
        const val MAX_CHARACTERS = 20_000_000L

        // Enough puts between character checks that saving stays cheap, few enough that the overshoot is small.
        private const val TRIM_EVERY = 100

        // Below SQLite's 999-variable limit on older Android versions.
        private const val BATCH = 500

        // The stamp of a lookup that failed: nothing is saved under it.
        private const val MISSED = -1L

        private const val TAG = "SavedTranslations"

        private fun hash(key: String): String = translationKey(key)
    }
}

private const val CACHE_ONLY = "cache_only"

private fun pauseReason(localOnly: Boolean, reason: String): String =
    if (localOnly && resumable(reason, Long.MAX_VALUE)) "cache_only_interrupted:" + retryDeadline(reason)
    else reason

internal class RetryPending : IllegalStateException("Retry deadline has not passed")
internal class StaleEstimate : IllegalStateException("Translation estimate expired")
