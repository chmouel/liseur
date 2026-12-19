package com.chmouel.liseur.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.KosyncPeer
import com.chmouel.liseur.data.db.WorkIdentityDao
import com.chmouel.liseur.data.kosync.KosyncAccountRepository
import com.chmouel.liseur.data.kosync.KosyncSetupOutcome
import com.chmouel.liseur.data.remote.PeerPositionSync
import com.chmouel.liseur.data.remote.LocalNetworkAccess
import com.chmouel.liseur.data.remote.RemoteAccountRepository
import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.data.remote.RemoteUrl
import com.chmouel.liseur.data.calibre.BookDownloadRepository
import com.chmouel.liseur.data.calibre.BulkBatch
import com.chmouel.liseur.data.calibre.BulkDownloadEstimate
import com.chmouel.liseur.data.calibre.BulkStopReason
import com.chmouel.liseur.data.remote.RemoteCatalogRepository
import com.chmouel.liseur.data.remote.PositionSyncStatus
import com.chmouel.liseur.data.remote.SetupFailure
import com.chmouel.liseur.data.remote.SetupResult
import com.chmouel.liseur.data.calibre.StorageUse
import com.chmouel.liseur.data.remote.SyncIdentity
import com.chmouel.liseur.data.remote.SyncReport
import com.chmouel.liseur.data.remote.SyncReporting
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.UploadPolicy
import com.chmouel.liseur.domain.displayAuthor
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.sync.PositionSyncCoordinator
import com.chmouel.liseur.sync.SyncScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun SetupFailure.toUiError(): AccountError = when (this) {
    SetupFailure.BadCredentials -> AccountError.BAD_CREDENTIALS
    SetupFailure.SignInRequired -> AccountError.SIGN_IN_REQUIRED
    SetupFailure.InsufficientScopes -> AccountError.INSUFFICIENT_SCOPES
    SetupFailure.WrongServer -> AccountError.WRONG_SERVER
    SetupFailure.InsecureTransport -> AccountError.INSECURE_TRANSPORT
    SetupFailure.AccountExists -> AccountError.ACCOUNT_EXISTS
    SetupFailure.RateLimited -> AccountError.RATE_LIMITED
    is SetupFailure.Unreachable ->
        if (httpMayWork) AccountError.UNREACHABLE_TRY_HTTP else AccountError.UNREACHABLE
}

/** What went wrong while connecting, phrased as something to act on. */
enum class AccountError {
    BAD_CREDENTIALS,

    /**
     * The server refused, and nothing was typed for it to refuse. Only
     * an open catalog can be connected to that way, so the message is
     * about the catalog rather than about a password (#219).
     */
    SIGN_IN_REQUIRED,
    WRONG_SERVER,
    UNREACHABLE,
    UNREACHABLE_TRY_HTTP,
    INSECURE_TRANSPORT,
    INSUFFICIENT_SCOPES,
    ACCOUNT_EXISTS,
    RATE_LIMITED,

    /** The phone is blocking the network the server lives on. */
    LOCAL_NETWORK_BLOCKED,
}

/**
 * Something waiting on the reader's answer to a permission prompt.
 *
 * The whole of what was submitted travels with it, because the prompt
 * stands between the button and the connection and the form underneath
 * it stays live: re-reading the fields afterwards would connect with a
 * password half-retyped in the meantime. It is also what makes resuming
 * possible at all, since [ServerAccountViewModel.connect] and its
 * siblings set the busy flag they themselves refuse to start under.
 *
 * [launched] is the prompt having been put up, which is not the same as
 * it having been answered. A rotation while the dialog is on screen
 * builds the screen again, and without this the new one would put up a
 * second dialog; the result of the first still finds its way home.
 */
data class LocalNetworkRequest(
    val id: Long,
    val action: Action,
    /** The form exactly as it was submitted, for the paths that connect. */
    val submitted: ServerAccountUiState? = null,
    val allowHttp: Boolean = false,
    /** Whether a refusal belongs against the sync address, not the catalog one. */
    val blockedKosync: Boolean = false,
    val launched: Boolean = false,
) {
    enum class Action {
        /** The connect form, whichever kind it is filled in for. */
        CONNECT,

        /** A kosync partner being paired on its own. */
        KOSYNC,

        /** An account already connected, whose permission went away. */
        SAVED,
    }
}

/** Which way a reader proves who they are to a liseur-sync server. */
enum class LiseurSyncSignIn {
    /** Username and password, which mint a device token. */
    PASSWORD,

    /** A device token made on the server and pasted in. */
    TOKEN,
}

/**
 * A book the server thought it recognised, but only by its title and
 * author.
 *
 * Two translations of the same novel look like this to a server, and so
 * do two editions with different text; exchanging positions between
 * them would land the reader in the wrong place. So nothing is
 * exchanged under a match like this until the reader has looked at it.
 */
data class WorkConfirmation(
    val bookUrl: String,
    val title: String,
    val author: String?,
)

data class ServerAccountUiState(
    val server: RemoteServer? = null,
    /** False until the stored server has been read; [server] is null before that too. */
    val serverLoaded: Boolean = false,
    val kind: ServerKind = ServerKind.BOOKORBIT,
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val apiKey: String = "",
    /** The liseur-sync sign-in mode and its pasted-token field. */
    val liseurSyncSignIn: LiseurSyncSignIn = LiseurSyncSignIn.PASSWORD,
    val deviceToken: String = "",
    val connecting: Boolean = false,
    val error: AccountError? = null,
    val storage: StorageUse = StorageUse(count = 0, bytes = 0),
    val syncStatus: PositionSyncStatus = PositionSyncStatus.Idle,
    val syncReport: SyncReport = SyncReport(),
    val identity: SyncIdentity? = null,
    val lostToRestore: Boolean = false,
    /** Matches the server was not sure about, waiting on the reader. */
    val confirmations: List<WorkConfirmation> = emptyList(),
    /** Books whose identifiers named two different works on the server. */
    val ambiguities: Int = 0,
    /** What to do with a book that arrives on this device. */
    val uploadPolicy: UploadPolicy = UploadPolicy.Default,
    /** Whether finishing a book clears its translations here and on the account. */
    val clearTranslationsOnFinish: Boolean = true,
    /** The bulk download that is running, or the last one's summary. */
    val bulkBatch: BulkBatch? = null,
    /** What a "download everything" would cost, once the reader asks. */
    val bulkEstimate: BulkDownloadEstimate? = null,
    /** True while the estimate is being worked out. */
    val estimating: Boolean = false,
    /** The KOReader sync partner paired alongside the catalog server. */
    val kosync: KosyncPeer? = null,
    val kosyncUrl: String = "",
    val kosyncUsername: String = "",
    val kosyncPassword: String = "",
    /** Whether connecting should create the account on the server first. */
    val kosyncRegister: Boolean = false,
    val kosyncConnecting: Boolean = false,
    val kosyncError: AccountError? = null,
    /** How the kosync partner's own last run went, apart from the summary. */
    val kosyncStatus: PositionSyncStatus = PositionSyncStatus.Idle,
    /** A permission prompt this screen is waiting on, if any. */
    val localNetworkRequest: LocalNetworkRequest? = null,
    /**
     * Whether the permission has been asked for on this screen yet.
     *
     * `shouldShowRequestPermissionRationale` answers false in two
     * opposite situations — nothing ever asked, and asked and refused
     * for good — so it means nothing until something has been asked.
     */
    val localNetworkAsked: Boolean = false,
    /** Whether the connected account's own addresses are out of reach. */
    val localNetworkBlocked: Boolean = false,
    /**
     * Whether the connect form is open over a connected account, so its
     * address can be corrected without disconnecting first.
     *
     * Disconnecting is the only way there was, and it deletes every
     * book the server has not been asked for yet. A reader whose server
     * moved, or who wants the shelf next door, should not have to pay
     * that to change a line of text.
     */
    val editingAddress: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ServerAccountViewModel(
    private val repository: RemoteAccountRepository,
    private val downloads: BookDownloadRepository,
    private val reporting: SyncReporting,
    private val positionSync: PositionSyncCoordinator,
    private val catalog: RemoteCatalogRepository,
    private val appSettings: AppSettingsRepository,
    private val identityDao: WorkIdentityDao,
    private val bookDao: BookDao,
    private val kosyncAccount: KosyncAccountRepository,
    private val localNetwork: LocalNetworkAccess,
    private val beginConnection: () -> () -> Unit = { {} },
    books: Flow<List<Book>> = bookDao.observeAll(),
) : ViewModel() {

    private val _state = MutableStateFlow(ServerAccountUiState())
    val state: StateFlow<ServerAccountUiState> = _state.asStateFlow()

    private var lastLocalNetworkRequest = 0L

    private var localNetworkCheck: Job? = null

    init {
        viewModelScope.launch {
            combine(repository.server, kosyncAccount.peer) { server, peer ->
                server to peer
            }.collect { (server, peer) ->
                _state.update { state ->
                    state.copy(
                        server = server,
                        serverLoaded = true,
                        kosync = peer,
                    )
                }
                recheckLocalNetwork(server, peer)
            }
        }
        viewModelScope.launch {
            downloads.storage.collect { use ->
                _state.update { it.copy(storage = use) }
            }
        }
        viewModelScope.launch {
            reporting.status.collect { status ->
                _state.update {
                    it.copy(
                        syncStatus = status,
                        kosyncStatus = reporting.statusOf(PeerPositionSync.KOSYNC),
                    )
                }
                // Every settled run can change who owns what and what is
                // left over, so the answer is re-read rather than cached.
                refreshDiagnostics()
            }
        }
        viewModelScope.launch {
            appSettings.accountLostToRestore.collect { lost ->
                _state.update { it.copy(lostToRestore = lost) }
            }
        }
        viewModelScope.launch {
            appSettings.settings.collect { settings ->
                _state.update {
                    it.copy(
                        uploadPolicy = settings.uploadPolicy,
                        clearTranslationsOnFinish = settings.clearTranslationsOnFinish,
                    )
                }
            }
        }
        viewModelScope.launch {
            reporting.report.collect { report ->
                _state.update { it.copy(syncReport = report) }
            }
        }
        viewModelScope.launch {
            downloads.bulkBatch.collect { batch ->
                _state.update { it.copy(bulkBatch = batch) }
            }
        }
        viewModelScope.launch {
            // The questions a liseur-sync server could not answer on its
            // own. They belong to the account, so they are observed for
            // whichever account is connected, and there are none to
            // observe for the other kinds.
            repository.server.flatMapLatest { server ->
                if (server?.kind != ServerKind.LISEUR_SYNC) {
                    flowOf(emptyList<WorkConfirmation>() to 0)
                } else {
                    combine(
                        identityDao.observeAwaitingAnswer(server.accountKey),
                        identityDao.observeAmbiguityCount(server.accountKey),
                        books,
                    ) { aliases, ambiguities, books ->
                        val byUrl = books.associateBy { it.url }
                        aliases.mapNotNull { alias ->
                            byUrl[alias.bookUrl]?.let {
                                WorkConfirmation(
                                    bookUrl = alias.bookUrl,
                                    title = it.displayTitle,
                                    author = it.displayAuthor,
                                )
                            }
                        } to ambiguities
                    }
                }
            }.collect { (confirmations, ambiguities) ->
                _state.update { it.copy(confirmations = confirmations, ambiguities = ambiguities) }
            }
        }
    }

    private suspend fun refreshDiagnostics() {
        positionSync.refreshUnresolved()
        _state.update { it.copy(identity = positionSync.identity()) }
    }

    /** Reconciles reading positions now, for the "Sync now" button. */
    fun syncPositions() {
        viewModelScope.launch { positionSync.request(SyncScope.Manual) }
    }

    fun setKind(value: ServerKind) = _state.update { it.copy(kind = value, error = null) }

    fun setApiKey(value: String) = _state.update { it.copy(apiKey = value, error = null) }

    fun setUrl(value: String) = _state.update { it.copy(url = value, error = null) }

    fun setUsername(value: String) = _state.update { it.copy(username = value, error = null) }

    fun setPassword(value: String) = _state.update { it.copy(password = value, error = null) }

    fun setLiseurSyncSignIn(value: LiseurSyncSignIn) =
        _state.update { it.copy(liseurSyncSignIn = value, error = null) }

    fun setDeviceToken(value: String) =
        _state.update { it.copy(deviceToken = value.trim(), error = null) }

    fun setKosyncUrl(value: String) =
        _state.update { it.copy(kosyncUrl = value, kosyncError = null) }

    fun setKosyncUsername(value: String) =
        _state.update { it.copy(kosyncUsername = value, kosyncError = null) }

    fun setKosyncPassword(value: String) =
        _state.update { it.copy(kosyncPassword = value, kosyncError = null) }

    fun setKosyncRegister(value: Boolean) =
        _state.update { it.copy(kosyncRegister = value, kosyncError = null) }

    /** Pairs the KOReader sync partner, then asks it where everything is. */
    fun connectKosync() {
        val current = _state.value
        if (current.kosyncConnecting) return
        if (current.kosyncUrl.isBlank() ||
            current.kosyncUsername.isBlank() ||
            current.kosyncPassword.isBlank()
        ) {
            return
        }
        _state.update { it.copy(kosyncConnecting = true, kosyncError = null) }
        viewModelScope.launch {
            if (localNetwork.blocks(current.kosyncUrl.trim())) {
                park(LocalNetworkRequest.Action.KOSYNC, current, blockedKosync = true)
                return@launch
            }
            runKosyncConnect(current)
        }
    }

    private suspend fun runKosyncConnect(current: ServerAccountUiState) {
        val outcome = kosyncAccount.connect(
            url = current.kosyncUrl,
            username = current.kosyncUsername,
            password = current.kosyncPassword,
            register = current.kosyncRegister,
        )
        _state.update {
            when (outcome) {
                KosyncSetupOutcome.Success ->
                    it.copy(kosyncConnecting = false, kosyncPassword = "", kosyncRegister = false)
                is KosyncSetupOutcome.Failure ->
                    it.copy(kosyncConnecting = false, kosyncError = outcome.reason.toUiError())
            }
        }
        if (outcome == KosyncSetupOutcome.Success) {
            positionSync.request(SyncScope.Full)
        }
    }

    fun disconnectKosync() {
        viewModelScope.launch { kosyncAccount.disconnect() }
    }

    /**
     * Answers the "is this the same book?" question.
     *
     * A yes starts exchanging positions under that name on the next run.
     * A no is remembered rather than acted on and forgotten: the book
     * would otherwise be resolved again and the same question asked
     * again, forever.
     */
    fun answerConfirmation(bookUrl: String, sameBook: Boolean) {
        val peerId = _state.value.server
            ?.takeIf { it.kind == ServerKind.LISEUR_SYNC }
            ?.accountKey ?: return
        viewModelScope.launch {
            if (sameBook) {
                identityDao.confirm(bookUrl, peerId)
                positionSync.request(SyncScope.Full)
            } else {
                identityDao.reject(bookUrl, peerId)
            }
        }
    }

    fun connect(allowHttp: Boolean = false) {
        val current = _state.value
        if (current.connecting) return
        if (!current.readyToConnect()) return
        _state.update { it.copy(connecting = true, error = null, kosyncError = null) }

        viewModelScope.launch {
            val blocked = blockedForConnect(current)
            if (blocked != null) {
                park(LocalNetworkRequest.Action.CONNECT, current, allowHttp, blocked)
                return@launch
            }
            runConnect(current, allowHttp)
        }
    }

    /**
     * The connection itself, over what was submitted rather than over
     * whatever the form holds now.
     */
    private suspend fun runConnect(current: ServerAccountUiState, allowHttp: Boolean) {
        val reportConnection = beginConnection()
        // A batch downloading against the account about to be left has
        // to be stopped before it is left, exactly as `disconnect()`
        // stops one. Publishing first would retire the account's books
        // underneath work already running: queued items would fail on
        // their own "unknown book" check without ending the batch, and
        // anything already past its account check would carry on
        // fetching into rows nothing points at any more.
        //
        // Handed to the connect call rather than run here, so that it
        // happens only once the server has answered. An address that
        // turns out to be a typo publishes nothing, and must therefore
        // cost nothing: a batch is an hour of somebody's evening.
        //
        // And only where the account may actually change. A reader
        // fixing a typo in their own address, or adding the trailing
        // slash back, is not leaving anything.
        val stopDownloads: suspend () -> Unit = {
            if (current.switchesAccount()) downloads.cancelAll(BulkStopReason.ACCOUNT_CHANGED)
        }
        if (current.kind == ServerKind.CUSTOM) {
            connectCustom(current, allowHttp, stopDownloads, reportConnection)
            return
        }
        val result = when (current.kind) {
            ServerKind.CALIBRE -> repository.connectCalibre(
                url = current.url,
                username = current.username.trim(),
                password = current.password,
                allowHttp = allowHttp,
                beforePublish = stopDownloads,
            )
            ServerKind.KOMGA -> repository.connectKomga(
                url = current.url,
                apiKey = current.apiKey.trim(),
                allowHttp = allowHttp,
                beforePublish = stopDownloads,
            )
            ServerKind.LISEUR_SYNC -> when (current.liseurSyncSignIn) {
                LiseurSyncSignIn.PASSWORD -> repository.connectLiseurSync(
                    url = current.url,
                    username = current.username.trim(),
                    password = current.password,
                    allowHttp = allowHttp,
                    beforePublish = stopDownloads,
                )
                LiseurSyncSignIn.TOKEN -> repository.connectLiseurSyncToken(
                    url = current.url,
                    token = current.deviceToken,
                    allowHttp = allowHttp,
                    beforePublish = stopDownloads,
                )
            }
            ServerKind.BOOKORBIT -> repository.connectBookOrbit(
                url = current.url,
                username = current.username.trim(),
                password = current.password,
                allowHttp = allowHttp,
                beforePublish = stopDownloads,
            )
        }
        if (result is SetupResult.Success) {
            runCatching { reportConnection() }
            fetchCatalogAndPositions()
            appSettings.setAccountLostToRestore(false)
        }
        _state.update {
            when (result) {
                is SetupResult.Success -> it.copy(
                    connecting = false,
                    password = "",
                    apiKey = "",
                    deviceToken = "",
                    kosyncRegister = false,
                    editingAddress = false,
                )
                is SetupResult.Failure ->
                    it.copy(connecting = false, error = result.reason.toUiError())
            }
        }
    }

    /**
     * Opens the connect form over the connected account, filled in.
     *
     * The secret goes back into the field it came from, so correcting
     * an address is a matter of editing one line rather than finding a
     * password again. Where the address still names the same account,
     * connecting keeps every book; where it does not, this is the same
     * account switch the form has always been able to make.
     */
    fun editAddress() {
        val server = _state.value.server ?: return
        // A Custom connection with no catalog has no address this form
        // can edit: what it shows is its sync partner, which is the
        // card below's to change.
        if (server.kind == ServerKind.CUSTOM && server.catalogUrl == null) return
        val credentials = server.credentials
        _state.update {
            it.copy(
                editingAddress = true,
                error = null,
                kind = server.kind,
                url = editableAddress(server),
                username = server.username.orEmpty(),
                password = (credentials as? RemoteCredentials.Basic)?.password.orEmpty(),
                apiKey = (credentials as? RemoteCredentials.ApiKey)?.key.orEmpty(),
                deviceToken = (credentials as? RemoteCredentials.Bearer)?.token.orEmpty(),
                // A liseur-sync account holds a device token however it
                // was signed in, and the password it was signed in with
                // is not kept. Offering the password form would leave
                // the reader with two empty fields and a dead Connect
                // button beside a credential that is right there.
                liseurSyncSignIn = if (credentials is RemoteCredentials.Bearer) {
                    LiseurSyncSignIn.TOKEN
                } else {
                    it.liseurSyncSignIn
                },
                // The sync half is not this form's to speak for, and
                // what it left behind cannot be submitted: a connection
                // made earlier by this same screen leaves its address
                // and name standing while clearing the password, which
                // reads as half a pair and refuses the whole form. The
                // partner has its own card below.
                kosyncUrl = "",
                kosyncUsername = "",
                kosyncPassword = "",
                kosyncRegister = false,
                kosyncError = null,
            )
        }
    }

    /** Closes the form again, leaving the connection as it was. */
    fun cancelEditAddress() {
        _state.update {
            it.copy(
                editingAddress = false,
                error = null,
                password = "",
                apiKey = "",
                deviceToken = "",
                kosyncUrl = "",
                kosyncUsername = "",
                kosyncPassword = "",
                kosyncRegister = false,
                kosyncError = null,
            )
        }
    }

    /** Re-probes the saved account, e.g. after fixing a permission server-side. */
    fun retryCapabilities() {
        if (_state.value.connecting) return
        _state.update { it.copy(connecting = true, error = null) }
        viewModelScope.launch {
            if (repository.refreshCapabilities() is SetupResult.Success) {
                fetchCatalogAndPositions()
            }
            _state.update { it.copy(connecting = false) }
        }
    }

    /**
     * Which of a submitted form's addresses the phone will not let this
     * app reach, or null if it will reach all of them.
     *
     * Both of a Custom connection are asked about: its catalog and its
     * sync server are two machines, and either of them may be the one
     * in the spare room. The answer says which, so a refusal lands
     * under the field it belongs to.
     */
    private suspend fun blockedForConnect(current: ServerAccountUiState): Boolean? = when {
        localNetwork.blocks(current.url.trim()) -> false
        current.kind == ServerKind.CUSTOM &&
            localNetwork.blocks(current.kosyncUrl.trim()) -> true
        else -> null
    }

    /** Holds an action still, and asks the screen to put the prompt up. */
    private fun park(
        action: LocalNetworkRequest.Action,
        submitted: ServerAccountUiState? = null,
        allowHttp: Boolean = false,
        blockedKosync: Boolean = false,
    ) {
        _state.update {
            it.copy(
                localNetworkRequest = LocalNetworkRequest(
                    id = ++lastLocalNetworkRequest,
                    action = action,
                    submitted = submitted,
                    allowHttp = allowHttp,
                    blockedKosync = blockedKosync,
                ),
            )
        }
    }

    /**
     * The prompt for [id] is on screen.
     *
     * Marked before it is shown rather than after it is answered, so a
     * screen rebuilt by a rotation while the dialog is up finds the
     * asking already done.
     */
    fun onLocalNetworkRequestLaunched(id: Long) {
        _state.update {
            val request = it.localNetworkRequest
            if (request?.id != id || request.launched) it
            else it.copy(localNetworkRequest = request.copy(launched = true))
        }
    }

    /** Asks for the permission again for an account already connected. */
    fun askLocalNetworkAgain() {
        if (_state.value.localNetworkRequest != null) return
        park(LocalNetworkRequest.Action.SAVED)
    }

    /**
     * What the reader said.
     *
     * The request is spent before anything is done with it, so a
     * duplicate callback — or a screen that comes back and reports the
     * same answer again — cannot connect twice.
     */
    fun onLocalNetworkResult(granted: Boolean) {
        val request = _state.value.localNetworkRequest ?: return
        _state.update { it.copy(localNetworkRequest = null, localNetworkAsked = true) }
        // A background run asks afresh every time, but a live
        // notification stream is opened once and held, so it is told
        // the answer has moved.
        localNetwork.recheck()
        viewModelScope.launch {
            if (granted) resume(request) else refuse(request)
        }
    }

    private suspend fun resume(request: LocalNetworkRequest) = when (request.action) {
        LocalNetworkRequest.Action.CONNECT ->
            request.submitted?.let { runConnect(it, request.allowHttp) } ?: Unit
        LocalNetworkRequest.Action.KOSYNC ->
            request.submitted?.let { runKosyncConnect(it) } ?: Unit
        LocalNetworkRequest.Action.SAVED -> {
            refreshLocalNetworkAccess()
            positionSync.request(SyncScope.Full, System.currentTimeMillis())
            Unit
        }
    }

    private fun refuse(request: LocalNetworkRequest) {
        _state.update {
            when (request.action) {
                LocalNetworkRequest.Action.CONNECT -> if (request.blockedKosync) {
                    it.copy(connecting = false, kosyncError = AccountError.LOCAL_NETWORK_BLOCKED)
                } else {
                    it.copy(connecting = false, error = AccountError.LOCAL_NETWORK_BLOCKED)
                }
                LocalNetworkRequest.Action.KOSYNC -> it.copy(
                    kosyncConnecting = false,
                    kosyncError = AccountError.LOCAL_NETWORK_BLOCKED,
                )
                LocalNetworkRequest.Action.SAVED -> it.copy(localNetworkBlocked = true)
            }
        }
    }

    /**
     * Whether the connected account has anywhere it can no longer
     * reach.
     *
     * Both of the server's addresses, because a Custom connection
     * catalogs at one and syncs at another; and the kosync partner's
     * only when the connected server is one the pairing belongs to. A
     * pairing stranded by an account switch is shown so that it can be
     * disconnected, and nothing will dial it — asking for a permission
     * on its behalf would be a prompt for a machine this account never
     * talks to. That is the test [com.chmouel.liseur.data.kosync.KosyncPositionSync]
     * applies before it runs, kept in step with it here.
     *
     * Recomputed whenever the stored account changes, not only on
     * resume: the row arrives from Room after the screen is built, and
     * a check that ran before it landed would find nothing stored,
     * answer "not blocked", and leave a reader on Android 17 with the
     * original timeout and no way to grant anything. Each run replaces
     * the one before it, so a slow lookup cannot land on top of a
     * newer answer.
     */
    private fun recheckLocalNetwork(server: RemoteServer?, peer: KosyncPeer?) {
        localNetworkCheck?.cancel()
        localNetworkCheck = viewModelScope.launch {
            val addresses = listOfNotNull(
                server?.baseUrl,
                server?.catalogUrl,
                // Both halves matter and both have bitten: a pairing
                // the connected account does not use is never dialled,
                // and neither is one whose stored key this Keystore
                // cannot read back -- a database restored onto another
                // phone. Granting the permission would not help either.
                peer?.baseUrl?.takeIf {
                    server?.kind?.hostsKosyncPeer == true && peer.credentials != null
                },
            ).distinct()
            val blocked = addresses.any { localNetwork.blocks(it) }
            _state.update { it.copy(localNetworkBlocked = blocked) }
        }
    }

    /**
     * The same question asked again on resume, so coming back from the
     * system settings page clears the notice without the reader doing
     * anything else.
     */
    fun refreshLocalNetworkAccess() {
        // Called on resume, which is how a grant made in the system
        // settings app gets back here at all.
        val moved = localNetwork.recheck()
        val current = _state.value
        recheckLocalNetwork(current.server, current.kosync)
        // And a grant made over there deserves the same sync a grant
        // made in the prompt gets. Without it the account keeps the
        // stale blocked failure until a page turn or a manual Sync now:
        // the app's own foreground refresh is debounced, and a trip to
        // the settings app is well inside that minute.
        if (moved && localNetwork.granted) {
            // And the refusal it left on the form is spent. Otherwise
            // the notice stays up offering the settings page a reader
            // has just come back from -- the rationale API answers
            // false after a grant as readily as before the first ask,
            // so the button cannot tell on its own -- and the way out
            // is to notice that Connect works now.
            _state.update {
                it.copy(
                    error = it.error.takeUnless { e -> e == AccountError.LOCAL_NETWORK_BLOCKED },
                    kosyncError = it.kosyncError
                        .takeUnless { e -> e == AccountError.LOCAL_NETWORK_BLOCKED },
                )
            }
            viewModelScope.launch {
                positionSync.request(SyncScope.Full, System.currentTimeMillis())
            }
        }
    }

    /**
     * A newly connected server's books, and then where they were read.
     *
     * Connecting is the one moment nothing about this account is known
     * yet, so both halves are worth doing at once -- and the catalog
     * walk that has just finished is handed to the sync rather than
     * being done again. Neither is tied to this screen, which is
     * usually gone the moment the account turns green.
     */
    private fun fetchCatalogAndPositions() {
        catalog.refreshDetached { refreshed ->
            if (!refreshed.completed) return@refreshDetached
            positionSync.request(
                SyncScope.Full,
                System.currentTimeMillis(),
                refreshed.forSync(),
            )
        }
    }

    fun setUploadPolicy(policy: UploadPolicy) {
        viewModelScope.launch { appSettings.setUploadPolicy(policy) }
    }

    fun setClearTranslationsOnFinish(enabled: Boolean) {
        viewModelScope.launch { appSettings.setClearTranslationsOnFinish(enabled) }
    }

    fun setKoboToken(value: String) {
        viewModelScope.launch { repository.setKoboToken(value.ifBlank { null }) }
    }

    /**
     * Connects a Custom server, whose form holds two addresses.
     *
     * Its own path because it is the only kind whose connection is not
     * one probe: the catalog and the sync server are asked separately
     * and reported separately, so the reader is told which of the two
     * they mistyped rather than that "the server" said no.
     */
    private suspend fun connectCustom(
        current: ServerAccountUiState,
        allowHttp: Boolean,
        beforePublish: suspend () -> Unit,
        reportConnection: () -> Unit,
    ) {
        val result = repository.connectCustom(
            beforePublish = beforePublish,
            catalogUrl = current.url.trim(),
            username = current.username.trim(),
            password = current.password,
            kosyncUrl = current.kosyncUrl.trim(),
            kosyncUsername = current.kosyncUsername.trim(),
            kosyncPassword = current.kosyncPassword,
            kosyncRegister = current.kosyncRegister,
            allowHttp = allowHttp,
            // Changing the catalog address says nothing about the sync
            // partner, which has its own card further down the screen.
            // The pairing's password is not kept — only a value derived
            // from it — so the form could not offer the peer back even
            // if it wanted to, and empty fields must not read as "take
            // it away".
            // Only an edit that stays on the same kind of connection
            // leaves the partner alone.
            speaksForKosync = !(
                current.editingAddress &&
                    current.server?.kind == ServerKind.CUSTOM
                ),
        )
        if (result.connected) {
            runCatching { reportConnection() }
            _state.update {
                it.copy(
                    connecting = false,
                    password = "",
                    kosyncPassword = "",
                    kosyncRegister = false,
                    error = null,
                    kosyncError = null,
                    editingAddress = false,
                )
            }
            // With no catalog there is no walk to wait for, and waiting
            // for one would mean the first sync never ran: the ordinary
            // path starts the position sync only once a refresh has
            // *completed*, and a connection with nothing to refresh
            // never completes one.
            if (current.url.isBlank()) {
                positionSync.request(SyncScope.Full, System.currentTimeMillis())
            } else {
                fetchCatalogAndPositions()
            }
            return
        }
        _state.update {
            it.copy(
                connecting = false,
                error = result.catalog?.toUiError(),
                kosyncError = result.kosync?.toUiError(),
            )
        }
    }

    /** Whether enough of the form is filled in to be worth trying. */
    private fun ServerAccountUiState.credentialsSupplied(): Boolean = when (kind) {
        ServerKind.CALIBRE -> username.isNotBlank() && password.isNotBlank()
        ServerKind.KOMGA -> apiKey.isNotBlank()
        ServerKind.LISEUR_SYNC -> when (liseurSyncSignIn) {
            LiseurSyncSignIn.PASSWORD -> username.isNotBlank() && password.isNotBlank()
            LiseurSyncSignIn.TOKEN -> deviceToken.isNotBlank()
        }
        // BookOrbit offers a native client nothing but a password, so
        // both fields are needed. The password buys a session and is
        // not kept; the form says so.
        ServerKind.BOOKORBIT -> username.isNotBlank() && password.isNotBlank()
        // Either address is a connection on its own, and each one's
        // credentials are its own business: an OPDS catalog is often
        // open to anyone, while a kosync server always wants a name and
        // a password. Half a pair is refused rather than guessed at —
        // a name with no password would otherwise quietly become an
        // anonymous connection that works, which is not what was typed.
        ServerKind.CUSTOM -> {
            val catalogReady = url.isBlank() ||
                username.isBlank() == password.isBlank()
            val kosyncReady = kosyncUrl.isBlank() ||
                (kosyncUsername.isNotBlank() && kosyncPassword.isNotBlank())
            (url.isNotBlank() || kosyncUrl.isNotBlank()) && catalogReady && kosyncReady
        }
    }

    /** The same test the Connect button is enabled by. */
    internal fun ServerAccountUiState.readyToConnect(): Boolean =
        credentialsSupplied() && (kind == ServerKind.CUSTOM || url.isNotBlank())

    /**
     * Works out what fetching everything would cost, and shows it.
     *
     * Reading free space touches the filesystem, so it is asked for
     * only when the reader reaches for the action rather than kept
     * fresh in the background.
     */
    fun askToDownloadAll() {
        if (_state.value.estimating) return
        _state.update { it.copy(estimating = true) }
        viewModelScope.launch {
            // Cleared however it goes. The flag is also what keeps a
            // second tap from starting a second estimate, so a throw
            // that left it standing would take the action with it until
            // the process was restarted.
            val estimate = runCatching { downloads.bulkEstimate() }
                .onFailure { Log.w(TAG, "could not work out what downloading everything would cost", it) }
                .getOrNull()
            _state.update { it.copy(estimating = false, bulkEstimate = estimate) }
        }
    }

    fun dismissDownloadAll() = _state.update { it.copy(bulkEstimate = null) }

    /** Starts the batch, of however many books the reader settled on. */
    fun downloadAll(limit: Int? = null) {
        val current = _state.value
        val accountKey = current.server?.accountKey ?: return
        // The books the dialog quoted, not a fresh count: the shelf may
        // have moved while it was open, and the reader agreed to a
        // price for a particular set.
        val priced = current.bulkEstimate?.urls.orEmpty()
        val only = when {
            priced.isEmpty() -> null
            limit == null -> priced
            else -> priced.take(limit.coerceAtLeast(0))
        }
        _state.update { it.copy(bulkEstimate = null) }
        viewModelScope.launch { downloads.enqueueAll(accountKey, only) }
    }

    fun cancelDownloadAll() {
        viewModelScope.launch { downloads.cancelAll() }
    }

    /** Clears the summary of a batch that has ended. */
    fun dismissBatch() {
        viewModelScope.launch { downloads.dismissBatch() }
    }

    fun disconnect() {
        viewModelScope.launch {
            // Before the account goes: work queued against it would
            // otherwise be handed to whatever is connected next, and the
            // books it left mid-flight would sit queued forever.
            downloads.cancelAll(BulkStopReason.ACCOUNT_CHANGED)
            repository.disconnect()
            // The kosync partner stands on its own: its lifecycle is
            // deliberately not the catalog's, and its Room flow has
            // nothing new to re-emit after this reset.
            val kept = _state.value
            _state.value = ServerAccountUiState(
                serverLoaded = true,
                kosync = kept.kosync,
                kosyncStatus = kept.kosyncStatus,
            )
        }
    }

    companion object {
        private const val TAG = "ServerAccountViewModel"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = checkNotNull(this[APPLICATION_KEY]).container
                ServerAccountViewModel(
                    repository = container.remoteAccount,
                    downloads = container.bookDownloads,
                    reporting = container.syncReporting,
                    positionSync = container.positionSync,
                    catalog = container.remoteCatalog,
                    appSettings = container.appSettings,
                    identityDao = container.database.workIdentityDao(),
                    bookDao = container.database.bookDao(),
                    kosyncAccount = container.kosyncAccount,
                    localNetwork = container.localNetwork,
                    beginConnection = {
                        val capture = container.usageReporting.beginSession()
                        val report: () -> Unit = { capture(com.chmouel.liseur.insights.UsageEvent.LIBRARY_CONNECTED) }
                        report
                    },
                    books = container.libraryRepository.books,
                )
            }
        }
    }
}

/**
 * The address the connect form should hold when it opens over a
 * connected account.
 *
 * A Custom connection with no catalog holds its sync server in
 * `baseUrl`, which is not what this field is for: offering it would ask
 * the reader to walk their kosync server for books.
 */
internal fun editableAddress(server: RemoteServer): String = when (server.kind) {
    ServerKind.CUSTOM -> server.catalogUrl.orEmpty()
    else -> server.catalogUrl ?: server.baseUrl
}

/**
 * Whether submitting this form would leave the account it opened over.
 *
 * Asked before anything is published, because what a switch costs has
 * to be paid first: a bulk download running against the account being
 * left is stopped, the way disconnecting stops one. Waiting until the
 * new account is stored would be asking work already in flight about
 * rows that had just been retired underneath it.
 *
 * Read the other way round from the repository's own test, which
 * compares what the server *answered* with. This one only has what was
 * typed, so it says no only where the two plainly name the same
 * account, and yes wherever it cannot tell. A batch stopped in an
 * abundance of caution can be started again; one that ran on into a
 * retired account leaves files nothing points at.
 */
internal fun ServerAccountUiState.switchesAccount(): Boolean {
    val server = server ?: return false
    // The form only stands over a live connection while its address is
    // being edited. Otherwise there is no account to leave.
    if (!editingAddress) return false
    if (kind != server.kind) return true
    if (!RemoteUrl.sameAddress(editableAddress(server), url.trim())) return true
    if (username.trim() != server.username.orEmpty()) return true
    // A kind whose account is named by its credential rather than by a
    // name beside the address: the same URL with a different key is a
    // different account, and only the credential can say so.
    return when (kind) {
        ServerKind.KOMGA ->
            apiKey.trim() != (server.credentials as? RemoteCredentials.ApiKey)?.key
        ServerKind.LISEUR_SYNC ->
            liseurSyncSignIn == LiseurSyncSignIn.TOKEN &&
                deviceToken.trim() != (server.credentials as? RemoteCredentials.Bearer)?.token
        else -> false
    }
}
