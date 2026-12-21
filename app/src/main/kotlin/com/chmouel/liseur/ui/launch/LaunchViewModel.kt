package com.chmouel.liseur.ui.launch

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.R
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.reader.ListeningRequest
import com.chmouel.liseur.ui.library.listeningRequestFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class LaunchResolution(
    val request: LaunchRequest,
    val book: Book? = null,
    val fileUrl: String? = null,
    val error: Int? = null,
    val listening: ListeningRequest? = null,
)

class LaunchViewModel(
    private val savedState: SavedStateHandle,
    private val requests: LaunchRequests,
    private val flushReader: suspend () -> Boolean,
    private val continuation: suspend () -> Book?,
    private val listening: suspend () -> ListeningBook?,
    private val listeningRequestFor: suspend (String) -> ListeningRequest,
    private val openable: (Book) -> String? = { it.openableUri() },
    private val reportError: (Throwable) -> Unit,
) : ViewModel() {
    private val _ready = MutableStateFlow<LaunchResolution?>(null)
    val ready = _ready.asStateFlow()
    private val _resolving = MutableStateFlow(false)
    val resolving = _resolving.asStateFlow()

    init {
        val action = savedState.get<String>(PENDING_ACTION)
        LaunchTarget.entries.firstOrNull { it.action == action }?.let(requests::restore)
        viewModelScope.launch {
            requests.pending.collectLatest { request ->
                _ready.value = null
                val listen = request?.target == LaunchTarget.LISTEN
                val openReader = listen || request?.target == LaunchTarget.CONTINUE
                _resolving.value = openReader
                savedState[PENDING_ACTION] = request?.takeIf { it.shortcut }?.target?.action
                if (request == null) return@collectLatest
                val result = try {
                    if (openReader) {
                        if (!flushReader()) {
                            LaunchResolution(request, error = R.string.reader_position_not_saved)
                        } else {
                            if (!requests.owns(request)) return@collectLatest
                            val target = if (listen) listening() else null
                            val book = if (listen) target?.book else continuation()
                            val playback = target?.let {
                                if (it.resume) ListeningRequest.Resume else listeningRequestFor(it.book.url)
                            }
                            LaunchResolution(request, book, book?.let(openable), listening = playback)
                        }
                    } else {
                        LaunchResolution(request)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportError(e)
                    LaunchResolution(request, error = R.string.shortcut_open_failed)
                }
                if (requests.owns(request)) {
                    _ready.value = result
                    _resolving.value = false
                }
            }
        }
    }

    fun handled(request: LaunchRequest) {
        if (!requests.owns(request)) return
        savedState[PENDING_ACTION] = null
        requests.consume(request)
        _ready.value = null
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(LaunchViewModel::class.java))
            @Suppress("UNCHECKED_CAST")
            return LaunchViewModel(
                savedState = extras.createSavedStateHandle(),
                requests = LaunchRequests.shared,
                flushReader = container.readingPositions::flushLastReader,
                continuation = { container.database.bookDao().continuationBook() },
                listening = { container.listeningBook().first() },
                listeningRequestFor = container::listeningRequestFor,
                reportError = { android.util.Log.e("launcher-shortcut", "Could not open shortcut", it) },
            ) as T
        }
    }

    companion object {
        internal const val PENDING_ACTION = "shortcut_pending_action"
    }
}
