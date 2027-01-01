package com.chmouel.liseur.data.calibre

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.chmouel.liseur.data.DownloadWork
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.DownloadState
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.library.BookRemoval
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class BookDownloadRepositoryTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val manager: WorkManager get() = WorkManager.getInstance(context)
    private lateinit var db: LiseurDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repository: BookDownloadRepository

    @Before
    fun setUp() {
        workerBehavior.set { ListenableWorker.Result.failure() }
        val processName = android.app.Application.getProcessName()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder()
                .setExecutor(SynchronousExecutor())
                .apply { if (processName != null) setDefaultProcessName(processName) }
                .setWorkerFactory(object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ): ListenableWorker = object : CoroutineWorker(appContext, workerParameters) {
                        override suspend fun doWork(): Result = workerBehavior.get().invoke(this)
                    }
                })
                .build(),
        )
        manager.cancelAllWork().result.get()
        manager.pruneWork().result.get()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val removal = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        )
        repository = BookDownloadRepository(
            context = context,
            bookDao = db.bookDao(),
            bookRemoval = removal,
            scope = scope,
            accountKey = { "test-account" },
        )
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        try {
            if (WorkManager.isInitialized()) {
                manager.cancelAllWork().result.get()
                manager.pruneWork().result.get()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }
        } finally {
            WorkManagerTestInitHelper.closeWorkDatabase()
            WorkManagerImpl.setDelegate(null)
            scope.cancel()
            db.close()
        }
    }

    private suspend fun idleUntil(predicate: suspend () -> Boolean) {
        withTimeout(5_000) {
            while (!predicate()) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                delay(10)
            }
        }
    }

    private suspend fun <T> awaitWithMainLooper(deferred: Deferred<T>): T {
        idleUntil { deferred.isCompleted }
        return deferred.await()
    }

    @Test
    fun `an uploaded book reading through a folder keeps its file when its download is removed`() = runBlocking {
        val folder = "content://docs/tree/card"
        val file = "content://docs/tree/card/document/card%2Fbook.epub"
        val book = insertRemoteBook("content://docs/tree/old/document/old%2Fbook.epub")
        db.bookDao().setSource(book.url, folder)
        db.bookDao().setDownloadState(book.url, DownloadState.DOWNLOADED, file)
        val stray = repository.fileFor(book.remoteUuid!!).apply { parentFile?.mkdirs(); writeText("server copy") }

        repository.removeDownload(db.bookDao().getByUrl(book.url)!!)

        val after = db.bookDao().getByUrl(book.url)!!
        assertEquals(file, after.localUri)
        assertEquals(folder, after.source)
        assertEquals(DownloadState.DOWNLOADED, after.downloadState)
        assertFalse(stray.exists())
        // Nor is it offered as a download, folder or no folder.
        assertTrue(repository.downloaded.first().none { it.url == book.url })
        db.bookDao().setSource(book.url, null)
        assertTrue(repository.downloaded.first().none { it.url == book.url })
    }

    @Test
    fun `deleting a book refuses when its file changed since it was shown`() = runBlocking {
        val shown = insertRemoteBook("content://docs/tree/old/document/old%2Fbook.epub")
        val copy = File(context.cacheDir, "moved.epub").apply { writeText("epub") }
        db.bookDao().setDownloadState(shown.url, DownloadState.DOWNLOADED, Uri.fromFile(copy).toString())

        assertFalse(repository.deleteLocalBook(shown))

        assertTrue(copy.exists())
        assertNotNull(db.bookDao().getByUrl(shown.url))
    }

    private suspend fun insertRemoteBook(url: String): Book {
        val book = Book(
            url = url,
            title = "Test Book",
            author = null,
            coverPath = null,
            source = null,
            addedAt = 1L,
            lastOpenedAt = null,
            remoteUuid = "remote-$url",
        )
        db.bookDao().upsert(book)
        return book
    }

    private suspend fun seedFailedAttempt(bookUrl: String, staleBrowserUrl: String) {
        workerBehavior.set {
            ListenableWorker.Result.failure(
                workDataOf(BookDownloadRepository.KEY_BROWSER_URL to staleBrowserUrl),
            )
        }
        val priorRequest = OneTimeWorkRequestBuilder<BookDownloadWorker>()
            .addTag(DownloadWork.TAG)
            .addTag(BookDownloadRepository.TAG)
            .addTag(BookDownloadRepository.BOOK_TAG_PREFIX + bookUrl)
            .build()
        manager.enqueueUniqueWork(
            BookDownloadRepository.workName(bookUrl),
            ExistingWorkPolicy.REPLACE,
            priorRequest,
        ).await()
        idleUntil {
            manager.getWorkInfoByIdFlow(priorRequest.id).first()?.state == WorkInfo.State.FAILED
        }
    }

    @Test
    fun `cancelling a retry with a stale FAILED WorkInfo under the same unique name returns CANCELLED`() = runBlocking {
        withTimeout(10_000) {
            val book = insertRemoteBook("opds:book-stale-failed")
            val staleRequest = OneTimeWorkRequestBuilder<BookDownloadWorker>()
                .addTag(DownloadWork.TAG)
                .addTag(BookDownloadRepository.TAG)
                .addTag(BookDownloadRepository.BOOK_TAG_PREFIX + book.url)
                .build()
            val retryRequest = DownloadWork(book.url).request()

            workerBehavior.set { worker ->
                if (worker.id == staleRequest.id) {
                    ListenableWorker.Result.failure(
                        workDataOf(BookDownloadRepository.KEY_BROWSER_URL to "https://stale.example/browser"),
                    )
                } else {
                    awaitCancellation()
                }
            }

            manager.beginUniqueWork(
                BookDownloadRepository.workName(book.url),
                ExistingWorkPolicy.REPLACE,
                listOf(staleRequest, retryRequest),
            ).enqueue().await()

            idleUntil {
                manager.getWorkInfoByIdFlow(staleRequest.id).first()?.state == WorkInfo.State.FAILED
            }

            val beforeCancel = manager.getWorkInfosForUniqueWorkFlow(BookDownloadRepository.workName(book.url)).first()
            assertTrue(beforeCancel.any { it.id == staleRequest.id && it.state == WorkInfo.State.FAILED })
            assertTrue(beforeCancel.any { it.id == retryRequest.id && !it.state.isFinished })

            val awaited = async(Dispatchers.IO) { repository.awaitDownload(retryRequest.id) }
            delay(50)

            repository.cancel(book)
            val result = awaitWithMainLooper(awaited)

            val afterCancel = manager.getWorkInfosForUniqueWorkFlow(BookDownloadRepository.workName(book.url)).first()
            assertTrue(afterCancel.any { it.id == staleRequest.id && it.state == WorkInfo.State.FAILED })
            assertEquals(WorkInfo.State.CANCELLED, result?.state)
            assertEquals(retryRequest.id, result?.id)
            assertNull(result?.outputData?.getString(BookDownloadRepository.KEY_BROWSER_URL))
        }
    }

    @Test
    fun `cancelling a retry after an earlier failed attempt does not return the stale FAILED WorkInfo`() = runBlocking {
        withTimeout(10_000) {
            val book = insertRemoteBook("opds:book-retry-cancel")
            seedFailedAttempt(book.url, "https://stale.example/browser")
            workerBehavior.set { awaitCancellation() }

            val retryId = repository.enqueue(book)
            assertNotNull(retryId)

            val awaited = async(Dispatchers.IO) { repository.awaitDownload(retryId!!) }
            delay(50)

            repository.cancel(book)
            val result = awaitWithMainLooper(awaited)

            assertEquals(WorkInfo.State.CANCELLED, result?.state)
            assertNull(result?.outputData?.getString(BookDownloadRepository.KEY_BROWSER_URL))
        }
    }

    @Test
    fun `cancelling a retry before awaitDownload starts still does not return stale FAILED`() = runBlocking {
        withTimeout(10_000) {
            val book = insertRemoteBook("opds:book-cancel-before-await")
            seedFailedAttempt(book.url, "https://stale.example/browser")
            workerBehavior.set { awaitCancellation() }

            val retryId = repository.enqueue(book)!!
            repository.cancel(book)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val result = repository.awaitDownload(retryId)
            assertEquals(WorkInfo.State.CANCELLED, result?.state)
            assertNull(result?.outputData?.getString(BookDownloadRepository.KEY_BROWSER_URL))
        }
    }

    @Test
    fun `pausing and cancelling a retry after an earlier failed attempt does not return stale FAILED`() = runBlocking {
        withTimeout(10_000) {
            val book = insertRemoteBook("opds:book-pause-cancel")
            seedFailedAttempt(book.url, "https://stale.example/browser")
            workerBehavior.set { awaitCancellation() }

            val retryId = repository.enqueue(book)!!
            val awaited = async(Dispatchers.IO) { repository.awaitDownload(retryId) }
            delay(50)

            DownloadWork.setPaused(context, retryId, paused = true, titleFor = { book.title })
            repository.cancel(book)
            val result = awaitWithMainLooper(awaited)

            assertEquals(WorkInfo.State.CANCELLED, result?.state)
            assertNull(result?.outputData?.getString(BookDownloadRepository.KEY_BROWSER_URL))
        }
    }

    @Test
    fun `pausing and replacing a retry with a fresh failed attempt returns the new failure output`() = runBlocking {
        withTimeout(10_000) {
            val book = insertRemoteBook("opds:book-pause-resume")
            seedFailedAttempt(book.url, "https://stale.example/old")
            workerBehavior.set { awaitCancellation() }

            val retryId = repository.enqueue(book)!!
            val awaited = async(Dispatchers.IO) { repository.awaitDownload(retryId) }
            delay(50)

            DownloadWork.setPaused(context, retryId, paused = true, titleFor = { book.title })
            workerBehavior.set {
                ListenableWorker.Result.failure(
                    workDataOf(BookDownloadRepository.KEY_BROWSER_URL to "https://fresh.example/handoff"),
                )
            }
            val resumed = OneTimeWorkRequestBuilder<BookDownloadWorker>()
                .addTag(DownloadWork.TAG)
                .addTag(BookDownloadRepository.TAG)
                .addTag(BookDownloadRepository.BOOK_TAG_PREFIX + book.url)
                .build()
            manager.enqueueUniqueWork(
                BookDownloadRepository.workName(book.url),
                ExistingWorkPolicy.REPLACE,
                resumed,
            ).await()

            val result = awaitWithMainLooper(awaited)
            assertEquals(WorkInfo.State.FAILED, result?.state)
            assertEquals("https://fresh.example/handoff", result?.outputData?.getString(BookDownloadRepository.KEY_BROWSER_URL))
        }
    }

    private companion object {
        val workerBehavior = AtomicReference<suspend (CoroutineWorker) -> ListenableWorker.Result> {
            ListenableWorker.Result.failure()
        }
    }
}
