package com.chmouel.liseur.data.bookorbit

import android.util.Log
import androidx.room.withTransaction
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.db.BookOrbitAnnotationAgreement
import com.chmouel.liseur.data.db.LibraryNote
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.reader.annotations.BookOrbitAnnotationImport
import com.chmouel.liseur.reader.annotations.HighlightTint
import java.io.IOException
import java.security.MessageDigest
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
                            remoteId = pendingRemoteIdInTx(
                                context.request.accountKey, context.bookUrl, KIND_ANNOTATION, localId,
                            ),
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
     * Commits an edited note and stays linked to BookOrbit in one Room transaction,
     * keeping the note the editor did not see as its own copy. [openedNote] and
     * [openedTint] are what the editor showed when it opened. Call [flushPending]
     * afterwards.
     */
    suspend fun saveNoteWithPendingUpdate(
        context: BookOrbitCfiContext,
        annotation: BookAnnotation,
        openedNote: String?,
        openedTint: String? = null,
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val current = annotations.byId(annotation.id)
            if (current == null && annotation.note == openedNote &&
                (openedTint == null || annotation.tint == openedTint)
            ) return@withTransaction
            val intervening = current?.note?.takeIf { it.isNotBlank() }
            val saved = annotation.note?.takeIf { it.isNotBlank() }
            // Only what the reader changed in the editor is theirs to write. Its copy of
            // the row may predate a mark sync re-placed or a note it imported since, and
            // saving it whole would put those back on BookOrbit with the next PATCH. The
            // current note is kept even when it is null: BookOrbit cleared it while the
            // editor was open, and the draft must not put it back.
            val note = if (annotation.note == openedNote && current != null) current.note else annotation.note
            val fromCurrent = note != annotation.note
            // A remote edit imported while the editor was open would otherwise be
            // replaced by the draft without a trace.
            if (current != null && intervening != openedNote?.takeIf { it.isNotBlank() } &&
                intervening != saved && intervening != note
            ) {
                val now = System.currentTimeMillis()
                annotations.upsert(
                    current.copy(
                        id = UUID.randomUUID().toString(),
                        createdAt = now,
                        updatedAt = now * 1000,
                    ),
                )
            }
            // The editor shows one colour for the whole visit: a colour BookOrbit
            // changed meanwhile is kept unless the reader picked another one.
            val tint = if (openedTint != null && annotation.tint == openedTint) {
                current?.tint ?: annotation.tint
            } else {
                annotation.tint
            }
            val noteFields = if (fromCurrent) current ?: annotation else annotation
            val merged = (current ?: annotation).copy(
                kind = noteFields.kind,
                note = note,
                tint = tint,
                noteCreatedAt = noteFields.noteCreatedAt,
                noteUpdatedAt = noteFields.noteUpdatedAt,
                updatedAt = annotation.updatedAt,
            )
            annotations.upsert(merged)
            if (isContextValid(context)) markPendingUpdateInTx(context, merged)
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
     * Applies [change] to [id] and records the matching pending BookOrbit
     * operation in the same Room transaction (without waiting on [mutex]): an
     * edit, or a deletion when [change] returns null. The library notebook has
     * no open book to rebuild this from, so a process stop between a separate
     * local write and its queued push would lose the edit. Returns the book of
     * the mark, or null when it is gone. Call [flushPending] afterwards.
     */
    suspend fun editOrDeleteWithPendingOp(
        context: BookOrbitCfiContext,
        id: String,
        opened: LibraryNote? = null,
        change: (BookAnnotation) -> BookAnnotation?,
    ): String? = withContext(Dispatchers.IO) {
        database.withTransaction {
            val current = annotations.byId(id) ?: return@withTransaction null
            val changed = change(current)
            if (changed == null) {
                annotations.delete(current)
                if (isContextValid(context)) markPendingDeleteInTx(context, id)
            } else {
                val saved = if (opened == null || current.kind == AnnotationKind.BOOK_NOTE.name) {
                    changed
                } else {
                    val openedNote = opened.body?.takeIf { it.isNotBlank() }
                    val currentNote = current.note?.takeIf { it.isNotBlank() }
                    val draftNote = changed.note?.takeIf { it.isNotBlank() }
                    val noteChanged = draftNote != openedNote
                    val note = if (noteChanged) changed.note else current.note
                    if (noteChanged && currentNote != null && currentNote != openedNote && currentNote != draftNote) {
                        val now = System.currentTimeMillis()
                        annotations.upsert(
                            current.copy(
                                id = UUID.randomUUID().toString(),
                                createdAt = now,
                                updatedAt = now * 1000,
                            ),
                        )
                    }
                    changed.copy(
                        kind = if (noteChanged) changed.kind else current.kind,
                        note = note,
                        tint = if (changed.tint == opened.tint) current.tint else changed.tint,
                        noteCreatedAt = if (noteChanged) changed.noteCreatedAt else current.noteCreatedAt,
                        noteUpdatedAt = if (noteChanged) changed.noteUpdatedAt else current.noteUpdatedAt,
                    )
                }
                annotations.upsert(saved)
                if (isContextValid(context)) markPendingUpdateInTx(context, saved)
            }
            current.bookId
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
                            // BookOrbit dedupes by CFI: the row this POST matched may
                            // already be linked here, and it is still this create's row.
                            ?: fresh.firstOrNull { it.cfi == decoded.cfi }
                        if (match != null) {
                            linkBookmarkCreated(context, agr, match)
                        } else {
                            withContext(Dispatchers.IO) {
                                database.withTransaction {
                                    cfis.check(context)
                                    val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                                        ?.takeIf { it.isSameBookmarkAttempt(agr, context.fileId) }
                                        ?: return@withTransaction
                                    agreements.upsert(
                                        latest.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()),
                                    )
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
                    val result = flushPendingUpdate(context, agr, listed) { onLocalChanged(context.bookUrl) }
                    // The row is gone from BookOrbit, and the unchanged mark here went with
                    // it after the reader's own signal, so publish the removal now.
                    if (result == UpdateFlush.DELETED) onLocalChanged(context.bookUrl)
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
            if (updated.fileId != context.fileId) return@runCatchingNetwork
            when (updated.pendingOp) {
                OP_CREATE -> flushPendingCreate(context, updated, remoteHint = null)
                OP_UPDATE -> {
                    val listed = withContext(Dispatchers.IO) { client.annotations(context) }
                        .firstOrNull { it.id == updated.remoteId }
                    val result = flushPendingUpdate(context, updated, listed) { onLocalChanged(context.bookUrl) }
                    if (result == UpdateFlush.DELETED) onLocalChanged(context.bookUrl)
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
            // The mark can be linked under the previous edition of the book, where the
            // queued delete stays until that edition is opened again instead of being
            // sent under this file's binding, as [flushPending] does.
            if (toFlush.fileId != context.fileId) return@runCatchingNetwork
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
            ?.takeIf { it.isAnnotation() }
            ?: return null
        return if (agr.remoteId < 0 && agr.pendingOp == OP_CREATE) {
            val decoded = agr.pendingPayload?.let(::decodeCreatePayload) ?: return null
            if (decoded.sent) return null
            val newColor = local.tint?.let(::hexForName) ?: decoded.color
            val newNote = local.note?.takeIf { it.isNotBlank() }
            val newPayload = encodeCreatePayload(
                decoded.cfi, decoded.text, newColor, newNote, decoded.chapter,
                baseline = null, sent = false, attemptId = decoded.attemptId,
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
        // Not filtered to [context]'s file: a mark deleted after the reader switched
        // editions is still linked under the previous one, so the delete is queued on
        // that link (flushing it stays gated on the file) instead of the mark being
        // re-imported the next time the other edition is opened.
        val agr = agreements.byLocalId(context.request.accountKey, context.bookUrl, localId)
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

    /** Keeps two queued creates from sharing the same temporary agreement key. */
    private suspend fun pendingRemoteIdInTx(
        accountKey: String,
        bookUrl: String,
        kind: String,
        localId: String,
    ): Long {
        val used = agreements.forBook(accountKey, bookUrl)
            .asSequence()
            .filter { it.kind == kind }
            .map { it.remoteId }
            .toHashSet()
        var candidate = pendingRemoteId(localId)
        while (candidate in used) candidate = if (candidate == Long.MIN_VALUE) -1L else candidate - 1L
        return candidate
    }

    /**
     * Commits [annotation] and its pending BookOrbit create in one Room
     * transaction (without waiting on [mutex]), so closing the reader between the
     * two writes cannot leave the mark saved here but never pushed. Call
     * [flushPending] afterwards.
     */
    suspend fun saveWithPendingCreate(
        context: BookOrbitCfiContext,
        annotation: BookAnnotation,
        cfi: String,
        title: String,
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            annotations.upsert(annotation)
            if (isContextValid(context) &&
                agreements.byLocalId(context.request.accountKey, context.bookUrl, annotation.id) == null
            ) {
                agreements.upsert(
                    BookOrbitAnnotationAgreement(
                        accountKey = context.request.accountKey,
                        bookUrl = context.bookUrl,
                        kind = KIND_BOOKMARK,
                        remoteId = pendingRemoteIdInTx(
                            context.request.accountKey, context.bookUrl, KIND_BOOKMARK, annotation.id,
                        ),
                        localId = annotation.id,
                        fileId = context.fileId,
                        lastCfi = cfi,
                        lastText = title.ifBlank { "Bookmark" },
                        pendingOp = OP_CREATE,
                        pendingPayload = encodeBookmarkPayload(cfi, title.ifBlank { "Bookmark" }, sent = false),
                    ),
                )
            }
        }
    }

    /**
     * Commits [annotation] and its queued BookOrbit create in one Room
     * transaction (without waiting on [mutex]), as [saveWithPendingCreate] does
     * for a bookmark, so closing the reader between the two writes cannot leave
     * a passage note saved here but never pushed. Call [flushPending] afterwards.
     */
    suspend fun saveWithPendingAnnotationCreate(
        context: BookOrbitCfiContext,
        annotation: BookAnnotation,
        cfi: String,
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            annotations.upsert(annotation)
            if (isContextValid(context) &&
                agreements.byLocalId(context.request.accountKey, context.bookUrl, annotation.id) == null
            ) {
                val colorHex = annotation.tint?.let(::hexForName)
                    ?: BookOrbitAnnotationImport.hexFor(HighlightTint.DEFAULT)
                val note = annotation.note?.takeIf { it.isNotBlank() }
                val text = annotation.text.orEmpty()
                agreements.upsert(
                    BookOrbitAnnotationAgreement(
                        accountKey = context.request.accountKey,
                        bookUrl = context.bookUrl,
                        kind = KIND_ANNOTATION,
                        remoteId = pendingRemoteIdInTx(
                            context.request.accountKey, context.bookUrl, KIND_ANNOTATION, annotation.id,
                        ),
                        localId = annotation.id,
                        fileId = context.fileId,
                        lastCfi = cfi,
                        lastText = text,
                        lastNote = note,
                        lastColor = colorHex,
                        pendingOp = OP_CREATE,
                        pendingPayload = encodeCreatePayload(
                            cfi, text, colorHex, note, annotation.chapter, baseline = null, sent = false,
                        ),
                    ),
                )
            }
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
                            remoteId = pendingRemoteIdInTx(
                                context.request.accountKey, context.bookUrl, KIND_BOOKMARK, localId,
                            ),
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
                        // BookOrbit dedupes by CFI: the row this POST matched may
                        // already be linked here, and it is still this create's row.
                        ?: remote.firstOrNull { it.cfi == decoded.cfi }
                    if (match != null) {
                        linkBookmarkCreated(context, agr, match)
                        mappedIds += match.id
                    } else {
                        // Absent after send: could have been deleted remotely; do not resurrect.
                        withContext(Dispatchers.IO) {
                            database.withTransaction {
                                cfis.check(context)
                                val latest = agreements.byLocalId(accountKey, bookUrl, agr.localId)
                                    ?.takeIf { it.isSameBookmarkAttempt(agr, context.fileId) }
                                    ?: return@withTransaction
                                agreements.upsert(
                                    latest.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()),
                                )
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
        val previousFileLinks = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.kind == KIND_BOOKMARK && it.fileId != context.fileId }.associateBy { it.remoteId }

        for (row in effectiveRemote) {
            if (byRemoteId[row.id] != null) continue
            // A bookmark first made here kept its own local id; after a rebind the same
            // row comes back under the new file, so keep that id instead of importing a twin.
            val previousLink = previousFileLinks[row.id]
            val derivedId = previousLink?.localId
                ?: BookOrbitAnnotationImport.localBookmarkId(accountKey, row.id)
            val existingDerived = localById[derivedId]
            if (existingDerived == null && previousLink?.pendingOp == OP_DELETE) {
                // The reader deleted this bookmark here; a rebind must carry the queued
                // delete to the new file instead of re-importing the row it names.
                withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val latest = agreements.byLocalId(accountKey, bookUrl, derivedId)
                        if (latest?.pendingOp == OP_DELETE && latest.remoteId == row.id &&
                            annotations.byId(derivedId) == null
                        ) {
                            agreements.upsert(latest.copy(fileId = context.fileId, updatedAt = System.currentTimeMillis()))
                        }
                    }
                }
                continue
            }
            val placed = placeRemote(row) ?: continue
            val now = System.currentTimeMillis()
            val stamped = placed.copy(
                id = derivedId,
                createdAt = existingDerived?.createdAt ?: placed.createdAt,
                updatedAt = now * 1000,
            )
            val saved = withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val currentLocal = annotations.byId(derivedId)
                    if (currentLocal != existingDerived) return@withTransaction false
                    val latest = agreements.byLocalId(accountKey, bookUrl, derivedId)
                    val linkStillExpected = when {
                        previousLink == null -> latest == null
                        else -> latest?.remoteId == previousLink.remoteId &&
                            latest.kind == previousLink.kind && latest.fileId == previousLink.fileId &&
                            latest.pendingOp != OP_DELETE
                    }
                    if (!linkStillExpected) return@withTransaction false
                    annotations.upsert(stamped)
                    // Same kind and remote id as any previous link, so this keeps one row.
                    agreements.upsert(agreedBookmarkRow(context, row, derivedId))
                    true
                }
            }
            if (saved) changedLocal = true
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
                        UpdateFlush.DELETED -> {
                            freshlyDeleted += agr.remoteId
                            // The mark went away here, so the other devices have to hear of it.
                            changedLocal = true
                        }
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
        val previousFileLinks = withContext(Dispatchers.IO) {
            agreements.forBook(accountKey, bookUrl)
        }.filter { it.isAnnotation() && it.fileId != context.fileId }.associateBy { it.remoteId }

        for (row in effectiveRemote) {
            val agr = byRemoteId[row.id]
            if (agr != null) {
                if (agr.pendingOp != null || row.id in freshlyUpdated) continue
                val local = localById[agr.localId] ?: continue
                if (reconcileExisting(context, agr, local, row)) changedLocal = true
            } else {
                // A mark first made here kept its own local id; after a rebind the same
                // row comes back under the new file, so keep that id instead of importing a twin.
                val previousLink = previousFileLinks[row.id]
                val derivedId = previousLink?.localId ?: BookOrbitAnnotationImport.localId(accountKey, row.id)
                val existingDerived = localById[derivedId]
                if (existingDerived == null && previousLink?.pendingOp == OP_DELETE) {
                    // The reader deleted this mark here; a rebind must carry the queued
                    // delete to the new file instead of re-importing the row it names.
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            val latest = agreements.byLocalId(accountKey, bookUrl, derivedId)
                            if (latest?.pendingOp == OP_DELETE && latest.remoteId == row.id &&
                                annotations.byId(derivedId) == null
                            ) {
                                agreements.upsert(latest.copy(fileId = context.fileId, updatedAt = System.currentTimeMillis()))
                            }
                        }
                    }
                    continue
                }
                // The previous edition's link can still hold a PATCH whose answer was
                // lost. Settling it against this listing first keeps the merge from
                // taking the note from before that attempt as the value both sides
                // already agree on.
                val previousSettled = previousLink?.let { settleUncertainUpdate(context, it, row) }
                val placed = placeRemote(row) ?: continue
                val now = System.currentTimeMillis()
                if (existingDerived != null) {
                    // Revalidate the mark on the current edition (e.g. after rebinding
                    // to another EPUB or self-healing a missing agreement) so its
                    // locator, tint, and remote note stay aligned with the new agreement.
                    val saved = withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            // Re-read inside the transaction: placement suspends, and the
                            // reader may have edited the note while it did.
                            val current = annotations.byId(derivedId) ?: return@withTransaction false
                            val latestAgr = agreements.byLocalId(accountKey, bookUrl, derivedId)
                            if (latestAgr?.pendingOp == OP_DELETE ||
                                (latestAgr != null && latestAgr.remoteId != row.id)
                            ) return@withTransaction false
                            val remoteNote = row.note?.takeIf { it.isNotBlank() }
                            val localNote = current.note?.takeIf { it.isNotBlank() }
                            // The link from the previous edition is the merge base, so a
                            // change the reader made since it is not overwritten here by
                            // the re-import, and a remote-only edit copies nothing.
                            val baseNote = previousSettled?.lastNote?.takeIf { it.isNotBlank() }
                            val remoteNoteChanged = remoteNote != baseNote
                            val localNoteChanged = localNote != baseNote
                            val bothNoteChanged = localNoteChanged && remoteNoteChanged && localNote != remoteNote
                            val mergedNote = when {
                                bothNoteChanged -> remoteNote
                                localNoteChanged -> localNote
                                else -> remoteNote
                            }
                            val remoteTint = BookOrbitAnnotationImport.tintFor(row.color).name
                            val remoteColorChanged = previousSettled?.lastColor?.let {
                                !row.color.equals(it, ignoreCase = true)
                            } ?: false
                            val localColorChanged = localTintChanged(current.tint, previousSettled?.lastColor)
                            val updated = placed.copy(
                                id = derivedId,
                                kind = if (mergedNote != null) AnnotationKind.NOTE.name else AnnotationKind.HIGHLIGHT.name,
                                note = mergedNote,
                                tint = if (localColorChanged && !remoteColorChanged) current.tint ?: remoteTint else remoteTint,
                                createdAt = current.createdAt,
                                noteCreatedAt = if (mergedNote != null) current.noteCreatedAt ?: now else null,
                                noteUpdatedAt = if (mergedNote != null && mergedNote != localNote) {
                                    now * 1000
                                } else {
                                    current.noteUpdatedAt
                                },
                                updatedAt = now * 1000,
                            )
                            val conflictCopy = if (bothNoteChanged) {
                                current.copy(
                                    id = UUID.randomUUID().toString(),
                                    locatorJson = placed.locatorJson,
                                    text = placed.text,
                                    chapter = placed.chapter,
                                    position = placed.position,
                                    totalProgression = placed.totalProgression,
                                    createdAt = now,
                                    updatedAt = now * 1000,
                                )
                            } else {
                                null
                            }
                            annotations.upsert(updated)
                            if (conflictCopy != null) annotations.upsert(conflictCopy)
                            if (previousLink != null && previousLink.kind != KIND_ANNOTATION) {
                                agreements.delete(
                                    previousLink.accountKey, previousLink.bookUrl, previousLink.kind, previousLink.remoteId,
                                )
                            }
                            val newAgreed = agreedRow(context, row, derivedId)
                            val nextPending = when {
                                latestAgr?.pendingOp == OP_DELETE -> OP_DELETE
                                localChangedSince(updated, newAgreed) -> OP_UPDATE
                                else -> null
                            }
                            agreements.upsert(newAgreed.copy(pendingOp = nextPending))
                            true
                        }
                    }
                    if (saved) changedLocal = true
                } else {
                    val stamped = placed.copy(id = derivedId, updatedAt = now * 1000)
                    val saved = withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            if (annotations.byId(derivedId) != null) return@withTransaction false
                            val latestAgr = agreements.byLocalId(accountKey, bookUrl, derivedId)
                            val previousStillLinked = when {
                                previousLink == null -> latestAgr == null
                                else -> latestAgr?.remoteId == previousLink.remoteId &&
                                    latestAgr.kind == previousLink.kind && latestAgr.pendingOp != OP_DELETE
                            }
                            if (!previousStillLinked) return@withTransaction false
                            annotations.upsert(stamped)
                            if (previousLink != null && previousLink.kind != KIND_ANNOTATION) {
                                agreements.delete(
                                    previousLink.accountKey, previousLink.bookUrl, previousLink.kind, previousLink.remoteId,
                                )
                            }
                            agreements.upsert(agreedRow(context, row, stamped.id))
                            true
                        }
                    }
                    if (saved) changedLocal = true
                }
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
                // One copy per account, book, remote row and remote text, so a PATCH that
                // keeps failing adds no duplicate and leaves a copy the reader edited alone.
                val copyId = conflictCopyId(context, listed.id, remoteNote)
                if (annotations.byId(copyId) != null) return@withTransaction false
                annotations.upsert(
                    local.copy(
                        id = copyId,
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

    private fun conflictCopyId(context: BookOrbitCfiContext, remoteId: Long, note: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(
            listOf(context.request.accountKey, context.bookUrl, remoteId.toString(), note)
                .joinToString("\u0000").toByteArray(Charsets.UTF_8),
        )
        return "bookorbit-conflict-" + digest.joinToString("") { "%02x".format(it) }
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
                val local = annotations.byId(agr.localId)
                if (local == null) {
                    agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                    return@withTransaction null
                }
                // Send what the mark holds now, not what was queued: a note cleared
                // after the baseline read must not still be published.
                val note = local.note?.takeIf { it.isNotBlank() }
                val color = local.tint?.let(::hexForName) ?: latestDecoded.color
                val sentRow = latest.copy(
                    lastNote = note,
                    lastColor = color,
                    pendingPayload = encodeCreatePayload(
                        latestDecoded.cfi, latestDecoded.text, color, note, latestDecoded.chapter,
                        baseline = baseline, sent = true,
                        attemptId = latestDecoded.attemptId ?: UUID.randomUUID().toString(),
                    ),
                    updatedAt = System.currentTimeMillis(),
                )
                agreements.upsert(sentRow)
                sentRow to latestDecoded.copy(note = note, color = color)
            }
        } ?: return null
        val payload = client.createPayload(
            current.cfi, current.text, current.color, current.note, current.chapter, context.fileId,
        )
        return when (val outcome = client.createAnnotation(context, payload)) {
            is BookOrbitAnnotationClient.CreateOutcome.Created -> {
                val created = outcome.annotation
                val (pendingDelete, linked) = withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                        val sameAttempt = latest?.isSameCreateAttempt(markedSent, context.fileId) == true &&
                            latest.pendingOp == OP_CREATE
                        val local = annotations.byId(agr.localId)
                        if (sameAttempt) {
                            agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                        }
                        if (sameAttempt && local != null) {
                            val agreed = agreedRow(context, created, agr.localId)
                            val needsUpdate = localChangedSince(local, agreed)
                            agreements.upsert(agreed.copy(pendingOp = if (needsUpdate) OP_UPDATE else null))
                            null to true
                        } else if (sameAttempt || (latest == null && local == null)) {
                            // Local mark was removed while POST was in flight: persist OP_DELETE
                            // with the returned remote ID so an offline/interrupted cleanup still
                            // deletes on the next sync instead of re-importing the mark.
                            agreedRow(context, created, agr.localId).copy(pendingOp = OP_DELETE)
                                .also { agreements.upsert(it) } to false
                        } else {
                            // A newer mark now owns this local id. Keep its queued agreement
                            // and clean up only the remote row returned for the old request.
                            val cleanupId = "bookorbit-cleanup:${UUID.randomUUID()}"
                            agreedRow(context, created, cleanupId).copy(pendingOp = OP_DELETE)
                                .also { agreements.upsert(it) } to false
                        }
                    }
                }
                if (pendingDelete != null) {
                    runCatchingNetwork { flushPendingDelete(context, pendingDelete) }
                    null
                } else if (linked) {
                    created
                } else {
                    null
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
                                ?.takeIf {
                                    it.isSameCreateAttempt(markedSent, context.fileId) && it.pendingOp == OP_CREATE
                                }
                                ?: return@withTransaction
                            val latestDecoded = latest.pendingPayload?.let(::decodeCreatePayload) ?: current
                            agreements.upsert(
                                latest.copy(
                                    pendingPayload = encodeCreatePayload(
                                        latestDecoded.cfi, latestDecoded.text, latestDecoded.color,
                                        latestDecoded.note, latestDecoded.chapter, baseline = null, sent = false,
                                        attemptId = latestDecoded.attemptId,
                                    ),
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                                ?.takeIf {
                                    it.isSameCreateAttempt(markedSent, context.fileId) && it.pendingOp == OP_CREATE
                                } ?: return@withTransaction
                            agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                        }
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
                        val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                            ?.takeIf { it.isSameCreateAttempt(agr, context.fileId) }
                            ?: return@withTransaction false
                        val local = annotations.byId(agr.localId)
                        agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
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
                    database.withTransaction {
                        cfis.check(context)
                        val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                            ?.takeIf { it.isSameCreateAttempt(agr, context.fileId) }
                            ?: return@withTransaction
                        agreements.upsert(
                            latest.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()),
                        )
                    }
                }
                Log.w(TAG, "uncertain create settled as missing for local=${agr.localId}")
                null
            }
            is BookOrbitAnnotationRecovery.Settlement.Ambiguous -> {
                withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                            ?.takeIf { it.isSameCreateAttempt(agr, context.fileId) }
                            ?: return@withTransaction
                        agreements.upsert(
                            latest.copy(pendingOp = OP_UNRESOLVED, updatedAt = System.currentTimeMillis()),
                        )
                    }
                }
                Log.w(TAG, "uncertain create ambiguous ${settlement.remoteIds} for local=${agr.localId}")
                null
            }
        }
    }

    private fun BookOrbitAnnotationAgreement.isSameCreateAttempt(
        expected: BookOrbitAnnotationAgreement,
        fileId: Long,
    ): Boolean = kind == expected.kind && localId == expected.localId && remoteId == expected.remoteId &&
        this.fileId == fileId && pendingOp in setOf(OP_CREATE, OP_UNRESOLVED) &&
        pendingPayload == expected.pendingPayload && updatedAt == expected.updatedAt

    private fun BookOrbitAnnotationAgreement.isSameBookmarkAttempt(
        expected: BookOrbitAnnotationAgreement,
        fileId: Long,
    ): Boolean = kind == KIND_BOOKMARK && expected.kind == KIND_BOOKMARK &&
        localId == expected.localId && remoteId == expected.remoteId && this.fileId == fileId &&
        pendingOp in setOf(OP_CREATE, OP_UNRESOLVED) && pendingPayload == expected.pendingPayload &&
        updatedAt == expected.updatedAt

    private suspend fun flushPendingUpdate(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        listed: BookOrbitRemoteAnnotation?,
        onConflictSaved: () -> Unit = {},
    ): UpdateFlush {
        val initialLocal = withContext(Dispatchers.IO) { annotations.byId(agr.localId) }
        if (initialLocal == null) {
            return if (flushPendingDeleteChecked(context, agr.copy(pendingOp = OP_DELETE), listed)) {
                UpdateFlush.DELETED
            } else {
                UpdateFlush.NOOP
            }
        }
        if (listed == null) {
            // A complete listing that omits the row means it is gone; a PATCH could only
            // answer 404, which reads as uncertain and keeps the link queued for ever.
            // The local mark goes with it, as on any other remote deletion, unless the
            // reader has changed it since or a PATCH of theirs is still unsettled.
            val removed = withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    val local = annotations.byId(agr.localId)
                    val untried = latest?.pendingPayload?.let(::decodeUpdatePayload) == null
                    val removed = local != null && latest != null && untried &&
                        !localChangedSince(local, latest)
                    if (removed) annotations.delete(local)
                    agreements.delete(agr.accountKey, agr.bookUrl, agr.kind, agr.remoteId)
                    removed
                }
            }
            return if (removed) UpdateFlush.DELETED else UpdateFlush.NOOP
        }
        val settled = settleUncertainUpdate(context, agr, listed)
        val current = reconcileUnpatchedUpdateFields(context, settled, initialLocal, listed)
            ?: return UpdateFlush.NOOP
        if (current.localChanged) onConflictSaved()
        val agreed = current.agreement
        val local = current.local
        val localNote = local.note?.takeIf { it.isNotBlank() }
        val agreedNote = agreed.lastNote?.takeIf { it.isNotBlank() }
        val noteChanged = localNote != agreedNote
        val clearNote = noteChanged && localNote == null
        val colorChanged = localTintChanged(local.tint, agreed.lastColor)
        val newColor = if (colorChanged) local.tint?.let(::hexForName) else null

        if (!noteChanged && newColor == null) {
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val latestAgr = agreements.byLocalId(agreed.accountKey, agreed.bookUrl, agreed.localId)
                    val latestLocal = annotations.byId(agreed.localId)
                    if (latestLocal != null && latestAgr?.pendingOp != OP_DELETE && !localChangedSince(latestLocal, agreed)) {
                        agreements.upsert(agreed.copy(pendingOp = null, updatedAt = System.currentTimeMillis()))
                    }
                }
            }
            return UpdateFlush.NOOP
        }

        if (noteChanged && preserveConflictingRemoteNote(context, agreed, local, listed)) {
            onConflictSaved()
        }

        val sentNote = if (noteChanged && !clearNote) localNote else null
        val attemptRecorded = withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                val latest = agreements.byLocalId(agreed.accountKey, agreed.bookUrl, agreed.localId)
                    ?.takeIf { it.remoteId == agreed.remoteId && it.pendingOp == OP_UPDATE }
                    ?: return@withTransaction false
                // The reader may have deleted or edited the mark since `local` was read;
                // sending now would push a value that is no longer theirs, unrecorded.
                val latestLocal = annotations.byId(agreed.localId) ?: return@withTransaction false
                if (latestLocal.note?.takeIf { it.isNotBlank() } != localNote) return@withTransaction false
                if (newColor != null && latestLocal.tint?.let(::hexForName) != newColor) return@withTransaction false
                agreements.upsert(
                    latest.copy(
                        pendingPayload = encodeUpdatePayload(sentNote, clearNote, newColor),
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                true
            }
        }
        if (!attemptRecorded) return UpdateFlush.NOOP

        return when (val result = client.updateAnnotation(
            context = context,
            id = agreed.remoteId,
            note = sentNote,
            clearNote = clearNote,
            color = newColor,
        )) {
            BookOrbitHttp.MutationResult.ReadBackRequired -> {
                withContext(Dispatchers.IO) {
                    database.withTransaction {
                        cfis.check(context)
                        val latestAgr = agreements.byLocalId(agreed.accountKey, agreed.bookUrl, agreed.localId)
                        val latestLocal = annotations.byId(agreed.localId)
                        val newAgreedNote = if (noteChanged) localNote else agreed.lastNote
                        val newAgreedColor = newColor ?: agreed.lastColor
                        val advanced = agreed.copy(
                            kind = KIND_ANNOTATION,
                            lastNote = newAgreedNote,
                            lastColor = newAgreedColor,
                            pendingPayload = null,
                            updatedAt = System.currentTimeMillis(),
                        )
                        val nextPending = when {
                            latestLocal == null || latestAgr?.pendingOp == OP_DELETE -> OP_DELETE
                            localChangedSince(latestLocal, advanced) -> OP_UPDATE
                            else -> null
                        }
                        if (agreed.kind != KIND_ANNOTATION) {
                            agreements.delete(agreed.accountKey, agreed.bookUrl, agreed.kind, agreed.remoteId)
                        }
                        agreements.upsert(advanced.copy(pendingOp = nextPending))
                    }
                }
                UpdateFlush.UPDATED
            }
            is BookOrbitHttp.MutationResult.Rejected -> {
                if (result.status == 404) {
                    withContext(Dispatchers.IO) {
                        agreements.delete(agreed.accountKey, agreed.bookUrl, agreed.kind, agreed.remoteId)
                    }
                    UpdateFlush.DELETED
                } else {
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            val latest = agreements.byLocalId(agreed.accountKey, agreed.bookUrl, agreed.localId)
                                ?.takeIf { it.remoteId == agreed.remoteId }
                                ?: return@withTransaction
                            agreements.upsert(latest.copy(pendingPayload = null))
                        }
                    }
                    UpdateFlush.NOOP
                }
            }
            // stays PENDING_UPDATE, with the attempt kept for the next listing to settle
            BookOrbitHttp.MutationResult.Uncertain -> UpdateFlush.NOOP
        }
    }

    /**
     * Settles a PATCH whose answer was lost, using the fields that attempt sent
     * (kept in `pendingPayload`) against a complete [listed] view.
     *
     * Without this the agreement still holds the value from before the lost
     * PATCH, so a reader who moved back to it would look unchanged and the next
     * reconciliation would restore the value that PATCH had tried to write.
     */
    private suspend fun settleUncertainUpdate(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        listed: BookOrbitRemoteAnnotation,
    ): BookOrbitAnnotationAgreement {
        if (agr.pendingOp != OP_UPDATE) return agr
        val attempt = agr.pendingPayload?.let(::decodeUpdatePayload) ?: return agr
        val listedNote = listed.note?.takeIf { it.isNotBlank() }
        val noteLanded = when {
            attempt.clearNote -> listedNote == null
            attempt.note != null -> listedNote == attempt.note
            else -> true
        }
        val colorLanded = attempt.color == null || listed.color.equals(attempt.color, ignoreCase = true)
        val settledNote = if ((attempt.note != null || attempt.clearNote) && noteLanded) attempt.note else agr.lastNote
        val settledColor = if (attempt.color != null && colorLanded) attempt.color else agr.lastColor
        return withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_UPDATE }
                    ?: return@withTransaction agr
                latest.copy(
                    lastNote = settledNote,
                    lastColor = settledColor,
                    pendingPayload = null,
                    updatedAt = System.currentTimeMillis(),
                ).also { agreements.upsert(it) }
            }
        }
    }

    /** Imports remote fields that this queued PATCH will leave untouched. */
    private suspend fun reconcileUnpatchedUpdateFields(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        local: BookAnnotation,
        listed: BookOrbitRemoteAnnotation,
    ): ReconciledUpdate? {
        val remoteNote = listed.note?.takeIf { it.isNotBlank() }
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        val localNote = local.note?.takeIf { it.isNotBlank() }
        val adoptNote = remoteNote != agreedNote && localNote == agreedNote
        val adoptColor = !listed.color.equals(agr.lastColor, ignoreCase = true) &&
            !localTintChanged(local.tint, agr.lastColor)
        if (!adoptNote && !adoptColor) return ReconciledUpdate(local, agr, localChanged = false)

        return withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                val latestAgr = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    ?.takeIf {
                        it.remoteId == agr.remoteId && it.pendingOp == OP_UPDATE &&
                            it.pendingPayload == agr.pendingPayload
                    } ?: return@withTransaction null
                val latestLocal = annotations.byId(agr.localId) ?: return@withTransaction null
                if (latestLocal.note != local.note || latestLocal.tint != local.tint) {
                    return@withTransaction null
                }
                val now = System.currentTimeMillis()
                val updatedLocal = latestLocal.copy(
                    kind = if (adoptNote) {
                        if (remoteNote != null) AnnotationKind.NOTE.name else AnnotationKind.HIGHLIGHT.name
                    } else {
                        latestLocal.kind
                    },
                    note = if (adoptNote) remoteNote else latestLocal.note,
                    noteCreatedAt = if (adoptNote) {
                        if (remoteNote == null) null else latestLocal.noteCreatedAt ?: now
                    } else {
                        latestLocal.noteCreatedAt
                    },
                    noteUpdatedAt = if (adoptNote && remoteNote != null) now * 1000 else latestLocal.noteUpdatedAt,
                    tint = if (adoptColor) BookOrbitAnnotationImport.tintFor(listed.color).name else latestLocal.tint,
                    updatedAt = now * 1000,
                )
                annotations.upsert(updatedLocal)
                val updatedAgr = latestAgr.copy(
                    lastNote = if (adoptNote) remoteNote else latestAgr.lastNote,
                    lastColor = if (adoptColor) listed.color else latestAgr.lastColor,
                    updatedAt = System.currentTimeMillis(),
                )
                agreements.upsert(updatedAgr)
                ReconciledUpdate(updatedLocal, updatedAgr, localChanged = true)
            }
        }
    }

    private data class ReconciledUpdate(
        val local: BookAnnotation,
        val agreement: BookOrbitAnnotationAgreement,
        val localChanged: Boolean,
    )

    private fun hasRemoteNoteConflict(
        agr: BookOrbitAnnotationAgreement,
        listed: BookOrbitRemoteAnnotation?,
    ): Boolean {
        val remoteNote = listed?.note?.takeIf { it.isNotBlank() } ?: return false
        val agreedNote = agr.lastNote?.takeIf { it.isNotBlank() }
        if (remoteNote == agreedNote) return false
        // The note this device's own PATCH sent is not another device's edit, even when
        // [agr] still holds the text from before that attempt landed.
        val attempt = agr.pendingPayload?.let(::decodeUpdatePayload) ?: return true
        return attempt.clearNote || attempt.note != remoteNote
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
        val (sentAgr, current) = withContext(Dispatchers.IO) {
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
                val sent = latest.copy(
                    pendingPayload = encodeBookmarkPayload(
                        latestDecoded.cfi,
                        latestDecoded.title,
                        sent = true,
                        attemptId = latestDecoded.attemptId ?: UUID.randomUUID().toString(),
                    ),
                    updatedAt = System.currentTimeMillis(),
                )
                agreements.upsert(sent)
                sent to latestDecoded
            }
        } ?: return null
        return when (val outcome = client.createBookmark(context, current.cfi, current.title)) {
            is BookOrbitAnnotationClient.CreateBookmarkOutcome.Created -> {
                val created = outcome.bookmark
                // BookOrbit returns 201 for both newly created and deduplicated
                // bookmarks, so if the local bookmark was removed in flight we
                // cannot tell whether this POST created the row or matched
                // another device's. Drop the pending create without deleting.
                if (linkBookmarkCreated(context, sentAgr, created)) created else null
            }
            is BookOrbitAnnotationClient.CreateBookmarkOutcome.Rejected -> {
                if (outcome.status in RETRYABLE_REJECTIONS) {
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                                ?.takeIf { it.isSameBookmarkAttempt(sentAgr, context.fileId) }
                                ?: return@withTransaction
                            val latestDecoded = latest.pendingPayload?.let(::decodeBookmarkPayload) ?: current
                            agreements.upsert(
                                latest.copy(
                                    pendingPayload = encodeBookmarkPayload(
                                        latestDecoded.cfi,
                                        latestDecoded.title,
                                        sent = false,
                                        attemptId = latestDecoded.attemptId,
                                    ),
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        database.withTransaction {
                            cfis.check(context)
                            agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                                ?.takeIf { it.isSameBookmarkAttempt(sentAgr, context.fileId) }
                                ?.let { agreements.delete(it.accountKey, it.bookUrl, it.kind, it.remoteId) }
                        }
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
        // The caller's snapshot can predate a create at the same location that has
        // since taken this row over, so the delete may no longer be ours to send.
        val stillQueued = withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    ?.let { it.remoteId == agr.remoteId && it.pendingOp == OP_DELETE } ?: false
            }
        }
        if (!stillQueued) return false
        if (listed == null) {
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                        ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_DELETE }
                        ?: return@withTransaction
                    agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                }
            }
            return false
        }
        val remoteNote = listed.note?.takeIf { it.isNotBlank() }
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
        val evidence = agr.pendingPayload?.let(::decodeDeleteEvidence)
        if (evidence == null) {
            // Remember what the row looked like before sending, so a lost answer can
            // be told apart from a bookmark restored under the same ID later on.
            withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                        ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_DELETE }
                        ?: return@withTransaction
                    agreements.upsert(
                        latest.copy(
                            pendingPayload = encodeDeleteEvidence(listed.updatedAt),
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        } else if (evidence.version == null || listed.updatedAt != evidence.version) {
            // An earlier DELETE may have landed. BookOrbit restores a deleted bookmark
            // under the same ID, so a row without the evidence we recorded is either
            // that restore or another device's; neither is ours to delete now.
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
        return when (client.deleteBookmark(context, agr.remoteId)) {
            BookOrbitHttp.MutationResult.ReadBackRequired -> withContext(Dispatchers.IO) {
                database.withTransaction {
                    cfis.check(context)
                    val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                        ?.takeIf { it.remoteId == agr.remoteId && it.pendingOp == OP_DELETE }
                        ?: return@withTransaction false
                    agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                    true
                }
            }
            is BookOrbitHttp.MutationResult.Rejected,
            BookOrbitHttp.MutationResult.Uncertain -> false
        }
    }

    /**
     * Links [created] to the local bookmark [agr] names, dropping the pending
     * create. BookOrbit dedupes bookmarks by CFI, so the answer can name a row
     * this device already linked another bookmark to: that one is kept and the
     * twin removed, so there is one bookmark and one link. Returns false when
     * the local bookmark is gone, in which case nothing is linked.
     */
    private suspend fun linkBookmarkCreated(
        context: BookOrbitCfiContext,
        agr: BookOrbitAnnotationAgreement,
        created: BookOrbitRemoteBookmark,
    ): Boolean {
        val (exists, coalesced) = withContext(Dispatchers.IO) {
            database.withTransaction {
                cfis.check(context)
                val latest = agreements.byLocalId(agr.accountKey, agr.bookUrl, agr.localId)
                    ?.takeIf { it.isSameBookmarkAttempt(agr, context.fileId) }
                    ?: return@withTransaction false to false
                val exists = annotations.byId(agr.localId) != null
                agreements.delete(latest.accountKey, latest.bookUrl, latest.kind, latest.remoteId)
                // Coalescing the twin would delete the reader's only bookmark when this
                // one is already gone, so it waits until the replacement is confirmed.
                val coalesced = if (exists) {
                    val twin = agreements.forBook(agr.accountKey, agr.bookUrl).firstOrNull {
                        it.kind == KIND_BOOKMARK && it.remoteId == created.id && it.localId != agr.localId
                    }
                    val removed = twin?.let { annotations.byId(it.localId) }
                    if (twin != null) {
                        if (removed != null) annotations.delete(removed)
                        agreements.delete(twin.accountKey, twin.bookUrl, twin.kind, twin.remoteId)
                    }
                    agreements.upsert(agreedBookmarkRow(context, created, agr.localId))
                    removed != null
                } else {
                    false
                }
                exists to coalesced
            }
        }
        // The mark this dropped went away here, not by the reader, so it is announced
        // only once the write that removed it has committed.
        if (coalesced) onLocalChanged(context.bookUrl)
        return exists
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
        val attemptId: String?,
    )

    private fun encodeCreatePayload(
        cfi: String,
        text: String,
        color: String?,
        note: String?,
        chapter: String?,
        baseline: Set<Long>?,
        sent: Boolean,
        attemptId: String? = UUID.randomUUID().toString(),
    ): String = JSONObject()
        .put("cfi", cfi)
        .put("text", text)
        .put("sent", sent)
        .apply {
            attemptId?.let { put("attemptId", it) }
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
            attemptId = json.stringOrNull("attemptId"),
        )
    }.getOrNull()

    private data class BookmarkPayload(val cfi: String, val title: String, val sent: Boolean, val attemptId: String?)

    private fun encodeBookmarkPayload(
        cfi: String,
        title: String,
        sent: Boolean,
        attemptId: String? = UUID.randomUUID().toString(),
    ): String = JSONObject()
        .put("cfi", cfi)
        .put("title", title)
        .put("sent", sent)
        .apply { attemptId?.let { put("attemptId", it) } }
        .toString()

    private fun decodeBookmarkPayload(raw: String): BookmarkPayload? = runCatching {
        val json = JSONObject(raw)
        BookmarkPayload(
            cfi = json.getString("cfi"),
            title = json.optString("title", "Bookmark"),
            sent = json.optBoolean("sent", false),
            attemptId = json.stringOrNull("attemptId"),
        )
    }.getOrNull()

    /** The fields a PATCH sent, kept until a listing says whether it landed. */
    private data class UpdatePayload(val note: String?, val clearNote: Boolean, val color: String?)

    private fun encodeUpdatePayload(note: String?, clearNote: Boolean, color: String?): String = JSONObject()
        .put("patch", true)
        .put("clear", clearNote)
        .apply {
            note?.let { put("note", it) }
            color?.let { put("color", it) }
        }
        .toString()

    private fun decodeUpdatePayload(raw: String): UpdatePayload? = runCatching {
        val json = JSONObject(raw)
        if (!json.optBoolean("patch", false)) return@runCatching null
        UpdatePayload(
            note = json.stringOrNull("note"),
            clearNote = json.optBoolean("clear", false),
            color = json.stringOrNull("color"),
        )
    }.getOrNull()

    /** What the listing showed when a bookmark delete was last attempted. */
    private data class DeleteEvidence(val version: String?)

    private fun encodeDeleteEvidence(version: String?): String = JSONObject()
        .put("delete", true)
        .apply { version?.let { put("version", it) } }
        .toString()

    private fun decodeDeleteEvidence(raw: String): DeleteEvidence? = runCatching {
        val json = JSONObject(raw)
        if (!json.optBoolean("delete", false)) return@runCatching null
        DeleteEvidence(json.stringOrNull("version"))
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
