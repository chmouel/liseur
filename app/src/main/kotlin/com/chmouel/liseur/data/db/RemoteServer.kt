package com.chmouel.liseur.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.data.remote.RemoteUrl
import com.chmouel.liseur.data.remote.ServerKind
import kotlinx.coroutines.flow.Flow

/**
 * A saved server connection. The library's automatic source always uses
 * [SINGLE_ID]; larger ids are browse-only catalog connections.
 *
 * [kind] decides which half of this row is meaningful. calibre-web signs
 * in with [username] and [passwordCipher] and syncs over the Kobo
 * protocol, so it is the only kind that has a [koboTokenCipher], a
 * [userId] or a [syncToken]. Komga signs in with [apiKeyCipher] alone.
 * liseur-sync signs in with a device token it minted at setup, kept in
 * [liseurTokenCipher], and its sync cursor is [syncCursorSeq].
 *
 * Secrets are stored as Keystore-encrypted bytes. All of them are needed
 * back in the clear on every request — one for Basic auth, one for a
 * header, one because it is part of the sync URL — so this protects them
 * at rest only; see `CredentialCipher`.
 */
@Entity(tableName = "remote_server")
data class RemoteServer(
    @PrimaryKey val id: Long = SINGLE_ID,
    val kind: ServerKind,
    @ColumnInfo(name = "base_url") val baseUrl: String,
    /**
     * Where this connection's catalog is, or null when it has none.
     *
     * The only address any catalog path reads. Null is not an error and
     * not a fallback to [baseUrl]: it means this connection catalogs
     * nothing, and every catalog path answers "nothing to do" rather
     * than trying [baseUrl] and parsing whatever comes back. A Custom
     * connection with a sync address and no OPDS address is the case
     * that needs saying; for every other kind it equals [baseUrl], and
     * that redundancy is the point — no caller has to infer catalog
     * presence from a kind and a flag.
     */
    @ColumnInfo(name = "catalog_url") val catalogUrl: String? = baseUrl,
    /** The login for calibre-web, or the account's name for Komga. */
    val username: String?,
    @ColumnInfo(name = "password_cipher") val passwordCipher: String?,
    @ColumnInfo(name = "api_key_cipher") val apiKeyCipher: String?,
    /** Who the server says we are, when it says so as a string. */
    @ColumnInfo(name = "account_id") val accountId: String?,
    @ColumnInfo(name = "user_id") val userId: Int?,
    @ColumnInfo(name = "kobo_token") val koboTokenCipher: String?,
    @ColumnInfo(name = "can_download") val canDownload: Boolean,
    @ColumnInfo(name = "can_manage_library") val canManageLibrary: Boolean = false,
    @ColumnInfo(name = "can_upload") val canUpload: Boolean = false,
    /**
     * Whether this connection may delete a book from the server
     * (ADR-0025). liseur-sync only: calibre-web's delete is gated on a
     * deleter existing for the kind, and turning that into a stored
     * capability would switch it off for every server paired before
     * this column existed.
     */
    @ColumnInfo(name = "can_delete") val canDelete: Boolean = false,
    /**
     * Whether this connection's token may ask for reading statistics
     * (ADR-0021). liseur-sync only, and false for every account paired
     * before the column existed: a token minted without the scope
     * cannot be widened from here, so the pessimistic value is the
     * honest one until the account is introspected again — or until the
     * first insights request answers with a body, which is proof enough
     * on its own and corrects the value immediately rather than waiting
     * for the next introspection.
     */
    @ColumnInfo(name = "can_read_insights") val canReadInsights: Boolean = false,
    @ColumnInfo(name = "can_admin") val canAdmin: Boolean = false,
    /**
     * The [com.chmouel.liseur.data.remote.DownloadFormat.key] the reader
     * last picked for this catalog, or null for the catalog's default.
     */
    @ColumnInfo(name = "preferred_format") val preferredFormat: String? = null,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "catalog_local_digest") val catalogLocalDigest: String? = null,
    @ColumnInfo(name = "catalog_cursor") val catalogCursor: String? = null,
    @ColumnInfo(name = "catalog_synced_at") val catalogSyncedAt: Long?,
    @ColumnInfo(name = "position_synced_at") val positionSyncedAt: Long?,
    @ColumnInfo(name = "sync_token") val syncToken: String?,
    /**
     * The liseur-sync device token; null for every other kind.
     */
    @ColumnInfo(name = "liseur_token_cipher") val liseurTokenCipher: String? = null,
    /**
     * liseur-sync's stable account id (ADR-0016 follow-up), when the
     * server said it.
     *
     * Unlike [accountId] — the *device* id, which a replacement token
     * changes — this survives a credential rotation, which is what lets
     * a re-pasted token be told apart from a different person signing
     * in. Null until the server reports it; the older spellings in
     * [accountKey] cover rows from before.
     */
    @ColumnInfo(name = "liseur_account_id") val liseurAccountId: String? = null,
    /**
     * The BookOrbit access token and the refresh token it is renewed
     * from, both sealed with the same Keystore key as every other
     * secret.
     *
     * BookOrbit is the first kind whose sign-in secret expires and
     * rotates: an access token lasts minutes and a refresh token is
     * replaced every time it is spent. Both are kept because the access
     * token is what the synchronous paths (a cover request, the
     * `credentials` getter) can hand out without a refresh, while the
     * refresh token is what survives a restart.
     */
    @ColumnInfo(name = "orbit_access_cipher") val orbitAccessCipher: String? = null,
    @ColumnInfo(name = "orbit_refresh_cipher") val orbitRefreshCipher: String? = null,
    /**
     * When [orbitAccessCipher] stops being accepted, in epoch
     * milliseconds.
     *
     * Not a secret, so it is stored in the clear: it is only ever read
     * to decide whether the cached access token is worth sending, and a
     * timestamp that failed to decrypt would cost a refresh round trip
     * rather than anything worse.
     */
    @ColumnInfo(name = "orbit_access_expires", defaultValue = "0") val orbitAccessExpires: Long = 0,
    /** BookOrbit's own session id, for telling two logins apart in the log. */
    @ColumnInfo(name = "orbit_session_id") val orbitSessionId: Int? = null,
    /**
     * Which published connection the stored tokens belong to.
     *
     * Bumped on every connect, disconnect and credential replacement,
     * and never by a token rotation. A refresh or a request that was
     * started for the connection before a switch carries the epoch it
     * was signed in under, and a write that no longer matches it is a
     * write about somebody else's session. Without it, a refresh that
     * finished after an account change would overwrite the new account's
     * tokens with the old account's.
     */
    @ColumnInfo(name = "orbit_epoch", defaultValue = "0") val orbitEpoch: Long = 0,
    /**
     * How far through the liseur-sync op log this device has reconciled.
     *
     * The only irreplaceable sync state: advance it in the same
     * transaction that writes the page it covers, never before.
     */
    @ColumnInfo(name = "sync_cursor_seq", defaultValue = "0") val syncCursorSeq: Long = 0,
    /**
     * How far through the liseur-sync annotation feed this device has
     * reconciled.
     *
     * A second counter, never shared with [syncCursorSeq]: annotations
     * are a state feed on their own sequence, and mixing the two would
     * have one skip the other's records. Advanced under the same rule —
     * in the transaction that writes the page it covers, never before.
     */
    @ColumnInfo(name = "annotation_cursor_seq", defaultValue = "0")
    val annotationCursorSeq: Long = 0,
    /**
     * How far through the liseur-sync vocabulary feed this device has
     * reconciled. Independent of [syncCursorSeq] and [annotationCursorSeq],
     * advanced in the same transaction that writes the page it covers.
     */
    @ColumnInfo(name = "vocabulary_cursor_seq", defaultValue = "0")
    val vocabularyCursorSeq: Long = 0,

    /**
     * The size of a Gutenberg starter shelf connected by an older
     * version. Startup reads it to turn such a connection into a saved
     * browse catalog, and a refresh that runs before then still skips
     * removing books the capped walk did not reach. Nothing writes it
     * any more; the column stays so the schema does not change.
     */
    @ColumnInfo(name = "shelf_limit") val shelfLimit: Int? = null,
) {
    /** The Kobo sync token in the clear, or null if there is none to read. */
    @get:Ignore
    val koboToken: String? get() = koboTokenCipher?.let(CredentialCipher::decrypt)

    /**
     * The device id liseur-sync stamped this phone's ops and sessions
     * with; null for every other kind.
     *
     * [accountId] doubles as that for liseur-sync — the column predates
     * the stable [liseurAccountId] — and it is worth asking for by its
     * real name, because it is offered back to the server on reconnect
     * so the phone stays the same device in the op log.
     */
    @get:Ignore
    val liseurDeviceId: String?
        get() = accountId.takeIf { kind == ServerKind.LISEUR_SYNC }

    @get:Ignore
    val needsLiseurSyncPairing: Boolean
        get() = kind == ServerKind.LISEUR_SYNC && liseurDeviceId == null && liseurTokenCipher == null

    /**
     * How to sign a request to this server, or null when the secret
     * cannot be read back — a database restored onto another phone
     * arrives with ciphertext this Keystore cannot open.
     */
    @get:Ignore
    val credentials: RemoteCredentials?
        get() = when (kind) {
            ServerKind.CALIBRE ->
                passwordCipher?.let(CredentialCipher::decrypt)
                    ?.let { RemoteCredentials.Basic(username.orEmpty(), it) }

            ServerKind.KOMGA ->
                apiKeyCipher?.let(CredentialCipher::decrypt)?.let(RemoteCredentials::ApiKey)

            ServerKind.LISEUR_SYNC ->
                liseurTokenCipher?.let(CredentialCipher::decrypt)?.let(RemoteCredentials::Bearer)

            // A BookOrbit account signs with an access token that
            // expires in minutes. The token actually sent is chosen by
            // `BookOrbitSession`, which can renew it; what this getter
            // answers is "can this account still be reached at all",
            // which is what the generic paths ask. The refresh token is
            // never handed out as a bearer: it is a credential for
            // minting one, not one to spend.
            ServerKind.BOOKORBIT -> when {
                orbitAccessCipher != null ->
                    CredentialCipher.decrypt(orbitAccessCipher)?.let(RemoteCredentials::Bearer)

                orbitRefreshCipher != null ->
                    CredentialCipher.decrypt(orbitRefreshCipher)?.let { RemoteCredentials.Deferred }

                else -> null
            }

            // A Custom catalog is often open to anyone, so "no
            // credential needed" has to be sayable. It is a stored
            // username with no stored password that means anonymous,
            // never a password that failed to decrypt: a null cipher
            // where one was written is an account that is lost, and
            // reading it as anonymous would send unsigned requests for
            // ever instead of asking for the password again.
            ServerKind.CUSTOM ->
                if (passwordCipher == null) {
                    RemoteCredentials.Anonymous
                } else {
                    CredentialCipher.decrypt(passwordCipher)
                        ?.let { RemoteCredentials.Basic(username.orEmpty(), it) }
                }
        }

    /**
     * True once positions can be exchanged with this server.
     *
     * calibre-web needs a Kobo token first, and getting one can fail
     * without the account being any less usable for reading. Komga and
     * liseur-sync sync over the same API they do everything else with,
     * so there is nothing extra to obtain.
     *
     * A Custom OPDS catalog has no position API of its own. Its optional
     * KOReader sync partner is handled separately.
     */
    @get:Ignore
    val canSync: Boolean
        get() = when (kind) {
            ServerKind.CALIBRE -> koboTokenCipher != null
            ServerKind.KOMGA, ServerKind.LISEUR_SYNC -> true
            ServerKind.CUSTOM -> false
            ServerKind.BOOKORBIT ->
                com.chmouel.liseur.data.bookorbit.BookOrbitPositionSync.AUTOMATIC_SYNC_ENABLED &&
                    (orbitAccessCipher != null || orbitRefreshCipher != null)
        }

    /**
     * Who this account is, for stamping reading positions with.
     *
     * Reading state is per-user on both servers, so the same server
     * signed into as two people is two separate worlds. Anything derived
     * from a server is tagged with this, and a tag from someone else is
     * never treated as our own.
     *
     * The calibre-web spelling is fixed: it is already written into
     * every `owner_account` on every phone that has synced, and changing
     * it would make everyone's own reading look like a stranger's.
     */
    @get:Ignore
    val accountKey: String
        get() = when (kind) {
            ServerKind.CALIBRE -> "$baseUrl|$username|${userId ?: -1}"
            ServerKind.KOMGA -> "$baseUrl|$username|${accountId ?: "-1"}"
            // The liseur-sync spelling is the one the old sync-only
            // account already wrote into `sync_peer_state` and
            // `work_alias`, and the migration carries it across: the
            // token's device id when known, the login when not. The
            // stable account id outranks both once the server reports
            // it, so a rotated token no longer reads as a new account.
            ServerKind.LISEUR_SYNC ->
                "liseursync|$baseUrl|${liseurAccountId ?: accountId ?: username}"
            // BookOrbit's own user id is stable across a password change
            // and a token rotation, so it names the account; a username
            // can be edited. A row from before the id was reported falls
            // back to the login, which is the best it can do.
            ServerKind.BOOKORBIT ->
                "bookorbit|$baseUrl|${accountId ?: username}"
            // The catalog is what a Custom account *is*, so it is what
            // identifies one. Two logins to one OPDS server are two
            // shelves; the same login to two servers likewise. A
            // catalog-less Custom falls back to its base URL, which is
            // then the sync address, and is the only account it can be.
            // Slash-canonical, because `RemoteUrl.sameAddress` calls
            // the two spellings one catalog and `OpdsScope.fingerprint`
            // already names its books as if they were. A key that
            // disagreed would move when the address was merely
            // corrected, stranding what was filed under it and
            // stopping downloads already in flight.
            ServerKind.CUSTOM ->
                "custom|${RemoteUrl.withoutTrailingSlash(catalogUrl ?: baseUrl)}|" +
                    username.orEmpty()
        }

    /**
     * Whether a key written down earlier still names this account.
     *
     * Normally the key itself and nothing else. A Custom catalog also
     * answers to the spelling it had before [accountKey] became
     * slash-canonical: work queued under the old one — a bulk download
     * running across the upgrade — would otherwise read as somebody
     * else's account and stop the batch on a server that never changed.
     */
    fun answersTo(key: String): Boolean = when {
        key == accountKey -> true
        kind != ServerKind.CUSTOM -> false
        else -> key == "custom|${catalogUrl ?: baseUrl}|${username.orEmpty()}"
    }

    companion object {
        const val SINGLE_ID = 1L

        /** Wraps a freshly fetched secret for storage. */
        fun seal(secret: String?): String? = secret?.let(CredentialCipher::encrypt)
    }
}

@Dao
interface RemoteServerDao {
    @Query("SELECT * FROM remote_server WHERE id = :id")
    fun observe(id: Long = RemoteServer.SINGLE_ID): Flow<RemoteServer?>

    @Query("SELECT * FROM remote_server WHERE id = :id")
    suspend fun get(id: Long = RemoteServer.SINGLE_ID): RemoteServer?

    @Query("UPDATE remote_server SET preferred_format = :key WHERE id = :id")
    suspend fun setPreferredFormat(id: Long, key: String?)

    @Query("SELECT * FROM remote_server WHERE id != 1 ORDER BY id")
    fun observeBrowseServers(): Flow<List<RemoteServer>>

    @Query("SELECT * FROM remote_server WHERE id != 1 ORDER BY id")
    suspend fun browseServers(): List<RemoteServer>

    // Book URLs carry the id they were saved under (browse:<id>:…) even
    // after the book moves to another connection, so those ids stay taken.
    @Query(
        "SELECT COALESCE(MAX(id), 1) + 1 FROM (SELECT id FROM remote_server " +
            "UNION SELECT browse_server_id AS id FROM books WHERE browse_server_id IS NOT NULL " +
            "UNION SELECT CAST(substr(url, 8, instr(substr(url, 8), ':') - 1) AS INTEGER) AS id " +
            "FROM books WHERE url LIKE 'browse:%')",
    )
    suspend fun nextBrowseId(): Long

    @Upsert
    suspend fun upsert(server: RemoteServer)

    @Query("UPDATE remote_server SET kobo_token = :cipher WHERE id = :id")
    suspend fun setKoboTokenCipher(cipher: String?, id: Long = RemoteServer.SINGLE_ID)

    /**
     * Marks how far a run got, touching nothing else.
     *
     * Writing the whole row back would carry with it the copy of the
     * credentials the run started with, which is how a password changed
     * in the meantime gets quietly replaced by the old one.
     */
    @Query("UPDATE remote_server SET catalog_synced_at = :at, catalog_cursor = :cursor, catalog_local_digest = :digest WHERE id = 1")
    suspend fun finishCatalog(at: Long, cursor: String?, digest: String?)

    @Query("UPDATE remote_server SET position_synced_at = :at WHERE id = :id")
    suspend fun setPositionSyncedAt(at: Long, id: Long = RemoteServer.SINGLE_ID)

    @Query("UPDATE remote_server SET sync_token = :token WHERE id = :id")
    suspend fun setSyncToken(token: String?, id: Long = RemoteServer.SINGLE_ID)

    @Query("UPDATE remote_server SET can_download = :allowed WHERE id = :id")
    suspend fun setCanDownload(allowed: Boolean, id: Long = RemoteServer.SINGLE_ID)

    @Query("UPDATE remote_server SET can_upload = :allowed WHERE id = :id")
    suspend fun setCanUpload(allowed: Boolean, id: Long = RemoteServer.SINGLE_ID)

    /**
     * Records what the server actually said about statistics — but only
     * if [tokenCipher] is still the token the row holds.
     *
     * The column is written at connect from the token's scopes and
     * corrected here from the answers: an account paired before the
     * column existed starts pessimistic, and the first summary that
     * arrives is proof enough that the token may ask (ADR-0021). The
     * permission belongs to the token, not the account — [RemoteServer.accountKey]
     * deliberately survives a token rotation, so it cannot be what
     * guards this write. Folding the check into the `WHERE` clause makes
     * the read-then-write one atomic statement: a reconnect that swaps
     * in a new token between a request going out and its answer coming
     * back leaves this a no-op, rather than a late answer for the old
     * token overwriting the new one's permission. The row count returned
     * says whether it landed.
     */
    @Query(
        "UPDATE remote_server SET can_read_insights = :allowed " +
            "WHERE id = :id AND liseur_token_cipher = :tokenCipher",
    )
    suspend fun setCanReadInsights(
        allowed: Boolean,
        tokenCipher: String?,
        id: Long = RemoteServer.SINGLE_ID,
    ): Int

    /**
     * Moves the liseur-sync cursor, touching nothing else.
     *
     * The cursor only ever advances alongside the page it covers, inside
     * the caller's transaction; a bare row write would risk carrying a
     * stale copy of the credentials over a freshly stored one.
     */
    @Query("UPDATE remote_server SET sync_cursor_seq = :seq WHERE id = :id")
    suspend fun setSyncCursor(seq: Long, id: Long = RemoteServer.SINGLE_ID)

    /**
     * Moves a BookOrbit session on, but only if it is still the one the
     * caller was working with.
     *
     * A refresh rotates the refresh token, so two refreshes that overlap
     * cannot both be right. [expected] is the refresh cipher the caller
     * read before it started, and [epoch] is the published connection it
     * belongs to; a zero row count means a switch, a reconnect or another
     * refresh got there first, and the caller must drop its answer rather
     * than write it back over the newer session. The row count is the
     * whole point, which is why this returns one instead of being a bare
     * `UPDATE`.
     */
    @Query(
        "UPDATE remote_server SET orbit_access_cipher = :access, " +
            "orbit_refresh_cipher = :refresh, orbit_access_expires = :expires, " +
            "orbit_session_id = :session " +
            "WHERE id = :id AND kind = 'BOOKORBIT' AND orbit_epoch = :epoch " +
            "AND orbit_refresh_cipher = :expected",
    )
    suspend fun rotateOrbitTokens(
        access: String?,
        refresh: String?,
        expires: Long,
        session: Int?,
        epoch: Long,
        expected: String?,
        id: Long = RemoteServer.SINGLE_ID,
    ): Int

    /** Records which published connection the stored tokens belong to. */
    @Query("UPDATE remote_server SET orbit_epoch = :epoch WHERE id = :id")
    suspend fun setOrbitEpoch(epoch: Long, id: Long = RemoteServer.SINGLE_ID)

    /** Moves the annotation cursor, under the same rule as [setSyncCursor]. */
    @Query("UPDATE remote_server SET annotation_cursor_seq = :seq WHERE id = :id")
    suspend fun setAnnotationCursor(seq: Long, id: Long = RemoteServer.SINGLE_ID)

    /** Moves the vocabulary cursor, under the same rule as [setSyncCursor]. */
    @Query("UPDATE remote_server SET vocabulary_cursor_seq = :seq WHERE id = :id")
    suspend fun setVocabularyCursor(seq: Long, id: Long = RemoteServer.SINGLE_ID)

    @Query("DELETE FROM remote_server WHERE id = :id")
    suspend fun delete(id: Long = RemoteServer.SINGLE_ID)
}
