package com.chmouel.liseur.readaloud

import org.readium.r2.shared.publication.Locator

private const val RECORDING = "liseurAudioSnapshot"
private const val TIME = "liseurAudioTimeMs"

internal val ReadAloudUi.spokenQuote: String?
    get() = if (translated || utterance == null) null
        else utteranceText?.takeIf { it.isNotBlank() } ?: utterance.text.highlight?.takeIf { it.isNotBlank() }

/** A recording time is meaningful only on the exact edition that supplied the passage. */
internal fun ReadAloudUi.spokenBookmark(): Locator? {
    if (preparing) return null
    val place = utterance ?: return null
    val quote = spokenQuote ?: return null
    val spoken = place.copy(text = place.text.copy(highlight = quote))
    val audio = audiobook ?: return spoken
    return spoken.copy(
        locations = spoken.locations.copy(
            otherLocations = spoken.locations.otherLocations + mapOf(
                RECORDING to audio.recording.snapshot,
                TIME to audio.position.value,
            ),
        ),
    )
}

internal fun Locator.audioTime(snapshot: String? = null): Long? {
    val extra = locations.otherLocations
    val edition = extra[RECORDING] as? String ?: return null
    if (snapshot != null && edition != snapshot) return null
    return (extra[TIME] as? Number)?.toLong()?.takeIf { it >= 0 }
}

internal fun Locator.withoutAudioTime(): Locator =
    if (RECORDING !in locations.otherLocations) this
    else copy(locations = locations.copy(otherLocations = locations.otherLocations - RECORDING - TIME))
