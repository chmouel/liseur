package com.chmouel.liseur.translate

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import com.chmouel.liseur.data.security.SecretCipher
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.ServerChange
import com.chmouel.liseur.data.settings.ServerConnection
import com.chmouel.liseur.providers.ServerConnections
import com.chmouel.liseur.providers.ServiceAccounts
import com.chmouel.liseur.tts.OpenAiTtsClient
import com.chmouel.liseur.tts.ServerKeys
import java.io.File
import java.io.IOException
import java.net.InetAddress
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class ServerTranslationServiceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var web: MockWebServer
    private lateinit var scope: CoroutineScope
    private lateinit var settings: AppSettingsRepository
    private lateinit var service: ServerTranslationService
    private lateinit var connections: ServerConnections
    private lateinit var keys: ServerKeys
    private lateinit var feature: ServiceTranslate
    private lateinit var url: String
    private var failWrites = false

    @Before
    fun setUp(): Unit = runBlocking {
        web = MockWebServer()
        web.start(InetAddress.getByName("127.0.0.1"), 0)
        url = web.url("/v1").toString()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val store = PreferenceDataStoreFactory.create { File(folder.root, "app.preferences_pb") }
        settings = AppSettingsRepository(
            object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                    if (failWrites) throw IOException("No space left on device")
                    return store.updateData(transform)
                }
            },
        )
        val cipher = SecretCipher("test").apply {
            keyForTesting = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        }
        keys = ServerKeys(folder.newFolder("keys"), cipher)
        connections = ServerConnections(settings, keys, client = OpenAiTtsClient(), scope = scope)
        service = ServerTranslationService(connections, settings, OpenAiChatClient(), scope)
        feature = ServiceTranslate(settings, connections, ServiceAccounts(RuntimeEnvironment.getApplication(), connections), listOf(service), scope = scope)
        val id = (settings.addServer("Home", url) as ServerChange.Saved).id
        settings.selectTranslationServer(id)
    }

    @After
    fun tearDown() {
        scope.cancel()
        web.close()
    }

    private fun completion(content: String) = MockResponse.Builder()
        .code(200)
        .addHeader("Content-Type", "application/json")
        .body("""{"choices":[{"message":{"role":"assistant","content":${JSONObject.quote(content)}},"finish_reason":"stop"}]}""")
        .build()

    private fun body() = JSONObject(web.takeRequest().body!!.utf8())

    private suspend inline fun <reified E : Exception> expect(crossinline block: suspend () -> Unit) {
        val error = try {
            block()
            null
        } catch (e: Exception) {
            e
        }
        assertTrue("Expected ${E::class.simpleName}, got $error", error is E)
    }

    @Test
    fun `live dialogue translates the preceding line but shares only the reply with read aloud`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val page = checkNotNull(feature.openPage("en", "fr", null))
        val earlier = listOf("Holmes listened.", "I saw Mr. Smith pass.").map { PageSentence(it, "ch", "#a", null) }
        val translations = SentenceTranslations(page, MemoryPageTranslationCache(), PrecedingText { _, _ -> earlier })
        val reply = PageSentence("“Perfectly sound!”", "ch", "#b", null)
        web.enqueue(completion("[1] J’ai vu passer M. Smith.\n[2] « Parfaitement juste ! »"))
        val translated = translations.resolve(reply, null)
        assertEquals("« Parfaitement juste ! »", translated.text)
        assertEquals(translated, translations.resolve(reply, null))
        val user = body().getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(user, "<context>\nHolmes listened.\n</context>" in user)
        assertTrue(user, "[1] I saw Mr. Smith pass.\n[2] “Perfectly sound!”" in user)
        assertEquals(1, web.requestCount)
        translations.release()
    }

    @Test
    fun `live dialogue falls back to single passages when the model ignores numbering`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val page = checkNotNull(feature.openPage("en", "fr", null))
        val id = page.answering()
        web.enqueue(completion("Only one line."))
        web.enqueue(completion("« Oui. »"))
        web.enqueue(completion("« Non. »"))
        assertEquals("« Oui. »", page.translate("“Yes.”", "Really?", id, null)?.text)
        assertEquals("« Non. »", page.translate("“No.”", "Again?", id, null)?.text)
        fun input() = body().getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue("[2] “Yes.”" in input())
        assertFalse("[2]" in input())
        assertFalse("[2]" in input())
        page.close()
    }

    @Test
    fun `literary preview needs a capable model and does not send any text`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val standard = feature.wholeBookIdentity("en", "fr")
        val pinned = feature.openPinned("en", "fr", literary = true)
        val identity = pinned.answering()
        assertTrue(identity.isLiteraryEdition())
        assertFalse(standard == identity)
        assertEquals(identity, feature.wholeBookIdentity("en", "fr", literary = true))
        expect<TranslationError.SettingsChanged> { feature.openPinned("en", "fr", identity) }
        settings.editTranslationServer(url) { it.copy(maxTokens = 100) }
        expect<TranslationError.SettingsChanged> { pinned.editor!!.ask("guide", "samples") }
        pinned.close()
        expect<TranslationError.Unsupported> { feature.openPinned("en", "fr", literary = true) }
        settings.editTranslationServer(url) { it.copy(maxTokens = null, model = "translategemma:4b") }
        expect<TranslationError.Unsupported> { feature.openPinned("en", "fr", literary = true) }
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `literary review resumes at the draft and carries corrections into the next chapter`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val rows = mutableMapOf<String, String>()
        val store = object : WholeBookStore {
            override suspend fun lookup(key: String) = WholeBookLookup(rows[key])
            override suspend fun commit(key: String, translation: String?, done: Int, failed: Int): Boolean {
                rows[key] = requireNotNull(translation)
                return true
            }
            override suspend fun finish(done: Int, failed: Int) = assertEquals(3, done)
        }
        val items = listOf(
            PageSentence("I saw⟦1⟧John⟦2⟧today.", "one", null, null),
            PageSentence("Hello.", "one", null, null),
            PageSentence("Hello.", "two", null, null),
        )
        fun open(): PageSentences {
            val iterator = items.iterator()
            return PageSentences { if (iterator.hasNext()) iterator.next() else null }
        }
        val pinned = feature.openPinned("en", "fr", literary = true)
        val identity = pinned.answering()
        fun job(): LiteraryEdition {
            val requests = SentenceRequests(pinned, EditionHistory("en"), null)
            return LiteraryEdition(pinned, requests, store, identity, WholeBookTranslation(pinned, requests, store) { 0 })
        }
        val scan = job().scan(open())
        assertEquals(5, scan.requests)
        assertEquals(LiteraryWork(true, 2, 2), scan.literary)
        assertEquals(0, web.requestCount)
        web.enqueue(completion("Keep the narrator formal."))
        web.enqueue(completion("[1] Je vois⟦1⟧Jean⟦2⟧aujourd’hui.\n[2] Salut."))
        web.enqueue(completion("[0] Friends.\n[1] Je vois⟦1⟧Jean⟦2⟧aujourd’hui. => Missing the italic boundaries."))
        expect<TranslationError.Malformed> { job().run(::open, scan.total) }
        assertEquals(3, web.requestCount)
        val retry = job().scan(open())
        assertEquals(3, retry.requests)
        assertEquals(LiteraryWork(false, 1, 2), retry.literary)
        web.enqueue(completion("[0] They use vous.\n[1] Je vois⟦1⟧Jean⟦2⟧aujourd’hui. => J’ai vu⟦1⟧Jean⟦2⟧aujourd’hui.\n[2] Salut. => Bonjour."))
        web.enqueue(completion("Bonsoir."))
        web.enqueue(completion("[0] It is evening.\n[1] Bonjour. => Salut."))
        job().run(::open, scan.total)
        assertEquals(6, web.requestCount)
        assertEquals("Bonjour.", rows[literaryBlock(identity, 1, items[1])])
        assertEquals("Bonsoir.", rows[literaryBlock(identity, 2, items[2])])
        repeat(2) { body() }
        val review = JSONObject(body().getJSONArray("messages").getJSONObject(1).getString("content"))
        val second = review.getJSONArray("paragraphs").getJSONObject(1)
        assertEquals(2, second.getInt("id"))
        assertEquals("Hello.", second.getString("source"))
        assertEquals("Salut.", second.getString("draft"))
        body()
        val next = body().getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(next, "They use vous." in next && "Keep the narrator formal." in next && "Bonjour." in next)
        val complete = job().scan(open())
        assertEquals(0, complete.requests)
        assertEquals(3, complete.cached)
        assertEquals(LiteraryWork(false, 0, 0), complete.literary)
        job().run(::open, scan.total)
        assertEquals(6, web.requestCount)
        for (key in listOf("$identity\u0000guide", "$identity\u0000draft=0+2")) {
            val value = checkNotNull(rows.remove(key))
            expect<IncompleteLiteraryHistory> { job().scan(open()) }
            rows[key] = value
        }
        pinned.close()
    }

    @Test
    fun `a server is offered for translation unless it lists only speech models`(): Unit = runBlocking {
        fun listing(vararg ids: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
            .body(ids.joinToString(",", """{"data":[""", "]}") { """{"id":"$it"}""" }).build()
        val home = settings.settings.first().servers.readable!!.single()
        web.enqueue(listing("kokoro", "tts-1"))
        assertFalse(service.offers(home))
        // Asked again: a text model added later makes it a translation service.
        web.enqueue(listing("kokoro", "tts-1", "llama3"))
        assertTrue(service.offers(home))
        assertTrue(service.offers(home))
        assertEquals(2, web.requestCount)

        val chat = ServerConnection("chat", "Chat", web.url("/chat/v1").toString())
        web.enqueue(listing("kokoro", "llama3"))
        assertTrue(service.offers(chat))

        val down = ServerConnection("down", "Down", web.url("/down/v1").toString())
        web.enqueue(MockResponse.Builder().code(500).build())
        assertTrue(service.offers(down))
        // A chat server without a model list is still offered, its model typed in.
        for (code in listOf(404, 405)) {
            val unlisted = ServerConnection("unlisted$code", "Unlisted", web.url("/unlisted$code/v1").toString())
            web.enqueue(MockResponse.Builder().code(code).build())
            assertTrue(service.offers(unlisted))
        }
        assertFalse(service.offers(ServerConnection("gradium", "Gradium", "https://eu.api.gradium.ai/api")))
    }

    @Test
    fun `inspecting whole book settings needs no requests and tracks the selected recipe`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val identity = feature.wholeBookIdentity("en", "fr")
        settings.editTranslationServer(url) { it.copy(instructions = "Use tu.") }
        assertFalse(identity == feature.wholeBookIdentity("en", "fr"))
        settings.setTranslationProvider("device")
        expect<TranslationError.NotSetUp> { feature.wholeBookIdentity("en", "fr") }
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `checkpoint recipe survives a fresh connection manager after a key was configured`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val changed = CompletableDeferred<Boolean>()
        connections.commitKey(ServerConnections.originOf(url)!!, "test-key", done = { changed.complete(it) })
        assertTrue(changed.await())
        val approved = feature.wholeBookConfiguration("en", "fr")

        val fresh = ServerConnections(settings, keys, scope = scope)
        val restarted = ServiceTranslate(
            settings, fresh, ServiceAccounts(RuntimeEnvironment.getApplication(), fresh),
            listOf(ServerTranslationService(fresh, settings, OpenAiChatClient(), scope)), scope = scope,
        )
        assertFalse(feature.wholeBookGeneration() == restarted.wholeBookGeneration())
        assertEquals(approved, restarted.wholeBookConfiguration("en", "fr"))
        settings.editTranslationServer(url) { it.copy(instructions = "Use tu.") }
        assertFalse(approved == restarted.wholeBookConfiguration("en", "fr"))
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `a pinned preview sends no passage and rejects another identity or provider`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val pinned = feature.openPinned("en", "fr")
        val identity = pinned.answering()
        assertEquals(0, web.requestCount)
        expect<TranslationError.SettingsChanged> { feature.openPinned("en", "fr", identity + "other") }
        expect<WholeBookSameLanguageException> { feature.openPinned("en-GB", "en") }
        settings.setTranslationProvider("device")
        expect<TranslationError.NotSetUp> { feature.openPinned("en", "fr") }
        expect<TranslationError.SettingsChanged> { pinned.answering() }
        pinned.close()
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `pinned runs ignore page targets but stop on recipe and key changes`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        val target = feature.openPinned("en", "fr")
        settings.setTranslationTarget("de")
        assertEquals("fr", target.target)
        target.answering()
        target.close()

        val recipe = feature.openPinned("en", "fr")
        val identity = recipe.answering()
        settings.editTranslationServer(url) { it.copy(instructions = "Use tu.") }
        expect<TranslationError.SettingsChanged> { recipe.translate("It rains.", null, identity) }
        recipe.close()

        val credential = feature.openPinned("en", "fr")
        val changed = CompletableDeferred<Unit>()
        connections.commitKey(ServerConnections.originOf(url)!!, "new-key", done = { changed.complete(Unit) })
        changed.await()
        expect<TranslationError.SettingsChanged> { credential.answering() }
        credential.close()
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `whole book pricing uses only model metadata and an absent price stays unknown`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        web.enqueue(MockResponse.Builder().code(200).body("""{"data":[{"id":"llama3"}]}""").build())
        assertEquals(null, feature.wholeBookPrice())
        assertEquals("/v1/models", web.takeRequest().url.encodedPath)
        web.enqueue(
            MockResponse.Builder().code(200)
                .body("""{"data":[{"id":"llama3","pricing":{"input":0.1,"output":0.2}}]}""").build(),
        )
        assertEquals(TextPrice(0.1, 0.2), feature.wholeBookPrice())
        assertEquals("/v1/models", web.takeRequest().url.encodedPath)
    }

    @Test
    fun `preview prompt sizing freezes instructions and counts actual context and book markers`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        settings.editTranslationServer(url) { it.copy(instructions = "Use tu.") }
        val size = feature.wholeBookPrompt("en", "fr")
        val request = SentenceRequest(PageSentence("It rains.", "chapter", null, null), "id", "Clouds.", null, "Book.")
        settings.editTranslationServer(url) { it.copy(instructions = "Different instructions.") }
        assertEquals(
            TranslationPrompt.system("en", "fr", true, "Use tu.", true).length +
                TranslationPrompt.user("It rains.", "Clouds.", "Book.").length,
            size(request),
        )
        assertEquals(0, web.requestCount)
    }

    @Test
    fun `per book directions stay apart from exact text and only matching terms travel`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        settings.editTranslationServer(url) { it.copy(instructions = "Use tu.") }
        val preferences = BookTranslationPreferences("Keep first person", listOf(TranslationTerm("Anna", "Anne"), TranslationTerm("Bob", "Robert")))
        web.enqueue(completion("Je suis partie."))
        val run = service.open("en", "fr", settings.settings.first(), preferences)
        val source = "  Anna said: I left.  "
        run.translate(source, null)
        val messages = body().getJSONArray("messages")
        val system = messages.getJSONObject(0).getString("content")
        assertTrue(system.contains("Keep first person"))
        assertTrue(system.contains("Use tu."))
        assertTrue(system.contains("Anna → Anne"))
        assertFalse(system.contains("Robert"))
        assertTrue(messages.getJSONObject(1).getString("content").contains("\n$source\n"))
        run.close()
    }

    @Test
    fun `the server's options shape the request`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "llama3")
        settings.editTranslationServer(url) {
            it.copy(temperature = 0.7, context = false, instructions = "Use tu.", maxTokens = 300)
        }
        web.enqueue(completion("Il pleut."))

        assertEquals("Il pleut.", service.translate("It rains.", "en", "fr", "It was grey."))

        val body = body()
        assertEquals("llama3", body.getString("model"))
        assertEquals(0.7, body.getDouble("temperature"), 0.0)
        assertEquals(300, body.getInt("max_tokens"))
        assertFalse(body.has("keep_alive"))
        val messages = body.getJSONArray("messages")
        assertTrue("Use tu." in messages.getJSONObject(0).getString("content"))
        val user = messages.getJSONObject(1).getString("content")
        assertTrue(user, "It rains." in user)
        assertFalse(user, "It was grey." in user)
    }

    @Test
    fun `a model that refused the temperature is asked without it from then on`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "o4-mini")
        web.enqueue(
            MockResponse.Builder().code(400)
                .body("""{"error":{"message":"Unsupported value: 'temperature' does not support 0 with this model."}}""")
                .build(),
        )
        web.enqueue(completion("Il pleut."))
        val run = service.open("en", "fr", settings.settings.first())

        assertEquals("Il pleut.", run.translate("It rains.", null))
        assertTrue(settings.settings.first().translationStates.values.single().noTemperature)
        assertTrue(body().has("temperature"))
        assertFalse(body().has("temperature"))

        // The run opened before it learnt this asks once, without it.
        web.enqueue(completion("Il neige."))
        assertEquals("Il neige.", run.translate("It snows.", null))
        assertEquals(3, web.requestCount)
        assertFalse(body().has("temperature"))

        // Another model is asked with one again.
        settings.setTranslationServerModel(url, "gpt-4o-mini")
        web.enqueue(completion("Il vente."))
        assertEquals("Il vente.", service.translate("It is windy.", "en", "fr", null))
        assertEquals(0, body().getInt("temperature"))
    }

    @Test
    fun `a refused temperature that cannot be saved still returns the translation`(): Unit = runBlocking {
        settings.setTranslationServerModel(url, "o4-mini")
        val refusal = MockResponse.Builder().code(400)
            .body("""{"error":{"message":"Unsupported value: 'temperature' does not support 0 with this model."}}""")
            .build()
        web.enqueue(refusal)
        web.enqueue(completion("Il pleut."))
        failWrites = true

        assertEquals("Il pleut.", service.translate("It rains.", "en", "fr", null))
        assertFalse(settings.settings.first().translationStates.values.single().noTemperature)
        assertTrue(body().has("temperature"))
        assertFalse(body().has("temperature"))

        // Nothing was learnt, so the next request is refused and retried again.
        web.enqueue(refusal)
        web.enqueue(completion("Il neige."))
        assertEquals("Il neige.", service.translate("It snows.", "en", "fr", null))
        assertTrue(body().has("temperature"))
        assertFalse(body().has("temperature"))
    }
}
