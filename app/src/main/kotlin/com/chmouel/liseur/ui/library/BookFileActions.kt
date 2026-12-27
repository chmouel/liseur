package com.chmouel.liseur.ui.library

import android.app.Application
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import com.chmouel.liseur.reader.BookEditions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val EPUB_MIME = "application/epub+zip"
private const val TAG = "BookFileActions"

class BookShareProvider : FileProvider()

internal data class BookFileActions(val share: (Book) -> Unit, val save: (Book) -> Unit)

@Composable
internal fun rememberBookFileActions(
    snackbar: SnackbarHostState,
    model: BookFileTransferViewModel,
): BookFileActions {
    val context = LocalContext.current
    val resources = LocalResources.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }

    val savePicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(EPUB_MIME)) { uri ->
        val name = pendingSave ?: return@rememberLauncherForActivityResult
        pendingSave = null
        model.finishSave(name, uri)
    }

    LaunchedEffect(model, lifecycle, resources) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.events.collect { event ->
                if (event == null || !model.consume(event)) return@collect
                when (event) {
                    is BookFileEvent.Message -> launch {
                        snackbar.showSnackbar(resources.getString(event.text))
                    }

                    is BookFileEvent.Ready -> try {
                        when (event.action) {
                            BookFileAction.Share -> shareBookFile(context, event)
                            BookFileAction.Save -> {
                                pendingSave = event.file.name
                                if (!savePicker.launchPicker(context, event.displayName)) {
                                    pendingSave = null
                                    event.file.delete()
                                }
                            }
                        }
                    } catch (e: Exception) {
                        pendingSave = null
                        event.file.delete()
                        Log.w(TAG, "Could not open EPUB transfer", e)
                        launch { snackbar.showSnackbar(resources.getString(event.action.error)) }
                    }
                }
            }
        }
    }

    val scope = rememberCoroutineScope()
    var choice by remember { mutableStateOf<Pair<Book, BookFileAction>?>(null) }
    fun prepare(book: Book, action: BookFileAction) {
        if (pendingSave != null) return
        scope.launch {
            val edition = BookEditions.forBook(context, book)
            if (edition.hasLocal && edition.serverFile.isFile) choice = book to action
            else model.prepare(book, action)
        }
    }
    choice?.let { (book, action) ->
        AlertDialog(
            onDismissRequest = { choice = null },
            title = { Text(stringResource(if (action == BookFileAction.Share) R.string.book_actions_share_epub else R.string.book_actions_save_copy)) },
            confirmButton = {
                TextButton(onClick = { choice = null; model.prepare(book, action, local = false) }) {
                    Text(stringResource(R.string.server_kind_liseur_sync))
                }
            },
            dismissButton = {
                TextButton(onClick = { choice = null; model.prepare(book, action, local = true) }) {
                    Text(stringResource(R.string.state_on_device))
                }
            },
        )
    }
    return BookFileActions(
        share = { prepare(it, BookFileAction.Share) },
        save = { prepare(it, BookFileAction.Save) },
    )
}

internal enum class BookFileAction(val error: Int) {
    Share(R.string.book_file_share_failed),
    Save(R.string.book_file_save_failed),
}

internal sealed interface BookFileEvent {
    data class Ready(val file: File, val displayName: String, val action: BookFileAction) : BookFileEvent
    data class Message(val text: Int) : BookFileEvent
}

internal class BookFileTransferViewModel(application: Application) : AndroidViewModel(application) {
    private val directory = File(application.cacheDir, "book-share")
    private val event = MutableStateFlow<BookFileEvent?>(null)
    val events = event.asStateFlow()
    private var operation: Job? = null

    fun prepare(book: Book, action: BookFileAction, local: Boolean? = null) {
        if (operation?.isActive == true || event.value != null) return
        transfer(action.error) {
            val name = bookExportFileName(book.displayTitle, book.displayAuthor)
            val staged = stageBookFile(getApplication(), book, directory, local)
            BookFileEvent.Ready(staged, name, action)
        }
    }

    fun consume(value: BookFileEvent): Boolean = event.compareAndSet(value, null)

    fun finishSave(name: String, target: Uri?) = transfer(BookFileAction.Save.error) {
        withContext(Dispatchers.IO) {
            val staged = File(directory, name)
            try {
                if (target != null) saveBookFile(getApplication(), staged, target)
            } finally {
                staged.delete()
            }
        }
        target?.let { BookFileEvent.Message(R.string.book_file_saved) }
    }

    private fun transfer(error: Int, block: suspend () -> BookFileEvent?) {
        operation = viewModelScope.launch {
            event.value = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Book file transfer failed", e)
                BookFileEvent.Message(error)
            }
        }
    }

    override fun onCleared() {
        (event.value as? BookFileEvent.Ready)?.file?.delete()
    }
}

private fun shareBookFile(context: Context, event: BookFileEvent.Ready) {
    val shared = FileProvider.getUriForFile(
        context, "${context.packageName}.book-share", event.file, event.displayName,
    )
    val send = Intent(Intent.ACTION_SEND).apply {
        type = EPUB_MIME
        putExtra(Intent.EXTRA_STREAM, shared)
        clipData = ClipData.newRawUri(null, shared)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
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

private suspend fun stageBookFile(context: Context, book: Book, directory: File, local: Boolean?): File {
    var staged: File? = null
    try {
        return withContext(Dispatchers.IO) {
            val edition = com.chmouel.liseur.reader.BookEditions.forBook(context, book)
            val archive = when (local) {
                true -> if (edition.hasLocal) edition.localFile else throw IOException("Edition unavailable")
                false -> edition.serverFile
                null -> edition.file
            }
            if (local != null && !archive.isFile) throw IOException("Edition unavailable")
            val source = archive.takeIf { it.isFile }?.let(Uri::fromFile)
                ?: book.openableUri()?.let(Uri::parse) ?: throw IOException("Book has no local file")
            val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
            directory.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
            directory.mkdirs()
            val file = File.createTempFile("book-", ".epub", directory)
            staged = file
            context.contentResolver.openInputStream(source)?.use { input ->
                file.outputStream().use { input.copyTo(it) }
            } ?: throw IOException("Could not read EPUB")
            file
        }
    } catch (e: Exception) {
        withContext(NonCancellable + Dispatchers.IO) { staged?.delete() }
        throw e
    }
}
