package com.chmouel.liseur.data.bookorbit

import android.util.Log
import androidx.room.withTransaction
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.db.BookOrbitAnnotationAgreement
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.reader.annotations.BookOrbitAnnotationImport
import com.chmouel.liseur.reader.annotations.HighlightTint
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Two-way personal annotation sync with BookOrbit for one bound EPUB.
 *
 * All operations for a book serialize through [LiseurDatabase.bookOrbitAnnotationMutex],
 * so opening imports and reader edits cannot race. Pending operations live in
 * `book_orbit_annotation_agreement` (negative `remote_id` until the server
 * assigns one), so offline marks and interrupted writes survive restarts
 * without a separate queue table.
 */
class BookOrbitAnnotationSync(
    private val database: LiseurDatabase,
    private val client: BookOrbitAnnotationClient,
    private val cfis: BookOrbitCfiRepository,
    private val onLocalChanged: (bookUrl: String) -> Unit = {},
) {
    private val mutex get() = database.bookOrbitAnnotationMutex

    private enum class UpdateFlush { UPDATED, DELETED, NOOP }
    private val agreements get() = database.bookOrbitAnnotationAgreementDao()
    private val annotations get() = database.annotationDao()

    /**
     * Records a newly created local highlight or passage note for push and
     * tries to send it immediately. If offline, the pending row stays queued
     * for the next [syncAnnotations].
     */
    suspend fun enqueueCreate(
        context: BookOrbitCfiContext,
        localId: String,
        cfi: String,
        text: String,
        tintName: String?,
        note: String?,
        chapterTitle: String?,
    ) {
        val queued = runCatchingNetwork {
            val colorHex = tintName?.let(::hexForName) ?: BookOrbitAnnotationImport.hexFor(HighlightTint.DEFAULT)
            val normalizedNote = note?.takeIf { it.isNotBlank() }
            val payload = encodeCreatePayload(cfi, text, colorHex, normalizedNote, chapterTitle, baseline = null, sent = false)
            val pendingId = pendingRemoteId(localId)
            // Persist before waiting on the sync mutex so closing the reader while an
            // open-time sync is in flight cannot lose the captured CFI and queued create.
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    if (agreements.byLocalId(context.request.accountKey, context.bookUrl, localId) != null) {
                        return@withTransaction false
                    }
                    agreements.upsert(
                        BookOrbitAnnotationAgreement(
                            accountKey = context.request.accountKey,
                            bookUrl = context.bookUrl,
                            kind = KIND_ANNOTATION,
                            remoteId = pendingId,
                            localId = localId,
                            fileId = context.fileId,
                            lastCfi = cfi,
                            lastText = text,
                            lastNote = normalizedNote,
                            lastColor = colorHex,
                            pendingOp = OP_CREATE,
                            pendingPayload = payload,
                        ),
                    )
                    true
                }
            }
        }
        if (queued == true) flushPending(context, localId)
    }

    /**
     * Commits [annotation] and records a pending BookOrbit update in one Room
     * transaction (without waiting on [mutex]), so closing the reader before
     * the network flush cannot strand the edit. Call [flushPending] afterwards.
     */
    suspend fun saveWithPendingUpdate(
        context: BookOrbitCfiContext,
        annotation: BookAnnotation,
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            annotations.upsert(annotation)
            if (isContextValid(context)) markPendingUpdateInTx(context, annotation)
        }
    }

    /**
     * Updates [id] via [change] and records a pending BookOrbit update in one
     * Room transaction. Returns the saved mark, or null if [id] is gone.
     */
    suspend fun updateWithPendingUpdate(
        context: BookOrbitCfiContext,
        id: String,
        change: (BookAnnotation) -> BookAnnotation,
    ): BookAnnotation? = withContext(Dispatchers.IO) {
        database.withTransaction {
            val current = annotations.byId(id) ?: return@withTransaction null
            val saved = change(current).also { annotations.upsert(it) }
            if (isContextValid(context)) markPendingUpdateInTx(context, saved)
            saved
        }
    }

    /**
     * Deletes [annotation] locally and records a pending BookOrbit delete in
     * one Room transaction (without waiting on [mutex]), so closing the reader
     * before the network flush cannot strand the deletion. Call [flushPending]
     * afterwards.
     */
    suspend fun deleteWithPendingDelete(
        context: BookOrbitCfiContext,
        annotation: BookAnnotation,
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            annotations.delete(annotation)
            if (isContextValid(context)) markPendingDeleteInTx(context, annotation.id)
        }
    }

    /**
     * Flushes any already-persisted pending operation for [localId] under
     * [mutex]. Safe to cancel: the pending operation stays in Room for the
     * next sync.
     */
    suspend fun flushPending(context: BookOrbitCfiContext, localId: String) = mutex.withLock {
        runCatchingNetwork {
            val agr = withContext(Dispatchers.IO) {
                cfis.check(context)
                agreements.byLocalId(context.request.accountKey, context.bookUrl, localId)
                    ?.takeIf { it.fileId == context.fileId }
            } ?: return@runCatchingNetwork
            when (agr.pendingOp) {
                OP_CREATE -> if (agr.isAnnotation()) {
                    val decoded = agr.pendingPayload?.let(::decodeCreatePayload) ?: return@runCatchingNetwork
                    if (decoded.sent) {
                        val fresh = withContext(Dispatchers.IO) { client.annotations(context) }
                        val mapped = withContext(Dispatchers.IO) {
                            agreements.forBook(context.request.accountKey, context.bookUrl)
                        }.filter { it.isAnnotation() && it.fileId == context.fileId && it.remoteId > 0 }
                            .map { it.remoteId }.toSet()
                        settlePendingCreate(context, agr, decoded, fresh, mapped)
                    } else {
                        flushPendingCreate(context, agr, remoteHint = null)
                    }
                } else if (agr.kind == KIND_BOOKMARK) {
                    val decoded = agr.pendingPayload?.let(::decodeBookmarkPayload) ?: return@runCatchingNetwork
                    if (decoded.sent) {
                        val fresh = withContext(Dispatchers.IO) { client.bookmarks(context) }
                        val mapped = withContext(Dispatchers.IO) {
                            agreements.forBook(context.request.accountKey, context.bookUrl)
                        }.filter { it.kind == KIND_BOOKMARK && it.fileId == context.fileId && it.remoteId > 0 }
                            .map { it.remoteId }.toSet()
                        val match = fresh.firstOrNull { it.id !in mapped && it.cfi == decoded.cfi }
                        withContext(Dispatchers.IO) {
                            database.withTransaction {
                                cfis.check(context)
                                if (match != null) {
                                    val exists = annotations.byId(agr.localId) != null
                                    agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                                    if (exists) agreements.upsert(agreedBookmarkRow(context, match, agr.localId))
                                } else {
                                    agreements.upsert(agr.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()))
                                }
                            }
                        }
                    } else {
                        flushPendingBookmarkCreate(context, agr, remoteHint = null)
                    }
                }
                OP_UPDATE -> if (agr.isAnnotation()) {
                    val listed = withContext(Dispatchers.IO) { client.annotations(context) }
                        .firstOrNull { it.id == agr.remoteId }
                    flushPendingUpdate(context, agr, listed) { onLocalChanged(context.bookUrl) }
                }
                OP_DELETE -> {
                    if (agr.kind == KIND_BOOKMARK) {
                        val listed = withContext(Dispatchers.IO) { client.bookmarks(context) }
                            .firstOrNull { it.id == agr.remoteId }
                        flushPendingBookmarkDeleteChecked(context, agr, listed)
                    } else {
                        val listed = withContext(Dispatchers.IO) { client.annotations(context) }
                            .firstOrNull { it.id == agr.remoteId }
                        flushPendingDeleteChecked(context, agr, listed)
                    }
                }
            }
        }
    }

    /**
     * Records a local note or tint edit on [localId] and pushes it if online.
     * Unmapped marks (for instance, marks saved before BookOrbit sync) are ignored.
     */
    suspend fun enqueueUpdate(context: BookOrbitCfiContext, localId: String) = mutex.withLock {
        runCatchingNetwork {
            val updated = withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val local = annotations.byId(localId) ?: return@withTransaction null
                    markPendingUpdateInTx(context, local)
                }
            } ?: return@runCatchingNetwork
            when (updated.pendingOp) {
                OP_CREATE -> flushPendingCreate(context, updated, remoteHint = null)
                OP_UPDATE -> {
                    val listed = withContext(Dispatchers.IO) { client.annotations(context) }
                        .firstOrNull { it.id == updated.remoteId }
                    flushPendingUpdate(context, updated, listed) { onLocalChanged(context.bookUrl) }
                }
            }
        }
    }

    /**
     * Records a local deletion of [localId] (annotation or bookmark) and deletes
     * the remote row if online.
     */
    suspend fun enqueueDelete(context: BookOrbitCfiContext, localId: String) = mutex.withLock {
        runCatchingNetwork {
            val toFlush = withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    markPendingDeleteInTx(context, localId)
                }
            } ?: return@runCatchingNetwork
            if (toFlush.kind == KIND_BOOKMARK) {
                val listed = withContext(Dispatchers.IO) { client.bookmarks(context) }
                    .firstOrNull { it.id == toFlush.remoteId }
                flushPendingBookmarkDeleteChecked(context, toFlush, listed)
            } else {
                val listed = withContext(Dispatchers.IO) { client.annotations(context) }
                    .firstOrNull { it.id == toFlush.remoteId }
                flushPendingDeleteChecked(context, toFlush, listed)
            }
        }
    }

    /**
     * Non-throwing check used inside an outer local-mutation transaction so a
     * stale binding never fails a nested SQLite transaction and rolls back the
     * reader's local edit or deletion.
     */
    private suspend fun isContextValid(context: BookOrbitCfiContext): Boolean =
        context.request.matches(database.remoteServerDao().get()) &&
            context.matches(database.bookOrbitBindingDao().get(context.request.accountKey, context.bookUrl))

    private suspend fun markPendingUpdateInTx(
        context: BookOrbitCfiContext,
        local: BookAnnotation,
    ): BookOrbitAnnotationAgreement? {
        val agr = agreements.byLocalId(context.request.accountKey, context.bookUrl, local.id)
            ?.takeIf { it.isAnnotation() && it.fileId == context.fileId }
            ?: return null
        return if (agr.remoteId < 0 && agr.pendingOp == OP_CREATE) {
            val decoded = agr.pendingPayload?.let(::decodeCreatePayload) ?: return null
            if (decoded.sent) return null
            val newColor = local.tint?.let(::hexForName) ?: decoded.color
            val newNote = local.note?.takeIf { it.isNotBlank() }
            val newPayload = encodeCreatePayload(
                decoded.cfi, decoded.text, newColor, newNote, decoded.chapter, baseline = null, sent = false,
            )
            agr.copy(
                lastNote = newNote,
                lastColor = newColor,
                pendingPayload = newPayload,
                updatedAt = System.currentTimeMillis(),
            ).also { agreements.upsert(it) }
        } else if (agr.remoteId > 0 && agr.pendingOp != OP_DELETE) {
            agr.copy(
                pendingOp = OP_UPDATE,
                updatedAt = System.currentTimeMillis(),
            ).also { agreements.upsert(it) }
        } else {
            null
        }
    }

    private suspend fun markPendingDeleteInTx(
        context: BookOrbitCfiContext,
        localId: String,
    ): BookOrbitAnnotationAgreement? {
        val agr = agreements.byLocalId(context.request.accountKey, context.bookUrl, localId)
            ?.takeIf { it.fileId == context.fileId }
            ?: return null
        return if (agr.remoteId < 0) {
            // Unsent create never reached the server; an already-sent uncertain
            // create has uncertain ownership, so we drop local tracking without
            // deleting an unconfirmed remote row.
            agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
            null
        } else {
            agr.copy(
                pendingOp = OP_DELETE,
                updatedAt = System.currentTimeMillis(),
            ).also { agreements.upsert(it) }
        }
    }

    /**
     * Records a newly created local bookmark for push and tries to send it.
     * If offline, the pending row stays queued for the next [syncBookmarks].
     */
    suspend fun enqueueBookmarkCreate(
        context: BookOrbitCfiContext,
        localId: String,
        cfi: String,
        title: String,
    ) {
        val queued = runCatchingNetwork {
            val cleanTitle = title.ifBlank { "Bookmark" }
            val payload = encodeBookmarkPayload(cfi, cleanTitle, sent = false)
            val pendingId = pendingRemoteId(localId)
            // Persist before waiting on the sync mutex so closing the reader while an
            // open-time sync is in flight cannot lose the queued bookmark.
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    if (agreements.byLocalId(context.request.accountKey, context.bookUrl, localId) != null) {
                        return@withTransaction false
                    }
                    agreements.upsert(
                        BookOrbitAnnotationAgreement(
                            accountKey = context.request.accountKey,
                            bookUrl = context.bookUrl,
                            kind = KIND_BOOKMARK,
                            remoteId = pendingId,
                            localId = localId,
                            fileId = context.fileId,
                            lastCfi = cfi,
                            lastText = cleanTitle,
                            pendingOp = OP_CREATE,
                            pendingPayload = payload,
                        ),
                    )
                    true
                }
            }
        }
        if (queued == true) flushPending(context, localId)
    }

    /**
     * Full two-way sync for bookmarks on [context].
     *
     * BookOrbit restores a deleted bookmark if `POST /bookmarks` is retried
     * for its CFI, so a pending create that was already sent is settled by
     * reading the listing rather than automatically resent.
     */
    suspend fun syncBookmarks(
        context: BookOrbitCfiContext,
        placeRemote: suspend (BookOrbitRemoteBookmark) -> BookAnnotation?,
    ) = mutex.withLock {
        val remote = withContext(Dispatchers.IO) { client.bookmarks(context) }
        val accountKey = context.request.accountKey
        val bookUrl = context.bookUrl

        val initial = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.kind == KIND_BOOKMARK && it.fileId == context.fileId }

        // 1. Settle already-sent pending bookmark creates without resending.
        //    UNRESOLVED rows retry settlement so a bookmark that was temporarily
        //    missing from the listing is still adopted on a later sync.
        val mappedIds = initial.filter { it.remoteId > 0 }.map { it.remoteId }.toMutableSet()
        for (agr in initial) {
            if (agr.remoteId < 0 && (agr.pendingOp == OP_CREATE || agr.pendingOp == OP_UNRESOLVED)) {
                val decoded = agr.pendingPayload?.let(::decodeBookmarkPayload) ?: continue
                if (decoded.sent) {
                    val match = remote.firstOrNull { it.id !in mappedIds && it.cfi == decoded.cfi }
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            if (match != null) {
                                val exists = annotations.byId(agr.localId) != null
                                agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                                if (exists) agreements.upsert(agreedBookmarkRow(context, match, agr.localId))
                                mappedIds += match.id
                            } else {
                                // Absent after send: could have been deleted remotely; do not resurrect.
                                agreements.upsert(agr.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()))
                            }
                        }
                    }
                }
            }
        }

        // 2. Flush pending deletes and unsent creates.
        val afterSettle = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.kind == KIND_BOOKMARK && it.fileId == context.fileId }
        val remoteById = remote.associateBy { it.id }
        val freshlyCreated = mutableMapOf<Long, BookOrbitRemoteBookmark>()
        val freshlyDeleted = mutableSetOf<Long>()
        for (agr in afterSettle) {
            when (agr.pendingOp) {
                OP_DELETE -> runCatchingNetwork {
                    if (flushPendingBookmarkDeleteChecked(context, agr, remoteById[agr.remoteId])) {
                        freshlyDeleted += agr.remoteId
                    }
                }
                OP_CREATE -> {
                    val decoded = agr.pendingPayload?.let(::decodeBookmarkPayload)
                    if (decoded != null && !decoded.sent) {
                        runCatchingNetwork {
                            flushPendingBookmarkCreate(context, agr, remoteHint = remote)?.let { freshlyCreated[it.id] = it }
                        }
                    }
                }
            }
        }

        // 3. Reconcile complete remote bookmark listing.
        val current = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.kind == KIND_BOOKMARK && it.fileId == context.fileId }
        val byRemoteId = current.filter { it.remoteId > 0 }.associateBy { it.remoteId }
        val localById = withContext(Dispatchers.IO) { annotations.forBook(bookUrl) }.associateBy { it.id }

        val effectiveRemote = remote.filterNot { it.id in freshlyDeleted } + freshlyCreated.values
        val remoteIds = effectiveRemote.map { it.id }.toSet()
        var changedLocal = false

        for (row in effectiveRemote) {
            if (byRemoteId[row.id] != null) continue
            val derivedId = BookOrbitAnnotationImport.localBookmarkId(accountKey, row.id)
            val existingDerived = localById[derivedId]
            val placed = placeRemote(row) ?: continue
            val now = System.currentTimeMillis()
            val stamped = placed.copy(
                id = derivedId,
                createdAt = existingDerived?.createdAt ?: placed.createdAt,
                updatedAt = now * 1000,
            )
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    annotations.upsert(stamped)
                    agreements.upsert(agreedBookmarkRow(context, row, derivedId))
                }
            }
            changedLocal = true
        }

        // 4. Remote bookmark deletions.
        for (agr in current) {
            if (agr.remoteId <= 0 || agr.pendingOp != null || agr.remoteId in remoteIds) continue
            val local = localById[agr.localId]
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    if (local != null) {
                        annotations.delete(local)
                        changedLocal = true
                    }
                    agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                }
            }
        }

        if (changedLocal) onLocalChanged(bookUrl)
    }

    /**
     * Full two-way sync for highlights and passage notes on [context]:
     * settles any interrupted creates, flushes queued local ops, then
     * reconciles the complete remote listing into the local database.
     */
    suspend fun syncAnnotations(
        context: BookOrbitCfiContext,
        placeRemote: suspend (BookOrbitRemoteAnnotation) -> BookAnnotation?,
    ) = mutex.withLock {
        val remote = withContext(Dispatchers.IO) { client.annotations(context) }
        val accountKey = context.request.accountKey
        val bookUrl = context.bookUrl

        val initialAgreements = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.isAnnotation() && it.fileId == context.fileId }

        // 1. Settle creates that were already sent before a crash or lost response.
        //    UNRESOLVED rows retry settlement (still without resending) so a create
        //    that was temporarily missing to server lag is not stranded forever.
        val mappedIds = initialAgreements.filter { it.remoteId > 0 }.map { it.remoteId }.toMutableSet()
        for (agr in initialAgreements) {
            if (agr.remoteId < 0 && (agr.pendingOp == OP_CREATE || agr.pendingOp == OP_UNRESOLVED)) {
                val decoded = agr.pendingPayload?.let(::decodeCreatePayload) ?: continue
                if (decoded.sent && decoded.baseline != null) {
                    settlePendingCreate(context, agr, decoded, remote, mappedIds)?.let { mappedIds += it }
                }
            }
        }

        // 2. Flush pending deletes, updates, and unsent creates.
        val afterSettle = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.isAnnotation() && it.fileId == context.fileId }
        val remoteById = remote.associateBy { it.id }
        val freshlyCreated = mutableMapOf<Long, BookOrbitRemoteAnnotation>()
        val freshlyUpdated = mutableSetOf<Long>()
        val freshlyDeleted = mutableSetOf<Long>()
        var changedLocal = false
        for (agr in afterSettle) {
            when (agr.pendingOp) {
                OP_DELETE -> runCatchingNetwork {
                    if (flushPendingDeleteChecked(context, agr, remoteById[agr.remoteId])) {
                        freshlyDeleted += agr.remoteId
                    }
                }
                OP_UPDATE -> runCatchingNetwork {
                    when (flushPendingUpdate(context, agr, remoteById[agr.remoteId]) { changedLocal = true }) {
                        UpdateFlush.UPDATED -> freshlyUpdated += agr.remoteId
                        UpdateFlush.DELETED -> freshlyDeleted += agr.remoteId
                        UpdateFlush.NOOP -> Unit
                    }
                }
                OP_CREATE -> {
                    val decoded = agr.pendingPayload?.let(::decodeCreatePayload)
                    if (decoded != null && !decoded.sent) {
                        runCatchingNetwork {
                            flushPendingCreate(context, agr, remoteHint = remote)?.let { created ->
                                freshlyCreated[created.id] = created
                            }
                        }
                    }
                }
            }
        }

        // 3. Reconcile complete remote listing against current agreements & local marks.
        val currentAgreements = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.isAnnotation() && it.fileId == context.fileId }
        val byRemoteId = currentAgreements.filter { it.remoteId > 0 }.associateBy { it.remoteId }
        val localById = withContext(Dispatchers.IO) { annotations.forBook(bookUrl) }.associateBy { it.id }

        val effectiveRemote = remote.filterNot { it.id in freshlyDeleted } + freshlyCreated.values
        val remoteIds = effectiveRemote.map { it.id }.toSet()

        for (row in effectiveRemote) {
            val agr = byRemoteId[row.id]
            if (agr != null) {
                if (agr.pendingOp != null || row.id in freshlyUpdated) continue
                val local = localById[agr.localId] ?: continue
                if (reconcileExisting(context, agr, local, row)) changedLocal = true
            } else {
                val derivedId = BookOrbitAnnotationImport.localId(accountKey, row.id)
                val existingDerived = localById[derivedId]
                val placed = placeRemote(row) ?: continue
                val now = System.currentTimeMillis()
                if (existingDerived != null) {
                    // Revalidate the mark on the current edition (e.g. after rebinding
                    // to another EPUB or self-healing a missing agreement) so its
                    // locator, tint, and remote note stay aligned with the new agreement.
                    val remoteNote = row.note?.takeIf { it.isNotBlank() }
                    val localNote = existingDerived.note?.takeIf { it.isNotBlank() }
                    val updated = placed.copy(
                        id = derivedId,
                        kind = if (remoteNote != null) AnnotationKind.NOTE.name else AnnotationKind.HIGHLIGHT.name,
                        note = remoteNote,
                        tint = BookOrbitAnnotationImport.tintFor(row.color).name,
                        createdAt = existingDerived.createdAt,
                        noteCreatedAt = if (remoteNote != null) existingDerived.noteCreatedAt ?: now else null,
                        noteUpdatedAt = if (remoteNote != null && remoteNote != localNote) now * 1000 else existingDerived.noteUpdatedAt,
                        updatedAt = now * 1000,
                    )
                    val conflictCopy = if (localNote != null && localNote != remoteNote) {
                        existingDerived.copy(
                            id = UUID.randomUUID().toString(),
                            createdAt = now,
                            updatedAt = now * 1000,
                        )
                    } else {
                        null
                    }
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            annotations.upsert(updated)
                            if (conflictCopy != null) annotations.upsert(conflictCopy)
                            agreements.upsert(agreedRow(context, row, derivedId))
                        }
                    }
                } else {
                    val stamped = placed.copy(updatedAt = now * 1000)
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            annotations.upsert(stamped)
                            agreements.upsert(agreedRow(context, row, stamped.id))
                        }
                    }
                }
                changedLocal = true
            }
        }

        // 4. Remote deletions: agreed rows absent from the complete remote view.
        for (agr in currentAgreements) {
            if (agr.remoteId <= 0 || agr.pendingOp != null || agr.remoteId in remoteIds) continue
            val deleted = withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    // Re-read inside the transaction so a reader edit committed after the
                    // pre-reconcile snapshot is preserved instead of deleted.
                    val local = annotations.byId(agr.localId)
                    val deletedLocal = if (local != null && !localChangedSince(local, agr)) {
                        annotations.delete(local)
                        true
                    } else {
                        false
                    }
                    // If local was edited, preserve the reader's mark and drop only the link.
                    agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                    deletedLocal
                }
            }
            if (deleted) changedLocal = true
        }

        if (changedLocal) onLocalChanged(bookUrl)
    }

    /**
     * When a pending local note edit is about to flush and [listed] shows the
     * remote note also changed since agreement, keep the remote note as a
     * separate unmapped copy before the PATCH overwrites it. Uses the exact
     * [local] snapshot that [flushPendingUpdate] is about to send.
     */
    private suspend fun preserveConflictingRemoteNote(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        local: BookAnnotation,
        listed: BookOrbitRemoteAnnotation?,
    ): Boolean {
        listed ?: return false
        val remoteNote = listed.note?.takeIf { it.isNotBlank() }
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        val localNote = local.note?.takeIf { it.isNotBlank() }
        if (remoteNote == null || remoteNote == agreedNote) return false
        if (localNote == agreedNote || localNote == remoteNote) return false
        return withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                val now = System.currentTimeMillis()
                annotations.upsert(
                    local.copy(
                        id = UUID.randomUUID().toString(),
                        kind = AnnotationKind.NOTE.name,
                        note = remoteNote,
                        tint = BookOrbitAnnotationImport.tintFor(listed.color).name,
                        createdAt = now,
                        noteCreatedAt = now,
                        noteUpdatedAt = now * 1000,
                        updatedAt = now * 1000,
                    ),
                )
                true
            }
        }
    }

    private suspend fun reconcileExisting(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        snapshot: BookAnnotation,
        remote: BookOrbitRemoteAnnotation,
    ): Boolean {
        val remoteNote = remote.note?.takeIf { it.isNotBlank() }
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        val remoteNoteChanged = remoteNote != agreedNote
        val remoteColorChanged = !remote.color.equals(agr.lastColor, ignoreCase = true)
        if (!remoteNoteChanged && !remoteColorChanged) return false

        return withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                // Re-read inside the transaction so a local edit committed while the
                // sync was in flight is not silently overwritten.
                val local = annotations.byId(snapshot.id) ?: return@withTransaction false
                val localNote = local.note?.takeIf { it.isNotBlank() }
                val localNoteChanged = localNote != agreedNote
                val localColorChanged = localTintChanged(local.tint, agr.lastColor)

                val now = System.currentTimeMillis()
                val updatedLocal = local.copy(
                    kind = if (remoteNoteChanged) {
                        if (remoteNote != null) AnnotationKind.NOTE.name else AnnotationKind.HIGHLIGHT.name
                    } else {
                        local.kind
                    },
                    note = if (remoteNoteChanged) remoteNote else local.note,
                    noteCreatedAt = if (remoteNoteChanged) {
                        when {
                            remoteNote == null -> null
                            local.noteCreatedAt != null -> local.noteCreatedAt
                            else -> now
                        }
                    } else {
                        local.noteCreatedAt
                    },
                    noteUpdatedAt = if (remoteNoteChanged && remoteNote != null) now * 1000 else local.noteUpdatedAt,
                    tint = if (remoteColorChanged) BookOrbitAnnotationImport.tintFor(remote.color).name else local.tint,
                    updatedAt = now * 1000,
                )
                val conflictCopy = if (remoteNoteChanged && localNoteChanged && localNote != remoteNote) {
                    local.copy(
                        id = UUID.randomUUID().toString(),
                        createdAt = now,
                        updatedAt = now * 1000,
                    )
                } else {
                    null
                }
                val merged = if (localColorChanged && !remoteColorChanged) {
                    updatedLocal.copy(tint = local.tint)
                } else {
                    updatedLocal
                }
                annotations.upsert(merged)
                if (conflictCopy != null) annotations.upsert(conflictCopy)
                if (agr.kind != KIND_ANNOTATION) {
                    agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                }
                val newAgreed = agreedRow(context, remote, local.id)
                val latestAgr = agreements.byLocalId(agr.accountKey, agr.bookUrl, local.id)
                val nextPending = when {
                    latestAgr?.pendingOp == OP_DELETE -> OP_DELETE
                    localChangedSince(merged, newAgreed) -> OP_UPDATE
                    else -> null
                }
                agreements.upsert(newAgreed.copy(pendingOp = nextPending))
                true
            }
        }
    }

    private suspend fun flushPendingCreate(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        remoteHint: List<BookOrbitRemoteAnnotation>?,
    ): BookOrbitRemoteAnnotation? {
        if (agr.pendingPayload?.let(::decodeCreatePayload) == null) return null
        val baseline = (remoteHint ?: withContext(Dispatchers.IO) { client.annotations(context) })
            .map { it.id }.toSet()
        // Re-read the queued agreement inside the transaction before marking
        // sent=true: while the baseline GET was in flight, the reader may have
        // edited or deleted the unsent mark without holding the sync mutex.
        val (markedSent, current) = withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_CREATE }
                    ?: return@withTransaction null
                val latestDecoded = latest.pendingPayload?.let(::decodeCreatePayload)
                    ?.takeIf { !it.sent } ?: return@withTransaction null
                if (annotations.byId(agr.localId) == null) {
                    agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                    return@withTransaction null
                }
                val sentRow = latest.copy(
                    pendingPayload = encodeCreatePayload(
                        latestDecoded.cfi, latestDecoded.text, latestDecoded.color, latestDecoded.note, latestDecoded.chapter,
                        baseline = baseline, sent = true,
                    ),
                    updatedAt = System.currentTimeMillis(),
                )
                agreements.upsert(sentRow)
                sentRow to latestDecoded
            }
        } ?: return null
        val payload = client.createPayload(
            current.cfi, current.text, current.color, current.note, current.chapter, context.fileId,
        )
        return when (val outcome = client.createAnnotation(context, payload)) {
            is BookOrbitAnnotationClient.CreateOutcome.Created -> {
                val created = outcome.annotation
                val pendingDelete = withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val local = annotations.byId(agr.localId)
                        agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                        if (local != null) {
                            val agreed = agreedRow(context, created, agr.localId)
                            val needsUpdate = localChangedSince(local, agreed)
                            agreements.upsert(agreed.copy(pendingOp = if (needsUpdate) OP_UPDATE else null))
                            null
                        } else {
                            // Local mark was removed while POST was in flight: persist OP_DELETE
                            // with the returned remote ID so an offline/interrupted cleanup still
                            // deletes on the next sync instead of re-importing the mark.
                            agreedRow(context, created, agr.localId).copy(pendingOp = OP_DELETE)
                                .also { agreements.upsert(it) }
                        }
                    }
                }
                if (pendingDelete != null) {
                    runCatchingNetwork { flushPendingDelete(context, pendingDelete) }
                    null
                } else {
                    created
                }
            }
            is BookOrbitAnnotationClient.CreateOutcome.Rejected -> {
                if (outcome.status in RETRYABLE_REJECTIONS) {
                    // Server refused before mutating (e.g. expired token or rate limit):
                    // reset sent=false so a later sync retries the create.
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                                ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_CREATE }
                                ?: return@withTransaction
                            val latestDecoded = latest.pendingPayload?.let(::decodeCreatePayload) ?: current
                            agreements.upsert(
                                latest.copy(
                                    pendingPayload = encodeCreatePayload(
                                        latestDecoded.cfi, latestDecoded.text, latestDecoded.color,
                                        latestDecoded.note, latestDecoded.chapter, baseline = null, sent = false,
                                    ),
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                    }
                }
                Log.w(TAG, "annotation create rejected (${outcome.status}) for local=${agr.localId}")
                null
            }
            BookOrbitAnnotationClient.CreateOutcome.Uncertain -> {
                val fresh = withContext(Dispatchers.IO) { client.annotations(context) }
                val mapped = withContext(Dispatchers.IO) {
                    agreements.forBook(context.request.accountKey, context.bookUrl)
                }.filter { it.isAnnotation() && it.fileId == context.fileId && it.remoteId > 0 }.map { it.remoteId }.toSet()
                val adoptedId = settlePendingCreate(
                    context, markedSent, current.copy(baseline = baseline, sent = true), fresh, mapped,
                )
                adoptedId?.let { id -> fresh.firstOrNull { it.id == id } }
            }
        }
    }

    private suspend fun settlePendingCreate(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        decoded: CreatePayload,
        remote: List<BookOrbitRemoteAnnotation>,
        mapped: Set<Long>,
    ): Long? {
        val baseline = decoded.baseline ?: return null
        val attempt = BookOrbitAnnotationRecovery.Attempt(
            cfi = decoded.cfi,
            text = decoded.text,
            fileId = context.fileId,
            baseline = baseline,
            note = decoded.note,
            color = decoded.color,
        )
        return when (val settlement = BookOrbitAnnotationRecovery.settle(attempt, remote, mapped)) {
            is BookOrbitAnnotationRecovery.Settlement.Adopted -> {
                val matched = remote.firstOrNull { it.id == settlement.remoteId }
                val adopted = withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val local = annotations.byId(agr.localId)
                        agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                        if (local != null && matched != null) {
                            val needsUpdate = localChangedSince(local, agreedRow(context, matched, local.id))
                            agreements.upsert(
                                agreedRow(context, matched, local.id).copy(
                                    pendingOp = if (needsUpdate) OP_UPDATE else null,
                                ),
                            )
                            true
                        } else {
                            // Local mark is gone, and a content match cannot prove this
                            // client created the row (another device may have created the
                            // same highlight). Drop the pending create without deleting.
                            false
                        }
                    }
                }
                if (adopted) settlement.remoteId else null
            }
            BookOrbitAnnotationRecovery.Settlement.Missing -> {
                // Never auto-resend an uncertain create.
                withContext(Dispatchers.IO) {
                    agreements.upsert(agr.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()))
                }
                Log.w(TAG, "uncertain create settled as missing for local=${agr.localId}")
                null
            }
            is BookOrbitAnnotationRecovery.Settlement.Ambiguous -> {
                withContext(Dispatchers.IO) {
                    agreements.upsert(agr.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()))
                }
                Log.w(TAG, "uncertain create ambiguous ${settlement.remoteIds} for local=${agr.localId}")
                null
            }
        }
    }

    private suspend fun flushPendingUpdate(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        listed: BookOrbitRemoteAnnotation?,
        onConflictSaved: () -> Unit = {},
    ): UpdateFlush {
        val local = withContext(Dispatchers.IO) { annotations.byId(agr.localId) }
        if (local == null) {
            return if (flushPendingDeleteChecked(context, agr.copy(pendingOp = OP_DELETE), listed)) {
                UpdateFlush.DELETED
            } else {
                UpdateFlush.NOOP
            }
        }
        val localNote = local.note?.takeIf { it.isNotBlank() }
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        val noteChanged = localNote != agreedNote
        val clearNote = noteChanged && localNote == null
        val colorChanged = localTintChanged(local.tint, agr.lastColor)
        val newColor = if (colorChanged) local.tint?.let(::hexForName) else null

        if (!noteChanged && newColor == null) {
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val latestAgr = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    val latestLocal = annotations.byId(agr.localId)
                    if (latestLocal != null && latestAgr?.pendingOp != OP_DELETE && !localChangedSince(latestLocal, agr)) {
                        agreements.upsert(agr.copy(pendingOp = null, updatedAt = System.currentTimeMillis()))
                    }
                }
            }
            return UpdateFlush.NOOP
        }

        if (noteChanged && preserveConflictingRemoteNote(context, agr, local, listed)) {
            onConflictSaved()
        }

        return when (val result = client.updateAnnotation(
            context = context,
            id = agr.remoteId,
            note = if (noteChanged && !clearNote) localNote else null,
            clearNote = clearNote,
            color = newColor,
        )) {
            BookOrbitHttp.MutationResult.ReadBackRequired -> {
                withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val latestAgr = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                        val latestLocal = annotations.byId(agr.localId)
                        val newAgreedNote = if (noteChanged) localNote else agr.lastNote
                        val newAgreedColor = newColor ?: agr.lastColor
                        val advanced = agr.copy(
                            kind = KIND_ANNOTATION,
                            lastNote = newAgreedNote,
                            lastColor = newAgreedColor,
                            updatedAt = System.currentTimeMillis(),
                        )
                        val nextPending = when {
                            latestLocal == null || latestAgr?.pendingOp == OP_DELETE -> OP_DELETE
                            localChangedSince(latestLocal, advanced) -> OP_UPDATE
                            else -> null
                        }
                        if (agr.kind != KIND_ANNOTATION) {
                            agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                        }
                        agreements.upsert(advanced.copy(pendingOp = nextPending))
                    }
                }
                UpdateFlush.UPDATED
            }
            is BookOrbitHttp.MutationResult.Rejected -> {
                if (result.status == 404) {
                    withContext(Dispatchers.IO) {
                        agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                    }
                    UpdateFlush.DELETED
                } else {
                    UpdateFlush.NOOP
                }
            }
            BookOrbitHttp.MutationResult.Uncertain -> UpdateFlush.NOOP // stays PENDING_UPDATE for next sync
        }
    }

    private fun hasRemoteNoteConflict(
        agr: BookOrbitAnnotationAgreement,
        listed: BookOrbitRemoteAnnotation?,
    ): Boolean {
        val remoteNote = listed?.note?.takeIf { it.isNotBlank() } ?: return false
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        return remoteNote != agreedNote
    }

    /**
     * Deletes the remote annotation unless another device edited its note
     * since agreement; in that case, drops only the pending delete link so
     * the remote edit is preserved and re-imported cleanly.
     */
    private suspend fun flushPendingDeleteChecked(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        listed: BookOrbitRemoteAnnotation?,
    ): Boolean {
        if (hasRemoteNoteConflict(agr, listed)) {
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                }
            }
            return false
        }
        return flushPendingDelete(context, agr)
    }

    private suspend fun flushPendingDelete(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
    ): Boolean {
        val deleted = client.deleteAnnotation(context, agr.remoteId)
        if (deleted) {
            withContext(Dispatchers.IO) {
                agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
            }
        }
        return deleted
    }

    private suspend fun flushPendingBookmarkCreate(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        remoteHint: List<BookOrbitRemoteBookmark>?,
    ): BookOrbitRemoteBookmark? {
        if (agr.pendingPayload?.let(::decodeBookmarkPayload) == null) return null
        // Verify reachability with a read before marking sent=true: an offline
        // bookmark fails the read and stays unsent for the next online sync.
        if (remoteHint == null) {
            withContext(Dispatchers.IO) { client.bookmarks(context) }
        }
        val current = withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_CREATE }
                    ?: return@withTransaction null
                val latestDecoded = latest.pendingPayload?.let(::decodeBookmarkPayload)
                    ?.takeIf { !it.sent } ?: return@withTransaction null
                if (annotations.byId(agr.localId) == null) {
                    agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                    return@withTransaction null
                }
                agreements.upsert(
                    latest.copy(
                        pendingPayload = encodeBookmarkPayload(latestDecoded.cfi, latestDecoded.title, sent = true),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                latestDecoded
            }
        } ?: return null
        return when (val outcome = client.createBookmark(context, current.cfi, current.title)) {
            is BookOrbitAnnotationClient.CreateBookmarkOutcome.Created -> {
                val created = outcome.bookmark
                val linked = withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val exists = annotations.byId(agr.localId) != null
                        agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                        if (exists) {
                            agreements.upsert(agreedBookmarkRow(context, created, agr.localId))
                        }
                        // BookOrbit returns 201 for both newly created and deduplicated
                        // bookmarks, so if the local bookmark was removed in flight we
                        // cannot tell whether this POST created the row or matched
                        // another device's. Drop the pending create without deleting.
                        exists
                    }
                }
                if (linked) created else null
            }
            is BookOrbitAnnotationClient.CreateBookmarkOutcome.Rejected -> {
                if (outcome.status in RETRYABLE_REJECTIONS) {
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                                ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_CREATE }
                                ?: return@withTransaction
                            val latestDecoded = latest.pendingPayload?.let(::decodeBookmarkPayload) ?: current
                            agreements.upsert(
                                latest.copy(
                                    pendingPayload = encodeBookmarkPayload(
                                        latestDecoded.cfi, latestDecoded.title, sent = false,
                                    ),
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                    }
                }
                Log.w(TAG, "bookmark create rejected (${outcome.status}) for local=${agr.localId}")
                null
            }
            BookOrbitAnnotationClient.CreateBookmarkOutcome.Uncertain -> null
        }
    }

    private suspend fun flushPendingBookmarkDeleteChecked(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        listed: BookOrbitRemoteBookmark?,
    ): Boolean {
        val remoteNote = listed?.note?.takeIf { it.isNotBlank() }
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        if (remoteNote != null && remoteNote != agreedNote) {
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                }
            }
            return false
        }
        return flushPendingBookmarkDelete(context, agr)
    }

    private suspend fun flushPendingBookmarkDelete(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
    ): Boolean {
        val deleted = client.deleteBookmark(context, agr.remoteId)
        if (deleted) {
            withContext(Dispatchers.IO) {
                agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
            }
        }
        return deleted
    }

    private fun agreedBookmarkRow(
        context: BookOrbitCfiContext,
        remote: BookOrbitRemoteBookmark,
        localId: String,
    ) = BookOrbitAnnotationAgreement(
        accountKey = context.request.accountKey,
        bookUrl = context.bookUrl,
        kind = KIND_BOOKMARK,
        remoteId = remote.id,
        localId = localId,
        fileId = context.fileId,
        lastCfi = remote.cfi,
        lastText = remote.title,
        lastNote = remote.note?.takeIf { it.isNotBlank() },
        pendingOp = null,
        pendingPayload = null,
    )

    private fun agreedRow(
        context: BookOrbitCfiContext,
        remote: BookOrbitRemoteAnnotation,
        localId: String,
    ) = BookOrbitAnnotationAgreement(
        accountKey = context.request.accountKey,
        bookUrl = context.bookUrl,
        kind = KIND_ANNOTATION,
        remoteId = remote.id,
        localId = localId,
        fileId = context.fileId,
        lastCfi = remote.cfi,
        lastText = remote.text,
        lastNote = remote.note?.takeIf { it.isNotBlank() },
        lastColor = remote.color,
        pendingOp = null,
        pendingPayload = null,
    )

    private fun localChangedSince(local: BookAnnotation, agr: BookOrbitAnnotationAgreement): Boolean {
        val localNote = local.note?.takeIf { it.isNotBlank() }
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        return localNote != agreedNote || localTintChanged(local.tint, agr.lastColor)
    }

    /**
     * Only counts as a colour change when the reader picked a different Liseur
     * tint than the one [agreedColor] maps to, so an unfamiliar Orbit colour
     * (like `#38BDF8`) is left untouched during a note-only edit.
     */
    private fun localTintChanged(localTintName: String?, agreedColor: String?): Boolean {
        if (localTintName == null || agreedColor == null) return false
        val localTint = runCatching { HighlightTint.valueOf(localTintName) }.getOrNull() ?: return false
        return localTint != BookOrbitAnnotationImport.tintFor(agreedColor)
    }

    private fun hexForName(tintName: String): String? = runCatching {
        BookOrbitAnnotationImport.hexFor(HighlightTint.valueOf(tintName))
    }.getOrNull()

    private suspend fun <T> runCatchingNetwork(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: RemoteHttpFailure) {
        Log.w(TAG, "BookOrbit annotation sync network failure", e)
        null
    } catch (e: IOException) {
        Log.w(TAG, "BookOrbit annotation sync I/O failure", e)
        null
    }

    private data class CreatePayload(
        val cfi: String,
        val text: String,
        val color: String?,
        val note: String?,
        val chapter: String?,
        val baseline: Set<Long>?,
        val sent: Boolean,
    )

    private fun encodeCreatePayload(
        cfi: String,
        text: String,
        color: String?,
        note: String?,
        chapter: String?,
        baseline: Set<Long>?,
        sent: Boolean,
    ): String = JSONObject()
        .put("cfi", cfi)
        .put("text", text)
        .put("sent", sent)
        .apply {
            color?.let { put("color", it) }
            note?.let { put("note", it) }
            chapter?.let { put("chapter", it) }
            baseline?.let { ids -> put("baseline", JSONArray(ids.sorted())) }
        }
        .toString()

    private fun decodeCreatePayload(raw: String): CreatePayload? = runCatching {
        val json = JSONObject(raw)
        val baseline = json.optJSONArray("baseline")?.let { arr ->
            (0 until arr.length()).map { arr.getLong(it) }.toSet()
        }
        CreatePayload(
            cfi = json.getString("cfi"),
            text = json.getString("text"),
            color = json.stringOrNull("color"),
            note = json.stringOrNull("note"),
            chapter = json.stringOrNull("chapter"),
            baseline = baseline,
            sent = json.optBoolean("sent", false),
        )
    }.getOrNull()

    private data class BookmarkPayload(val cfi: String, val title: String, val sent: Boolean)

    private fun encodeBookmarkPayload(cfi: String, title: String, sent: Boolean): String = JSONObject()
        .put("cfi", cfi)
        .put("title", title)
        .put("sent", sent)
        .toString()

    private fun decodeBookmarkPayload(raw: String): BookmarkPayload? = runCatching {
        val json = JSONObject(raw)
        BookmarkPayload(
            cfi = json.getString("cfi"),
            title = json.optString("title", "Bookmark"),
            sent = json.optBoolean("sent", false),
        )
    }.getOrNull()

    private fun BookOrbitAnnotationAgreement.isAnnotation(): Boolean =
        kind == KIND_ANNOTATION || kind == AnnotationKind.HIGHLIGHT.name || kind == AnnotationKind.NOTE.name

    companion object {
        private const val TAG = "bookorbit-annotation"
        const val KIND_ANNOTATION = "ANNOTATION"
        const val KIND_BOOKMARK = "BOOKMARK"
        const val OP_CREATE = "CREATE"
        const val OP_UPDATE = "UPDATE"
        const val OP_DELETE = "DELETE"
        const val OP_UNRESOLVED = "UNRESOLVED"
        private val RETRYABLE_REJECTIONS = setOf(401, 429)

        /** Deterministic negative remote ID for a pending create not yet assigned a server ID. */
        internal fun pendingRemoteId(localId: String): Long =
            -((localId.hashCode().toLong() and 0x7FFFFFFFL) + 1L)
    }
}
