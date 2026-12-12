package com.chmouel.liseur.insights

import com.chmouel.liseur.data.settings.AppSettings
import java.net.URI

internal object ReportedProviders {
    val properties = setOf("translation_provider", "read_aloud_provider", "companion_provider")
    private val hosts = mapOf(
        "api.openai.com" to "openai",
        "api.deepinfra.com" to "deepinfra",
        "openrouter.ai" to "openrouter",
        "api.mistral.ai" to "mistral",
        "api.groq.com" to "groq",
        "api.together.ai" to "together",
        "api.together.xyz" to "together",
        "api.gradium.ai" to "gradium",
        "eu.api.gradium.ai" to "gradium",
        "us.api.gradium.ai" to "gradium",
        "api.deepseek.com" to "deepseek",
    )
    val values = hosts.values.toSet() + setOf("device", "mlkit", "gemini", "custom", "none")

    fun of(settings: AppSettings): Map<String, String> = mapOf(
        "translation_provider" to provider(settings.translationProvider, settings.translationServerConnection?.url),
        "read_aloud_provider" to provider(settings.readAloudProvider ?: "device", settings.readAloudServerConnection?.url),
        "companion_provider" to provider(settings.companionProvider ?: "server", settings.companionServerConnection?.url),
    )

    internal fun provider(id: String?, url: String?): String = when (id) {
        null -> "none"
        "device", "mlkit", "gemini" -> id
        "openai", "server" -> if (url == null) "none" else {
            hosts[host(url)] ?: "custom"
        }
        else -> "custom"
    }

    /**
     * The host of [url]. A missing scheme means https, as it does when the
     * connection is opened, so `api.openai.com/v1` still names its service.
     */
    private fun host(url: String): String? {
        val absolute = if (url.contains("://")) url else "https://$url"
        return runCatching { URI(absolute).host?.lowercase() }.getOrNull()
    }
}
