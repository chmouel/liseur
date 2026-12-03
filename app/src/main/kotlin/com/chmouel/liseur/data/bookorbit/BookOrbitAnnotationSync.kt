package com.chmouel.liseur.data.bookorbit

import android.util.Log
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Phase 3: Reconciliation scaffold for BookOrbit annotations.
 * Full placement requires the EPUB publication (available in ReaderViewModel);
 * this class provides persistence helpers and remote fetch that callers compose with.
 */
class BookOrbitAnnotationSync(
    private val db: LiseurDatabase,
    private val client: BookOrbitAnnotationClient,
    private val cfis: BookOrbitCfiRepository,
) {
    suspend fun fetchRemote(bookUrl: String): List<BookOrbitRemoteAnnotation>? {
        val ctx = withContext(Dispatchers.IO) { cfis.capture(bookUrl) } ?: return null
        return try {
            withContext(Dispatchers.IO) { client.annotations(ctx) }
        } catch (e: RemoteHttpFailure) {
            Log.w("bookorbit-annotation-sync", "fetch failed for $bookUrl", e)
            null
        }
    }

    suspend fun deleteForAccount(accountKey: String) {
        db.bookOrbitAnnotationAgreementDao().deleteForAccount(accountKey)
    }

    suspend fun deleteForBook(bookUrl: String) {
        db.bookOrbitAnnotationAgreementDao().deleteForBook(bookUrl)
    }
}
