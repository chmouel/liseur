package com.chmouel.liseur.ui.settings

import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.remote.PositionSyncStatus
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.SyncReport
import org.junit.Assert.assertEquals
import org.junit.Test

class BookServerRowStateTest {
    private fun server(
        kind: ServerKind = ServerKind.LISEUR_SYNC,
        liseurTokenCipher: String? = "sealed",
        accountId: String? = "dev1",
        koboTokenCipher: String? = "kobo",
    ) = RemoteServer(
        kind = kind,
        baseUrl = "https://sync.civuole.com",
        username = "chmouel",
        passwordCipher = null,
        apiKeyCipher = null,
        accountId = accountId,
        userId = 1,
        koboTokenCipher = koboTokenCipher,
        canDownload = true,
        addedAt = 1L,
        catalogSyncedAt = null,
        positionSyncedAt = null,
        syncToken = null,
        liseurTokenCipher = liseurTokenCipher,
    )

    @Test
    fun `disconnected server resolves to disconnected`() {
        assertEquals(
            ServerUiConnectionState.DISCONNECTED,
            resolveBookServerRowState(null, PositionSyncStatus.Idle, SyncReport(), paired = false),
        )
    }

    @Test
    fun `connected server resolves to active`() {
        assertEquals(
            ServerUiConnectionState.ACTIVE,
            resolveBookServerRowState(server(), PositionSyncStatus.Idle, SyncReport(), paired = false),
        )
    }

    @Test
    fun `syncing status resolves to syncing`() {
        assertEquals(
            ServerUiConnectionState.SYNCING,
            resolveBookServerRowState(server(), PositionSyncStatus.Syncing, SyncReport(), paired = false),
        )
    }

    @Test
    fun `failed status or unresolved books resolve to error`() {
        assertEquals(
            ServerUiConnectionState.ERROR,
            resolveBookServerRowState(
                server(),
                PositionSyncStatus.Failed(SyncFailure.Offline),
                SyncReport(),
                paired = false,
            ),
        )
        assertEquals(
            ServerUiConnectionState.ERROR,
            resolveBookServerRowState(
                server(),
                PositionSyncStatus.Failed(SyncFailure.LocalNetworkBlocked),
                SyncReport(),
                paired = false,
            ),
        )
        assertEquals(
            ServerUiConnectionState.ERROR,
            resolveBookServerRowState(
                server(),
                PositionSyncStatus.Idle,
                SyncReport(unresolved = 2),
                paired = false,
            ),
        )
    }

    @Test
    fun `unavailable sync status or calibre without kobo token resolves to paused`() {
        assertEquals(
            ServerUiConnectionState.PAUSED,
            resolveBookServerRowState(
                server(),
                PositionSyncStatus.Unavailable,
                SyncReport(),
                paired = false,
            ),
        )
        assertEquals(
            ServerUiConnectionState.PAUSED,
            resolveBookServerRowState(
                server(kind = ServerKind.CALIBRE, koboTokenCipher = null),
                PositionSyncStatus.Idle,
                SyncReport(),
                paired = false,
            ),
        )
        assertEquals(
            ServerUiConnectionState.ACTIVE,
            resolveBookServerRowState(
                server(kind = ServerKind.CALIBRE, koboTokenCipher = "kobo"),
                PositionSyncStatus.Idle,
                SyncReport(),
                paired = false,
            ),
        )
    }

    @Test
    fun `custom catalog without kosync peer or restored liseur-sync without token resolves to paused`() {
        assertEquals(
            ServerUiConnectionState.PAUSED,
            resolveBookServerRowState(
                server(kind = ServerKind.CUSTOM),
                PositionSyncStatus.Idle,
                SyncReport(),
                paired = false,
            ),
        )
        assertEquals(
            ServerUiConnectionState.ACTIVE,
            resolveBookServerRowState(
                server(kind = ServerKind.CUSTOM),
                PositionSyncStatus.Idle,
                SyncReport(),
                paired = true,
            ),
        )
        assertEquals(
            ServerUiConnectionState.PAUSED,
            resolveBookServerRowState(
                server(kind = ServerKind.LISEUR_SYNC, liseurTokenCipher = null, accountId = null),
                PositionSyncStatus.Idle,
                SyncReport(),
                paired = false,
            ),
        )
    }

    @Test
    fun `unified book server row shows disconnected subtitle when no provider is connected`() {
        val row = resolveUnifiedBookServerRow(
            providers = emptyList(),
            disconnectedSubtitle = "Not connected · Calibre, Komga, OPDS & more",
        )
        assertEquals(null, row.primaryChoice)
        assertEquals("Not connected · Calibre, Komga, OPDS & more", row.subtitle)
        assertEquals(null, row.badge)
        assertEquals(false, row.subtitleError)
    }

    @Test
    fun `unified book server row shows single connected provider detail and badge`() {
        val drive = ConnectedProviderSummary(
            choice = ServerProviderChoice.Flavor("google_drive"),
            title = "Google Drive",
            detailSubtitle = "Google Drive · reader@example.com",
            badge = ProviderStatusBadge("Active", ConnectionStatusTone.ACTIVE),
        )
        val row = resolveUnifiedBookServerRow(
            providers = listOf(drive),
            disconnectedSubtitle = "Not connected",
        )
        assertEquals(ServerProviderChoice.Flavor("google_drive"), row.primaryChoice)
        assertEquals("Google Drive · reader@example.com", row.subtitle)
        assertEquals(ProviderStatusBadge("Active", ConnectionStatusTone.ACTIVE), row.badge)
    }

    @Test
    fun `unified book server row combines multiple active providers and picks highest priority badge`() {
        val bookOrbit = ConnectedProviderSummary(
            choice = ServerProviderChoice.Remote(ServerKind.BOOKORBIT),
            title = "BookOrbit",
            detailSubtitle = "BookOrbit · orbit.example.com",
            badge = ProviderStatusBadge("Active", ConnectionStatusTone.ACTIVE),
        )
        val hardcoverPaused = ConnectedProviderSummary(
            choice = ServerProviderChoice.Flavor("hardcover"),
            title = "Hardcover",
            detailSubtitle = "Hardcover · @reader · Manual sync only",
            badge = ProviderStatusBadge("Paused", ConnectionStatusTone.PAUSED),
        )
        val combinedActive = resolveUnifiedBookServerRow(
            providers = listOf(bookOrbit, hardcoverPaused),
            disconnectedSubtitle = "Not connected",
        )
        assertEquals(ServerProviderChoice.Remote(ServerKind.BOOKORBIT), combinedActive.primaryChoice)
        assertEquals("BookOrbit · Hardcover", combinedActive.subtitle)
        assertEquals(ProviderStatusBadge("Active", ConnectionStatusTone.ACTIVE), combinedActive.badge)

        val driveSyncing = ConnectedProviderSummary(
            choice = ServerProviderChoice.Flavor("google_drive"),
            title = "Google Drive",
            detailSubtitle = "Google Drive · reader@example.com",
            badge = ProviderStatusBadge("Syncing", ConnectionStatusTone.SYNCING),
        )
        val hardcoverError = ConnectedProviderSummary(
            choice = ServerProviderChoice.Flavor("hardcover"),
            title = "Hardcover",
            detailSubtitle = "Hardcover · Token refused",
            badge = ProviderStatusBadge("Error", ConnectionStatusTone.ERROR),
            subtitleError = true,
        )
        val combinedError = resolveUnifiedBookServerRow(
            providers = listOf(driveSyncing, hardcoverError),
            disconnectedSubtitle = "Not connected",
        )
        assertEquals(ServerProviderChoice.Flavor("google_drive"), combinedError.primaryChoice)
        assertEquals("Google Drive · Hardcover", combinedError.subtitle)
        assertEquals(ProviderStatusBadge("Error", ConnectionStatusTone.ERROR), combinedError.badge)

        val combinedSyncing = resolveUnifiedBookServerRow(
            providers = listOf(bookOrbit, driveSyncing.copy(choice = ServerProviderChoice.Flavor("hardcover"), title = "Hardcover")),
            disconnectedSubtitle = "Not connected",
        )
        assertEquals(ProviderStatusBadge("Syncing", ConnectionStatusTone.SYNCING), combinedSyncing.badge)
    }

    @Test
    fun `paused drive account stays connected alone and combines with other connected providers`() {
        val pausedDrive = ConnectedProviderSummary(
            choice = ServerProviderChoice.Flavor("google_drive"),
            title = "Google Drive",
            detailSubtitle = "Google Drive · reader@example.com · Syncing paused",
            badge = ProviderStatusBadge("Paused", ConnectionStatusTone.PAUSED),
        )
        val aloneRow = resolveUnifiedBookServerRow(
            providers = listOf(pausedDrive),
            disconnectedSubtitle = "Not connected",
        )
        assertEquals(ServerProviderChoice.Flavor("google_drive"), aloneRow.primaryChoice)
        assertEquals("Google Drive · reader@example.com · Syncing paused", aloneRow.subtitle)
        assertEquals(ProviderStatusBadge("Paused", ConnectionStatusTone.PAUSED), aloneRow.badge)

        val bookOrbit = ConnectedProviderSummary(
            choice = ServerProviderChoice.Remote(ServerKind.BOOKORBIT),
            title = "BookOrbit",
            detailSubtitle = "BookOrbit · orbit.example.com",
            badge = ProviderStatusBadge("Active", ConnectionStatusTone.ACTIVE),
        )
        val withServerRow = resolveUnifiedBookServerRow(
            providers = listOf(bookOrbit, pausedDrive),
            disconnectedSubtitle = "Not connected",
        )
        assertEquals(ServerProviderChoice.Remote(ServerKind.BOOKORBIT), withServerRow.primaryChoice)
        assertEquals("BookOrbit · Google Drive", withServerRow.subtitle)
        assertEquals(ProviderStatusBadge("Active", ConnectionStatusTone.ACTIVE), withServerRow.badge)
    }
}
