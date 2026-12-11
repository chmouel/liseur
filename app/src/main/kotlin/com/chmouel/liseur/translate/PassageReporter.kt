package com.chmouel.liseur.translate

import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.insights.UsageReporting

internal fun UsageReporting.passageReporter(): (TranslationError?) -> Unit {
    val capture = beginSession()
    return { error ->
        val event = when (error) {
            null -> UsageEvent.PASSAGE_TRANSLATION_SUCCEEDED
            is TranslationError.Network, is TranslationError.LocalNetworkBlocked -> UsageEvent.PASSAGE_TRANSLATION_NETWORK_FAILED
            is TranslationError.InvalidKey -> UsageEvent.PASSAGE_TRANSLATION_AUTH_FAILED
            is TranslationError.Service, is TranslationError.RateLimited, is TranslationError.Malformed -> UsageEvent.PASSAGE_TRANSLATION_SERVICE_FAILED
            else -> UsageEvent.PASSAGE_TRANSLATION_OTHER_FAILED
        }
        capture(event)
    }
}
