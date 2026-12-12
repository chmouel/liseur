package com.chmouel.liseur.insights

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class LocalCrashReportTest {
    private fun failure(message: String) = IllegalStateException(message, IllegalArgumentException("secret")).apply {
        stackTrace = arrayOf(
            StackTraceElement("reader.Book", "open", "/private/title.epub", 42),
            StackTraceElement("https://secret", "private title", null, -1),
        )
        cause!!.stackTrace = emptyArray()
    }

    @Test fun onlySanitizedTraceEntersTheDraft() {
        val report = crashReport(failure("secret"))
        assertEquals(report, crashReport(failure("another message")))
        assertTrue(report.contains("reader.Book.open(Unknown Source:42)"))
        assertTrue(report.contains("Caused by: java.lang.IllegalArgumentException"))
        assertFalse(report.contains("secret"))
        assertFalse(report.contains("private"))
        val intent = crashEmail(report)
        assertEquals(Intent.ACTION_SENDTO, intent.action)
        assertEquals("mailto:chmouel@chmouel.com", intent.dataString!!.substringBefore('?'))
        val query = Uri.parse("https://example.org/?" + intent.dataString!!.substringAfter('?'))
        assertEquals(report.substringBefore('\n'), query.getQueryParameter("subject"))
        assertEquals(report, query.getQueryParameter("body"))
    }

    @Test fun savesOnlyTheLatestCrashAndDelegatesToAndroid() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val original = Thread.getDefaultUncaughtExceptionHandler()
        val errors = mutableListOf<Throwable>()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, error -> errors += error }
            installLocalCrashHandler(context)
            val handler = Thread.getDefaultUncaughtExceptionHandler()!!
            val first = NullPointerException()
            val last = failure("secret")
            handler.uncaughtException(Thread.currentThread(), first)
            handler.uncaughtException(Thread.currentThread(), last)
            assertEquals(listOf(first, last), errors)
            assertTrue(context.hasPendingCrashReport())
            assertEquals(crashReport(last), context.crashFile().readFully().decodeToString())
            context.crashFile().delete()
            assertFalse(context.hasPendingCrashReport())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }
}
