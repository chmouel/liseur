package com.chmouel.liseur.ui.settings

import androidx.compose.runtime.saveable.SaverScope
import com.chmouel.liseur.R
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.remote.SyncAbility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerKindPickerTest {
    private val playProviders = listOf(
        FlavorServerProvider(
            id = "google_drive",
            logoRes = R.drawable.ic_server_bookorbit,
            titleRes = R.string.drive_sync_title,
            taglineRes = R.string.server_tagline_bookorbit,
            syncLineRes = R.string.server_sync_exact,
        ),
        FlavorServerProvider(
            id = "hardcover",
            logoRes = R.drawable.ic_server_bookorbit,
            titleRes = R.string.hardcover_title,
            taglineRes = R.string.server_tagline_bookorbit,
            syncLineRes = R.string.server_sync_progression,
        ),
    )

    @Test
    fun `syncLineRes keeps exact vs progression vs custom distinction`() {
        ServerKind.entries.forEach { kind ->
            val expected = when (kind) {
                ServerKind.CUSTOM -> R.string.server_sync_custom
                else -> when (kind.syncAbility) {
                    SyncAbility.EXACT -> R.string.server_sync_exact
                    SyncAbility.PROGRESSION -> R.string.server_sync_progression
                    SyncAbility.NONE -> R.string.server_sync_none
                }
            }
            assertEquals(expected, kind.syncLineRes())
        }
    }

    @Test
    fun `custom keeps its own sync copy instead of generic none`() {
        assertEquals(SyncAbility.NONE, ServerKind.CUSTOM.syncAbility)
        assertEquals(R.string.server_sync_custom, ServerKind.CUSTOM.syncLineRes())
    }

    @Test
    fun `provider ordering matches foss and play specifications`() {
        assertEquals(
            listOf(
                ServerProviderChoice.Remote(ServerKind.BOOKORBIT),
                ServerProviderChoice.Remote(ServerKind.LISEUR_SYNC),
                ServerProviderChoice.Remote(ServerKind.CALIBRE),
                ServerProviderChoice.Remote(ServerKind.KOMGA),
                ServerProviderChoice.Remote(ServerKind.CUSTOM),
            ),
            allServerProviderChoices(emptyList()),
        )

        assertEquals(
            listOf(
                ServerProviderChoice.Flavor("google_drive"),
                ServerProviderChoice.Flavor("hardcover"),
                ServerProviderChoice.Remote(ServerKind.BOOKORBIT),
                ServerProviderChoice.Remote(ServerKind.LISEUR_SYNC),
                ServerProviderChoice.Remote(ServerKind.CALIBRE),
                ServerProviderChoice.Remote(ServerKind.KOMGA),
                ServerProviderChoice.Remote(ServerKind.CUSTOM),
            ),
            allServerProviderChoices(playProviders),
        )
    }

    @Test
    fun `default selection when disconnected is google drive on play and bookorbit on foss`() {
        assertEquals(
            ServerProviderChoice.Flavor("google_drive"),
            resolveInitialServerProviderChoice(flavorProviders = playProviders),
        )
        assertEquals(
            ServerProviderChoice.Remote(ServerKind.BOOKORBIT),
            resolveInitialServerProviderChoice(flavorProviders = emptyList()),
        )
    }

    @Test
    fun `default remote kind follows the retained draft instead of bookorbit`() {
        assertEquals(
            ServerProviderChoice.Remote(ServerKind.KOMGA),
            resolveInitialServerProviderChoice(
                flavorProviders = emptyList(),
                defaultRemoteKind = ServerKind.KOMGA,
            ),
        )
    }

    @Test
    fun `auto-select priority prefers connected remote server over google drive over hardcover over default`() {
        assertEquals(
            ServerProviderChoice.Remote(ServerKind.KOMGA),
            resolveInitialServerProviderChoice(
                connectedServerKind = ServerKind.KOMGA,
                connectedFlavorProviderIds = setOf("google_drive", "hardcover"),
                flavorProviders = playProviders,
            ),
        )
        assertEquals(
            ServerProviderChoice.Flavor("google_drive"),
            resolveInitialServerProviderChoice(
                connectedServerKind = null,
                connectedFlavorProviderIds = setOf("google_drive", "hardcover"),
                flavorProviders = playProviders,
            ),
        )
        assertEquals(
            ServerProviderChoice.Flavor("hardcover"),
            resolveInitialServerProviderChoice(
                connectedServerKind = null,
                connectedFlavorProviderIds = setOf("hardcover"),
                flavorProviders = playProviders,
            ),
        )
    }

    @Test
    fun `explicit requested provider overrides auto-selection when supported by flavor`() {
        assertEquals(
            ServerProviderChoice.Flavor("hardcover"),
            resolveInitialServerProviderChoice(
                requested = ServerProviderChoice.Flavor("hardcover"),
                connectedServerKind = ServerKind.BOOKORBIT,
                connectedFlavorProviderIds = setOf("google_drive"),
                flavorProviders = playProviders,
            ),
        )
        assertEquals(
            ServerProviderChoice.Flavor("google_drive"),
            resolveInitialServerProviderChoice(
                requested = ServerProviderChoice.Flavor("google_drive"),
                connectedServerKind = ServerKind.BOOKORBIT,
                connectedFlavorProviderIds = setOf("hardcover"),
                flavorProviders = playProviders,
            ),
        )
        assertEquals(
            ServerProviderChoice.Remote(ServerKind.BOOKORBIT),
            resolveInitialServerProviderChoice(
                requested = ServerProviderChoice.Flavor("google_drive"),
                connectedServerKind = null,
                flavorProviders = emptyList(),
            ),
        )
    }

    @Test
    fun `connected remote server disables other remote kinds while keeping flavor providers and itself enabled`() {
        val locked = ServerKind.BOOKORBIT
        assertTrue(isServerProviderChoiceEnabled(ServerProviderChoice.Flavor("google_drive"), locked))
        assertTrue(isServerProviderChoiceEnabled(ServerProviderChoice.Flavor("hardcover"), locked))
        assertTrue(isServerProviderChoiceEnabled(ServerProviderChoice.Remote(ServerKind.BOOKORBIT), locked))
        assertFalse(isServerProviderChoiceEnabled(ServerProviderChoice.Remote(ServerKind.LISEUR_SYNC), locked))
        assertFalse(isServerProviderChoiceEnabled(ServerProviderChoice.Remote(ServerKind.CALIBRE), locked))
        assertFalse(isServerProviderChoiceEnabled(ServerProviderChoice.Remote(ServerKind.KOMGA), locked))
        assertFalse(isServerProviderChoiceEnabled(ServerProviderChoice.Remote(ServerKind.CUSTOM), locked))

        ServerKind.entries.forEach { kind ->
            assertTrue(isServerProviderChoiceEnabled(ServerProviderChoice.Remote(kind), lockedRemoteKind = null))
        }
    }

    @Test
    fun `provider picker stays visible on play when connected and hides on foss when connected`() {
        assertTrue(shouldShowProviderPicker(hasFlavorProviders = true, hasConnectedRemoteServer = false))
        assertTrue(shouldShowProviderPicker(hasFlavorProviders = true, hasConnectedRemoteServer = true))
        assertTrue(shouldShowProviderPicker(hasFlavorProviders = false, hasConnectedRemoteServer = false))
        assertFalse(shouldShowProviderPicker(hasFlavorProviders = false, hasConnectedRemoteServer = true))
    }

    @Test
    fun `server provider choice saver round-trips remote and flavor choices`() {
        val scope = SaverScope { true }
        val choices = allServerProviderChoices(playProviders)
        choices.forEach { choice ->
            val saved = with(ServerProviderChoiceSaver) { scope.save(choice) }
            assertEquals(choice, ServerProviderChoiceSaver.restore(saved!!))
        }
    }
}
