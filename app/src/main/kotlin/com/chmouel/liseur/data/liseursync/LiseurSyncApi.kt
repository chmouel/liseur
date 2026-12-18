package com.chmouel.liseur.data.liseursync

import com.chmouel.liseur.data.remote.RemoteUrl
import java.time.LocalDate

/** The liseur-sync API, as paths rather than strings scattered about. */
object LiseurSyncApi {
    fun evaluation(baseUrl: String, workId: String): String =
        url(baseUrl, "/v1/works/${pathSegment(workId)}/evaluation")

    const val HEALTH = "/healthz"
    const val LOGIN = "/v1/login"
    const val TOKENS = "/v1/tokens"

    /** What the calling token itself may do (ADR-0016). */
    const val TOKEN = "/v1/token"
    const val RESOLVE = "/v1/works/resolve"
    const val MERGE = "/v1/works/merge"
    const val OPS = "/v1/ops"
    const val CHANGES = "/v1/changes"
    const val HEADS = "/v1/heads"
    const val SESSIONS = "/v1/sessions"

    /** Highlights, notes and bookmarks (ADR-0028). */
    const val ANNOTATIONS = "/v1/annotations"

    /** The account's sentence translation cache (ADR-0052). */
    const val WORK_TRANSLATIONS = "/v1/works/{id}/translations"

    /** Per-account key/value settings, synced across devices. */
    const val ME_SETTINGS = "/v1/me/settings"

    /** The folders the server watches, which is where a catalog starts. */
    const val FOLDERS = "/v1/folders"

    /** The scopes the app asks a token for. */
    const val SCOPE_SYNC = "sync"
    const val SCOPE_INSIGHTS = "read-insights"
    const val SCOPE_LIBRARY_READ = "library-read"
    const val SCOPE_LIBRARY_MANAGE = "library-manage"

    /** Adding a book to a folder that accepts one (ADR-0023). */
    const val SCOPE_LIBRARY_UPLOAD = "library-upload"

    /** Taking a book back out of one (ADR-0025). */
    const val SCOPE_LIBRARY_DELETE = "library-delete"

    /**
     * Every scope a full account wants, in one mint.
     *
     * Books reach a liseur-sync server by being put in a watched folder,
     * and `library-upload` is the app asking to be one of the things
     * that can put one there — for a folder an administrator marked, and
     * no other (ADR-0023). `library-delete` is the same folder in the
     * other direction (ADR-0025), and separate because sending your own
     * book and destroying everyone's are different questions. An older
     * server that does not know a scope refuses to mint it, which is
     * handled where the mint is read.
     */
    val SCOPES_FULL = listOf(
        SCOPE_SYNC,
        SCOPE_INSIGHTS,
        SCOPE_LIBRARY_READ,
        SCOPE_LIBRARY_MANAGE,
        SCOPE_LIBRARY_UPLOAD,
        SCOPE_LIBRARY_DELETE,
    )

    fun url(baseUrl: String, path: String): String = RemoteUrl.api(baseUrl, path)

    fun meSettings(baseUrl: String): String = url(baseUrl, ME_SETTINGS)

    fun changes(baseUrl: String, since: Long, limit: Int): String =
        url(baseUrl, "$CHANGES?since=$since&limit=$limit")

    /** The newest positions recorded for one book, newest first. */
    fun positions(baseUrl: String, workId: String, limit: Int): String =
        url(baseUrl, "/v1/works/$workId/positions?limit=$limit")

    /**
     * The newest position the account holds for each of its works.
     *
     * The resync route, which is also the cheapest way to tell a device
     * that has just named a whole library where every book stands.
     */
    fun heads(baseUrl: String): String = url(baseUrl, HEADS)

    /** Forgets every furthest position up to a sequence (liseur-sync ADR-0054). */
    fun forgetFurthest(baseUrl: String, workId: String): String =
        url(baseUrl, "/v1/works/${pathSegment(workId)}/furthest/forget")

    /** One page of the annotation feed, tombstones included (ADR-0028). */
    fun annotationChanges(baseUrl: String, since: Long, limit: Int): String =
        url(baseUrl, "$ANNOTATIONS/changes?since=$since&limit=$limit")

    /** One page of the vocabulary word & review feed, tombstones included. */
    fun vocabularyChanges(baseUrl: String, since: Long, limit: Int): String =
        url(baseUrl, "/v1/vocabulary/changes?since=$since&limit=$limit")

    /** Batched vocabulary word push (compare-and-set on rev). */
    fun pushVocabularyWords(baseUrl: String): String = url(baseUrl, "/v1/vocabulary/words")

    /** Batched vocabulary review push (immutable events + undo tombstones). */
    fun pushVocabularyReviews(baseUrl: String): String = url(baseUrl, "/v1/vocabulary/reviews")

    /**
     * Every annotation still standing on one work.
     *
     * The work id goes in as a path segment, so it is escaped as one:
     * `URLEncoder` writes a space as `+`, which a path reads as a plus
     * sign rather than a space. Work ids are the server's own and tame
     * in practice, but a path built by rule does not depend on that
     * staying true.
     */
    fun workAnnotations(baseUrl: String, workId: String): String =
        url(baseUrl, "/v1/works/${pathSegment(workId)}/annotations")

    /**
     * One page of a work's sentence translation cache (ADR-0052). The
     * cursor is the server's opaque string, so it travels quoted — it
     * contains a space, and a query built by concatenation would not
     * survive its own first page.
     */
    fun workTranslations(baseUrl: String, workId: String, limit: Int, after: String): String =
        url(
            baseUrl,
            "/v1/works/${pathSegment(workId)}/translations?limit=$limit" +
                (if (after.isEmpty()) "" else "&after=${queryValue(after)}"),
        )

    /** Where a work's sentence translations are pushed (ADR-0052), and cleared (ADR-0050). */
    fun pushWorkTranslations(baseUrl: String, workId: String): String =
        url(baseUrl, "/v1/works/${pathSegment(workId)}/translations")

    /** Every work's sentence translations on the account, for an account-wide clear (ADR-0050). */
    fun allTranslations(baseUrl: String): String = url(baseUrl, "/v1/translations")

    /** Retires one annotation, at the rev the caller believes it holds. */
    fun deleteAnnotation(baseUrl: String, id: String, rev: Long): String =
        url(baseUrl, "$ANNOTATIONS/${pathSegment(id)}?rev=$rev")

    /**
     * Escapes one path segment.
     *
     * Built through OkHttp, which knows which characters a segment may
     * keep. What it will not do is let a segment mean nothing but
     * itself: `.` and `..` are resolved away as navigation, and so is
     * `%2E%2E`, because a URL parser decodes before it resolves. An
     * annotation id is opaque, so another client may well hand one of
     * those out — and no HTTP client anywhere can address it, this one
     * included. Such an id is carried and pushed like any other, since
     * the id travels in the body there; it is only a *delete* that
     * cannot be expressed, and [addressable] is what declines to try.
     */
    private fun pathSegment(value: String): String =
        okhttp3.HttpUrl.Builder()
            .scheme("https")
            .host("liseur.invalid")
            .addPathSegment(value)
            .build()
            .encodedPathSegments
            .first()

    /** Escapes one query value; `URLEncoder`'s `+` for a space is a query's own convention. */
    private fun queryValue(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")

    /**
     * Whether a URL can name this id at all.
     *
     * False only for the dot segments, which every parser resolves away
     * rather than carries. A delete addressed with one would land on the
     * collection instead of on the mark.
     */
    fun addressable(id: String): Boolean = pathSegment(id).isNotEmpty()

    /**
     * Where a book is deleted from a folder that accepts one
     * (ADR-0025). `forget_reading` is the caller's own reading and only
     * theirs, and is left off unless the reader asked.
     */
    fun deleteBook(baseUrl: String, bookId: String, forgetReading: Boolean): String {
        val query = if (forgetReading) "?forget_reading=true" else ""
        return url(baseUrl, "/v1/books/$bookId$query")
    }

    /** Where a book is added to a folder that accepts one (ADR-0023). */
    fun uploadBook(baseUrl: String, folderId: String): String =
        url(baseUrl, "$FOLDERS/$folderId/books")

    /** One page of the folders this server watches. */
    fun folders(baseUrl: String, after: String?, limit: Int): String =
        url(
            baseUrl,
            "$FOLDERS?limit=$limit" +
                (after?.let { "&after=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""),
        )

    fun folderBooks(baseUrl: String, folder: String, cursor: String?, limit: Int): String =
        url(
            baseUrl,
            "$FOLDERS/$folder/books?limit=$limit" +
                (cursor?.let { "&cursor=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""),
        )

    fun folderSearch(baseUrl: String, folder: String, query: String): String =
        url(
            baseUrl,
            "$FOLDERS/$folder/search?personal=true&q=" +
                java.net.URLEncoder.encode(query, "UTF-8"),
        )

    /** Joins a catalog book to the caller's own work (ADR-0006). */
    fun resolveBook(baseUrl: String, bookId: String): String =
        url(baseUrl, "/v1/books/$bookId/resolve")

    /** The same join for a whole shelf at once (liseur-sync ADR-0035). */
    fun resolveBooks(baseUrl: String): String = url(baseUrl, "/v1/books/resolve")

    fun recordings(baseUrl: String, id: String): String =
        url(baseUrl, "/v1/books/${pathSegment(id)}/audio/recordings")

    fun bookDownload(baseUrl: String, bookId: String): String =
        url(baseUrl, "/v1/books/$bookId/download")

    /** The book itself. */
    fun spotify(baseUrl: String, bookId: String): String =
        url(baseUrl, "/v1/books/${pathSegment(bookId)}/spotify")

    fun book(baseUrl: String, bookId: String): String =
        url(baseUrl, "/v1/books/$bookId")

    fun bookSeries(baseUrl: String, bookId: String): String =
        url(baseUrl, "/v1/books/$bookId/series")

    fun bookSeries(
        baseUrl: String,
        bookId: String,
        scope: String,
        clientTs: String? = null,
        ifUpdatedAt: String? = null,
    ): String =
        url(
            baseUrl,
            "/v1/books/$bookId/series?scope=" +
                java.net.URLEncoder.encode(scope, "UTF-8") +
                (clientTs?.let { "&client_ts=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "") +
                (ifUpdatedAt?.let {
                    "&if_updated_at=" + java.net.URLEncoder.encode(it, "UTF-8")
                } ?: ""),
        )

    fun seriesOrder(baseUrl: String, seriesId: String): String =
        url(baseUrl, "/v1/entities/series/$seriesId/order")

    /** What a reader calls a series, over what the scan called it. */
    fun seriesName(baseUrl: String, seriesId: String): String =
        url(baseUrl, "/v1/entities/series/$seriesId/name")

    fun seriesName(baseUrl: String, seriesId: String, scope: String): String =
        url(
            baseUrl,
            "/v1/entities/series/$seriesId/name?scope=" +
                java.net.URLEncoder.encode(scope, "UTF-8"),
        )

    /**
     * Insights for one span, named by its first and last day.
     *
     * Days rather than a count of them: the server resolves a count
     * against the moment the request arrives, which reaches back into a
     * further partial day and would not match what the device counted
     * for itself. Both bounds are inclusive, and a null [from] asks for
     * everything on record.
     */
    fun insightsSummary(baseUrl: String, from: LocalDate?, to: LocalDate): String =
        url(baseUrl, "/v1/insights/summary" + span(from, to))

    fun insightsCalendar(baseUrl: String, year: Int): String =
        url(baseUrl, "/v1/insights/calendar?year=$year")

    /**
     * A calendar bounded by days rather than by a year.
     *
     * A server that predates these parameters ignores them and answers
     * with the current year instead, which is why the caller checks the
     * echoed bounds before trusting the span.
     */
    fun insightsCalendar(baseUrl: String, from: LocalDate, to: LocalDate): String =
        url(baseUrl, "/v1/insights/calendar?from=$from&to=$to")

    /** Every work at once, over the same span as the summary. */
    fun allWorkInsights(baseUrl: String, from: LocalDate?, to: LocalDate): String =
        url(baseUrl, "/v1/insights/works" + span(from, to))

    fun workInsights(baseUrl: String, workId: String): String =
        url(baseUrl, "/v1/insights/works/$workId")

    /**
     * An insights span as query parameters.
     *
     * A span with no beginning is named rather than left out. Omitting
     * it would leave the summary to fall back on its own default of
     * thirty days and answer a question nobody asked; `range=all` says
     * what is meant, and a server too old to know the word says so by
     * reporting a `range_days` that is not nought.
     */
    private fun span(from: LocalDate?, to: LocalDate): String =
        if (from == null) "?range=all" else "?from=$from&to=$to"
}
