package com.chmouel.liseur.ui.library

import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.data.remote.SPOTIFY_ENABLED
import com.chmouel.liseur.data.remote.SpotifyAction
import com.chmouel.liseur.data.remote.SpotifyPosition
import com.chmouel.liseur.data.remote.SpotifySource
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.ui.BusyIndicator
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun SpotifyActions(details: BookDetails) {
    if (!SPOTIFY_ENABLED) return
    val id = details.book.remoteUuid ?: return
    val container = LocalContext.current.container
    val localNetwork = container.localNetwork
    val grants by localNetwork.grants.collectAsStateWithLifecycle(0L)
    LifecycleResumeEffect(localNetwork) {
        localNetwork.recheck()
        onPauseOrDispose { }
    }
    val dao = container.database.remoteServerDao()
    val owner = details.book.browseServerId ?: RemoteServer.SINGLE_ID
    val current by remember(owner) { dao.observe(owner) }.collectAsStateWithLifecycle(null)
    val server = current ?: return
    val source = container.remoteRouter.catalogFor(server.kind) as? SpotifySource ?: return
    val credentials = server.credentials ?: return
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var linked by remember(id, server.accountKey) { mutableStateOf(false) }
    var pendingAction by remember(id, server.accountKey) { mutableStateOf<SpotifyAction?>(null) }
    var preview by remember(id, server.accountKey) { mutableStateOf<SpotifyPosition?>(null) }
    var feedback by remember(id, server.accountKey) { mutableStateOf<Int?>(null) }
    LaunchedEffect(id, server.accountKey, grants) {
        try {
            if (localNetwork.blocks(server.baseUrl)) return@LaunchedEffect
            try {
                source.spotify(server.baseUrl, credentials, id, SpotifyAction.STATUS)
            } catch (e: IOException) {
                if (e is RemoteHttpFailure) throw e
                delay(1500)
                source.spotify(server.baseUrl, credentials, id, SpotifyAction.STATUS)
            }
            linked = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            linked = false
        }
    }
    if (!linked) return

    fun send(action: SpotifyAction) {
        val proposal = preview
        preview = null
        pendingAction = action
        feedback = null
        scope.launch {
            try {
                check(!localNetwork.blocks(server.baseUrl))
                val result = source.spotify(server.baseUrl, credentials, id, action, proposal)
                if (dao.get(owner)?.accountKey != server.accountKey) return@launch
                when (action) {
                    SpotifyAction.CHECK -> {
                        if (result.chapter != null) preview = result else feedback = R.string.spotify_no_position
                    }
                    SpotifyAction.RESUME -> {
                        val url = result.openUrl
                        if (url == null) {
                            feedback = R.string.spotify_playing
                        } else {
                            val link = Uri.parse(url)
                            require(link.scheme == "https" && link.host == "open.spotify.com")
                            uriHandler.openUri(link.toString())
                        }
                    }
                    SpotifyAction.ALIGN -> feedback = R.string.spotify_aligned
                    SpotifyAction.STATUS -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteHttpFailure) {
                feedback = when (e.reason) {
                    SyncFailure.ServerError(409) -> R.string.spotify_changed
                    SyncFailure.Timeout -> R.string.server_error_unreachable
                    else -> R.string.spotify_failed
                }
            } catch (_: IOException) {
                feedback = R.string.server_error_unreachable
            } catch (_: Exception) {
                feedback = R.string.spotify_failed
            } finally {
                pendingAction = null
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(top = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = { send(SpotifyAction.RESUME) },
                enabled = pendingAction == null,
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                shape = CircleShape,
            ) {
                if (pendingAction == SpotifyAction.RESUME) {
                    BusyIndicator(Modifier.size(25.dp, 24.dp), strokeWidth = 2.dp)
                } else {
                    val logo = if (MaterialTheme.colorScheme.surface.luminance() > 0.18f) Color.Black else Color.White
                    Icon(
                        painter = painterResource(R.drawable.ic_spotify),
                        contentDescription = null,
                        modifier = Modifier.size(25.dp, 24.dp),
                        tint = logo.copy(alpha = LocalContentColor.current.alpha),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.spotify_resume, stringResource(R.string.spotify_brand)),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                )
            }
            IconButton(onClick = { send(SpotifyAction.CHECK) }, enabled = pendingAction == null) {
                if (pendingAction == SpotifyAction.CHECK || pendingAction == SpotifyAction.ALIGN) {
                    BusyIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        Icons.Outlined.Tune,
                        contentDescription = stringResource(R.string.spotify_align, stringResource(R.string.spotify_brand)),
                    )
                }
            }
        }
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            feedback?.let { message ->
                val text = when (message) {
                    R.string.spotify_failed -> stringResource(
                        message,
                        stringResource(R.string.server_kind_liseur_sync),
                    )
                    R.string.spotify_playing, R.string.spotify_no_position -> stringResource(
                        message,
                        stringResource(R.string.spotify_brand),
                    )
                    else -> stringResource(message)
                }
                Text(
                    text,
                    modifier = Modifier.padding(horizontal = 12.dp).padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (message != R.string.spotify_playing && message != R.string.spotify_aligned) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
    preview?.let { proposal ->
        val chapter = proposal.chapter ?: return@let
        val timestamp = DateUtils.formatElapsedTime(proposal.offsetMs / 1000)
        val percent = (proposal.reading * 100).roundToInt()
        AlertDialog(
            onDismissRequest = { preview = null },
            title = {
                Text(stringResource(R.string.spotify_align, stringResource(R.string.spotify_brand)))
            },
            text = {
                Text(
                    stringResource(
                        R.string.spotify_align_confirm,
                        percent,
                        chapter,
                        timestamp,
                        stringResource(R.string.spotify_brand),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { send(SpotifyAction.ALIGN) }, enabled = pendingAction == null) {
                    Text(stringResource(R.string.spotify_align, stringResource(R.string.spotify_brand)))
                }
            },
            dismissButton = {
                TextButton(onClick = { preview = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}
