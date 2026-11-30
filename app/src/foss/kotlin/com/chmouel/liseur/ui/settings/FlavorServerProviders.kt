package com.chmouel.liseur.ui.settings

import androidx.compose.runtime.Composable
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.settings.UploadPolicy

/** The F-Droid build has no extra server providers outside [com.chmouel.liseur.data.remote.ServerKind]. */
internal val flavorServerProviders: List<FlavorServerProvider> = emptyList()

@Composable
internal fun rememberFlavorConnectedProviders(): List<ConnectedProviderSummary> = emptyList()

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun RenderFlavorServerProviderContent(
    providerId: String,
    mainServer: RemoteServer?,
    uploadPolicy: UploadPolicy,
    onSetUploadPolicy: (UploadPolicy) -> Unit,
) = Unit
