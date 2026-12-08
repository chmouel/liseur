package com.chmouel.liseur.translate

import android.content.Context
import com.chmouel.liseur.AppContainer

/**
 * The Play build translates with the phone's own translator, Google's
 * ML Kit on the phone, Gemini on the reader's key, or a listed server.
 * The phone's is the default; the others are chosen explicitly.
 */
object TranslateFeatureFactory {
    fun create(context: Context, container: AppContainer): TranslateFeature = ServiceTranslate(
        settings = container.appSettings,
        database = container.database,
        connections = container.serverConnections,
        accounts = container.serviceAccounts,
        saved = lazy { container.savedTranslations },
        accountClears = container.accountTranslationClears,
        requestFullSync = container::requestFullSync,
        offersSetup = true,
        beginPassage = {
            val capture = container.usageReporting.beginSession()
            val report: (TranslationError?) -> Unit = { error ->
                val event = when (error) {
                    null -> com.chmouel.liseur.insights.UsageEvent.PASSAGE_TRANSLATION_SUCCEEDED
                    is TranslationError.Network, is TranslationError.LocalNetworkBlocked -> com.chmouel.liseur.insights.UsageEvent.PASSAGE_TRANSLATION_NETWORK_FAILED
                    is TranslationError.InvalidKey -> com.chmouel.liseur.insights.UsageEvent.PASSAGE_TRANSLATION_AUTH_FAILED
                    is TranslationError.Service, is TranslationError.RateLimited, is TranslationError.Malformed -> com.chmouel.liseur.insights.UsageEvent.PASSAGE_TRANSLATION_SERVICE_FAILED
                    else -> com.chmouel.liseur.insights.UsageEvent.PASSAGE_TRANSLATION_OTHER_FAILED
                }
                capture(event)
            }
            report
        },
        services = listOf(
            DeviceTranslationService(context.applicationContext),
            MlKitTranslationService(context.applicationContext),
            GeminiTranslationService(container.serviceAccounts.gemini, container.appSettings),
            ServerTranslationService(container.serverConnections, container.appSettings),
        ),
    )
}
