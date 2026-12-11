package com.chmouel.liseur.insights

import android.util.AtomicFile
import java.io.File
import java.util.UUID

internal data class ReportingChoice(
    val enabled: Boolean,
    val installation: String,
    val fossConsent: Boolean = false,
)

internal class ReportingPreference(directory: File) {
    private val file = AtomicFile(File(directory, "usage-reporting"))

    fun read(
        defaultEnabled: Boolean = true,
        requireFossConsent: Boolean = false,
    ): ReportingChoice = try {
        val parts = file.openRead().bufferedReader().use { it.readText() }.split('\n')
        require(parts.size in 2..3 && parts[0] in listOf("true", "false"))
        val fossConsent = parts.getOrNull(2)?.let {
            require(it in listOf("true", "false"))
            it.toBoolean()
        } ?: false
        ReportingChoice(
            enabled = parts[0].toBoolean() && (!requireFossConsent || fossConsent),
            installation = UUID.fromString(parts[1]).toString(),
            fossConsent = fossConsent,
        )
    } catch (_: java.io.FileNotFoundException) {
        try {
            ReportingChoice(
                enabled = !requireFossConsent && defaultEnabled,
                installation = UUID.randomUUID().toString(),
            ).also { choice ->
                // Merely opening FOSS must not save an opt-out on behalf of Play.
                write(if (requireFossConsent) choice.copy(enabled = true) else choice)
            }
        } catch (_: Exception) {
            ReportingChoice(false, UUID.randomUUID().toString())
        }
    } catch (_: Exception) {
        ReportingChoice(false, UUID.randomUUID().toString())
    }

    fun write(choice: ReportingChoice) {
        val stream = file.startWrite()
        try {
            stream.write(
                "${choice.enabled}\n${choice.installation}\n${choice.fossConsent}".toByteArray(Charsets.UTF_8),
            )
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    }
}
