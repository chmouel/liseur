package com.chmouel.liseur.data.remote

import com.chmouel.liseur.data.db.RemoteServer
import java.io.File

data class EditionStatus(
    val available: Boolean,
    val source: String,
    val revision: String?,
    val job: String?,
    val target: String?,
    val state: String?,
    val progress: Int?,
    val languages: List<String> = emptyList(),
    val queued: List<String> = emptyList(),
    val readingLanguage: String? = null,
) {
    val active: Boolean get() = job != null || state == "submitting"

    fun includes(language: String): Boolean =
        (active && language.equals(target, ignoreCase = true)) ||
            (languages + queued).any { it.equals(language, ignoreCase = true) }
}

interface EditionSource {
    suspend fun edition(server: RemoteServer, id: String): EditionStatus
    suspend fun setReadingLanguage(server: RemoteServer, id: String, language: String)
    suspend fun translate(server: RemoteServer, id: String, source: String, language: String, quality: String)
    suspend fun cancelEdition(server: RemoteServer, id: String, job: String)
    suspend fun downloadEdition(server: RemoteServer, id: String, dest: File)
}
