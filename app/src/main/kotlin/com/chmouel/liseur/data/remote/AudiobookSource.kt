package com.chmouel.liseur.data.remote

import androidx.media3.exoplayer.source.MediaSource
import com.chmouel.liseur.audiobook.AudioTracks
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.RemoteServer
import kotlinx.coroutines.flow.Flow

fun interface AudiobookSource {
    suspend fun recordings(server: RemoteServer, book: Book): List<Recording>
}

class Recording(
    val title: String,
    val sourceLabel: String,
    val tracks: AudioTracks,
    val chapters: List<Long>,
    val checkpointKey: String,
    val snapshot: String,
    val aligned: Boolean,
    val load: suspend () -> Timeline,
    val media: () -> List<MediaSource>,
    val valid: Flow<Boolean>,
    val revalidate: suspend () -> Boolean,
)
