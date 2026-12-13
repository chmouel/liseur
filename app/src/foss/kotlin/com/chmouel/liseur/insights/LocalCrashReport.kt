package com.chmouel.liseur.insights

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import androidx.core.util.writeBytes
import com.chmouel.liseur.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

internal fun Context.crashFile() = AtomicFile(File(noBackupFilesDir, "last-crash.txt"))

internal suspend fun Context.hasPendingCrashReport(): Boolean = withContext(Dispatchers.IO) {
    crashFile().baseFile.exists()
}

internal fun installLocalCrashHandler(context: Context) {
    val previous = Thread.getDefaultUncaughtExceptionHandler() ?: return
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        try {
            // The process may exit as soon as the platform handler runs.
            runCatching { context.crashFile().writeBytes(crashReport(error).toByteArray()) }
        } finally {
            previous.uncaughtException(thread, error)
        }
    }
}

private val symbol = Regex("[A-Za-z0-9_.$<>-]{1,256}")
private fun String.safeSymbol() = takeIf(symbol::matches) ?: "unknown"

internal fun crashReport(error: Throwable): String {
    // Never stringify the throwable or frames. Messages and source paths can contain reader data.
    val trace = buildString {
        var cause: Throwable? = error
        repeat(8) {
            val current = cause ?: return@buildString
            if (it > 0) append("Caused by: ")
            appendLine(current.javaClass.name.safeSymbol())
            for (frame in current.stackTrace.take(32)) {
                if (length >= 16_000) {
                    appendLine("...")
                    return@buildString
                }
                append("    at ").append(frame.className.safeSymbol()).append('.')
                append(frame.methodName.safeSymbol()).append("(Unknown Source")
                if (frame.lineNumber >= 0) append(':').append(frame.lineNumber)
                appendLine(")")
            }
            cause = current.cause
        }
    }
    val fingerprint = MessageDigest.getInstance("SHA-256").digest(trace.toByteArray())
        .take(4).joinToString("") { "%02x".format(it) }
    return buildString {
        appendLine("[Liseur Crash] v${BuildConfig.VERSION_NAME} - ${error.javaClass.name.substringAfterLast('.').safeSymbol()} - $fingerprint")
        appendLine("Build ${BuildConfig.VERSION_CODE}, Android API ${Build.VERSION.SDK_INT}")
        appendLine()
        append(trace)
    }
}
