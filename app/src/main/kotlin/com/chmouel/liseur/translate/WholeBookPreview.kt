package com.chmouel.liseur.translate

internal data class WholeBookPreview(
    val bookUrl: String,
    val title: String,
    val source: String?,
    val target: String,
    val identity: String,
    val total: Int,
    val cached: Int,
    val failed: Int,
    val characters: Long,
    val destination: String?,
    val cost: ClosedFloatingPointRange<Double>?,
    val sourceFingerprint: String,
    val retentionStamp: RetentionStamp? = null,
    /** Built from a paused record without a check; it only goes on while that very pause is still there. */
    val resumed: Boolean = false,
    val configuration: String? = null,
    val archive: String? = null,
    val evictionRevision: Long? = null,
    val connectionGeneration: Int? = null,
    /** Hashed page-cache keys counted as free, copied to checkpoints at approval. */
    val cachedKeys: Set<String> = emptySet(),
    val replacesPaused: Boolean = false,
    val replacementConfirmed: Boolean = false,
    val offersLiterary: Boolean = false,
    val model: String? = null,
    val editionKey: String? = null,
    val missing: Int? = null,
    val literaryWork: LiteraryWork? = null,
) {
    // Automatic resumes have no scan and must never infer coverage from the progress counter.
    val cacheOnly get() = missing == 0 && cached == total && failed == 0

    fun waitUntil(confirmed: Boolean = replacementConfirmed): Long {
        val old = retentionStamp ?: return 0
        val service = pageIdentityService(identity)
        if (replacesPaused && confirmed && !service.isNullOrBlank() &&
            !old.service.isNullOrBlank() && old.service != service) return 0
        return retryDeadline(old.reason)
    }
}

internal data class RetentionStamp(
    val cleared: Long, val epoch: Long, val generation: Long?,
    val state: String?, val reason: String?, val service: String?,
) {
    fun matches(record: KeptTranslation?) = generation == record?.generation &&
        state == record?.state && reason == record?.reason
}

internal fun KeptTranslation.canReuse(
    source: String?, target: String, identity: String, configuration: String?, archive: String?,
): Boolean = this.source == source && this.target == target && this.identity == identity &&
    this.configuration == configuration && this.archive == archive
