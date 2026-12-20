package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.remote.Recording

enum class OverlayState { CHECKING, ABSENT, PREPARING, READY, FAILED }

data class NarrationOptions(
    val state: OverlayState,
    val recordings: List<Recording> = emptyList(),
    val remotePending: Boolean = false,
) {
    val pending get() = state == OverlayState.CHECKING || state == OverlayState.PREPARING ||
        (remotePending && recordings.isEmpty() && state == OverlayState.ABSENT)
}
