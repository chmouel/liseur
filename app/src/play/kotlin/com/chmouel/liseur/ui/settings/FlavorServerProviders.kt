package com.chmouel.liseur.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.settings.UploadPolicy
import com.chmouel.liseur.drive.DriveLibrarySync
import com.chmouel.liseur.drive.DriveServerAccountContent
import com.chmouel.liseur.drive.rememberDriveConnectedProviderSummary

internal const val PROVIDER_GOOGLE_DRIVE = "google_drive"
internal const val PROVIDER_HARDCOVER = "hardcover"

internal val GoogleDriveServerProvider = FlavorServerProvider(
    id = PROVIDER_GOOGLE_DRIVE,
    logoRes = R.drawable.ic_server_google_drive,
    titleRes = R.string.drive_sync_title,
    taglineRes = R.string.server_tagline_google_drive,
    syncLineRes = R.string.server_sync_google_drive,
    syncIcon = Icons.Outlined.Sync,
)

internal val HardcoverServerProvider = FlavorServerProvider(
    id = PROVIDER_HARDCOVER,
    logoRes = R.drawable.ic_hardcover_logo,
    titleRes = R.string.hardcover_title,
    taglineRes = R.string.server_tagline_hardcover,
    syncLineRes = R.string.server_sync_hardcover,
    syncIcon = Icons.Outlined.Timeline,
)

/** Play build supplies Google Drive and Hardcover ahead of [com.chmouel.liseur.data.remote.ServerKind]. */
internal val flavorServerProviders: List<FlavorServerProvider> = listOf(
    GoogleDriveServerProvider,
    HardcoverServerProvider,
)

@Composable
internal fun rememberFlavorConnectedProviders(): List<ConnectedProviderSummary> {
    val context = LocalContext.current
    val driveSync = context.container.librarySync as? DriveLibrarySync
    val driveSummary = driveSync?.let { rememberDriveConnectedProviderSummary(it.accountController) }
    val hardcoverSummary = context.container.readingTracker.rememberConnectedProviderSummary()
    return listOfNotNull(driveSummary, hardcoverSummary)
}

@Composable
internal fun RenderFlavorServerProviderContent(
    providerId: String,
    mainServer: RemoteServer?,
    uploadPolicy: UploadPolicy,
    onSetUploadPolicy: (UploadPolicy) -> Unit,
) {
    val context = LocalContext.current
    when (providerId) {
        PROVIDER_GOOGLE_DRIVE -> {
            val driveSync = context.container.librarySync as? DriveLibrarySync ?: return
            DriveServerAccountContent(
                controller = driveSync.accountController,
                mainServer = mainServer,
                uploadPolicy = uploadPolicy,
                onSetUploadPolicy = onSetUploadPolicy,
            )
        }
        PROVIDER_HARDCOVER -> {
            context.container.readingTracker.ServerAccountContent()
        }
    }
}
