package com.chmouel.liseur.readaloud

import android.app.Application
import android.content.Context
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.tts.DeviceSpeechService
import com.chmouel.liseur.tts.GeminiSpeechService
import com.chmouel.liseur.tts.OpenAiSpeechService
import com.chmouel.liseur.tts.SpeechReadAloud

/**
 * The Play build reads aloud with a Gemini voice on the reader's own key,
 * a speech server of their choice, or the device's own voices. Device
 * voices are the default; network providers are selected explicitly.
 */
object ReadAloudFeatureFactory {
    fun create(context: Context, container: AppContainer): ReadAloudFeature = SpeechReadAloud(
        application = context.applicationContext as Application,
        settings = container.appSettings,
        bookPreferences = container.database.bookAiPreferencesDao(),
        checkpoints = container.listeningCheckpoints,
        paused = container.pausedListening,
        connections = container.serverConnections,
        accounts = container.serviceAccounts,
        beginOutcome = {
            val capture = container.usageReporting.beginSession()
            val report: (ReadAloudNotice?) -> Unit = { notice ->
                val event = when (notice) {
                    null -> com.chmouel.liseur.insights.UsageEvent.READ_ALOUD_COMPLETED
                    ReadAloudNotice.Network -> com.chmouel.liseur.insights.UsageEvent.READ_ALOUD_NETWORK_FAILED
                    ReadAloudNotice.InvalidKey -> com.chmouel.liseur.insights.UsageEvent.READ_ALOUD_AUTH_FAILED
                    ReadAloudNotice.Service, ReadAloudNotice.RateLimited, ReadAloudNotice.NoSpeech -> com.chmouel.liseur.insights.UsageEvent.READ_ALOUD_SERVICE_FAILED
                    else -> com.chmouel.liseur.insights.UsageEvent.READ_ALOUD_OTHER_FAILED
                }
                capture(event)
            }
            report
        },
    ) { control ->
        listOf(
            DeviceSpeechService(context, container.appSettings, control),
            GeminiSpeechService(container.serviceAccounts.gemini, container.appSettings, control),
            OpenAiSpeechService(container.serverConnections, container.appSettings, control),
        )
    }
}
