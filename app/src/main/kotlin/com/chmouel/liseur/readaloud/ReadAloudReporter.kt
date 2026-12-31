package com.chmouel.liseur.readaloud

import com.chmouel.liseur.insights.UsageEvent
import com.chmouel.liseur.insights.UsageReporting

internal fun UsageReporting.readAloudReporter(): (ReadAloudNotice?) -> Unit {
    val capture = beginSession()
    val reported = mutableSetOf<UsageEvent>()
    return { notice ->
        val event = when (notice) {
            null -> UsageEvent.READ_ALOUD_COMPLETED
            ReadAloudNotice.Network -> UsageEvent.READ_ALOUD_NETWORK_FAILED
            ReadAloudNotice.InvalidKey -> UsageEvent.READ_ALOUD_AUTH_FAILED
            ReadAloudNotice.Service, ReadAloudNotice.RateLimited, ReadAloudNotice.NoSpeech -> UsageEvent.READ_ALOUD_SERVICE_FAILED
            else -> UsageEvent.READ_ALOUD_OTHER_FAILED
        }
        if (reported.add(event)) capture(event)
    }
}
