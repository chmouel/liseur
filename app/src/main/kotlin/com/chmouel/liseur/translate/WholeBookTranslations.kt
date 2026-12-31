package com.chmouel.liseur.translate

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.reader.BookEditions
import com.chmouel.liseur.reader.PublicationContext
import com.chmouel.liseur.reader.ResourceAddress
import com.chmouel.liseur.reader.editionDigest
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.chmouel.liseur.reader.EditionInventory
import com.chmouel.liseur.R
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.toAbsoluteUrl

/** One accepted start. Identity, not the book, tells successive runs of the same book apart. */
internal class WholeBookRun(val preview: WholeBookPreview, val attempt: Long, val report: (com.chmouel.liseur.insights.UsageEvent) -> Unit = {})

internal class WholeBookTranslations(
    private val context: Context,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val openPublication: suspend (String, suspend (Publication) -> Unit) -> Unit =
        { bookUrl, work -> container.withTranslationPublication(bookUrl, work) },
) {
    private val saved: SavedTranslations get() = container.savedTranslations
    private val lock = Any()
    private var run: WholeBookRun? = null
    private var pending: WholeBookRun? = null
    private var pausePersistence: Job? = null
    private var cancel: (() -> Unit)? = null
    private var stopped = false
    private var stopReason = "interrupted"
    private val initialized = scope.async(Dispatchers.IO) {
        saved.reconcileRunning(emptySet())
        for (record in saved.keptRecords().filter { it.state == "done" }) {
            container.bookDownloads.withBookLock(record.bookUrl) {
                val book = container.database.bookDao().getByUrl(record.bookUrl) ?: return@withBookLock
                if (BookEditions.reconcileMissingLocal(context, book)) saved.remove(book.url, record.generation)
            }
        }
    }
    internal data class StartFailure(val bookUrl: String, val stamp: RetentionStamp?, val attempt: Long, val error: Exception) {
        fun appliesTo(current: Long, record: KeptTranslation?) =
            attempt == current && stamp?.matches(record) == true
    }
    private val _attempts = MutableStateFlow<Map<String, Long>>(emptyMap())
    val attempts = _attempts.asStateFlow()
    private val _startFailures = MutableSharedFlow<StartFailure>(extraBufferCapacity = 1)
    val startFailures = _startFailures.asSharedFlow()

    val records: Flow<List<KeptTranslation>> = flow {
        initialized.await()
        emitAll(saved.kept)
    }

    internal class Analysis(val bookUrl: String, val source: String, val target: String, val literary: Boolean) {
        val progress = MutableStateFlow("")
        lateinit var result: Deferred<WholeBookPreview>
    }

    private val currentAnalysis = MutableStateFlow<Analysis?>(null)
    val analysis = currentAnalysis.asStateFlow()
    private var removing: String? = null
    val stage = MutableStateFlow<Int?>(null)

    // One session-wide check. Closing a sheet cancels only its await.
    suspend fun prepare(bookUrl: String, source: String, target: String, literary: Boolean): WholeBookPreview {
        val check = synchronized(lock) {
            if (removing == bookUrl) throw WholeBookBusyException()
            val old = currentAnalysis.value
            if (old != null && old.bookUrl == bookUrl && old.source == source &&
                old.target == target && old.literary == literary && !old.result.isCancelled) old
            else {
                old?.result?.cancel()
                Analysis(bookUrl, source, target, literary).also { task ->
                    task.result = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                        preview(bookUrl, source, target, literary) { task.progress.value = it }
                    }
                    currentAnalysis.value = task
                    task.result.invokeOnCompletion { error ->
                        if (error != null) currentAnalysis.compareAndSet(task, null)
                    }
                }
            }
        }
        val cached = check.result.isCompleted
        val preview = check.result.await()
        if (cached && !validPreview(preview)) {
            currentAnalysis.compareAndSet(check, null)
            currentCoroutineContext().ensureActive()
            return prepare(bookUrl, source, target, literary)
        }
        return preview
    }

    fun cancelAnalysis(task: Analysis) {
        if (currentAnalysis.compareAndSet(task, null)) task.result.cancel()
    }

    suspend fun removeLocal(url: String, expected: EditionInventory, generation: Long?): Boolean =
        withIdleBook(url, generation) { book ->
            BookEditions.forBook(context, book, container).removeLocal(expected)
            if (generation != null) saved.remove(url, generation)
        }

    internal suspend fun withIdleBook(
        url: String,
        generation: Long?,
        anyReader: Boolean = false,
        remove: suspend (Book) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        initialized.await()
        synchronized(lock) {
            if (removing != null || run?.preview?.bookUrl == url || currentAnalysis.value?.bookUrl == url)
                throw WholeBookBusyException()
            removing = url
        }
        try {
            val guarded: suspend () -> Unit = {
                container.bookDownloads.withBookLock(url) {
                    val book = checkNotNull(container.database.bookDao().getByUrl(url))
                    val record = saved.getKept(url)
                    val orphaned = record != null && record.state == "done" && BookEditions.reconcileMissingLocal(context, book)
                    if (orphaned) saved.remove(url, record.generation)
                    val current = if (orphaned) saved.getKept(url) else record
                    if ((current?.generation != generation && !(orphaned && generation == record.generation)) ||
                        (current != null && current.state != "done")
                    ) throw WholeBookBusyException()
                    withContext(NonCancellable) { remove(book) }
                }
            }
            if (anyReader) container.openBookHandles.withoutOpenReader(url, guarded)
            else container.openBookHandles.withoutLocalReader(url, guarded)
        } finally {
            synchronized(lock) { removing = null }
        }
    }

    suspend fun approve(preview: WholeBookPreview) {
        if (!validPreview(preview)) throw TranslationError.SettingsChanged()
        if (preview.waitUntil() > System.currentTimeMillis()) throw RetryPending()
        start(preview)
    }

    internal suspend fun validPreview(preview: WholeBookPreview): Boolean {
        if (container.database.bookDao().getByUrl(preview.bookUrl) == null) return false
        if (saved.retentionStamp(preview.bookUrl) != preview.retentionStamp) return false
        if (saved.evictionRevision() != preview.evictionRevision) return false
        val feature = container.translate as? ServiceTranslate ?: return false
        return try {
            val configuration = feature.wholeBookConfiguration(preview.source, preview.target, preview.bookUrl)
            if (configuration != preview.configuration || fingerprint(preview.bookUrl) != preview.sourceFingerprint) return false
            val current = edition(preview.bookUrl)
            if (preview.editionKey != null && preview.editionKey != current.key) return false
            if (preview.archive != null && ((current.localRevisionFor(preview.sourceFingerprint) ?: preview.sourceFingerprint) != preview.archive ||
                input(current) { it.inputStream().editionDigest() } != preview.archive)) return false
            if (feature.wholeBookIdentity(preview.source, preview.target, preview.bookUrl, preview.identity.isLiteraryEdition()) != preview.identity) return false
            saved.retentionStamp(preview.bookUrl) == preview.retentionStamp &&
                saved.evictionRevision() == preview.evictionRevision &&
                (preview.connectionGeneration == null || feature.wholeBookGeneration() == preview.connectionGeneration) &&
                feature.wholeBookConfiguration(preview.source, preview.target, preview.bookUrl) == configuration
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun edition(bookUrl: String): BookEditions {
        val book = container.database.bookDao().getByUrl(bookUrl) ?: throw IOException("Missing book")
        return BookEditions.forBook(context, book, container).also {
            if (it.source != null) throw BookLinkedException()
        }
    }

    // A ZIP stays readable after unlink. Cancel outstanding requests as soon as its library copy changes.
    private suspend fun whileLocal(edition: BookEditions, work: suspend () -> Unit) = coroutineScope {
        val original = edition.book
        val source = original.openableUri() ?: throw IOException("Missing download")
        val watcher = launch {
            container.database.bookDao().observeByUrl(original.url).collect { book ->
                if (book == null || book.id != original.id || book.openableUri() != source ||
                    BookEditions.editionKey(book) != edition.key
                ) throw SourceChanged()
                if (book.remoteUuid != null && BookEditions.connection(book, container).second != null) {
                    throw BookLinkedException()
                }
            }
        }
        try {
            work()
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun <T> input(edition: BookEditions, work: suspend (File) -> T): T = withContext(Dispatchers.IO) {
        if (edition.hasLocal) return@withContext work(edition.localFile)
        val uri = requireNotNull(edition.book.openableUri()).toUri()
        if (uri.scheme == "file") return@withContext work(File(requireNotNull(uri.path)))
        require(uri.scheme == "content")
        val temp = File.createTempFile("edition-", ".epub", context.cacheDir)
        try {
            requireNotNull(context.contentResolver.openInputStream(uri)).use { stream ->
                temp.outputStream().use { output -> stream.copyTo(output) }
            }
            work(temp)
        } finally {
            temp.delete()
        }
    }

    suspend fun language(bookUrl: String) = input(edition(bookUrl)) { editionLanguage(it) }

    private fun editionRequests(translator: SentenceTranslator, publication: Publication) =
        SentenceRequests(translator, EditionHistory(translator.source), PublicationContext.bookFacts(publication))

    suspend fun preview(bookUrl: String, source: String, target: String, literary: Boolean = false, progress: (String) -> Unit = {}): WholeBookPreview {
        initialized.await()
        val edition = edition(bookUrl)
        val feature = container.translate as ServiceTranslate
        val fingerprint = fingerprint(bookUrl)
        val stamp = saved.retentionStamp(bookUrl)
        val eviction = saved.evictionRevision()
        val generation = feature.wholeBookGeneration()
        val configuration = feature.wholeBookConfiguration(source, target, bookUrl)
        val translator = feature.openPinned(source, target, bookUrl = bookUrl, literary = literary)
        try {
            val identity = translator.answering()
            val old = saved.getKept(bookUrl)
            return input(edition) { file ->
                val digest = file.inputStream().editionDigest()
                check(digest == (edition.localRevisionFor(fingerprint) ?: fingerprint))
                val reuse = old?.canReuse(source, target, identity, configuration, digest) == true
                container.withTranslationPublication(bookUrl) { publication ->
                    ZipFile(file).use { zip ->
                        val archive = EditionArchive(
                            zip, source, target, translator.model != null,
                            mlKit = pageIdentityService(identity) == ML_KIT_PROVIDER,
                        )
                        val cachedKeys = mutableSetOf<String>()
                        val report = { href: String, count: Int ->
                            progress(context.getString(R.string.whole_book_sections, archive.section(href).toString(),
                                archive.sections.toString()) + " · " + context.getString(R.string.edition_checked, count))
                        }
                        suspend fun scan(useSaved: Boolean): WholeBookCoverage {
                            val requests = editionRequests(translator, publication)
                            val store = store(bookUrl, reuse = useSaved, cachedKeys = cachedKeys)
                            val bulk = WholeBookTranslation(
                                translator, requests, store,
                                requestCharacters = feature.wholeBookPrompt(source, target, bookUrl),
                            )
                            return if (literary) {
                                LiteraryEdition(translator, requests, store, identity, bulk).scan(archive.sentences(), report)
                            } else bulk.scan(archive.sentences(), progress = report)
                        }
                        var replace = old?.state == "paused" && !reuse
                        val coverage = try {
                            scan(reuse)
                        } catch (e: IncompleteLiteraryHistory) {
                            if (!reuse) throw e
                            replace = true
                            cachedKeys.clear()
                            scan(false)
                        }
                        check(coverage.total > 0)
                        val cost = if (coverage.requests == 0) null else
                            translationCost(coverage, kotlinx.coroutines.withTimeoutOrNull(5_000) { feature.wholeBookPrice() })
                        WholeBookPreview(
                            bookUrl, edition.book.title, source, target, identity, coverage.total, coverage.cached, 0,
                            coverage.characters, translator.destination, cost, fingerprint, retentionStamp = stamp,
                            configuration = configuration, evictionRevision = eviction, archive = digest,
                            connectionGeneration = generation, cachedKeys = cachedKeys,
                            replacesPaused = replace, missing = coverage.requests, literaryWork = coverage.literary,
                            offersLiterary = translator.editor != null, model = translator.model, editionKey = edition.key,
                        ).also { if (!validPreview(it)) throw TranslationError.SettingsChanged() }
                    }
                }
            }
        } finally {
            translator.close()
        }
    }

    // Manual restarts use prepare and approve, including after a user pause.
    suspend fun resumeAutomatically(bookUrl: String): Boolean {
        initialized.await()
        synchronized(lock) { pausePersistence }?.join()
        // Taken before any wait, so a delete meanwhile makes the job's start find another generation.
        val record = saved.getKept(bookUrl) ?: return false
        val stamp = saved.retentionStamp(bookUrl)
        if (!stamp.matches(record)) return false
        if (record.state != "paused" || !resumable(record.reason)) return false
        val approved = record.fingerprint ?: return false
        val feature = container.translate as? ServiceTranslate ?: return false
        try {
            val generation = feature.wholeBookGeneration()
            if (record.configuration == null ||
                feature.wholeBookConfiguration(record.source, record.target, bookUrl) != record.configuration
            ) return false
            if ((edition(bookUrl).localRevisionFor(approved) ?: approved) != record.archive) return false
            if (feature.wholeBookIdentity(record.source, record.target, bookUrl, record.identity.isLiteraryEdition()) != record.identity) return false
            val book = container.database.bookDao().getByUrl(bookUrl) ?: return false
            if (fingerprint(bookUrl) != approved) return false
            if (synchronized(lock) { run != null }) return false
            start(
                WholeBookPreview(
                    bookUrl, book.title, record.source, record.target, record.identity, record.total, record.done,
                    record.failed, 0, null, null, approved, retentionStamp = stamp, resumed = true,
                    configuration = record.configuration, archive = record.archive, connectionGeneration = generation,
                ),
            )
            return true
        } catch (_: BookLinkedException) {
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cannot resume without checking: ${e.javaClass.simpleName}")
            return false
        }
    }

    /** Resumes the most recent job that a passing trouble paused; called when the app comes to the foreground. */
    suspend fun resumeInterrupted() {
        try {
            initialized.await()
            saved.keptRecords().filter { it.state == "paused" && resumable(it.reason) }
                .firstOrNull { resumeAutomatically(it.bookUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cannot resume an interrupted translation: ${e.javaClass.simpleName}")
        }
    }

    fun start(preview: WholeBookPreview) {
        synchronized(lock) {
            if (run != null || removing == preview.bookUrl) throw WholeBookBusyException()
            currentAnalysis.value?.takeIf { it.bookUrl == preview.bookUrl }?.let(::cancelAnalysis)
            stage.value = null
            val attempt = (_attempts.value[preview.bookUrl] ?: 0L) + 1
            _attempts.value = _attempts.value + (preview.bookUrl to attempt)
            run = WholeBookRun(preview, attempt, container.usageReporting.beginSession(mapOf("scope" to "whole_book", "purpose" to "user"))).also {
                pending = it
                it.report(com.chmouel.liseur.insights.UsageEvent.WHOLE_BOOK_TRANSLATION_STARTED)
                it.report(com.chmouel.liseur.insights.UsageEvent.TRANSLATION_REQUESTED)
            }
            stopReason = "interrupted"
            stopped = false
        }
        try {
            ContextCompat.startForegroundService(context, Intent(context, WholeBookTranslationService::class.java))
        } catch (e: RuntimeException) {
            synchronized(lock) {
                pending = null
                run = null
            }
            throw e
        }
    }

    fun activeBookUrl(): String? = synchronized(lock) { run?.preview?.bookUrl }

    fun pause(bookUrl: String) {
        synchronized(lock) {
            if (run?.preview?.bookUrl == bookUrl) {
                stopReason = "paused"
                stopped = true
                pending = null
                persistStartupPause()
                cancel?.invoke()
            }
        }
    }

    /** Stops the job holding the slot; with [owner], only when that run still holds it. */
    fun stopActive(reason: String = "paused", owner: WholeBookRun? = null) {
        synchronized(lock) {
            if (owner != null && owner !== run) return
            if (!stopped || reason == "paused") stopReason = reason
            stopped = true
            pending = null
            persistStartupPause()
            cancel?.invoke()
        }
    }

    // The service's lazy worker may never enter execute, so persist on the application scope too.
    private fun persistStartupPause() {
        val owner = run ?: return
        val preview = owner.preview
        val reason = stopReason
        val previous = pausePersistence
        pausePersistence = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                previous?.join()
                initialized.await()
                saved.pauseBeforeBegin(preview, reason)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _startFailures.tryEmit(StartFailure(preview.bookUrl, preview.retentionStamp, owner.attempt, e))
                Log.w(TAG, "Could not persist translation pause: ${e.javaClass.simpleName}")
            }
        }
    }

    suspend fun delete(record: KeptTranslation) {
        if (saved.getKept(record.bookUrl)?.generation != record.generation) return
        currentAnalysis.value?.takeIf { it.bookUrl == record.bookUrl }?.let(::cancelAnalysis)
        pause(record.bookUrl)
        saved.remove(record.bookUrl, record.generation)
    }

    internal fun takePending(): WholeBookRun? = synchronized(lock) {
        pending.also {
            pending = null
            if (it == null && cancel == null) run = null
        }
    }

    internal fun attachCancellation(owner: WholeBookRun, stop: () -> Unit) {
        synchronized(lock) {
            if (owner !== run || stopped) stop() else cancel = stop
        }
    }

    internal fun release(owner: WholeBookRun) {
        synchronized(lock) {
            if (owner === run) {
                run = null
                cancel = null
            }
        }
    }

    internal suspend fun execute(
        preview: WholeBookPreview, report: (com.chmouel.liseur.insights.UsageEvent) -> Unit = {},
        attempt: Long = 0, progress: (Int, Int) -> Unit,
    ) {
        var record: KeptTranslation? = null
        var translator: SentenceTranslator? = null
        try {
            initialized.await()
            if (fingerprint(preview.bookUrl) != preview.sourceFingerprint) throw SourceChanged()
            if (preview.waitUntil() > System.currentTimeMillis()) throw RetryPending()
            val feature = container.translate as? ServiceTranslate ?: throw TranslationError.NotSetUp()
            if (preview.configuration != null && feature.wholeBookConfiguration(preview.source, preview.target, preview.bookUrl) != preview.configuration) {
                throw TranslationError.SettingsChanged()
            }
            val literary = preview.identity.isLiteraryEdition()
            val pinned = feature.openPinned(preview.source, preview.target, preview.identity, preview.bookUrl, literary)
            translator = pinned
            if (preview.connectionGeneration != null && feature.wholeBookGeneration() != preview.connectionGeneration) {
                throw TranslationError.SettingsChanged()
            }
            openPublication(preview.bookUrl) { publication ->
                if (pinned.answering() != preview.identity) throw TranslationError.SettingsChanged()
                val edition = edition(preview.bookUrl)
                input(edition) { file ->
                    if ((preview.editionKey != null && edition.key != preview.editionKey) ||
                        (edition.localRevisionFor(preview.sourceFingerprint) ?: preview.sourceFingerprint) != preview.archive ||
                        file.inputStream().editionDigest() != preview.archive) throw SourceChanged()
                    ZipFile(file).use { zip ->
                        val archive = EditionArchive(
                            zip, requireNotNull(preview.source), preview.target, pinned.model != null,
                            mlKit = pageIdentityService(preview.identity) == ML_KIT_PROVIDER,
                        )
                        currentCoroutineContext().ensureActive()
                        val current = withContext(NonCancellable) {
                            saved.begin(preview.bookUrl, preview.source, preview.target, preview.identity, preview.total,
                                preview = preview).also { record = it }
                        }
                        val requests = editionRequests(pinned, publication)
                        val store = store(preview.bookUrl, current.generation, total = preview.total, progress = progress,
                            section = archive::section, cacheOnly = preview.cacheOnly)
                        whileLocal(edition) {
                            val bulk = WholeBookTranslation(
                                pinned, requests, store, online = container.networkAvailability::isAvailable,
                                requestCharacters = feature.wholeBookPrompt(preview.source, preview.target, preview.bookUrl),
                            )
                            if (literary) {
                                LiteraryEdition(pinned, requests, store, preview.identity, bulk) {
                                    stage.value = it
                                    progress(current.done, current.total)
                                }
                                    .run({ archive.sentences(validateMap = false) }, preview.total)
                            } else {
                                stage.value = R.string.whole_book_running
                                bulk.run(archive.sentences(validateMap = false), preview.identity, preview.total)
                            }
                        }
                        stage.value = R.string.edition_pack
                        progress(preview.total, preview.total)
                        publish(edition, archive, editionRequests(pinned, publication), preview, current.generation) {
                            stage.value = R.string.edition_verify
                            progress(preview.total, preview.total)
                        }
                        runCatching { report(com.chmouel.liseur.insights.UsageEvent.WHOLE_BOOK_TRANSLATION_COMPLETED) }
                    }
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val reason = synchronized(lock) { stopReason }
                val current = record
                if (current != null) {
                    saved.pause(current.bookUrl, current.generation, reason)
                    if ((saved.getKept(current.bookUrl)?.done ?: 0) > 0) {
                        report(com.chmouel.liseur.insights.UsageEvent.WHOLE_BOOK_TRANSLATION_PARTIAL)
                    }
                }
                else saved.pauseBeforeBegin(preview, reason)
            }
            throw e
        } catch (e: Exception) {
            runCatching {
                val partial = (saved.getKept(preview.bookUrl)?.done ?: 0) > 0
                report(if (partial) com.chmouel.liseur.insights.UsageEvent.WHOLE_BOOK_TRANSLATION_PARTIAL
                    else com.chmouel.liseur.insights.UsageEvent.WHOLE_BOOK_TRANSLATION_FAILED)
            }
            Log.w(TAG, "Whole-book translation paused: ${e.javaClass.simpleName}")
            val reason = wholeBookPauseReasonFor(e)
            val current = record
            if (current != null) saved.pause(current.bookUrl, current.generation, reason)
            else {
                if (preview.resumed) saved.pauseBeforeBegin(preview, reason)
                _startFailures.tryEmit(StartFailure(preview.bookUrl, preview.retentionStamp, attempt, e))
                throw e
            }
        } finally {
            translator?.close()
        }
    }

    private suspend fun publish(
        edition: BookEditions,
        archive: EditionArchive,
        requests: SentenceRequests,
        preview: WholeBookPreview,
        generation: Long,
        verifying: () -> Unit,
    ) {
        val dir = requireNotNull(edition.localFile.parentFile)
        dir.mkdirs()
        val temp = File.createTempFile("edition-", ".epub", dir)
        try {
            var previous: PageSentence? = null
            var index = 0
            archive.write(temp) { sentence ->
                val key = if (preview.identity.isLiteraryEdition()) {
                    literaryBlock(preview.identity, index++, sentence)
                } else {
                    requests.prepare(sentence, previous?.takeIf { it.href == sentence.href }?.text, preview.identity).key
                }
                previous = sentence
                saved.block(preview.bookUrl, key, true) ?: throw StaleEstimate()
            }
            verifying()
            container.translationPublicationOpener.withPublication(requireNotNull(Uri.fromFile(temp).toAbsoluteUrl())) { }
            container.bookDownloads.withBookLock(preview.bookUrl) {
                val latest = edition(preview.bookUrl)
                check(latest.key == edition.key && (latest.localRevisionFor(preview.sourceFingerprint) ?: preview.sourceFingerprint) == preview.archive)
                check(saved.getKept(preview.bookUrl)?.generation == generation)
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    latest.installLocal(temp, preview.target, preview.sourceFingerprint)
                    saved.complete(preview.bookUrl, generation)
                }
            }
        } finally {
            temp.delete()
        }
    }

    internal fun store(
        bookUrl: String, generation: Long? = null, total: Int = 0,
        progress: (Int, Int) -> Unit = { _, _ -> },
        reuse: Boolean = true,
        cachedKeys: MutableSet<String>? = null,
        section: (String) -> Int = { 0 },
        cacheOnly: Boolean = false,
    ): WholeBookStore = object : WholeBookStore {
        override fun failed(request: SentenceRequest, error: TranslationError, last: Int) {
            throw PassageFailure(error, section(request.sentence.href), request.ordinal, last)
        }

        override suspend fun lookup(key: String): WholeBookLookup {
            val text = saved.block(bookUrl, key, reuse)
            // Both the standard translator and every literary stage look up their work before sending.
            if (cacheOnly && text == null) throw StaleEstimate()
            return WholeBookLookup(text)
        }

        override suspend fun scanLookups(keys: List<String>) =
            saved.blocks(bookUrl, keys, reuse, cachedKeys).map { WholeBookLookup(it) }

        override suspend fun commit(key: String, translation: String?, done: Int, failed: Int): Boolean {
            if (translation.isNullOrBlank()) throw TranslationError.Empty()
            if (saved.saveBlock(bookUrl, checkNotNull(generation), key, translation, done) == KeptWriteResult.INVALIDATED) {
                throw CancellationException("Translation deleted")
            }
            progress(done, total)
            return true
        }

        override suspend fun finish(done: Int, failed: Int) = check(failed == 0 && done == total)
    }

    private suspend fun fingerprint(bookUrl: String): String {
        val book = container.database.bookDao().getByUrl(bookUrl) ?: throw IOException("Book is not in the library")
        val url = book.openableUri() ?: throw IOException("Book is not downloaded")
        return container.bookFingerprints.compute(url)?.sha256 ?: throw IOException("Cannot fingerprint the book")
    }

    private companion object {
        const val TAG = "WholeBookTranslation"
    }
}

internal class PassageFailure(val error: TranslationError, val section: Int, val index: Int, val last: Int = index) : Exception(error)
private class SourceChanged : IOException()
private class BookLinkedException : IllegalStateException("Book linked to Sync")

/** Another book's job holds the single whole-book slot; the reader must wait for it or pause it. */
internal class WholeBookBusyException : IllegalStateException("Another book is already being translated")

/** The book is already in the [target] language, so a run would pay to copy it. */
internal class WholeBookSameLanguageException(val target: String) : IllegalStateException("The book is already in the target language")

/**
 * The pause reason [WholeBookTranslations.execute] keeps for [e], read
 * back by [resumable] and by the sheet's pause banner; a typo on either
 * side breaks the resume path. A rate limit or service error with a
 * Retry-After keeps the time the server allows the next request, as in
 * `rate_limited:429:<millis>` or `service:503:<millis>`.
 */
internal fun wholeBookPauseReasonFor(e: Exception, now: Long = System.currentTimeMillis()): String = when (e) {
    is PassageFailure -> "${wholeBookPauseReasonFor(e.error, now)}@${e.section}@${e.index}" + if (e.last > e.index) "–${e.last}" else ""
    is SourceChanged -> "source_changed"
    is java.util.zip.ZipException -> "archive"
    is android.database.sqlite.SQLiteFullException -> "full"
    is TranslationError.InvalidKey -> "auth:${e.code ?: 0}"
    is TranslationError.Refused -> "refused"
    is TranslationError.Empty -> "empty"
    is TranslationError.Truncated -> "truncated"
    is TranslationError.Malformed -> "malformed"
    is BookLinkedException -> "linked"
    is StaleEstimate -> "stale_estimate"
    is TranslationError.Changed, is TranslationError.SettingsChanged -> "settings_changed"
    is TranslationError.NotDownloaded -> "not_downloaded"
    is TranslationError.Unsupported -> if (e.archive) "archive" else "unsupported"
    is TranslationError.DeviceFailed -> "device_failed"
    is TranslationError.Network -> "network"
    is TranslationError.RateLimited -> "rate_limited:${e.code}" + (e.retryAfterMillis?.let { ":${now + it}" } ?: "")
    is TranslationError.Service -> "service:${e.code}" + (e.retryAfterMillis?.let { ":${now + it}" } ?: "")
    is TranslationError -> "service"
    else -> if (generateSequence<Throwable>(e) { it.cause }.any {
        it is android.system.ErrnoException && it.errno == android.system.OsConstants.ENOSPC
    }) "full" else "storage"
}

/**
 * Whether a job paused for [reason] may go on without a new check: never
 * after changed settings or a storage or book failure, and only after a
 * passing trouble (a killed app, a lost connection,
 * a busy or failing server) when nobody asked. A 402 waits for the reader.
 */
internal fun resumable(reason: String?, now: Long = System.currentTimeMillis()): Boolean {
    if (retryDeadline(reason) > now) return false
    if (reason in listOf("interrupted", "timeout", "network")) return true
    val code = wholeBookPauseCode(reason) ?: return false
    // A 402 is a spent quota or an unpaid bill, which only the reader can settle.
    val passing = if (reason?.startsWith("rate_limited:") == true) code == 429 else code == 408 || code in 500..599
    return passing
}
