package com.chmouel.liseur.providers

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.chmouel.liseur.data.remote.LocalNetworkAccess
import com.chmouel.liseur.data.security.SecretCipher
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.ServerChange
import com.chmouel.liseur.data.settings.ServerSettings
import com.chmouel.liseur.tts.KeyCheck
import com.chmouel.liseur.tts.ServerKeys
import com.chmouel.liseur.tts.SpeechError
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class ServerConnectionsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var settings: AppSettingsRepository
    private lateinit var keys: ServerKeys
    private lateinit var connections: ServerConnections
    private val told = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        settings = AppSettingsRepository(PreferenceDataStoreFactory.create { File(folder.root, "app.preferences_pb") })
        val cipher = SecretCipher("test").apply {
            keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        }
        keys = ServerKeys(folder.newFolder("keys"), cipher)
        connections = ServerConnections(settings, keys, scope = scope)
        connections.addListener { told += it }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private var drafts = 0

    private fun save(draft: String, id: String?, name: String, url: String) =
        CompletableDeferred<ServerChange>().also { done -> connections.save(draft, id, name, url, name) { done.complete(it) } }

    private suspend fun add(name: String, url: String): String =
        (withTimeout(WAIT) { save("add-${drafts++}", null, name, url).await() } as ServerChange.Saved).id

    private suspend fun update(id: String, name: String, url: String): ServerChange =
        withTimeout(WAIT) { save("edit-${drafts++}", id, name, url).await() }

    private suspend fun setKey(url: String, key: String) {
        val done = CompletableDeferred<Boolean>()
        connections.commitKey(origin(url), key) { done.complete(it) }
        assertTrue(withTimeout(WAIT) { done.await() })
    }

    private suspend fun delete(id: String) {
        val done = CompletableDeferred<Boolean>()
        connections.delete(id, done = { done.complete(it) })
        assertTrue(withTimeout(WAIT) { done.await() })
    }

    private fun origin(url: String) = ServerConnections.originOf(url)!!

    @Test
    fun savedOpenAiKeysMoveToHttpsOnceWithoutReplacingAnExistingKey(): Unit = runBlocking {
        add("OpenAI", "api.openai.com")
        add("Other port", "http://api.openai.com:8443/v1")
        keys.set("http://api.openai.com:80", "old")
        keys.set("http://api.openai.com:8443", "other")
        keys.set("https://api.openai.com:8443", "existing")
        val directory = File(folder.root, "keys")
        val ciphertext = File(directory, ServerKeys.fileName("http://api.openai.com:80")).readText()

        val upgraded = ServerConnections(settings, keys, scope = scope)
        val owner = origin("api.openai.com")
        assertEquals("old", upgraded.key(owner))
        assertTrue(ciphertext == File(directory, ServerKeys.fileName(owner)).readText())
        assertTrue(upgraded.keyConfigured(owner).value)
        assertEquals("existing", upgraded.key("https://api.openai.com:8443"))
        assertEquals(null, keys.get("http://api.openai.com:80"))
        assertEquals(null, keys.get("http://api.openai.com:8443"))

        keys.clear(owner)
        assertEquals(null, ServerConnections(settings, keys, scope = scope).key(owner))
    }

    @Test
    fun anHttpsOnlyServerDoesNotAdoptAnUnlistedHttpKey(): Unit = runBlocking {
        add("OpenAI", "https://api.openai.com/v1")
        keys.set("http://api.openai.com:80", "unlisted")

        val upgraded = ServerConnections(settings, keys, scope = scope)
        assertEquals(null, upgraded.key(origin("https://api.openai.com")))
        assertEquals("unlisted", keys.get("http://api.openai.com:80"))
    }

    @Test
    fun aKeyChangedThroughOneServerEndsWhatEveryServerOnItsOriginWasDoing(): Unit = runBlocking {
        add("Speech", SPEECH)
        add("Chat", CHAT)
        val before = connections.generation(origin(SPEECH)).value
        told.clear()

        setKey(CHAT, "secret")

        // Read aloud on the other server heard of it, and its older replies are dropped.
        assertEquals(listOf(origin(SPEECH)), told.toList())
        assertTrue(connections.generation(origin(SPEECH)).value > before)
        assertEquals("secret", connections.key(origin(SPEECH)))
        assertEquals(0, connections.generation(origin(ELSEWHERE)).value)
    }

    @Test
    fun deletingAServerKeepsTheKeyWhileAnotherServerSharesItsOrigin(): Unit = runBlocking {
        val speech = add("Speech", SPEECH)
        val chat = add("Chat", CHAT)
        setKey(SPEECH, "secret")

        delete(speech)
        assertTrue(connections.keyConfigured(origin(SPEECH)).value)
        assertEquals("secret", connections.key(origin(SPEECH)))

        delete(chat)
        assertEquals(null, connections.key(origin(SPEECH)))
    }

    private suspend fun restore(values: JSONObject) =
        withTimeout(WAIT) { connections.restore(values) { settings.restoreBackupValues(values) } }

    @Test
    fun aRestoreThatReplacesTheServersEndsWhatUsedTheOldOnes(): Unit = runBlocking {
        add("Speech", SPEECH)
        val before = connections.generation(origin(SPEECH)).value
        told.clear()

        restore(JSONObject().put(ServerSettings.SERVERS_NAME, "[]"))

        assertEquals(listOf(origin(SPEECH)), told.toList())
        assertTrue(connections.generation(origin(SPEECH)).value > before)
        assertEquals(emptyList<Any>(), settings.settings.first().servers.readable)
    }

    @Test
    fun aRestoreWithoutServersEndsNothing(): Unit = runBlocking {
        add("Speech", SPEECH)
        told.clear()

        restore(JSONObject().put("theme_mode", "dark"))

        assertTrue(told.isEmpty())
    }

    @Test
    fun movingAServerTellsBothTheOldAndTheNewOrigin(): Unit = runBlocking {
        val id = add("Speech", SPEECH)
        told.clear()

        assertTrue(update(id, "Speech", ELSEWHERE) is ServerChange.Saved)

        assertEquals(setOf(origin(SPEECH), origin(ELSEWHERE)), told.toSet())
    }

    @Test
    fun renamingAServerEndsNothing(): Unit = runBlocking {
        val id = add("Speech", SPEECH)
        told.clear()

        assertEquals(ServerChange.Saved(id), update(id, "Kokoro", SPEECH))

        assertTrue(told.isEmpty())
    }

    @Test
    fun anEditOntoAServerAlreadyListedEndsNothing(): Unit = runBlocking {
        val id = add("Speech", SPEECH)
        add("Elsewhere", ELSEWHERE)
        val before = connections.generation(origin(SPEECH)).value
        told.clear()

        assertEquals(ServerChange.Duplicate("Elsewhere"), update(id, "Speech", ELSEWHERE))

        assertTrue(told.isEmpty())
        assertEquals(before, connections.generation(origin(SPEECH)).value)
    }

    @Test
    fun aKeyChangeWaitsForAWriteAlreadyCheckedAndStopsTheOnesAfterIt(): Unit = runBlocking {
        add("Speech", SPEECH)
        val asked = connections.generation(origin(SPEECH)).value
        val inside = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val write = async(Dispatchers.Default) {
            connections.unlessChanged(origin(SPEECH), asked) {
                inside.complete(Unit)
                release.await()
                "written"
            }
        }
        withTimeout(WAIT) { inside.await() }

        val keySaved = CompletableDeferred<Boolean>()
        connections.commitKey(origin(SPEECH), "secret") { keySaved.complete(it) }
        delay(200)
        // The key waits for the write that was still current when it began.
        assertFalse(keySaved.isCompleted)
        assertEquals(null, connections.key(origin(SPEECH)))

        release.complete(Unit)
        assertEquals("written", withTimeout(WAIT) { write.await() })
        assertTrue(withTimeout(WAIT) { keySaved.await() })
        // One asked with the old key is now dropped.
        assertEquals(null, connections.unlessChanged(origin(SPEECH), asked) { "late" })
    }

    @Test
    fun aSaveMadeWhileItsDraftIsStillAddingTheServerEditsIt(): Unit = runBlocking {
        val adding = save("draft", null, "Speech", SPEECH)
        val renamed = save("draft", null, "Kokoro", SPEECH)

        val id = (withTimeout(WAIT) { adding.await() } as ServerChange.Saved).id
        assertEquals(ServerChange.Saved(id), withTimeout(WAIT) { renamed.await() })
        assertEquals(listOf("Kokoro"), connections.servers.first().readable?.map { it.name })
        assertEquals(id, connections.drafts.value["draft"])
    }

    @Test
    fun aDraftFollowsItsServerToANewAddress(): Unit = runBlocking {
        val id = add("Speech", SPEECH)

        val moved = withTimeout(WAIT) { save("draft", id, "Speech", ELSEWHERE).await() } as ServerChange.Saved

        assertTrue(moved.id != id)
        assertEquals(moved.id, connections.drafts.value["draft"])
        // A later save from an editor still holding the old id edits the moved server.
        assertEquals(moved, withTimeout(WAIT) { save("draft", id, "Hosted", ELSEWHERE).await() })
        assertEquals(listOf("Hosted"), connections.servers.first().readable?.map { it.name })
    }

    @Test
    fun anEditPutBackWhileTheEarlierSaveIsPendingIsWhatStays(): Unit = runBlocking {
        val id = add("Speech", SPEECH)
        told.clear()

        val moving = save("draft", id, "Speech", ELSEWHERE)
        val back = save("draft", id, "Speech", SPEECH)
        withTimeout(WAIT) { moving.await() }
        withTimeout(WAIT) { back.await() }

        assertEquals(listOf(SPEECH), connections.servers.first().readable?.map { it.url })
        // A save that changes nothing tells no one.
        told.clear()
        assertEquals(ServerChange.Saved(id), update(id, "", SPEECH))
        assertTrue(told.isEmpty())
    }

    @Test
    fun aDraftKeyIsNeverCheckedAgainstAnotherOrigin(): Unit = runBlocking {
        val checked = CopyOnWriteArrayList<String?>()
        val localNetwork = object : LocalNetworkAccess {
            override val required = true
            override val granted = false
            override suspend fun blocks(url: String?): Boolean {
                checked += url
                return true
            }
        }
        val guarded = ServerConnections(settings, keys, localNetwork = localNetwork, scope = scope)
        val saved = CompletableDeferred<Boolean>()
        guarded.commitKey(origin(SPEECH), "secret", ELSEWHERE) { saved.complete(it) }
        assertTrue(withTimeout(WAIT) { saved.await() })
        assertEquals("secret", guarded.key(origin(SPEECH)))
        assertTrue(checked.isEmpty())
        assertEquals(null, guarded.keyCheck(origin(SPEECH)).value)

        val sameOrigin = CompletableDeferred<Boolean>()
        guarded.commitKey(origin(SPEECH), "replacement", CHAT) { sameOrigin.complete(it) }
        assertTrue(withTimeout(WAIT) { sameOrigin.await() })
        assertEquals(listOf(CHAT), checked.toList())
        assertEquals(null, guarded.keyCheck(origin(SPEECH)).value)
    }

    @Test
    fun aSavedKeyIsCheckedAndOnlyAcceptedOrOfflineKeysRunOnAccepted(): Unit = runBlocking {
        var accepted = 0
        var check: Job? = null
        val gate = CompletableDeferred<Unit>()
        val saved = CompletableDeferred<Boolean>()
        connections.commitKey(
            owner = "gemini",
            op = {},
            afterSave = { gen ->
                check = connections.checkKey(
                    owner = "gemini",
                    generation = gen,
                    validate = { gate.await() },
                    onAccepted = { accepted++ },
                )
            },
            done = { saved.complete(it) },
        )
        assertTrue(withTimeout(WAIT) { saved.await() })
        assertEquals(KeyCheck.CHECKING, connections.keyCheck("gemini").value)

        gate.complete(Unit)
        withTimeout(WAIT) { check!!.join() }
        assertEquals(KeyCheck.VALID, connections.keyCheck("gemini").value)
        assertEquals(1, accepted)

        // A refused key marks REFUSED and skips onAccepted.
        val refusedSaved = CompletableDeferred<Boolean>()
        connections.commitKey(
            owner = "gemini",
            op = {},
            afterSave = { gen ->
                check = connections.checkKey(
                    owner = "gemini",
                    generation = gen,
                    validate = { throw SpeechError.InvalidKey(401) },
                    onAccepted = { accepted++ },
                )
            },
            done = { refusedSaved.complete(it) },
        )
        assertTrue(withTimeout(WAIT) { refusedSaved.await() })
        withTimeout(WAIT) { check!!.join() }
        assertEquals(KeyCheck.REFUSED, connections.keyCheck("gemini").value)
        assertEquals(1, accepted)

        // Offline/network failure clears the check state back to null and still runs onAccepted.
        val offlineSaved = CompletableDeferred<Boolean>()
        connections.commitKey(
            owner = "gemini",
            op = {},
            afterSave = { gen ->
                check = connections.checkKey(
                    owner = "gemini",
                    generation = gen,
                    validate = { throw SpeechError.Network(java.io.IOException("offline")) },
                    onAccepted = { accepted++ },
                )
            },
            done = { offlineSaved.complete(it) },
        )
        assertTrue(withTimeout(WAIT) { offlineSaved.await() })
        withTimeout(WAIT) { check!!.join() }
        assertEquals(null, connections.keyCheck("gemini").value)
        assertEquals(2, accepted)
    }

    @Test
    fun aKeyCheckSupersededByRemovalIsDropped(): Unit = runBlocking {
        var accepted = 0
        var check: Job? = null
        val gate = CompletableDeferred<Unit>()
        val saved = CompletableDeferred<Boolean>()
        connections.commitKey(
            owner = "gemini",
            op = {},
            afterSave = { gen ->
                check = connections.checkKey(
                    owner = "gemini",
                    generation = gen,
                    validate = { gate.await() },
                    onAccepted = { accepted++ },
                )
            },
            done = { saved.complete(it) },
        )
        assertTrue(withTimeout(WAIT) { saved.await() })
        assertEquals(KeyCheck.CHECKING, connections.keyCheck("gemini").value)

        val removed = CompletableDeferred<Boolean>()
        connections.commitKeyRemoval("gemini") { removed.complete(it) }
        assertTrue(withTimeout(WAIT) { removed.await() })
        assertEquals(null, connections.keyCheck("gemini").value)

        gate.complete(Unit)
        withTimeout(WAIT) { check!!.join() }
        assertEquals(null, connections.keyCheck("gemini").value)
        assertEquals(0, accepted)
    }

    private companion object {
        const val SPEECH = "http://192.168.1.10:8880/v1"
        const val CHAT = "http://192.168.1.10:8880/chat/v1"
        const val ELSEWHERE = "https://openrouter.ai/api/v1"
        const val WAIT = 20_000L
    }
}
