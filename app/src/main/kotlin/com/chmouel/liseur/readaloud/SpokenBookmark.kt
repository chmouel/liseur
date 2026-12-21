package com.chmouel.liseur.readaloud

import org.readium.r2.shared.publication.Locator

private const val SPOKEN = "liseurSpokenBookmark"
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
    val extra = place.locations.otherLocations.toMutableMap()
    extra[SPOKEN] = true
    audiobook?.let { audio ->
        extra[RECORDING] = audio.recording.snapshot
        extra[TIME] = audio.position.value
    }
    return place.copy(
        // A recording's place holds the word and the words around it; its bookmark quotes the sentence.
        text = if (audiobook != null) Locator.Text(highlight = quote) else place.text.copy(highlight = quote),
        locations = place.locations.copy(otherLocations = extra),
    )
}

internal fun Locator.audioTime(snapshot: String? = null): Long? {
    if (!isSpokenBookmark) return null
    val extra = locations.otherLocations
    val edition = extra[RECORDING] as? String ?: return null
    if (snapshot != null && edition != snapshot) return null
    return (extra[TIME] as? Number)?.toLong()?.takeIf { it >= 0 }
}

internal val Locator.isSpokenBookmark: Boolean get() = locations.otherLocations[SPOKEN] == true

internal fun Locator.withoutListeningMetadata(): Locator =
    if (!isSpokenBookmark) this
    else copy(locations = locations.copy(otherLocations = locations.otherLocations - SPOKEN - RECORDING - TIME))
