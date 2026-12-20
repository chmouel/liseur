package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RecordingSource

enum class OverlayState { CHECKING, ABSENT, PREPARING, READY, FAILED }

data class NarrationOptions(
    val state: OverlayState,
    val recordings: List<Recording> = emptyList(),
    val remotePending: Boolean = false,
) {
    val pending get() = state == OverlayState.CHECKING || state == OverlayState.PREPARING ||
        (remotePending && recordings.isEmpty())

    // Discovery may deliver the server list or the embedded recording first.
    internal fun preferred(picked: String?, active: String?): Recording? =
        recordings.firstOrNull { it.downloadKey == picked }
            ?: recordings.firstOrNull { it.checkpointKey == active }
            ?: recordings.firstOrNull { it.source == RecordingSource.EMBEDDED }
            ?: recordings.firstOrNull { it.aligned }
            ?: recordings.firstOrNull()
}
