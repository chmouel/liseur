package com.chmouel.liseur.data.remote

import androidx.media3.exoplayer.source.MediaSource
import com.chmouel.liseur.audiobook.AudioTracks
import com.chmouel.liseur.audiobook.Timeline
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.RemoteServer
import kotlinx.coroutines.flow.Flow

interface AudiobookSource {
    /** Book URLs with a complete offline recording for this account. */
    fun downloadedBooks(server: RemoteServer, library: Flow<List<Book>>): Flow<Set<String>>

    /** Saved recordings arrive first, even when the server is unreachable. */
    fun recordings(server: RemoteServer, book: Book, playback: Boolean): Flow<List<Recording>>
}

data class TransferProgress(val bytes: Long, val totalBytes: Long?, val finishing: Boolean = false) {
    // Completion is published only after the offline files are in place.
    val percent: Int?
        get() = totalBytes?.takeIf { it > 0 && !finishing }?.let {
            (bytes * 100.0 / it).toInt().coerceIn(0, 99)
        }
}

enum class RecordingSource { STREAM, DOWNLOAD, EMBEDDED }

class Recording(
    val title: String,
    val sourceLabel: String,
    val tracks: AudioTracks,
    chapters: List<Long>,
    val checkpointKey: String,
    val snapshot: String,
    val aligned: Boolean,
    val load: suspend () -> Timeline,
    val media: () -> List<MediaSource>,
    val valid: Flow<Boolean>,
    val revalidate: suspend () -> Boolean,
    val offlineBytes: Long? = null,
    val sizeBytes: Long? = null,
    val download: (suspend ((TransferProgress) -> Unit) -> Unit)? = null,
    val removeDownload: (suspend () -> Unit)? = null,
    // Offline audio keeps its original snapshot for bookmarks and resume across map updates.
    val mapSnapshot: String = snapshot,
    val source: RecordingSource = if (offlineBytes == null) RecordingSource.STREAM else RecordingSource.DOWNLOAD,
    val partial: Boolean = false,
) {
    val chapterStarts = chapters.ifEmpty { tracks.starts }.let { starts ->
        (listOf(0L) + starts.filter { it > 0 && it < tracks.duration }).distinct().sorted()
    }
    val downloadKey get() = checkpointKey + snapshot
}
