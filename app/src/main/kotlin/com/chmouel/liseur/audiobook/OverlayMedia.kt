@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.chmouel.liseur.audiobook

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.use

private suspend fun Resource.size() = length().getOrNull()?.takeIf { it > 0 }
    ?: throw IOException("Unknown audio length")

// Probe only the ranges the platform extractor asks for, before the playlist is built.
internal suspend fun Resource.audioDurationUs(): Long {
    val length = size()
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(object : MediaDataSource() {
            override fun getSize() = length
            override fun close() = Unit

            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                if (position < 0 || position >= length) return -1
                if (size == 0) return 0
                val count = minOf(length - position, size.toLong(), 256L * 1024)
                val bytes = runBlocking { read(position until position + count).getOrNull() } ?: return -1
                val n = minOf(bytes.size, count.toInt())
                if (n == 0) return -1
                bytes.copyInto(buffer, offset, 0, n)
                return n
            }
        })
        return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.times(1000)
            ?: throw IOException("Unknown audio duration")
    } finally {
        retriever.release()
    }
}

private class OverlayDataSource(
    private val cache: OverlayCache,
    private val edition: String,
    private val path: String,
    private val resource: () -> Resource,
    private val delegate: FileDataSource = FileDataSource(),
) : DataSource by delegate {
    private var lease: OverlayCache.Lease? = null

    override fun open(dataSpec: DataSpec): Long {
        try {
            val copy = runBlocking {
                resource().use { audio ->
                    val size = audio.size()
                    cache.acquire(edition, path, size) { out ->
                        var offset = 0L
                        while (offset < size) {
                            val end = minOf(size, offset + 256 * 1024)
                            val bytes = runBlocking { audio.read(offset until end).getOrNull() }
                                ?: throw IOException("Unreadable audio")
                            if (bytes.size.toLong() != end - offset) throw IOException("Truncated audio")
                            out.write(bytes)
                            offset = end
                        }
                    }.also { lease = it }
                }
            }
            return delegate.open(dataSpec.withUri(Uri.fromFile(copy.file)))
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            close()
            throw java.io.InterruptedIOException()
        } catch (e: Exception) {
            close()
            throw IOException("Cannot open embedded narration", e)
        }
    }

    override fun close() {
        try {
            delegate.close()
        } finally {
            lease?.close()
            lease = null
        }
    }
}

internal fun OverlaySchedule.media(
    cache: OverlayCache,
    edition: String,
    resource: (String) -> Resource,
): List<MediaSource> = sources.map { clip ->
    val factory = DataSource.Factory { OverlayDataSource(cache, edition, clip.path, { resource(clip.path) }) }
    val extractors = DefaultExtractorsFactory().setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
    val source = ProgressiveMediaSource.Factory(factory, extractors)
        .createMediaSource(MediaItem.fromUri(Uri.Builder().scheme("epub").path(clip.path).build()))
    ClippingMediaSource.Builder(source)
        .setStartPositionUs(clip.fromUs)
        .setEndPositionUs(clip.untilUs)
        .build()
}
