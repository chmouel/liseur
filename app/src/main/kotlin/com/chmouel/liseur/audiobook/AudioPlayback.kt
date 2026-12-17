package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.remote.Recording
import kotlinx.coroutines.flow.StateFlow

class AudioStart(val recording: Recording, val timeline: Timeline, val time: Long, val play: Boolean = true)

class AudioPlayback(
    val recording: Recording,
    val position: StateFlow<Long>,
    val passage: StateFlow<AudioPassage?>,
    val word: StateFlow<AudioWord?>,
    val seeks: StateFlow<Long>,
    val seek: (Long) -> Unit,
    val followVisible: (Boolean) -> Unit,
)
