package com.chmouel.liseur.data.bookorbit

/**
 * Settles an annotation create whose response never arrived.
 *
 * BookOrbit gives an annotation no client identity: a row Liseur created
 * and an identical row another client created are indistinguishable,
 * and a replayed POST inserts a second row. So the create is never
 * resent automatically. Instead, before sending, the caller records the
 * remote IDs it could already see ([Attempt.baseline], taken from a
 * complete listing). Afterwards, a complete listing is compared with it.
 *
 * - One new unmapped row with the sent CFI, text and file: adopted. If
 *   another client created the identical passage at the same moment,
 *   adopting it is harmless, because the content is the same.
 * - No such row: the create is reported missing. The server may still be
 *   working on a request it received, so the reader decides whether to
 *   send again; Liseur never does on its own.
 * - Several such rows: ambiguous, left for the reader. Picking one would
 *   leave the others to be imported as separate marks.
 *
 * Row IDs are compared rather than timestamps, so device clock skew does
 * not matter. A baseline taken from a partial listing would make an old
 * row look new, so only a complete one is accepted.
 */
object BookOrbitAnnotationRecovery {
    data class Attempt(
        val cfi: String,
        val text: String,
        val fileId: Long,
        val baseline: Set<Long>,
    )

    sealed interface Settlement {
        data class Adopted(val remoteId: Long) : Settlement
        data object Missing : Settlement
        data class Ambiguous(val remoteIds: List<Long>) : Settlement
    }

    fun settle(
        attempt: Attempt,
        remote: List<BookOrbitRemoteAnnotation>,
        mapped: Set<Long>,
    ): Settlement {
        val candidates = remote.filter {
            it.id !in attempt.baseline && it.id !in mapped &&
                it.cfi == attempt.cfi && it.fileId == attempt.fileId &&
                BookOrbitAnnotationCfi.sameText(it.text, attempt.text)
        }.map { it.id }.sorted()
        return when (candidates.size) {
            0 -> Settlement.Missing
            1 -> Settlement.Adopted(candidates.single())
            else -> Settlement.Ambiguous(candidates)
        }
    }
}
