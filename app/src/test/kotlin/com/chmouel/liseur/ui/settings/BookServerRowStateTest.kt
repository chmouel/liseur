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
}
