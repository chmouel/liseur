package com.chmouel.liseur.ui.library

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.FinishedState
import com.chmouel.liseur.domain.ReadingStatusChoice
import com.chmouel.liseur.domain.SeriesShelf
import com.chmouel.liseur.domain.SeriesVolume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesReportingTest {
    @Test
    fun `both series actions retain the reporting epoch accepted before their writes`() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Application>()
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().setExecutor { it.run() }.build())
        }
        val container = AppContainer(context)
        val models = ViewModelStore()
        try {
            for (choiceAction in listOf(false, true)) {
                val books = (1..2).map { index ->
                    Book(url = "file:///series-$choiceAction-$index.epub", title = "Book", author = null,
                        coverPath = null, source = null, addedAt = 0, lastOpenedAt = null)
                }
                books.forEach { container.database.bookDao().upsert(it) }
                var reporting = false
                var reports = 0
                var writes = 0
                val blocked = CompletableDeferred<Unit>()
                val resume = CompletableDeferred<Unit>()
                val state = FinishedState(container.database.bookDao(), container.database.readingProgressDao(),
                    inWriteOrder = { write ->
                        writes++
                        if (writes == 2) { blocked.complete(Unit); resume.await() }
                        write()
                    },
                    beginFinish = {
                        val enabledAtStart = reporting
                        val report: () -> Unit = { if (enabledAtStart) reports++ }
                        report
                    })
                val vm = LibraryViewModel(
                    library = container.libraryRepository, finishedState = state, catalog = container.remoteCatalog,
                    positionSync = container.positionSync, downloads = container.bookDownloads, uploads = container.bookUploads,
                    prompts = container.uploadPrompts, account = container.remoteAccount, router = container.remoteRouter,
                    appSettings = container.appSettings, progressDao = container.database.readingProgressDao(),
                    bookDao = container.database.bookDao(), seriesOrderDao = container.database.seriesOrderDao(),
                    seriesExtras = container.seriesExtras, refusals = container.database.uploadRefusalDao(),
                    appScope = container.applicationScope,
                )
                models.put("series-$choiceAction", vm)
                val volumes = books.map { SeriesVolume(it, null) }
                val shelf = SeriesShelf("series", "Series", null, volumes, volumes.first(), emptyList())
                if (choiceAction) vm.setSeriesReadingChoice(shelf, ReadingStatusChoice.FINISHED)
                else vm.setSeriesFinished(shelf, true)
                withTimeout(10_000) { blocked.await() }
                reporting = true
                resume.complete(Unit)
                withTimeout(10_000) {
                    while (container.database.bookDao().getByUrl(books[1].url)?.finishedAt == null) delay(10)
                }
                assertTrue(books.all { container.database.bookDao().getByUrl(it.url)?.finishedAt != null })
                assertEquals(0, reports)
            }
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }
}
