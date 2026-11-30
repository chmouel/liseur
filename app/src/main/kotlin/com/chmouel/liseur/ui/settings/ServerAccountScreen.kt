package com.chmouel.liseur.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.chmouel.liseur.R
import com.chmouel.liseur.sync.LibrarySyncBackend
import com.chmouel.liseur.data.calibre.BulkBatch
import com.chmouel.liseur.data.calibre.BulkDownloadEstimate
import com.chmouel.liseur.data.calibre.limitedTo
import com.chmouel.liseur.data.calibre.BulkStopReason
import com.chmouel.liseur.data.calibre.SpaceVerdict
import com.chmouel.liseur.data.calibre.StorageUse
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.LocalNetworkAccess
import com.chmouel.liseur.data.remote.PositionSyncStatus
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SyncIdentity
import com.chmouel.liseur.data.remote.SyncReport
import com.chmouel.liseur.data.settings.UploadPolicy
import com.chmouel.liseur.ui.BusyIndicator
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.messageRes
import com.chmouel.liseur.ui.windowWidth

/**
 * One screen for the whole book-server account: the user picks a kind of
 * server, gives an address and a way in, and the app works out the rest.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerAccountScreen(
    state: ServerAccountUiState,
    onKindChange: (ServerKind) -> Unit,
    onUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onLiseurSyncSignInChange: (LiseurSyncSignIn) -> Unit,
    onDeviceTokenChange: (String) -> Unit,
    onConnect: (Boolean) -> Unit,
    onRetryCapabilities: () -> Unit,
    onKoboToken: (String) -> Unit,
    onSetUploadPolicy: (UploadPolicy) -> Unit,
    onSetClearTranslationsOnFinish: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onSyncNow: () -> Unit,
    onAnswerConfirmation: (String, Boolean) -> Unit,
    onAskDownloadAll: () -> Unit,
    onDismissDownloadAll: () -> Unit,
    onDownloadAll: (Int?) -> Unit,
    onEditAddress: () -> Unit,
    onCancelEditAddress: () -> Unit,
    onCancelDownloadAll: () -> Unit,
    onDismissBatch: () -> Unit,
    onKosyncUrlChange: (String) -> Unit,
    onKosyncUsernameChange: (String) -> Unit,
    onKosyncPasswordChange: (String) -> Unit,
    onKosyncRegisterChange: (Boolean) -> Unit,
    onKosyncConnect: () -> Unit,
    onKosyncDisconnect: () -> Unit,
    onLocalNetworkRequestLaunched: (Long) -> Unit,
    onLocalNetworkResult: (Boolean) -> Unit,
    onAskLocalNetworkAgain: () -> Unit,
    onRefreshLocalNetworkAccess: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    librarySync: LibrarySyncBackend = LibrarySyncBackend.None,
    initialProvider: ServerProviderChoice? = null,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val localNetwork = rememberLocalNetworkPrompt(
        request = state.localNetworkRequest,
        asked = state.localNetworkAsked,
        onLaunched = onLocalNetworkRequestLaunched,
        onResult = onLocalNetworkResult,
    )
    var confirmDisconnectVisible by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val server = state.server
    val paired = state.kosync != null && server?.kind?.hostsKosyncPeer == true
    val serverRowState = resolveBookServerRowState(
        server = server,
        syncStatus = state.syncStatus,
        syncReport = state.syncReport,
        paired = paired,
    )
    val serverSummary = server?.let { current ->
        val (labelRes, tone) = serverConnectionBadge(serverRowState)
        ConnectedProviderSummary(
            choice = ServerProviderChoice.Remote(current.kind),
            title = stringResource(current.kind.labelRes()),
            detailSubtitle = "",
            badge = ProviderStatusBadge(
                label = stringResource(labelRes),
                tone = tone,
            ),
        )
    }
    val flavorSummaries = rememberFlavorConnectedProviders()
    val allSummaries = listOfNotNull(serverSummary) + flavorSummaries
    val statusBadges = remember(allSummaries) {
        allSummaries.associate { it.choice to it.badge }
    }
    val connectedFlavorIds = remember(flavorSummaries) {
        flavorSummaries
            .filter { it.activeConnection }
            .mapNotNull { (it.choice as? ServerProviderChoice.Flavor)?.providerId }
            .toSet()
    }
    var userPickedChoice by rememberSaveable(initialProvider) { mutableStateOf(false) }
    var selectedChoice by rememberSaveable(initialProvider, stateSaver = ServerProviderChoiceSaver) {
        mutableStateOf(
            resolveInitialServerProviderChoice(
                requested = initialProvider,
                connectedServerKind = server?.kind,
                connectedFlavorProviderIds = connectedFlavorIds,
                defaultRemoteKind = state.kind,
            ),
        )
    }
    // A provider-targeted entry (a search result or a provider row) owns the
    // first frame: a draft restored from a previous visit must not leave the
    // other provider on screen.
    LaunchedEffect(initialProvider) {
        if (initialProvider != null) {
            selectedChoice = initialProvider
            userPickedChoice = false
        }
    }
    val autoChoice = resolveInitialServerProviderChoice(
        requested = initialProvider,
        connectedServerKind = server?.kind,
        connectedFlavorProviderIds = connectedFlavorIds,
        defaultRemoteKind = state.kind,
    )
    val effectiveChoice = if (userPickedChoice) {
        if (selectedChoice is ServerProviderChoice.Remote && server != null) {
            ServerProviderChoice.Remote(server.kind)
        } else {
            selectedChoice
        }
    } else {
        autoChoice
    }
    LaunchedEffect(effectiveChoice, server == null) {
        if (effectiveChoice is ServerProviderChoice.Remote &&
            server == null &&
            state.kind != effectiveChoice.kind
        ) {
            onKindChange(effectiveChoice.kind)
        }
    }
    LifecycleResumeEffect(Unit) {
        onRefreshLocalNetworkAccess()
        onPauseOrDispose { }
    }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.server_title)) },
                navigationIcon = { PaneBackButton(onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    // widthIn must come before fillMaxWidth: fillMaxSize would
                    // pin the width to the window first, leaving the cap with a
                    // fixed constraint it cannot narrow.
                    .widthIn(max = contentWidthCap(windowWidth()))
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    // An address and a password are short things to type, and a
                    // field the width of a tablet makes them look like neither.
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val showProviderPicker = shouldShowProviderPicker(
                    hasFlavorProviders = flavorServerProviders.isNotEmpty(),
                    hasConnectedRemoteServer = server != null,
                )
                if (showProviderPicker) {
                    // The row and its link are one thing, so they share a gap rather
                    // than each spending one of the column's: the whole point of the
                    // redesign is the height at the top of this form.
                    Column {
                        ServerProviderChoiceRow(
                            choice = effectiveChoice,
                            enabled = !state.connecting,
                            onClick = { picking = true },
                        )
                        if (effectiveChoice is ServerProviderChoice.Remote && server == null) {
                            TextButton(
                                onClick = { runCatching { uriHandler.openUri(effectiveChoice.kind.homeUrl()) } },
                                contentPadding = PaddingValues(0.dp),
                            ) {
                                Text(stringResource(effectiveChoice.kind.linkRes()))
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
                if (picking) {
                    ServerKindSheet(
                        selected = effectiveChoice,
                        onPick = { picked ->
                            userPickedChoice = true
                            selectedChoice = picked
                            if (picked is ServerProviderChoice.Remote && server == null) {
                                onKindChange(picked.kind)
                            }
                            picking = false
                        },
                        onDismiss = { picking = false },
                        statusBadges = statusBadges,
                        lockedRemoteKind = server?.kind,
                    )
                }

                when (effectiveChoice) {
                    is ServerProviderChoice.Flavor -> {
                        RenderFlavorServerProviderContent(
                            providerId = effectiveChoice.providerId,
                            mainServer = server,
                            uploadPolicy = state.uploadPolicy,
                            onSetUploadPolicy = onSetUploadPolicy,
                        )
                    }
                    is ServerProviderChoice.Remote -> {
                        if (server == null || state.editingAddress) {
                            if (server == null) {
                                librarySync.ActiveSyncNotice()
                            }
                            if (server == null && state.lostToRestore) {
                                Notice(
                                    text = stringResource(R.string.server_lost_to_restore),
                                    tone = NoticeTone.PROBLEM,
                                )
                            }
                            if (state.editingAddress) {
                                Notice(
                                    text = stringResource(R.string.server_change_address_note),
                                    tone = NoticeTone.NEUTRAL,
                                )
                            }
                            ConnectForm(
                                state = state,
                                onUrlChange = onUrlChange,
                                onUsernameChange = onUsernameChange,
                                onPasswordChange = onPasswordChange,
                                onApiKeyChange = onApiKeyChange,
                                onLiseurSyncSignInChange = onLiseurSyncSignInChange,
                                onDeviceTokenChange = onDeviceTokenChange,
                                onKosyncUrlChange = onKosyncUrlChange,
                                onKosyncUsernameChange = onKosyncUsernameChange,
                                onKosyncPasswordChange = onKosyncPasswordChange,
                                onKosyncRegisterChange = onKosyncRegisterChange,
                                onConnect = onConnect,
                                prompt = localNetwork,
                                addressOnly = state.editingAddress,
                            )
                            if (state.editingAddress) {
                                TextButton(
                                    onClick = onCancelEditAddress,
                                    // An attempt already on its way cannot be
                                    // called back, and closing the form over it
                                    // hid both its failure and the account it
                                    // could still go on to replace.
                                    enabled = !state.connecting,
                                    modifier = Modifier.align(Alignment.End),
                                ) {
                                    Text(stringResource(R.string.cancel))
                                }
                            }
                        } else if (server.needsLiseurSyncPairing) {
                            val eInk = LocalEInk.current
                            val scheme = MaterialTheme.colorScheme
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (eInk) scheme.surface else scheme.surfaceContainerLow,
                                ),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (eInk) scheme.outline else scheme.outlineVariant.copy(alpha = 0.65f),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                    modifier = Modifier.padding(20.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            ServerKindLogo(server.kind, Modifier.size(28.dp))
                                            Text(
                                                text = server.baseUrl.substringAfter("://"),
                                                style = MaterialTheme.typography.titleLarge.copy(
                                                    fontSize = 18.sp,
                                                    lineHeight = 23.sp,
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        ConnectionStatusBadge(
                                            label = stringResource(R.string.server_status_paused),
                                            tone = ConnectionStatusTone.PAUSED,
                                        )
                                    }
                                    Notice(
                                        text = stringResource(
                                            R.string.settings_backup_liseur_sync_restored_notice,
                                            stringResource(R.string.server_kind_liseur_sync),
                                        ),
                                        tone = NoticeTone.NEUTRAL,
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                    ) {
                                        Button(
                                            onClick = onEditAddress,
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = scheme.secondaryContainer,
                                                contentColor = scheme.onSecondaryContainer,
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .fillMaxHeight(),
                                        ) {
                                            Text(stringResource(R.string.server_pair_again))
                                        }
                                        OutlinedButton(
                                            onClick = { confirmDisconnectVisible = true },
                                            shape = RoundedCornerShape(14.dp),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                contentColor = scheme.error,
                                            ),
                                            border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .fillMaxHeight(),
                                        ) {
                                            Text(stringResource(R.string.server_disconnect))
                                        }
                                    }
                                }
                            }
                        } else {
                            ConnectedCard(
                                server = server,
                                storage = state.storage,
                                syncStatus = state.syncStatus,
                                syncReport = state.syncReport,
                                identity = state.identity,
                                paired = state.kosync != null,
                                onSyncNow = onSyncNow,
                                busy = state.connecting,
                                onRetryCapabilities = onRetryCapabilities,
                                onKoboToken = onKoboToken,
                                onRequestDisconnect = { confirmDisconnectVisible = true },
                                onEditAddress = onEditAddress,
                                uploadPolicy = state.uploadPolicy,
                                onSetUploadPolicy = onSetUploadPolicy,
                                clearTranslationsOnFinish = state.clearTranslationsOnFinish,
                                onSetClearTranslationsOnFinish = onSetClearTranslationsOnFinish,
                                batch = state.bulkBatch,
                                estimating = state.estimating,
                                onAskDownloadAll = onAskDownloadAll,
                                onCancelDownloadAll = onCancelDownloadAll,
                                onDismissBatch = onDismissBatch,
                            )
                            if (state.localNetworkBlocked) {
                                LocalNetworkNotice(
                                    text = stringResource(R.string.server_local_network_blocked),
                                    prompt = localNetwork,
                                    onAskAgain = onAskLocalNetworkAgain,
                                )
                            }
                            if (server.kind == ServerKind.LISEUR_SYNC) {
                                if (state.confirmations.isNotEmpty()) {
                                    SameBookCard(state.confirmations, onAnswerConfirmation)
                                }
                                if (state.ambiguities > 0) {
                                    Text(
                                        pluralStringResource(
                                            R.plurals.sync_server_ambiguous,
                                            state.ambiguities,
                                            state.ambiguities,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        // The KOReader sync partner belongs to servers that
                        // catalog books without carrying a reading position.
                        // Where the server syncs natively, offering it too would
                        // leave one book with two sources of truth. A pairing
                        // that outlived its server still shows, so it can be
                        // disconnected rather than stranded out of sight.
                        if (server?.kind?.hostsKosyncPeer == true || state.kosync != null) {
                            KosyncSection(
                                state = state,
                                onUrlChange = onKosyncUrlChange,
                                onUsernameChange = onKosyncUsernameChange,
                                onPasswordChange = onKosyncPasswordChange,
                                onRegisterChange = onKosyncRegisterChange,
                                onConnect = onKosyncConnect,
                                onDisconnect = onKosyncDisconnect,
                                prompt = localNetwork,
                            )
                        }
                        val secretNote = when (server?.kind ?: state.kind) {
                            ServerKind.CALIBRE -> R.string.server_password_storage_note
                            ServerKind.KOMGA -> R.string.server_api_key_storage_note
                            ServerKind.LISEUR_SYNC -> R.string.server_token_storage_note
                            ServerKind.BOOKORBIT -> R.string.server_bookorbit_storage_note
                            // With no catalog connected there is no catalog
                            // password to account for, and the form is not on
                            // screen to offer one either.
                            ServerKind.CUSTOM -> if (server != null && server.catalogUrl == null) {
                                R.string.server_custom_kosync_storage_note
                            } else {
                                R.string.server_custom_storage_note
                            }
                        }
                        Text(
                            stringResource(secretNote),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    state.bulkEstimate?.let { estimate ->
        DownloadAllDialog(
            estimate = estimate,
            onConfirm = onDownloadAll,
            onDismiss = onDismissDownloadAll,
        )
    }

    val currentServer = state.server
    if (confirmDisconnectVisible && currentServer != null) {
        val displayHost = currentServer.baseUrl.substringAfter("://")
        AlertDialog(
            onDismissRequest = { confirmDisconnectVisible = false },
            title = { Text(stringResource(R.string.server_disconnect_confirm_title, displayHost)) },
            text = { Text(stringResource(R.string.server_disconnect_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDisconnectVisible = false
                        onDisconnect()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.server_disconnect),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDisconnectVisible = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/**
 * How many books to offer taking, given how many there are.
 *
 * The round numbers below the library's size, and then the library's
 * size itself, which is both the last choice and the one that starts
 * selected: the action is still "download all books", and a reader who
 * wants all of them should not have to say so twice.
 */
internal fun downloadCountChoices(available: Int): List<Int> =
    (listOf(10, 25, 50, 100, 250, 500).filter { it < available } + available)
        .filter { it > 0 }

/**
 * Says what fetching everything will cost, before it starts.
 *
 * A batch that will not fit is still offered rather than refused: it
 * will stop of its own accord once the device runs low, and the books it
 * did fetch are worth having. What the reader needs is to know that in
 * advance, not to be argued with.
 *
 * The same applies to taking fewer: a shelf of thousands on a phone with
 * room for a hundred is a real library, and the choice of how many is
 * priced as it is made rather than guessed at.
 */
@Composable
private fun DownloadAllDialog(
    estimate: BulkDownloadEstimate,
    onConfirm: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val available = estimate.count
    val choices = downloadCountChoices(available)
    var wanted by rememberSaveable(available) { mutableIntStateOf(available) }
    val chosen = estimate.limitedTo(wanted)
    val free = Formatter.formatShortFileSize(context, chosen.freeBytes)
    val size = chosen.bytes?.let { Formatter.formatShortFileSize(context, it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (available == 0) {
                    stringResource(R.string.download_all)
                } else {
                    pluralStringResource(
                        R.plurals.download_all_confirm,
                        chosen.count,
                        chosen.count,
                    )
                },
            )
        },
        text = {
            Column {
                Text(
                    when {
                        available == 0 -> stringResource(R.string.download_all_none)
                        size == null -> stringResource(R.string.download_all_size_unknown, free)
                        chosen.verdict == SpaceVerdict.WILL_NOT_FIT ->
                            stringResource(R.string.download_all_will_not_fit, size, free)
                        chosen.verdict == SpaceVerdict.TIGHT ->
                            stringResource(R.string.download_all_tight, size, free)
                        else -> stringResource(R.string.download_all_size, size, free)
                    },
                )
                // Only worth showing when there is a choice to make: one
                // book, or a library small enough that "all" is the only
                // round number, has nothing to pick between.
                if (choices.size > 1) {
                    Text(
                        stringResource(R.string.download_all_how_many, available),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        choices.forEach { choice ->
                            FilterChip(
                                selected = choice == wanted,
                                onClick = { wanted = choice },
                                label = {
                                    Text(
                                        if (choice == available) {
                                            stringResource(R.string.download_all_every, choice)
                                        } else {
                                            choice.toString()
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (available > 0) {
                TextButton(onClick = { onConfirm(wanted.takeIf { it < available }) }) {
                    Text(stringResource(R.string.download_all_start))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(
                        if (estimate.count == 0) R.string.close else R.string.cancel,
                    ),
                )
            }
        },
    )
}

/**
 * The bulk download, whichever half of its life it is in: a bar and a
 * way to stop it while it runs, a summary and a way to dismiss that
 * once it has ended.
 *
 * Partial success is the ordinary outcome here — a batch that stopped
 * for room, or that the reader stopped, still leaves books behind that
 * are worth having — so it is reported as a count rather than as a
 * failure.
 *
 * A batch that has been asked to stop is not over yet: there is work
 * still to cancel and rows still to put back, and dismissing it in that
 * moment would take away the record the teardown navigates by. It says
 * why it is stopping and offers nothing until it has.
 */
@Composable
private fun BulkDownloadStatus(
    batch: BulkBatch,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
) {
    val finished = batch.done + batch.failed
    val stopping = batch.stopReason != null && !batch.settled
    if (batch.settled || batch.stopReason != null || finished >= batch.total) {
        Text(
            text = if (stopping) {
                stringResource(R.string.download_all_stopping)
            } else {
                stringResource(R.string.download_all_done, batch.done, batch.total)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        batch.stopReason?.let { reason ->
            Notice(
                text = stringResource(
                    when (reason) {
                        BulkStopReason.CANCELLED -> R.string.download_all_stopped_cancelled
                        BulkStopReason.OUT_OF_SPACE -> R.string.download_all_stopped_space
                        BulkStopReason.ACCOUNT_CHANGED -> R.string.download_all_stopped_account
                    },
                ),
                tone = if (reason == BulkStopReason.CANCELLED) {
                    NoticeTone.NEUTRAL
                } else {
                    NoticeTone.PROBLEM
                },
            )
        }
        if (stopping) return
        if (batch.failed > 0) {
            Text(
                text = pluralStringResource(
                    R.plurals.download_all_failed,
                    batch.failed,
                    batch.failed,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.dismiss))
        }
        return
    }

    Text(
        text = stringResource(R.string.download_all_progress, finished, batch.total),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (!LocalEInk.current) {
        LinearProgressIndicator(
            progress = { if (batch.total == 0) 0f else finished.toFloat() / batch.total },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    TextButton(onClick = onCancel) {
        Text(stringResource(R.string.download_all_cancel))
    }
}

/**
 * What this kind of server is, before the reader is asked for its
 * address: a face to recognise it by, a line on what it does, and
 * somewhere to go for the one they have not got yet.
 */
/**
 * One concern of a connected server — what it downloads, what it syncs,
 * what it accepts — kept in its own card, because the settled screen is
 * long enough that a flat run of paragraphs gives the reader nothing to
 * navigate by.
 */
@Composable
internal fun ServerSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val eInk = LocalEInk.current
    val scheme = MaterialTheme.colorScheme
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (eInk) scheme.surface else scheme.surfaceContainerLow,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (eInk) scheme.outline else scheme.outlineVariant.copy(alpha = 0.65f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                    ),
                )
                content()
            },
        )
    }
}

/** The quiet line under a field that says what to put in it. */
@Composable
private fun FieldHelp(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * The heading over one half of the Custom form.
 *
 * The only form here with two halves, and without a heading each the
 * second address and its username and password read as more fields for
 * the first.
 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** A line of fact about the server. */
@Composable
private fun DetailLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ConnectForm(
    state: ServerAccountUiState,
    onUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onLiseurSyncSignInChange: (LiseurSyncSignIn) -> Unit,
    onDeviceTokenChange: (String) -> Unit,
    /**
     * A Custom connection's sync half is filled in here rather than in
     * the pairing section further down, because the two addresses are
     * published together: half a connection is not one.
     */
    onKosyncUrlChange: (String) -> Unit,
    onKosyncUsernameChange: (String) -> Unit,
    onKosyncPasswordChange: (String) -> Unit,
    onKosyncRegisterChange: (Boolean) -> Unit,
    onConnect: (Boolean) -> Unit,
    prompt: LocalNetworkPrompt,
    /**
     * Whether this form is only changing a connected server's address.
     *
     * Then it does not speak for the KOReader pairing: that has its own
     * section further down, which is still on screen, and showing the
     * same three fields twice offered to mirror or to contradict it.
     */
    addressOnly: Boolean = false,
) {
    val custom = state.kind == ServerKind.CUSTOM
    if (custom) {
        SectionLabel(stringResource(R.string.server_custom_catalog_section))
    }
    OutlinedTextField(
        value = state.url,
        onValueChange = onUrlChange,
        label = {
            Text(stringResource(if (custom) R.string.server_url_opds else R.string.server_url))
        },
        placeholder = { Text(if (custom) "books.example.com/opds" else "books.example.com") },
        singleLine = true,
        enabled = !state.connecting,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Next,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    if (custom) FieldHelp(stringResource(R.string.server_custom_catalog_help))
    var secretShown by rememberSaveable { mutableStateOf(false) }
    val secretToggle: @Composable () -> Unit = {
        IconButton(onClick = { secretShown = !secretShown }) {
            Icon(
                imageVector = if (secretShown) {
                    Icons.Outlined.VisibilityOff
                } else {
                    Icons.Outlined.Visibility
                },
                contentDescription = stringResource(
                    if (secretShown) R.string.hide_password else R.string.show_password,
                ),
            )
        }
    }
    val secretMask = if (secretShown) {
        VisualTransformation.None
    } else {
        PasswordVisualTransformation()
    }
    when (state.kind) {
        ServerKind.CALIBRE, ServerKind.BOOKORBIT -> {
            OutlinedTextField(
                value = state.username,
                onValueChange = onUsernameChange,
                label = { Text(stringResource(R.string.server_username)) },
                singleLine = true,
                enabled = !state.connecting,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = onPasswordChange,
                label = { Text(stringResource(R.string.server_password)) },
                singleLine = true,
                enabled = !state.connecting,
                visualTransformation = secretMask,
                trailingIcon = secretToggle,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.kind == ServerKind.BOOKORBIT) {
                // BookOrbit offers a native client no scoped key, only
                // the account password. Say so where it is typed rather
                // than in a note after the fact.
                FieldHelp(stringResource(R.string.server_bookorbit_password_help))
            }
        }
        ServerKind.CUSTOM -> {
            OutlinedTextField(
                value = state.username,
                onValueChange = onUsernameChange,
                label = { Text(stringResource(R.string.server_username_optional)) },
                singleLine = true,
                enabled = !state.connecting,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = onPasswordChange,
                label = { Text(stringResource(R.string.server_password_optional)) },
                singleLine = true,
                enabled = !state.connecting,
                visualTransformation = secretMask,
                trailingIcon = secretToggle,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            FieldHelp(stringResource(R.string.server_custom_credentials_help))
            // A two-address form needs each failure next to the address
            // that caused it. Left at the foot of the form, a catalog
            // refusal reads as a complaint about the sync server.
            ConnectError(state = state, onConnect = onConnect, prompt = prompt)

            if (!addressOnly) {
                SectionLabel(stringResource(R.string.server_custom_kosync_section))
                OutlinedTextField(
                    value = state.kosyncUrl,
                    onValueChange = onKosyncUrlChange,
                    label = { Text(stringResource(R.string.kosync_url)) },
                    placeholder = { Text("sync.example.com") },
                    singleLine = true,
                    enabled = !state.connecting,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.kosyncUsername,
                    onValueChange = onKosyncUsernameChange,
                    label = { Text(stringResource(R.string.server_username)) },
                    singleLine = true,
                    enabled = !state.connecting,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.kosyncPassword,
                    onValueChange = onKosyncPasswordChange,
                    label = { Text(stringResource(R.string.server_password)) },
                    singleLine = true,
                    enabled = !state.connecting,
                    visualTransformation = secretMask,
                    trailingIcon = secretToggle,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                FieldHelp(stringResource(R.string.server_custom_kosync_help))
                KosyncRegisterToggle(
                    checked = state.kosyncRegister,
                    enabled = !state.connecting,
                    onCheckedChange = onKosyncRegisterChange,
                )
                state.kosyncError?.let {
                    if (it == AccountError.LOCAL_NETWORK_BLOCKED) {
                        LocalNetworkNotice(
                            text = stringResource(it.kosyncMessageRes()),
                            prompt = prompt,
                            onAskAgain = { onConnect(false) },
                        )
                    } else {
                        Notice(
                            text = stringResource(it.kosyncMessageRes()),
                            tone = NoticeTone.PROBLEM,
                        )
                    }
                }
            }
        }
        ServerKind.KOMGA -> {
            OutlinedTextField(
                value = state.apiKey,
                onValueChange = onApiKeyChange,
                label = { Text(stringResource(R.string.server_api_key)) },
                singleLine = true,
                enabled = !state.connecting,
                visualTransformation = secretMask,
                trailingIcon = secretToggle,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.server_api_key_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ServerKind.LISEUR_SYNC -> {
            LiseurSyncForm(
                state = state,
                onSignInChange = onLiseurSyncSignInChange,
                onUsernameChange = onUsernameChange,
                onPasswordChange = onPasswordChange,
                onDeviceTokenChange = onDeviceTokenChange,
                secretMask = secretMask,
                secretToggle = secretToggle,
            )
        }
    }

    if (state.kind != ServerKind.CUSTOM) {
        ConnectError(state = state, onConnect = onConnect, prompt = prompt)
    }

    Button(
        onClick = { onConnect(false) },
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        enabled = !state.connecting && when (state.kind) {
            ServerKind.CALIBRE, ServerKind.BOOKORBIT ->
                state.url.isNotBlank() &&
                    state.username.isNotBlank() && state.password.isNotBlank()
            ServerKind.KOMGA -> state.url.isNotBlank() && state.apiKey.isNotBlank()
            ServerKind.LISEUR_SYNC -> state.url.isNotBlank() && when (state.liseurSyncSignIn) {
                LiseurSyncSignIn.PASSWORD ->
                    state.username.isNotBlank() && state.password.isNotBlank()
                LiseurSyncSignIn.TOKEN -> state.deviceToken.isNotBlank()
            }
            // Either address on its own is a connection, so the one
            // required field is "at least one of them". Each address's
            // credentials are its own: a catalog may be open to anyone,
            // a sync server never is, and a half-filled pair is a typo
            // rather than a choice.
            ServerKind.CUSTOM -> {
                val catalogReady = state.url.isBlank() ||
                    state.username.isBlank() == state.password.isBlank()
                val kosyncReady = state.kosyncUrl.isBlank() ||
                    (state.kosyncUsername.isNotBlank() && state.kosyncPassword.isNotBlank())
                (state.url.isNotBlank() || state.kosyncUrl.isNotBlank()) &&
                    catalogReady && kosyncReady
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        if (state.connecting) {
            BusyIndicator(
                Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        } else {
            Text(stringResource(R.string.server_connect))
        }
    }
}

/**
 * What went wrong with the last attempt, and the one offer worth making
 * about it: retrying an unreachable https address over http.
 */
@Composable
private fun ConnectError(
    state: ServerAccountUiState,
    onConnect: (Boolean) -> Unit,
    prompt: LocalNetworkPrompt,
) {
    val error = state.error ?: return
    if (error == AccountError.LOCAL_NETWORK_BLOCKED) {
        LocalNetworkNotice(
            text = stringResource(error.messageRes(state.kind)),
            prompt = prompt,
            onAskAgain = { onConnect(false) },
        )
        return
    }
    Notice(
        text = stringResource(error.messageRes(state.kind)),
        tone = NoticeTone.PROBLEM,
    )
    if (error == AccountError.UNREACHABLE_TRY_HTTP) {
        var confirmingHttp by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { confirmingHttp = true }) {
            Text(stringResource(R.string.server_try_http))
        }
        if (confirmingHttp) {
            AlertDialog(
                onDismissRequest = { confirmingHttp = false },
                title = { Text(stringResource(R.string.server_http_title)) },
                text = { Text(stringResource(R.string.server_http_warning)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            confirmingHttp = false
                            onConnect(true)
                        },
                    ) {
                        Text(stringResource(R.string.server_http_confirm))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingHttp = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun ServerMetricRow(
    icon: ImageVector,
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

internal enum class ServerUiConnectionState {
    DISCONNECTED,
    CONNECTING,
    ACTIVE,
    SYNCING,
    PAUSED,
    ERROR,
}

internal fun resolveServerUiConnectionState(
    server: RemoteServer?,
    syncStatus: PositionSyncStatus,
    busy: Boolean,
    paired: Boolean,
): ServerUiConnectionState = when {
    server == null && busy -> ServerUiConnectionState.CONNECTING
    server == null -> ServerUiConnectionState.DISCONNECTED
    busy || syncStatus == PositionSyncStatus.Syncing -> ServerUiConnectionState.SYNCING
    syncStatus is PositionSyncStatus.Failed -> ServerUiConnectionState.ERROR
    syncStatus == PositionSyncStatus.Unavailable -> ServerUiConnectionState.PAUSED
    !server.canSync && !(paired && server.kind.hostsKosyncPeer) && server.kind != ServerKind.CUSTOM ->
        ServerUiConnectionState.PAUSED
    else -> ServerUiConnectionState.ACTIVE
}

internal fun serverConnectionBadge(state: ServerUiConnectionState): Pair<Int, ConnectionStatusTone> = when (state) {
    ServerUiConnectionState.DISCONNECTED -> R.string.server_status_disconnected to ConnectionStatusTone.PAUSED
    ServerUiConnectionState.CONNECTING -> R.string.server_status_syncing to ConnectionStatusTone.SYNCING
    ServerUiConnectionState.ACTIVE -> R.string.server_status_active to ConnectionStatusTone.ACTIVE
    ServerUiConnectionState.SYNCING -> R.string.server_status_syncing to ConnectionStatusTone.SYNCING
    ServerUiConnectionState.PAUSED -> R.string.server_status_paused to ConnectionStatusTone.PAUSED
    ServerUiConnectionState.ERROR -> R.string.server_status_error to ConnectionStatusTone.ERROR
}

internal fun lastSyncedAtMillis(
    syncStatus: PositionSyncStatus,
    storedSyncedAt: Long?,
): Long? = when (syncStatus) {
    is PositionSyncStatus.Synced -> syncStatus.at
    else -> storedSyncedAt
}

@Composable
private fun ConnectedCard(
    server: RemoteServer,
    storage: StorageUse,
    syncStatus: PositionSyncStatus,
    syncReport: SyncReport,
    identity: SyncIdentity?,
    paired: Boolean,
    busy: Boolean,
    onRetryCapabilities: () -> Unit,
    onKoboToken: (String) -> Unit,
    onRequestDisconnect: () -> Unit,
    onEditAddress: () -> Unit,
    onSyncNow: () -> Unit,
    uploadPolicy: UploadPolicy,
    onSetUploadPolicy: (UploadPolicy) -> Unit,
    clearTranslationsOnFinish: Boolean,
    onSetClearTranslationsOnFinish: (Boolean) -> Unit,
    batch: BulkBatch?,
    estimating: Boolean,
    onAskDownloadAll: () -> Unit,
    onCancelDownloadAll: () -> Unit,
    onDismissBatch: () -> Unit,
) {
    val eInk = LocalEInk.current
    val scheme = MaterialTheme.colorScheme

    val connectionState = resolveServerUiConnectionState(
        server = server,
        syncStatus = syncStatus,
        busy = busy,
        paired = paired,
    )
    val (statusLabelRes, statusTone) = serverConnectionBadge(connectionState)
    val statusLabel = stringResource(statusLabelRes)

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (eInk) scheme.surface else scheme.surfaceContainerLow,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (eInk) scheme.outline else scheme.outlineVariant.copy(alpha = 0.65f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ServerLogoTile {
                    ServerKindLogo(server.kind, Modifier.size(28.dp))
                }
                val uriHandler = LocalUriHandler.current
                val open = stringResource(R.string.server_open_in_browser)
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(server.kind.labelRes()),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 20.sp,
                                lineHeight = 25.sp,
                            ),
                            color = scheme.onSurface,
                        )
                        ConnectionStatusBadge(label = statusLabel, tone = statusTone)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = open) {
                                runCatching { uriHandler.openUri(server.baseUrl) }
                            },
                    ) {
                        Text(
                            server.baseUrl.substringAfter("://"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                if (server.catalogUrl != null) {
                    IconButton(onClick = onEditAddress) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = stringResource(
                                R.string.server_change_address,
                            ),
                            tint = scheme.onSurfaceVariant,
                        )
                    }
                }
            }

            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.45f))

            val accountDisplay = server.username?.takeIf { it.isNotBlank() }
                ?: identity?.login?.takeIf { it.isNotBlank() }
                ?: stringResource(server.kind.labelRes())
            ServerMetricRow(
                icon = Icons.Outlined.PersonOutline,
                label = stringResource(R.string.server_detail_account),
                value = accountDisplay,
            )

            ServerMetricRow(
                icon = Icons.Outlined.CloudDownload,
                label = stringResource(R.string.server_detail_downloaded),
                value = if (storage.count == 0) {
                    stringResource(R.string.server_storage_empty)
                } else {
                    pluralStringResource(
                        R.plurals.server_storage,
                        storage.count,
                        storage.count,
                        Formatter.formatShortFileSize(LocalContext.current, storage.bytes),
                    )
                },
            )

            if (server.canSync) {
                val lastSyncedValue = lastSyncedAtMillis(syncStatus, server.positionSyncedAt)
                    ?.let { relative(it).toString() }
                    ?: stringResource(R.string.server_detail_last_sync_never)
                ServerMetricRow(
                    icon = Icons.Outlined.History,
                    label = stringResource(R.string.server_detail_last_sync),
                    value = lastSyncedValue,
                )
            }
        }
    }

    // A connection with no catalog has no downloads to be missing, and
    // nothing for "check again" to check.
    val hasCatalog = server.catalogUrl != null
    if (hasCatalog && !server.canDownload) {
        Notice(
            text = stringResource(
                when (server.kind) {
                    ServerKind.CALIBRE -> R.string.server_no_download_right
                    ServerKind.KOMGA -> R.string.server_no_download_right_komga
                    ServerKind.LISEUR_SYNC -> R.string.server_no_download_right_liseur_sync
                    ServerKind.BOOKORBIT -> R.string.server_no_download_right_bookorbit
                    ServerKind.CUSTOM -> R.string.server_no_download_right_custom
                },
            ),
            tone = NoticeTone.PROBLEM,
        )
        TextButton(onClick = onRetryCapabilities, enabled = !busy) {
            Text(stringResource(R.string.server_check_again))
        }
    }

    // Only where the account may actually fetch a file, and only one
    // batch at a time: a second run started over the first would share
    // its unique work names and end up counting somebody else's books.
    if (server.canDownload) {
        ServerSection(
            title = stringResource(R.string.download_all),
        ) {
            Text(
                text = stringResource(R.string.download_all_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (batch != null) {
                BulkDownloadStatus(
                    batch = batch,
                    onCancel = onCancelDownloadAll,
                    onDismiss = onDismissBatch,
                )
            } else if (estimating) {
                Text(
                    text = stringResource(R.string.download_all_working),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                OutlinedButton(
                    onClick = onAskDownloadAll,
                    enabled = !busy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.download_all))
                }
            }
        }
    }

    ServerSection(
        title = stringResource(R.string.server_section_sync),
    ) {
        Notice(
            text = when {
                server.canSync && server.kind == ServerKind.BOOKORBIT ->
                    stringResource(R.string.server_sync_bookorbit)
                server.canSync -> stringResource(R.string.server_sync_on)
                server.kind == ServerKind.BOOKORBIT ->
                    stringResource(R.string.server_sync_off_bookorbit)

                // A pairing is already carrying the position, so telling
                // the reader to go and set one up sends them looking for
                // work they have done.
                paired && server.kind.hostsKosyncPeer ->
                    stringResource(R.string.server_sync_kosync_paired)

                // Neither is OPDS a thing to switch on: the format
                // carries no reading state at all, and the pairing
                // below is the whole answer. With no catalog either,
                // there is no OPDS to blame.
                server.kind == ServerKind.CUSTOM -> stringResource(
                    if (hasCatalog) {
                        R.string.server_sync_unsupported_custom
                    } else {
                        R.string.server_sync_none_custom
                    },
                )

                else -> stringResource(R.string.server_sync_off)
            },
            tone = when {
                server.canSync -> NoticeTone.GOOD
                paired && server.kind.hostsKosyncPeer -> NoticeTone.GOOD
                else -> NoticeTone.NEUTRAL
            },
        )

        if (server.canSync) {
            if (syncStatus is PositionSyncStatus.Failed) {
                Notice(
                    text = syncStatus.describe(server.positionSyncedAt),
                    tone = NoticeTone.PROBLEM,
                )
            } else {
                DetailLine(
                    text = syncStatus.describe(server.positionSyncedAt),
                )
            }
            if (identity != null) {
                DetailLine(
                    text = stringResource(R.string.server_sync_identity, identity.login),
                )
            }
            val moved = describeMovement(syncReport)
            if (moved != null) {
                DetailLine(moved)
            }
            if (syncReport.unresolved > 0) {
                Notice(
                    text = pluralStringResource(
                        R.plurals.server_sync_unresolved,
                        syncReport.unresolved,
                        syncReport.unresolved,
                    ),
                    tone = NoticeTone.NEUTRAL,
                )
            }
            if (identity != null && identity.strandedBooks > 0) {
                Notice(
                    text = pluralStringResource(
                        R.plurals.server_sync_stranded,
                        identity.strandedBooks,
                        identity.strandedBooks,
                    ),
                    tone = NoticeTone.PROBLEM,
                )
            }
            if (server.kind == ServerKind.LISEUR_SYNC) {
                SwitchRow(
                    title = stringResource(R.string.server_sync_clear_translations_on_finish),
                    subtitle = stringResource(R.string.server_sync_clear_translations_on_finish_hint),
                    checked = clearTranslationsOnFinish,
                    onCheckedChange = onSetClearTranslationsOnFinish,
                )
            }
            OutlinedButton(
                onClick = onSyncNow,
                enabled = syncStatus != PositionSyncStatus.Syncing,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                if (syncStatus == PositionSyncStatus.Syncing) {
                    BusyIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.server_sync_now))
            }
        }
    }

    // Only where the account may actually send one: an option that
    // explains a thing the server will refuse is worse than no option.
    if (server.canUpload) {
        ServerSection(
            title = stringResource(R.string.upload_policy),
        ) {
            Text(
                text = stringResource(R.string.upload_policy_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UploadPolicyChoice(selected = uploadPolicy, onSelected = onSetUploadPolicy)
        }
    }

    // A token minted before the delete scope existed does not carry it,
    // and the app cannot widen one: that route authenticates with the
    // account password, which is never kept here. So say what the
    // reader has to do rather than hide an action with no explanation.
    if (server.kind == ServerKind.LISEUR_SYNC && !server.canDelete) {
        Text(
            text = stringResource(R.string.server_delete_needs_reconnect),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // The same for statistics (ADR-0021), and said here because this is
    // the one place it can still be fixed. Left unsaid, a token without
    // the scope is refused on every insights call for the life of the
    // account, and the dashboard shows the same blank as being offline.
    if (server.kind == ServerKind.LISEUR_SYNC && !server.canReadInsights) {
        Text(
            text = stringResource(R.string.server_insights_needs_reconnect),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // The Kobo token is a calibre-web notion; the others have nothing like it.
    if (server.kind == ServerKind.CALIBRE) {
        AdvancedSection(server = server, onKoboToken = onKoboToken)
    }

    OutlinedButton(
        onClick = onRequestDisconnect,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = scheme.error,
        ),
        border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.LinkOff,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.server_disconnect))
    }
}

/**
 * The KOReader sync (kosync) partner, paired alongside the catalog
 * server rather than instead of it.
 *
 * A Custom connection can combine an OPDS catalog with any server that
 * speaks the protocol.
 */
@Composable
private fun KosyncSection(
    state: ServerAccountUiState,
    onUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onRegisterChange: (Boolean) -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    prompt: LocalNetworkPrompt,
) {
    ServerSection(title = stringResource(R.string.kosync_section)) {
        val peer = state.kosync
        if (peer != null) {
            val active = state.server?.kind?.hostsKosyncPeer == true
            Notice(
                text = stringResource(
                    if (active) R.string.kosync_connected else R.string.kosync_stranded,
                    peer.username,
                    peer.baseUrl.substringAfter("://"),
                ),
                tone = if (active) NoticeTone.GOOD else NoticeTone.PROBLEM,
            )
            if (active) DetailLine(text = state.kosyncStatus.describe(peer.positionSyncedAt))
            OutlinedButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.kosync_disconnect))
            }
            return@ServerSection
        }

        Text(
            text = stringResource(R.string.kosync_summary_custom),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = state.kosyncUrl,
            onValueChange = onUrlChange,
            label = { Text(stringResource(R.string.kosync_url)) },
            singleLine = true,
            enabled = !state.kosyncConnecting,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.kosyncUsername,
            onValueChange = onUsernameChange,
            label = { Text(stringResource(R.string.server_username)) },
            singleLine = true,
            enabled = !state.kosyncConnecting,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        var secretShown by rememberSaveable { mutableStateOf(false) }
        OutlinedTextField(
            value = state.kosyncPassword,
            onValueChange = onPasswordChange,
            label = { Text(stringResource(R.string.server_password)) },
            singleLine = true,
            enabled = !state.kosyncConnecting,
            visualTransformation = if (secretShown) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(onClick = { secretShown = !secretShown }) {
                    Icon(
                        imageVector = if (secretShown) {
                            Icons.Outlined.VisibilityOff
                        } else {
                            Icons.Outlined.Visibility
                        },
                        contentDescription = stringResource(
                            if (secretShown) R.string.hide_password else R.string.show_password,
                        ),
                    )
                }
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        KosyncRegisterToggle(
            checked = state.kosyncRegister,
            enabled = !state.kosyncConnecting,
            onCheckedChange = onRegisterChange,
        )
        state.kosyncError?.let { error ->
            if (error == AccountError.LOCAL_NETWORK_BLOCKED) {
                LocalNetworkNotice(
                    text = stringResource(error.kosyncMessageRes()),
                    prompt = prompt,
                    onAskAgain = onConnect,
                )
            } else {
                Notice(
                    text = stringResource(error.kosyncMessageRes()),
                    tone = NoticeTone.PROBLEM,
                )
            }
        }
        Button(
            onClick = onConnect,
            enabled = !state.kosyncConnecting &&
                state.kosyncUrl.isNotBlank() &&
                state.kosyncUsername.isNotBlank() &&
                state.kosyncPassword.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (state.kosyncConnecting) {
                BusyIndicator(
                    Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(stringResource(R.string.kosync_connect))
            }
        }
    }
}

@Composable
private fun KosyncRegisterToggle(
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(R.string.kosync_register)) },
        supportingContent = {
            Text(stringResource(R.string.kosync_register_help_custom))
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
    )
}

private fun AccountError.kosyncMessageRes(): Int = when (this) {
    AccountError.BAD_CREDENTIALS -> R.string.kosync_error_credentials
    AccountError.WRONG_SERVER -> R.string.kosync_error_not_kosync
    AccountError.INSECURE_TRANSPORT -> R.string.server_sync_insecure
    AccountError.ACCOUNT_EXISTS -> R.string.kosync_error_account_exists
    AccountError.RATE_LIMITED -> R.string.server_error_rate_limited
    AccountError.LOCAL_NETWORK_BLOCKED -> R.string.server_error_local_network
    else -> R.string.server_error_unreachable
}

/**
 * What the last exchange moved, in plain terms. Null when it moved
 * nothing, because "nothing changed" is the ordinary case and does not
 * deserve a line of its own.
 */
@Composable
private fun describeMovement(report: SyncReport): String? {
    if (report.at == null) return null
    val pulled = report.pulled
    val pushed = report.pushed
    return when {
        pulled > 0 && pushed > 0 -> stringResource(
            R.string.server_sync_moved_both,
            pulled,
            pushed,
        )
        pulled > 0 -> pluralStringResource(R.plurals.server_sync_pulled, pulled, pulled)
        pushed > 0 -> pluralStringResource(R.plurals.server_sync_pushed, pushed, pushed)
        else -> null
    }
}

/**
 * Kept out of the way: the token is normally picked up automatically,
 * and is only typed in by hand when that could not happen.
 */
@Composable
private fun AdvancedSection(server: RemoteServer, onKoboToken: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var token by remember { mutableStateOf(server.koboToken.orEmpty()) }

    TextButton(onClick = { expanded = !expanded }) {
        Text(
            stringResource(
                if (expanded) R.string.calibre_hide_advanced else R.string.calibre_show_advanced,
            ),
        )
    }
    // Expanding this on electronic paper is a full repaint of the lower
    // half of the form for every frame of the slide; it is the same form
    // either way, so it simply appears.
    val eInk = LocalEInk.current
    AnimatedVisibility(
        visible = expanded,
        enter = if (eInk) EnterTransition.None else fadeIn() + expandVertically(),
        exit = if (eInk) ExitTransition.None else fadeOut() + shrinkVertically(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.calibre_token_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text(stringResource(R.string.calibre_token)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onKoboToken(token) }) {
                    Text(stringResource(R.string.calibre_save_token))
                }
            }
        }
    }
}

/**
 * The liseur-sync way in: sign in and let the app mint a device token,
 * or paste a token minted on the server.
 */
@Composable
private fun LiseurSyncForm(
    state: ServerAccountUiState,
    onSignInChange: (LiseurSyncSignIn) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onDeviceTokenChange: (String) -> Unit,
    secretMask: VisualTransformation,
    secretToggle: @Composable () -> Unit,
) {
    SegmentedChoiceRow(Modifier.fillMaxWidth()) {
        LiseurSyncSignIn.entries.forEachIndexed { index, way ->
            Segment(
                index,
                LiseurSyncSignIn.entries.size,
                selected = state.liseurSyncSignIn == way,
                enabled = !state.connecting,
                onClick = { onSignInChange(way) },
            ) {
                Text(
                    stringResource(
                        when (way) {
                            LiseurSyncSignIn.PASSWORD -> R.string.liseur_sync_sign_in_password
                            LiseurSyncSignIn.TOKEN -> R.string.liseur_sync_sign_in_token
                        },
                    ),
                )
            }
        }
    }
    when (state.liseurSyncSignIn) {
        LiseurSyncSignIn.PASSWORD -> {
            OutlinedTextField(
                value = state.username,
                onValueChange = onUsernameChange,
                label = { Text(stringResource(R.string.server_username)) },
                singleLine = true,
                enabled = !state.connecting,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = state.password,
                onValueChange = onPasswordChange,
                label = { Text(stringResource(R.string.server_password)) },
                singleLine = true,
                enabled = !state.connecting,
                visualTransformation = secretMask,
                trailingIcon = secretToggle,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.liseur_sync_password_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        LiseurSyncSignIn.TOKEN -> {
            OutlinedTextField(
                value = state.deviceToken,
                onValueChange = onDeviceTokenChange,
                label = { Text(stringResource(R.string.liseur_sync_token)) },
                singleLine = true,
                enabled = !state.connecting,
                visualTransformation = secretMask,
                trailingIcon = secretToggle,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.liseur_sync_token_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The matches the server was not sure about, one question each.
 *
 * Asked here rather than interrupting the reader in the library,
 * because there is nothing urgent about it: the book still opens, the
 * position is still kept on this device, and all that waits is whether
 * it is shared with the other one.
 */
@Composable
private fun SameBookCard(
    confirmations: List<WorkConfirmation>,
    onAnswer: (String, Boolean) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.sync_server_same_book_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                stringResource(R.string.sync_server_same_book_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            confirmations.forEach { candidate ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(candidate.title, style = MaterialTheme.typography.bodyLarge)
                    candidate.author?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onAnswer(candidate.bookUrl, true) }) {
                            Text(stringResource(R.string.sync_server_same_book_yes))
                        }
                        OutlinedButton(onClick = { onAnswer(candidate.bookUrl, false) }) {
                            Text(stringResource(R.string.sync_server_same_book_no))
                        }
                    }
                }
            }
        }
    }
}

/** Shared with the sync-server screen so one problem never reads two ways. */
internal enum class NoticeTone { GOOD, NEUTRAL, PROBLEM }

@Composable
internal fun Notice(text: String, tone: NoticeTone, modifier: Modifier = Modifier) {
    val color = when (tone) {
        NoticeTone.GOOD -> MaterialTheme.colorScheme.primary
        NoticeTone.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
        NoticeTone.PROBLEM -> MaterialTheme.colorScheme.error
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
        modifier = modifier.fillMaxWidth(),
    ) {
        Icon(
            imageVector = when (tone) {
                NoticeTone.GOOD -> Icons.Outlined.CheckCircle
                NoticeTone.NEUTRAL -> Icons.Outlined.CloudOff
                NoticeTone.PROBLEM -> Icons.Outlined.Warning
            },
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(20.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

/**
 * What to offer a reader whose phone is blocking the local network,
 * and how to get there.
 *
 * The prompt itself is launched from here, from an effect keyed on the
 * pending request, and the ViewModel is told it has been launched
 * *before* it goes up: a rotation while the system dialog is on screen
 * rebuilds this effect, and a second dialog behind the first is not
 * something the reader can make sense of.
 */
@Composable
private fun rememberLocalNetworkPrompt(
    request: LocalNetworkRequest?,
    asked: Boolean,
    onLaunched: (Long) -> Unit,
    onResult: (Boolean) -> Unit,
): LocalNetworkPrompt {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
        onResult,
    )
    LaunchedEffect(request?.id, request?.launched) {
        if (request != null && !request.launched) {
            onLaunched(request.id)
            launcher.launch(LocalNetworkAccess.PERMISSION)
        }
    }
    // Asked and told never to ask again is the one case worth sending
    // somebody to the settings app for. Before anything has been asked
    // the platform answers the same false, which is why nothing here
    // reads it until an ask has happened.
    val settingsOnly = asked &&
        activity?.shouldShowRequestPermissionRationale(LocalNetworkAccess.PERMISSION) == false
    return LocalNetworkPrompt(settingsOnly) {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@Immutable
private class LocalNetworkPrompt(
    /** Whether asking again is pointless and only settings will do. */
    val settingsOnly: Boolean,
    val openSettings: () -> Unit,
)

/**
 * The notice for a blocked local network, with the one thing to do
 * about it: ask again, or go to the settings page that can still say
 * yes.
 */
@Composable
private fun LocalNetworkNotice(
    text: String,
    prompt: LocalNetworkPrompt,
    onAskAgain: () -> Unit,
) {
    Notice(text, NoticeTone.PROBLEM)
    TextButton(onClick = { if (prompt.settingsOnly) prompt.openSettings() else onAskAgain() }) {
        Text(
            stringResource(
                if (prompt.settingsOnly) {
                    R.string.server_local_network_settings
                } else {
                    R.string.server_local_network_retry
                },
            ),
        )
    }
}

internal fun AccountError.messageRes(kind: ServerKind): Int = when (this) {
    AccountError.BAD_CREDENTIALS -> when (kind) {
        ServerKind.CALIBRE -> R.string.server_error_credentials
        ServerKind.KOMGA -> R.string.server_error_credentials_komga
        ServerKind.LISEUR_SYNC -> R.string.server_error_credentials_liseur_sync
        ServerKind.BOOKORBIT -> R.string.server_error_credentials_bookorbit
        ServerKind.CUSTOM -> R.string.server_error_credentials_custom
    }
    // Only a Custom catalog is ever connected to anonymously, so this
    // is the only kind that can reach here. The others keep their own
    // refused-credentials wording.
    AccountError.SIGN_IN_REQUIRED -> when (kind) {
        ServerKind.CUSTOM -> R.string.server_error_sign_in_custom
        else -> R.string.server_error_credentials
    }
    AccountError.WRONG_SERVER -> when (kind) {
        ServerKind.CALIBRE -> R.string.server_error_not_calibre
        ServerKind.KOMGA -> R.string.server_error_not_komga
        ServerKind.LISEUR_SYNC -> R.string.server_error_not_liseur_sync
        ServerKind.BOOKORBIT -> R.string.server_error_not_bookorbit
        ServerKind.CUSTOM -> R.string.server_error_not_custom
    }
    AccountError.UNREACHABLE -> R.string.server_error_unreachable
    AccountError.UNREACHABLE_TRY_HTTP -> R.string.server_error_https
    AccountError.INSECURE_TRANSPORT -> R.string.server_sync_insecure
    AccountError.INSUFFICIENT_SCOPES -> R.string.server_error_scopes_liseur_sync
    AccountError.ACCOUNT_EXISTS -> R.string.kosync_error_account_exists
    AccountError.RATE_LIMITED -> R.string.server_error_rate_limited
    AccountError.LOCAL_NETWORK_BLOCKED -> R.string.server_error_local_network
}

/** Plain words for how the last position sync went. */
@Composable
private fun PositionSyncStatus.describe(lastSyncedAt: Long?): String = when (this) {
    PositionSyncStatus.Syncing -> stringResource(R.string.server_sync_running)
    is PositionSyncStatus.Failed -> stringResource(reason.messageRes())
    PositionSyncStatus.Unavailable -> stringResource(R.string.server_sync_off)
    is PositionSyncStatus.Synced -> stringResource(R.string.server_sync_last, relative(at))
    PositionSyncStatus.Idle -> lastSyncedAt
        ?.let { stringResource(R.string.server_sync_last, relative(it)) }
        ?: stringResource(R.string.server_sync_never)
}


@Composable
private fun relative(at: Long): CharSequence =
    DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)

private fun UploadPolicy.labelRes(): Int = when (this) {
    UploadPolicy.ASK -> R.string.upload_policy_ask
    UploadPolicy.ALWAYS -> R.string.upload_policy_always
    UploadPolicy.NEVER -> R.string.upload_policy_never
}

private fun UploadPolicy.detailRes(): Int = when (this) {
    UploadPolicy.ASK -> R.string.upload_policy_ask_detail
    UploadPolicy.ALWAYS -> R.string.upload_policy_always_detail
    UploadPolicy.NEVER -> R.string.upload_policy_never_detail
}

/**
 * The three ways a new book may reach the server, one under the other.
 *
 * A segmented row cannot hold these: three multi-word labels wrap to two
 * lines each on a phone, and the selected one loses more width still to
 * its check mark. Stacking them buys the room to say what each choice
 * does, which matters here because the difference between them is a
 * book leaving the device or not.
 */
@Composable
internal fun UploadPolicyChoice(
    selected: UploadPolicy,
    onSelected: (UploadPolicy) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
    ) {
        UploadPolicy.entries.forEach { policy ->
            val chosen = policy == selected
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .selectable(
                        selected = chosen,
                        role = Role.RadioButton,
                        onClick = { onSelected(policy) },
                    )
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = chosen, onClick = null)
                Column(Modifier.padding(start = 4.dp)) {
                    Text(
                        text = stringResource(policy.labelRes()),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(policy.detailRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
