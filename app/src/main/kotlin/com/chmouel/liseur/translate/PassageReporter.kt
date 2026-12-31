package com.chmouel.liseur.translate

import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.insights.UsageReporting

internal fun UsageReporting.passageReporter(provider: String, test: Boolean): (TranslationError?) -> Unit {
    val capture = beginSession(mapOf("translation_provider" to provider, "purpose" to if (test) "test" else "user", "scope" to "passage"))
    capture(UsageEvent.TRANSLATION_REQUESTED)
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
