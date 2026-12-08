package com.chmouel.liseur.ui.library

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.FileProvider
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.isEmptyDocument
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.domain.bookExportFileName
import com.chmouel.liseur.domain.displayAuthor
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.ui.launchPicker
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val EPUB_MIME = "application/epub+zip"
private const val TAG = "BookFileActions"

class BookShareProvider : FileProvider()

internal data class BookFileActions(val share: (Book) -> Unit, val save: (Book) -> Unit)

@Composable
internal fun rememberBookFileActions(snackbar: SnackbarHostState): BookFileActions {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val directory = File(context.cacheDir, "book-share")
    var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun transfer(error: Int, block: suspend () -> Int?) {
        busy = true
        scope.launch {
            val message = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Book file transfer failed", e)
                error
            } finally {
                busy = false
            }
            message?.let { snackbar.showSnackbar(resources.getString(it)) }
        }
    }

    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(EPUB_MIME)) { uri ->
        val staged = pendingSave?.let { File(directory, it) } ?: return@rememberLauncherForActivityResult
        pendingSave = null
        transfer(R.string.book_file_save_failed) {
            withContext(Dispatchers.IO) {
                try {
                    if (uri != null) {
                        saveBookFile(context, staged, uri)
                    }
                } finally {
                    staged.delete()
                }
            }
            R.string.book_file_saved.takeIf { uri != null }
        }
    }

    return BookFileActions(
        share = { book ->
            if (!busy && pendingSave == null) transfer(R.string.book_file_share_failed) {
                val staged = stageBookFile(context, book, directory)
                try {
                    val shared = FileProvider.getUriForFile(
                        context, "${context.packageName}.book-share", staged,
                        bookExportFileName(book.displayTitle, book.displayAuthor),
                    )
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = EPUB_MIME
                        putExtra(Intent.EXTRA_STREAM, shared)
                        clipData = ClipData.newRawUri(null, shared)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, null))
                } catch (e: Exception) {
                    staged.delete()
                    throw e
                }
                null
            }
        },
        save = { book ->
            if (!busy && pendingSave == null) transfer(R.string.book_file_save_failed) {
                val staged = stageBookFile(context, book, directory)
                pendingSave = staged.name
                try {
                    if (!savePicker.launchPicker(context, bookExportFileName(book.displayTitle, book.displayAuthor))) {
                        pendingSave = null
                        staged.delete()
                    }
                } catch (e: Exception) {
                    pendingSave = null
                    staged.delete()
                    throw e
                }
                null
            }
        },
    )
}

private fun saveBookFile(context: Context, staged: File, target: Uri) {
    val resolver = context.contentResolver
    val discardOnFailure = resolver.isEmptyDocument(target)
    try {
        staged.inputStream().use { input ->
            resolver.openOutputStream(target, "wt")?.use { input.copyTo(it) }
                ?: throw IOException("Could not write EPUB")
        }
    } catch (e: Exception) {
        if (discardOnFailure) {
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
                .onFailure { Log.w(TAG, "Could not remove incomplete EPUB", it) }
        }
        throw e
    }
}

private suspend fun stageBookFile(context: Context, book: Book, directory: File): File =
    withContext(Dispatchers.IO) {
        val source = book.openableUri()?.let(Uri::parse) ?: throw IOException("Book has no local file")
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        directory.mkdirs()
        val staged = File.createTempFile("book-", ".epub", directory)
        try {
            context.contentResolver.openInputStream(source)?.use { input ->
                staged.outputStream().use { input.copyTo(it) }
            } ?: throw IOException("Could not read EPUB")
            staged
        } catch (e: Exception) {
            staged.delete()
            throw e
        }
    }
