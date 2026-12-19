package com.chmouel.liseur.data.remote

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.chmouel.liseur.audiobook.AudioStorage
import com.chmouel.liseur.data.calibre.CredentialCipher
import com.chmouel.liseur.data.db.AnnotationSync
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookOrbitBinding
import com.chmouel.liseur.data.db.BookOrbitBindingState
import com.chmouel.liseur.data.db.KosyncPeer
import com.chmouel.liseur.data.db.LiseurDatabase
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.db.RemoteServerDao
import com.chmouel.liseur.data.db.RemoteStatsDay
import com.chmouel.liseur.data.db.UploadRefusal
import com.chmouel.liseur.data.db.SessionRefusal
import com.chmouel.liseur.data.db.WorkAlias
import com.chmouel.liseur.data.kosync.KosyncAccountRepository
import com.chmouel.liseur.data.kosync.KosyncCredentials
import com.chmouel.liseur.data.library.BookRemoval
import com.chmouel.liseur.domain.FinishedOverride
import com.chmouel.liseur.domain.ReadingStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator

/**
 * Handing out the account's credentials to callers that cannot suspend.
 *
 * This is the path Coil's cover requests take. It went wrong once
 * already: the answer was cached as a side effect of an unrelated call,
 * so when the catalog and the download worker stopped making that call
 * every Komga cover started coming back unauthenticated. The first test
 * here is that regression, and most of the rest are about the cache not
 * outliving what it describes.
 */
@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class RemoteAccountRepositoryTest {

    private lateinit var db: LiseurDatabase
    private lateinit var account: RemoteAccountRepository

    @Before
    fun open() {
        // Robolectric has no Android Keystore, and how the key was
        // stored is not what these tests are about.
        CredentialCipher.keyForTesting =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        db = Room.inMemoryDatabaseBuilder(context, LiseurDatabase::class.java).build()
        account = repository(db.remoteServerDao())
    }

    @After
    fun close() {
        db.close()
        CredentialCipher.keyForTesting = null
    }

    @Test
    fun `a komga cover is signed without anything having asked for the account first`() = runTest {
        connectKomga()

        // Deliberately not calling credentials() or current() beforehand.
        // That is the whole regression: covers must not depend on some
        // other part of the app having warmed a cache.
        val credentials = account.credentialsForUrl("$BASE/api/v1/books/1/thumbnail")

        assertEquals(RemoteCredentials.ApiKey(KEY), credentials)
    }

    @Test
    fun `another server is never handed the key`() = runTest {
        connectKomga()

        assertNull(account.credentialsForUrl("https://books.example.evil.test/api/v1/books/1"))
        assertNull(account.credentialsForUrl("http://books.example/api/v1/books/1"))
        assertNull(account.credentialsForUrl("https://books.example:8443/api/v1/books/1"))
    }

    @Test
    fun `disconnecting stops the credentials immediately`() = runTest {
        connectKomga()
        assertTrue(account.credentialsForUrl("$BASE/cover") != null)

        account.disconnect()

        assertNull(account.credentialsForUrl("$BASE/cover"))
    }

    @Test
    fun `disconnecting retires the choice a retained book still owed`() = runTest {
        connectKomga()
        val bookUrl = "$BASE/book.epub"
        db.bookDao().upsert(
            Book(
                url = bookUrl, title = "Downloaded", author = null, coverPath = null,
                source = null, addedAt = 1, lastOpenedAt = null,
                localUri = "file:///downloaded.epub",
            ),
        )
        val progress = db.readingProgressDao()
        progress.recordLocal(
            bookUrl = bookUrl,
            locatorJson = """{"at":0.4}""",
            progression = 0.4,
            readingSecondsPerPosition = null,
            readingPaceSamples = null,
            readingPaceElapsedMs = null,
            readingPaceEvidence = null,
            status = ReadingStatus.READING.wireName,
            updatedAt = 1_000,
        )
        progress.setFinishedOverride(
            bookUrl,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            2_000,
        )
        assertEquals(1L, progress.get(bookUrl)!!.statusRevision)

        account.disconnect()

        val kept = progress.get(bookUrl)!!
        assertEquals(FinishedOverride.FINISHED, kept.override)
        // The revision names the op ids already sent, so it only moves
        // forward: the debt is retired beside it instead.
        assertEquals(1L, kept.statusRevision)
        assertEquals(1L, kept.statusRetiredRevision)
        assertTrue(kept.statusRetired)
    }

    @Test
    fun `forgetting an unreadable account also retires what a book owed it`() = runTest {
        // The row that triggers retirement on a reconnect is gone here
        // too, so the same debt has to be retired in the same breath.
        connectKomga()
        val bookUrl = "$BASE/book.epub"
        val progress = db.readingProgressDao()
        progress.recordLocal(
            bookUrl = bookUrl,
            locatorJson = """{"at":0.4}""",
            progression = 0.4,
            readingSecondsPerPosition = null,
            readingPaceSamples = null,
            readingPaceElapsedMs = null,
            readingPaceEvidence = null,
            status = ReadingStatus.READING.wireName,
            updatedAt = 1_000,
        )
        progress.setFinishedOverride(
            bookUrl,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            2_000,
        )
        // The secret cannot be read any more, which is what makes this
        // path refuse to sign anything in.
        CredentialCipher.keyForTesting =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertTrue(account.forgetUnreadableAccount())

        val kept = progress.get(bookUrl)!!
        assertEquals(FinishedOverride.FINISHED, kept.override)
        assertEquals(1L, kept.statusRevision)
        assertTrue(kept.statusRetired)
    }

    @Test
    fun `a choice made after disconnecting is owed to the next account`() = runTest {
        connectKomga()
        val bookUrl = "$BASE/book.epub"
        val progress = db.readingProgressDao()
        progress.recordLocal(
            bookUrl = bookUrl,
            locatorJson = """{"at":0.4}""",
            progression = 0.4,
            readingSecondsPerPosition = null,
            readingPaceSamples = null,
            readingPaceElapsedMs = null,
            readingPaceEvidence = null,
            status = ReadingStatus.READING.wireName,
            updatedAt = 1_000,
        )
        progress.setFinishedOverride(
            bookUrl,
            FinishedOverride.FINISHED.ordinal,
            ReadingStatus.FINISHED.wireName,
            0.4,
            2_000,
        )
        account.disconnect()

        progress.setFinishedOverride(
            bookUrl,
            FinishedOverride.UNREAD.ordinal,
            ReadingStatus.READY_TO_READ.wireName,
            0.0,
            3_000,
        )

        val row = progress.get(bookUrl)!!
        assertEquals(FinishedOverride.UNREAD, row.override)
        assertEquals(2L, row.statusRevision)
        assertFalse(row.statusRetired)
    }

    @Test
    fun `signing in as someone else stops handing out the old key`() = runTest {
        connectKomga()
        assertEquals(RemoteCredentials.ApiKey(KEY), account.credentialsForUrl("$BASE/cover"))

        account.connectKomga(BASE, "a-rotated-key")

        assertEquals(
            RemoteCredentials.ApiKey("a-rotated-key"),
            account.credentialsForUrl("$BASE/cover"),
        )
    }

    @Test
    fun `an account whose secret cannot be read is not signed with`() = runTest {
        connectKomga()
        CredentialCipher.keyForTesting =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        assertTrue(account.forgetUnreadableAccount())

        assertNull(account.credentialsForUrl("$BASE/cover"))
        assertNull(db.remoteServerDao().get())
    }

    @Test
    fun `a burst of covers reads the account once`() = runTest {
        val counting = CountingDao(db.remoteServerDao())
        val repository = repository(counting)
        connectKomga(repository)
        counting.reads = 0

        withContext(Dispatchers.IO) {
            List(8) { async { repository.credentialsForUrl("$BASE/cover") } }.map { it.await() }
        }.forEach { assertEquals(RemoteCredentials.ApiKey(KEY), it) }

        assertEquals(1, counting.reads)
    }

    @Test
    fun `a read straddling a disconnect does not publish what it read`() = runTest {
        val blocking = BlockingDao(db.remoteServerDao())
        val repository = repository(blocking)
        connectKomga(repository)

        // Hold the very next read inside the DAO, disconnect underneath
        // it, then let it finish. What it loaded describes an account
        // that no longer exists, so it must not become the answer.
        blocking.holdNextRead()
        val reading = async(Dispatchers.IO) { repository.credentialsForUrl("$BASE/cover") }
        blocking.reachedRead.await()
        repository.disconnect()
        blocking.release()

        assertNull(reading.await())
        assertNull(repository.credentialsForUrl("$BASE/cover"))
    }

    private suspend fun connectKomga(
        repository: RemoteAccountRepository = account,
        key: String = KEY,
    ) {
        val result = repository.connectKomga(BASE, key)
        assertTrue("expected the fake setup to succeed, got $result", result is SetupResult.Success)
    }

    /**
     * A capability refresh is not a different account.
     *
     * BookOrbit signs a refresh with the session it already has, so the
     * credential it offers is not a password and the "username" the
     * account repository derives from it is the display name rather than
     * the login. Read as a stranger, that would retire the account on
     * every refresh: the reading agreements, the file bindings and the
     * epoch would all be thrown away by a reader who did nothing but
     * keep using the app.
     */
    @Test
    fun `a bookorbit capability refresh keeps the account`() = runTest {
        val repository = repositoryUsing(db.remoteServerDao(), BookOrbitSetup())
        val connected = repository.connectBookOrbit(BASE, "reader", "hunter2")
        assertTrue("expected the fake setup to succeed, got $connected", connected is SetupResult.Success)
        val first = repository.current()!!
        assertEquals("reader", first.username)
        val traversal = com.chmouel.liseur.data.db.BookOrbitPositionTraversal(
            first.accountKey, first.orbitEpoch, first.baseUrl, afterUrl = "book",
        )
        db.bookOrbitPositionTraversalDao().write(traversal)
        db.remoteServerDao().setPreferredFormat(first.id, "application/epub+zip|advanced epub")

        repository.refreshCapabilities()

        val second = repository.current()!!
        assertEquals(first.addedAt, second.addedAt)
        assertEquals("application/epub+zip|advanced epub", second.preferredFormat)
        assertEquals("7", second.accountId)
        assertEquals(first.orbitEpoch, second.orbitEpoch)
        // The session survives: a refresh that said nothing about tokens
        // must not blank the ones the account is using.
        assertEquals("access-one", second.orbitAccessCipher?.let(CredentialCipher::decrypt))
        assertEquals("refresh-one", second.orbitRefreshCipher?.let(CredentialCipher::decrypt))
        assertEquals(traversal, db.bookOrbitPositionTraversalDao().get(first.accountKey))

        repository.connectBookOrbit(BASE, "reader", "hunter2")
        assertNull(db.bookOrbitPositionTraversalDao().get(first.accountKey))
    }

    @Test
    fun `a downloaded book keeps its bookorbit file binding across disconnect`() = runTest {
        val repository = repositoryUsing(db.remoteServerDao(), BookOrbitSetup())
        repository.connectBookOrbit(BASE, "reader", "hunter2")
        val server = repository.current()!!
        val bookUrl = ServerKind.BOOKORBIT.remoteUrl("bo_scope_113")
        db.bookOrbitBindingDao().write(
            BookOrbitBinding(
                accountKey = server.accountKey,
                bookUrl = bookUrl,
                bookId = 113,
                fileId = 352,
                fileFormat = "epub",
                fileSize = 100,
                fileName = "book.epub",
                state = BookOrbitBindingState.DOWNLOADED.name,
                updatedAt = 1,
            ),
        )
        db.bookDao().upsert(
            Book(
                url = bookUrl,
                title = "Downloaded",
                author = null,
                coverPath = null,
                source = null,
                addedAt = 1,
                lastOpenedAt = null,
                localUri = "file:///downloaded.epub",
                remoteUuid = "bo_scope_113",
            ),
        )

        db.bookOrbitCfiDao().write(
            com.chmouel.liseur.data.db.BookOrbitCfiRecord(
                server.accountKey, bookUrl, 113, 352, 0, "epubcfi(/6/2)",
            ),
        )
        db.bookOrbitPositionTraversalDao().write(
            com.chmouel.liseur.data.db.BookOrbitPositionTraversal(
                server.accountKey, server.orbitEpoch, server.baseUrl,
            ),
        )
        db.bookOrbitPositionTraversalDao().capture(server.accountKey)
        repository.disconnect()

        assertEquals(352L, db.bookOrbitBindingDao().get(server.accountKey, bookUrl)?.fileId)
        assertNull(db.bookOrbitCfiDao().get(server.accountKey, bookUrl))
        assertNull(db.bookOrbitPositionTraversalDao().get(server.accountKey))
        assertTrue(db.bookOrbitPositionTraversalDao().page(server.accountKey, null, 20).isEmpty())
    }

    @Test
    fun `an uploaded book is linked again when the same bookorbit account reconnects`() = runTest {
        val replaced = "file:///local/four.epub"
        val repository = repositoryUsing(db.remoteServerDao(), BookOrbitSetup()) { url, sha256 ->
            url != replaced && sha256 == "a".repeat(64)
        }
        repository.connectBookOrbit(BASE, "reader", "hunter2")
        val server = repository.current()!!
        val remoteUuid = com.chmouel.liseur.data.bookorbit.BookOrbitScope
            .remoteId(server.baseUrl, server.accountId!!, 113)
        suspend fun uploaded(url: String, bookId: Long, linked: String?) {
            db.bookOrbitBindingDao().write(
                BookOrbitBinding(
                    accountKey = server.accountKey, bookUrl = url, bookId = bookId, fileId = 352,
                    fileFormat = "epub", fileSize = 100, fileName = null,
                    state = BookOrbitBindingState.DOWNLOADED.name, updatedAt = 1,
                    localSha256 = "a".repeat(64),
                ),
            )
            db.bookDao().upsert(
                Book(
                    url = url, title = url, author = null, coverPath = null, source = null,
                    addedAt = 1, lastOpenedAt = null, localUri = url, remoteUuid = linked,
                ),
            )
        }
        uploaded("file:///local/one.epub", 113, remoteUuid)
        // Two local copies bound to one server book: neither is chosen.
        uploaded("file:///local/two.epub", 114, null)
        uploaded("file:///local/three.epub", 114, null)
        // Replaced while disconnected: its bytes are not the ones sent.
        uploaded(replaced, 115, null)

        repository.disconnect()
        assertNull(db.bookDao().getByUrl("file:///local/one.epub")!!.remoteUuid)
        repository.connectBookOrbit(BASE, "reader", "hunter2")

        val relinked = db.bookDao().getByUrl("file:///local/one.epub")!!
        assertEquals(remoteUuid, relinked.remoteUuid)
        assertEquals("/api/v1/books/files/352/download", relinked.downloadHref)
        assertNull(db.bookDao().getByUrl("file:///local/two.epub")!!.remoteUuid)
        assertNull(db.bookDao().getByUrl("file:///local/three.epub")!!.remoteUuid)
        assertNull(db.bookDao().getByUrl(replaced)!!.remoteUuid)
    }

    @Test
    fun `restoring the same bookorbit account from a backup links its uploads again`() = runTest {
        val repository = repositoryUsing(db.remoteServerDao(), BookOrbitSetup()) { _, sha256 ->
            sha256 == "a".repeat(64)
        }
        repository.connectBookOrbit(BASE, "reader", "hunter2")
        val server = repository.current()!!
        val remoteUuid = com.chmouel.liseur.data.bookorbit.BookOrbitScope
            .remoteId(server.baseUrl, server.accountId!!, 113)
        val url = "file:///local/one.epub"
        db.bookOrbitBindingDao().write(
            BookOrbitBinding(
                accountKey = server.accountKey, bookUrl = url, bookId = 113, fileId = 352,
                fileFormat = "epub", fileSize = 100, fileName = null,
                state = BookOrbitBindingState.DOWNLOADED.name, updatedAt = 1,
                localSha256 = "a".repeat(64),
            ),
        )
        db.bookDao().upsert(
            Book(
                url = url, title = url, author = null, coverPath = null, source = null,
                addedAt = 1, lastOpenedAt = null, localUri = url, remoteUuid = remoteUuid,
            ),
        )

        repository.restoreBackup(server)

        assertEquals(remoteUuid, db.bookDao().getByUrl(url)!!.remoteUuid)
    }

    /** A BookOrbit server that answers capability refreshes in its own shape. */
    private class BookOrbitSetup : ServerSetup {
        override suspend fun connect(
            rawUrl: String,
            credentials: RemoteCredentials,
            allowHttp: Boolean,
        ): SetupResult = SetupResult.Success(
            ServerCapabilities(
                baseUrl = rawUrl,
                canDownload = true,
                accountId = "7",
                // What `/auth/me` reports, and not the login that was
                // typed at first connect.
                displayName = "A Reader",
                orbitAccessToken = "access-one",
                orbitRefreshToken = "refresh-one",
                orbitAccessExpiresAt = 9_999_999_999L,
                orbitSessionId = 5,
            ),
        )

        override suspend fun reconnect(
            rawUrl: String,
            credentials: RemoteCredentials,
            allowHttp: Boolean,
            prior: PriorConnection,
        ): SetupResult = SetupResult.Success(
            ServerCapabilities(
                baseUrl = rawUrl,
                canDownload = true,
                accountId = "7",
                displayName = "A Reader",
                // No new tokens: this is a permission re-read.
            ),
        )
    }

    @Test
    fun `refreshing an https account does not authorise a plain http retry`() = runTest {
        // A refresh runs unattended, so it cannot be the thing that
        // decides to send the password in the clear. Every kind here
        // signs its requests with a stored secret and every setup client
        // will fall back to http when told it may, so an https server
        // that is merely down for the afternoon would leak it.
        val watching = RecordsAllowHttp()
        val repository = repositoryUsing(db.remoteServerDao(), watching)
        repository.connectCalibre(BASE, "reader", "secret")

        repository.refreshCapabilities()

        assertEquals(listOf(false, false), watching.allowed)
    }

    @Test
    fun `refreshing an http account still allows plain http`() = runTest {
        // The other half: an account stored as http:// has already been
        // agreed to, and refusing it here would break every refresh on a
        // home server that has no certificate.
        val watching = RecordsAllowHttp()
        val repository = repositoryUsing(db.remoteServerDao(), watching)
        repository.connectCalibre("http://books.example", "reader", "secret", allowHttp = true)

        repository.refreshCapabilities()

        assertEquals(listOf(true, true), watching.allowed)
    }

    /** Remembers what each connect was allowed to do. */
    private class RecordsAllowHttp : ServerSetup {
        val allowed = mutableListOf<Boolean>()

        override suspend fun connect(
            rawUrl: String,
            credentials: RemoteCredentials,
            allowHttp: Boolean,
        ): SetupResult {
            allowed += allowHttp
            return SetupResult.Success(
                ServerCapabilities(
                    baseUrl = rawUrl,
                    canDownload = true,
                    accountId = "user-1",
                    displayName = "reader",
                ),
            )
        }
    }

    private fun repository(dao: RemoteServerDao) = repositoryUsing(dao, AlwaysConnects)

    private fun repositoryUsing(
        dao: RemoteServerDao,
        setup: ServerSetup,
        uploadStillHeld: (suspend (String, String) -> Boolean)? = null,
    ) = RemoteAccountRepository(
        dao = dao,
        bookDao = db.bookDao(),
        progressDao = db.readingProgressDao(),
        bookRemoval = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        ),
        seriesExtraDao = db.seriesExtraDao(),
        peerStateDao = db.syncPeerStateDao(),
        bookOrbitBindingDao = db.bookOrbitBindingDao(),
        uploadStillHeld = uploadStillHeld,
        bookOrbitCfiDao = db.bookOrbitCfiDao(),
        bookOrbitPositionTraversalDao = db.bookOrbitPositionTraversalDao(),
        kosync = { kosync() },
        setups = mapOf(
            ServerKind.CALIBRE to setup,
            ServerKind.KOMGA to setup,
            ServerKind.BOOKORBIT to setup,
            ServerKind.CUSTOM to setup,
        ),
    )

    private fun kosync() = KosyncAccountRepository(
        dao = db.kosyncPeerDao(),
        peerStateDao = db.syncPeerStateDao(),
    )

    private suspend fun pairKosync() {
        db.kosyncPeerDao().upsert(
            KosyncPeer(
                baseUrl = "https://books.example/api/koreader",
                username = "ada",
                keyCipher = KosyncPeer.seal(KosyncCredentials.keyFor("pw")),
                addedAt = 0L,
            ),
        )
    }

    /**
     * The pairing belongs to the server it was made next to. Connecting
     * one that carries positions itself would otherwise leave it running
     * out of sight, against a library it knows nothing about.
     */
    @Test
    fun `connecting a server that cannot host the pairing puts it down`() = runTest {
        connectCustomCatalog()
        pairKosync()

        connectKomga()

        assertNull(db.kosyncPeerDao().get())
    }

    /**
     * Only once a connection has landed. An attempt that fails leaves
     * the old server standing, and taking the pairing with it would
     * strand a working Custom setup on a typo.
     */
    @Test
    fun `a failed connection leaves the pairing alone`() = runTest {
        connectCustomCatalog()
        pairKosync()

        val refusing = repositoryUsing(db.remoteServerDao(), NeverConnects)
        val result = refusing.connectKomga(BASE, KEY)

        assertTrue(result is SetupResult.Failure)
        assertEquals("ada", db.kosyncPeerDao().get()?.username)
        assertEquals(ServerKind.CUSTOM, db.remoteServerDao().get()?.kind)
    }

    @Test
    fun `reconnecting custom without editing sync keeps the pairing`() = runTest {
        connectCustomCatalog()
        pairKosync()

        connectCustomCatalog()

        assertEquals("ada", db.kosyncPeerDao().get()?.username)
    }

    private suspend fun connectCustomCatalog() {
        val result = account.connectCustom(
            catalogUrl = BASE,
            username = "",
            password = "",
            kosyncUrl = "",
            kosyncUsername = "",
            kosyncPassword = "",
            speaksForKosync = false,
        )
        assertTrue("expected the fake setup to succeed, got $result", result.connected)
    }

    /** A server that refuses, so a connection can be seen not to land. */
    private object NeverConnects : ServerSetup {
        override suspend fun connect(
            rawUrl: String,
            credentials: RemoteCredentials,
            allowHttp: Boolean,
        ): SetupResult = SetupResult.Failure(SetupFailure.BadCredentials)
    }

    /** A server that is always there, so the tests are about the account. */
    private object AlwaysConnects : ServerSetup {
        override suspend fun connect(
            rawUrl: String,
            credentials: RemoteCredentials,
            allowHttp: Boolean,
        ): SetupResult = SetupResult.Success(
            ServerCapabilities(
                baseUrl = rawUrl,
                canDownload = true,
                accountId = "user-1",
                displayName = "reader",
            ),
        )
    }

    /**
     * A liseur-sync setup whose answers are scripted: each connect mints
     * a fresh device id (as a real token rotation does) but keeps the
     * account id it was given.
     */
    private class RotatingLiseurSync(private val accountId: String) : ServerSetup {
        var mints = 0

        override suspend fun connect(
            rawUrl: String,
            credentials: RemoteCredentials,
            allowHttp: Boolean,
        ): SetupResult = SetupResult.Success(
            ServerCapabilities(
                baseUrl = rawUrl,
                canDownload = true,
                accountId = "device-${++mints}",
                displayName = "reader",
                liseurToken = "token-$mints",
                liseurAccountId = accountId,
            ),
        )
    }

    @Test
    fun `a rotated liseur-sync token is a refresh, not a new account`() = runTest {
        val setup = RotatingLiseurSync(accountId = "acc-1")
        val repository = repository(db.remoteServerDao(), setup)
        repository.connectLiseurSyncToken(BASE, "token-1")
        db.remoteServerDao().setSyncCursor(41)
        val addedAt = db.remoteServerDao().get()!!.addedAt

        // The credential is replaced, as after a revocation. The device
        // id changes; the account does not.
        repository.connectLiseurSyncToken(BASE, "token-2")

        val stored = db.remoteServerDao().get()!!
        assertEquals("device-2", stored.accountId)
        assertEquals(41, stored.syncCursorSeq)
        assertEquals(addedAt, stored.addedAt)
        assertEquals(
            RemoteCredentials.Bearer("token-2"),
            account.credentialsForUrl("$BASE/v1/libraries"),
        )
    }

    @Test
    fun `disconnect clears durable locator state for the liseur sync account`() = runTest {
        val repository = repository(db.remoteServerDao(), RotatingLiseurSync(accountId = "acc-1"))
        repository.connectLiseurSyncToken(BASE, "token-1")
        val peer = requireNotNull(db.remoteServerDao().get()).accountKey
        db.syncPeerStateDao().persistPending(
            bookUrl = "file:///book.epub",
            peerId = peer,
            progression = 0.8,
            status = "Reading",
            remoteUpdatedAt = 1_000,
            locatorJson = """{"href":"chapter","locations":{"liseurAnchor":1}}""",
            editionSha = "sha",
        )

        repository.disconnect()

        assertNull(db.syncPeerStateDao().get("file:///book.epub", peer))
    }

    @Test
    fun `a different account behind the same address still switches`() = runTest {
        val repository = repository(db.remoteServerDao(), RotatingLiseurSync(accountId = "acc-1"))
        repository.connectLiseurSyncToken(BASE, "token-1")
        db.remoteServerDao().setSyncCursor(41)

        val other = RemoteAccountRepository(
            dao = db.remoteServerDao(),
            bookDao = db.bookDao(),
            progressDao = db.readingProgressDao(),
            bookRemoval = BookRemoval(
                db.bookDao(),
                db.readingSessionDao(),
                db.syncPeerStateDao(),
                db.workIdentityDao(),
                db.readingProgressDao(),
                db.annotationDao(),
                db.annotationSyncDao(),
            ),
            seriesExtraDao = db.seriesExtraDao(),
            peerStateDao = db.syncPeerStateDao(),
            identityDao = db.workIdentityDao(),
            setups = mapOf(ServerKind.LISEUR_SYNC to RotatingLiseurSync(accountId = "acc-2")),
        )
        other.connectLiseurSyncToken(BASE, "token-x")

        // A genuinely different account starts at the beginning of its
        // own log.
        assertEquals(0, db.remoteServerDao().get()!!.syncCursorSeq)
    }

    /**
     * A liseur-sync server as it stood before and after it learnt to say
     * who the account is: the first connect reports only a device id, the
     * next ones add `account_id`. Reconnecting keeps the device id when
     * the repository offers it back, as a real server does.
     */
    private class UpgradingLiseurSync(private val keepsDevice: Boolean = true) : ServerSetup {
        var connects = 0
        var offered: String? = null

        override suspend fun connect(rawUrl: String, credentials: RemoteCredentials, allowHttp: Boolean) =
            answer(rawUrl, keep = null)

        override suspend fun reconnect(
            rawUrl: String,
            credentials: RemoteCredentials,
            allowHttp: Boolean,
            prior: PriorConnection,
        ): SetupResult {
            offered = prior.deviceId
            return answer(rawUrl, keep = prior.deviceId.takeIf { keepsDevice })
        }

        private fun answer(rawUrl: String, keep: String?): SetupResult {
            connects++
            return SetupResult.Success(
                ServerCapabilities(
                    baseUrl = rawUrl,
                    canDownload = true,
                    accountId = keep ?: "device-$connects",
                    displayName = "ada",
                    liseurToken = "token-$connects",
                    liseurAccountId = if (connects > 1) "acc-1" else null,
                ),
            )
        }
    }

    @Test
    fun `reconnecting offers the stored device id back to the same server`() = runTest {
        val setup = UpgradingLiseurSync()
        val repository = repository(db.remoteServerDao(), setup)
        repository.connectLiseurSync(BASE, "ada", "pw")

        repository.connectLiseurSync(BASE, "ada", "pw")

        assertEquals("device-1", setup.offered)
        assertEquals("device-1", db.remoteServerDao().get()!!.accountId)
    }

    @Test
    fun `the first server that names the account moves sync state to the new key`() = runTest {
        // Before the server reported account ids the key was spelled with
        // the device id. The upgrade must not read as an account switch,
        // and every table keyed by the old spelling has to follow.
        val setup = UpgradingLiseurSync()
        val repository = fullRepository(db.remoteServerDao(), setup)
        repository.connectLiseurSync(BASE, "ada", "pw")
        val oldKey = db.remoteServerDao().get()!!.accountKey
        assertEquals("liseursync|$BASE|device-1", oldKey)
        db.remoteServerDao().setSyncCursor(41)
        db.syncPeerStateDao().persistPending(
            bookUrl = "file:///book.epub", peerId = oldKey, progression = 0.8, status = "Reading",
            remoteUpdatedAt = 1_000, locatorJson = """{"href":"c"}""", editionSha = "sha",
        )
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = "file:///book.epub", peerId = oldKey, workId = "w-1",
                confidence = "high", resolvedAt = 1,
            ),
        )
        db.annotationSyncDao().upsert(
            AnnotationSync(
                id = "a-1", peerId = oldKey, bookId = "file:///book.epub", workId = "w-1",
                pendingKind = "write", pendingJson = """{"id":"a-1"}""",
            ),
        )
        val sessionId = db.readingSessionDao().insert(
            ReadingSession(
                bookUrl = "file:///book.epub", startedAt = 1, endedAt = 2,
                lastCheckpointAt = 2, durationMs = 1,
            ),
        )
        db.sessionRefusalDao().record(
            SessionRefusal(
                peerId = oldKey, sessionId = sessionId, wireSessionId = "s-7",
                code = "id_reused", refusedAt = 1,
            ),
        )
        db.readingProgressDao().markDirtyFor(listOf("file:///book.epub"), oldKey)
        db.sessionTransmissionDao().insert(
            com.chmouel.liseur.data.db.SessionTransmission(oldKey, sessionId, "device-1", """{"session_id":"s-7"}"""),
        )
        db.remoteStatsDao().upsertDays(listOf(RemoteStatsDay(oldKey, "2026-09-24", "UTC", 60_000)))
        // Whatever is under the new key is only a snapshot; it is replaced, and
        // it does not stop the rest of the account from moving.
        db.remoteStatsDao().upsertDays(listOf(RemoteStatsDay("liseursync|$BASE|acc-1", "2026-09-23", "UTC", 1)))

        repository.connectLiseurSync(BASE, "ada", "pw")

        val stored = db.remoteServerDao().get()!!
        val newKey = stored.accountKey
        assertEquals("liseursync|$BASE|acc-1", newKey)
        assertEquals(41, stored.syncCursorSeq)
        assertEquals(0.8, db.syncPeerStateDao().get("file:///book.epub", newKey)!!.pendingProgression)
        assertNull(db.syncPeerStateDao().get("file:///book.epub", oldKey))
        assertEquals("w-1", db.workIdentityDao().alias("file:///book.epub", newKey)!!.workId)
        assertEquals("""{"id":"a-1"}""", db.annotationSyncDao().get(newKey, "a-1")!!.pendingJson)
        assertEquals(0, db.annotationSyncDao().countForPeer(oldKey))
        // The sittings this server refused follow too, or it is offered
        // every one of them again under the new key.
        assertEquals(listOf("s-7"), db.sessionRefusalDao().forPeer(newKey).map { it.wireSessionId })
        assertEquals(0, db.sessionRefusalDao().countForPeer(oldKey))
        assertEquals("""{"session_id":"s-7"}""", db.sessionTransmissionDao().get(newKey, sessionId)!!.payload)
        assertEquals(0, db.sessionTransmissionDao().countForPeer(oldKey))
        assertEquals(listOf("2026-09-24"), db.remoteStatsDao().days(newKey, "UTC").map { it.date })
        assertTrue(db.remoteStatsDao().days(oldKey, "UTC").isEmpty())

        // From here on the key is stable across token rotations.
        repository.connectLiseurSync(BASE, "ada", "pw")
        assertEquals(newKey, db.remoteServerDao().get()!!.accountKey)
        repository.disconnect()
        assertEquals(0, db.sessionTransmissionDao().countForPeer(newKey))
        assertTrue(db.remoteStatsDao().days(newKey, "UTC").isEmpty())
        assertTrue(db.readingSessionDao().get(sessionId)!!.legacyEvidenceUnknown)
    }

    @Test
    fun `signing in again keeps the account when the device id could not be kept`() = runTest {
        // The server has forgotten the device id it once issued, or is
        // too old to be offered one, so the mint comes back with a new
        // one alongside the first stable account id. The reader signed
        // in as themselves, which names the account on its own; reading
        // this as a stranger discarded the cursor and the book names.
        val setup = UpgradingLiseurSync(keepsDevice = false)
        val repository = fullRepository(db.remoteServerDao(), setup)
        repository.connectLiseurSync(BASE, "ada", "pw")
        val oldKey = db.remoteServerDao().get()!!.accountKey
        assertEquals("liseursync|$BASE|device-1", oldKey)
        db.remoteServerDao().setSyncCursor(41)
        db.workIdentityDao().upsert(
            WorkAlias(
                bookUrl = "file:///book.epub", peerId = oldKey, workId = "w-1",
                confidence = "high", resolvedAt = 1,
            ),
        )

        repository.connectLiseurSync(BASE, "ada", "pw")

        val stored = db.remoteServerDao().get()!!
        assertEquals("device-2", stored.accountId)
        assertEquals("liseursync|$BASE|acc-1", stored.accountKey)
        assertEquals(41, stored.syncCursorSeq)
        assertEquals("w-1", db.workIdentityDao().alias("file:///book.epub", stored.accountKey)!!.workId)
    }

    private fun fullRepository(dao: RemoteServerDao, liseurSyncSetup: ServerSetup) = RemoteAccountRepository(
        dao = dao,
        bookDao = db.bookDao(),
        progressDao = db.readingProgressDao(),
        bookRemoval = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        ),
        seriesExtraDao = db.seriesExtraDao(),
        peerStateDao = db.syncPeerStateDao(),
        identityDao = db.workIdentityDao(),
        sessionDao = db.readingSessionDao(),
        annotationSyncDao = db.annotationSyncDao(),
        uploadRefusalDao = db.uploadRefusalDao(),
        sessionRefusalDao = db.sessionRefusalDao(),
        sessionTransmissionDao = db.sessionTransmissionDao(),
        remoteStatsDao = db.remoteStatsDao(),
        rekeyAudio = AudioStorage(ApplicationProvider.getApplicationContext())::rekey,
        setups = mapOf(ServerKind.LISEUR_SYNC to liseurSyncSetup),
    )

    @Test
    fun `a disconnect keeps only the note that the server already has the bytes`() = runTest {
        val repository = fullRepository(db.remoteServerDao(), UpgradingLiseurSync())
        repository.connectLiseurSync(BASE, "ada", "pw")
        val peer = db.remoteServerDao().get()!!.accountKey
        listOf("file:///refused.epub" to UploadRefusal.SERVER_REFUSED, "file:///unlinked.epub" to UploadRefusal.UNLINKED)
            .forEach { (url, kind) ->
                db.bookDao().upsert(
                    Book(
                        url = url, title = url, author = null, coverPath = null, source = null,
                        addedAt = 1, lastOpenedAt = null, localUri = url,
                    ),
                )
                db.uploadRefusalDao().upsert(UploadRefusal(url, peer, 1, kind, null, "a".repeat(64)))
            }

        repository.disconnect()

        assertNull(db.uploadRefusalDao().get("file:///refused.epub", peer))
        assertEquals(UploadRefusal.UNLINKED, db.uploadRefusalDao().get("file:///unlinked.epub", peer)?.kind)
    }

    @Test
    fun `forgetting an unreadable account keeps restored books without their audiobook flags`() = runTest {
        val repository = fullRepository(db.remoteServerDao(), UpgradingLiseurSync())
        repository.connectLiseurSync(BASE, "ada", "pw")
        val book = Book(
            url = "file:///story.epub", title = "Story", author = null, coverPath = null, source = null,
            addedAt = 1, lastOpenedAt = null, localUri = "file:///story.epub", remoteUuid = "story", hasAudiobook = true,
        )
        val books = db.bookDao()
        books.upsert(book)
        assertFalse(repository.forgetUnreadableAccount())
        assertTrue(books.getByUrl(book.url)!!.hasAudiobook)

        CredentialCipher.keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertTrue(repository.forgetUnreadableAccount())
        val kept = books.getByUrl(book.url)!!
        assertFalse(kept.hasAudiobook)
        assertEquals(book.localUri, kept.localUri)
    }

    @Test
    fun `forgetting unreadable account clears transmission evidence and retains unknown local history`() = runTest {
        val repository = fullRepository(db.remoteServerDao(), UpgradingLiseurSync())
        repository.connectLiseurSync(BASE, "ada", "pw")
        val peer = db.remoteServerDao().get()!!.accountKey
        val id = db.readingSessionDao().insert(
            ReadingSession(bookUrl = "file:///book", startedAt = 1, endedAt = 2, lastCheckpointAt = 2, durationMs = 1),
        )
        db.sessionTransmissionDao().insert(com.chmouel.liseur.data.db.SessionTransmission(peer, id, "device", "{}"))
        CredentialCipher.keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertTrue(repository.forgetUnreadableAccount())
        assertEquals(0, db.sessionTransmissionDao().countForPeer(peer))
        assertTrue(db.readingSessionDao().get(id)!!.legacyEvidenceUnknown)
    }

    @Test
    fun `reconnecting keeps both sets of recordings when the new account key already has downloads`() = runTest {
        val repository = fullRepository(db.remoteServerDao(), UpgradingLiseurSync())
        repository.connectLiseurSync(BASE, "ada", "pw")
        val original = db.remoteServerDao().get()!!.accountKey
        val files = AudioStorage(ApplicationProvider.getApplicationContext()).files
        val source = files.directory(original, "story").resolve("snapshot")
        val target = files.directory("liseursync|$BASE|acc-1", "story").resolve("snapshot")
        files.save(source, { true }) { it.resolve("0").writeText("original") }
        files.save(target, { true }) { it.resolve("0").writeText("existing") }

        repository.connectLiseurSync(BASE, "ada", "pw")

        assertEquals(original, db.remoteServerDao().get()!!.accountKey)
        assertEquals("original", source.resolve("0").readText())
        assertEquals("existing", target.resolve("0").readText())
    }

    @Test
    fun `a destination occupied only by transmission evidence is not overwritten during rekey`() = runTest {
        val repository = fullRepository(db.remoteServerDao(), UpgradingLiseurSync())
        repository.connectLiseurSync(BASE, "ada", "pw")
        val original = db.remoteServerDao().get()!!.accountKey
        val destination = "liseursync|$BASE|acc-1"
        val id = db.readingSessionDao().insert(
            ReadingSession(bookUrl = "file:///book", startedAt = 1, endedAt = 2, lastCheckpointAt = 2, durationMs = 1),
        )
        db.sessionTransmissionDao().insert(com.chmouel.liseur.data.db.SessionTransmission(destination, id, "device", "{}"))
        repository.connectLiseurSync(BASE, "ada", "pw")
        assertEquals(original, db.remoteServerDao().get()!!.accountKey)
        assertEquals("{}", db.sessionTransmissionDao().get(destination, id)!!.payload)
    }

    @Test
    fun `disconnecting and switching accounts cancel retiring account downloads without cancelling same-account reconnects`() = runTest {
        val cancelled = mutableListOf<String>()
        val removal = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        )
        val repo = RemoteAccountRepository(
            dao = db.remoteServerDao(),
            bookDao = db.bookDao(),
            progressDao = db.readingProgressDao(),
            bookRemoval = removal,
            seriesExtraDao = db.seriesExtraDao(),
            setups = mapOf(
                ServerKind.KOMGA to object : ServerSetup {
                    override suspend fun connect(
                        rawUrl: String,
                        credentials: RemoteCredentials,
                        allowHttp: Boolean,
                    ): SetupResult {
                        val key = (credentials as RemoteCredentials.ApiKey).key
                        return SetupResult.Success(
                            ServerCapabilities(
                                baseUrl = rawUrl,
                                canDownload = true,
                                accountId = key,
                                displayName = key,
                            ),
                        )
                    }
                },
            ),
            cancelAccountDownloads = { cancelled += it },
        )

        assertTrue(repo.connectKomga(BASE, "alice") is SetupResult.Success)
        val aliceKey = db.remoteServerDao().get()!!.accountKey
        assertEquals(emptyList<String>(), cancelled)

        // Same-account reconnect does not cancel downloads.
        assertTrue(repo.connectKomga(BASE, "alice") is SetupResult.Success)
        assertEquals(emptyList<String>(), cancelled)

        // Switching to another account cancels the retiring account's downloads.
        assertTrue(repo.connectKomga(BASE, "bob") is SetupResult.Success)
        val bobKey = db.remoteServerDao().get()!!.accountKey
        assertEquals(listOf(aliceKey), cancelled)

        // Disconnecting cancels the disconnecting account's downloads.
        repo.disconnect()
        assertEquals(listOf(aliceKey, bobKey), cancelled)
    }

    private fun repository(
        dao: RemoteServerDao,
        liseurSyncSetup: ServerSetup,
    ) = RemoteAccountRepository(
        dao = dao,
        bookDao = db.bookDao(),
        progressDao = db.readingProgressDao(),
        bookRemoval = BookRemoval(
            db.bookDao(),
            db.readingSessionDao(),
            db.syncPeerStateDao(),
            db.workIdentityDao(),
            db.readingProgressDao(),
            db.annotationDao(),
            db.annotationSyncDao(),
        ),
        seriesExtraDao = db.seriesExtraDao(),
        peerStateDao = db.syncPeerStateDao(),
        identityDao = db.workIdentityDao(),
        setups = mapOf(ServerKind.LISEUR_SYNC to liseurSyncSetup),
    )

    private open class DelegatingDao(private val dao: RemoteServerDao) :
        RemoteServerDao by dao

    private class CountingDao(private val dao: RemoteServerDao) : DelegatingDao(dao) {
        @Volatile
        var reads = 0

        override suspend fun get(id: Long): RemoteServer? {
            reads++
            return dao.get(id)
        }
    }

    /** Lets a test stop time inside a single read. */
    private class BlockingDao(private val dao: RemoteServerDao) : DelegatingDao(dao) {
        var reachedRead = CompletableDeferred<Unit>()
        private val gate = AtomicReference<CompletableDeferred<Unit>?>()
        private val holding = AtomicBoolean(false)

        fun holdNextRead() {
            reachedRead = CompletableDeferred()
            gate.set(CompletableDeferred())
            holding.set(true)
        }

        fun release() {
            gate.get()?.complete(Unit)
        }

        override suspend fun get(id: Long): RemoteServer? {
            if (!holding.compareAndSet(true, false)) return dao.get(id)
            val row = dao.get(id)
            reachedRead.complete(Unit)
            gate.get()?.await()
            return row
        }
    }

    private companion object {
        const val BASE = "https://books.example"
        const val KEY = "a-secret-api-key"
    }
}
