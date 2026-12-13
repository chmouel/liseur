package com.chmouel.liseur.data.remote

/** An optional catalog capability. Authentication and playback stay on the server. */
interface SpotifySource {
    suspend fun spotify(
        baseUrl: String,
        credentials: RemoteCredentials,
        bookId: String,
        action: SpotifyAction,
        proposal: SpotifyPosition? = null,
    ): SpotifyPosition
}

enum class SpotifyAction { STATUS, RESUME, CHECK, ALIGN }

data class SpotifyPosition(
    val reading: Double,
    val checked: String,
    val chapter: String?,
    val offsetMs: Long,
    val openUrl: String?,
)
