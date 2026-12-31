package com.chmouel.liseur.insights

import com.chmouel.liseur.data.remote.ServerKind
import kotlinx.coroutines.CancellationException

/**
 * How a report names the server the library is connected to.
 *
 * A fixed vocabulary of its own rather than [ServerKind]'s name: those
 * spellings are database schema, and analytics must not be able to break
 * by someone renaming a column value. The property is what says which
 * kind of server people actually run, so adding a kind here is part of
 * adding it to the app.
 *
 * [NONE] is a value and not a missing property: an installation with only
 * local books is the answer to half the question, and leaving the
 * property out would make it indistinguishable from a report that never
 * asked.
 */
enum class ReportedServerType(val wireName: String) {
    CALIBRE_WEB("calibre_web"),
    KOMGA("komga"),
    BOOKORBIT("bookorbit"),
    LISEUR_SYNC("liseur_sync"),
    CUSTOM("custom"),
    GOOGLE_DRIVE("google_drive"),
    NONE("none"),
    ;

    companion object {
        fun of(kind: ServerKind?): ReportedServerType = when (kind) {
            null -> NONE
            ServerKind.CALIBRE -> CALIBRE_WEB
            ServerKind.KOMGA -> KOMGA
            ServerKind.BOOKORBIT -> BOOKORBIT
            ServerKind.LISEUR_SYNC -> LISEUR_SYNC
            ServerKind.CUSTOM -> CUSTOM
        }

        /** Everything the payload allowlist will let onto the wire. */
        val wireNames: Set<String> = entries.mapTo(mutableSetOf()) { it.wireName }
    }
}

/**
 * The properties a foreground report carries.
 *
 * The account read is the fallible part, so it is the caller's lambda:
 * a read that fails costs the server kind but not the foreground event,
 * which is the metric the event exists for. Cancellation still cancels —
 * the app is going away, and swallowing that would keep a dying
 * coroutine alive.
 */
internal suspend fun foregroundProperties(
    driveActive: suspend () -> Boolean = { false },
    connectedKind: suspend () -> ServerKind?,
): Map<String, String> =
    try {
        val kind = connectedKind()
        val drive = driveActive()
        val type = if (kind == null && drive) ReportedServerType.GOOGLE_DRIVE else ReportedServerType.of(kind)
        mapOf(SERVER_TYPE_PROPERTY to type.wireName, "drive_state" to if (drive) "active" else "disconnected")
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyMap()
    }
