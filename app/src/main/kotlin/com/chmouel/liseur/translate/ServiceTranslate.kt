package com.chmouel.liseur.translate

import androidx.compose.foundation.layout.Column
import androidx.room.withTransaction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.ServerConnection
import com.chmouel.liseur.data.settings.ServerSettings
import com.chmouel.liseur.data.settings.TranslationContextSize
import com.chmouel.liseur.providers.ServerConnections
import com.chmouel.liseur.providers.ServiceAccounts
import com.chmouel.liseur.providers.ServicesScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Translation with the [services] the build offers, the device's first.
 * The chosen one is resolved at use time from the settings; without a
 * stored choice, the fallback is never offered to the reader. A server
 * that is not listed, or a service this build lacks, falls back to device.
 */
internal class ServiceTranslate(
    private val settings: AppSettingsRepository,
    private val connections: ServerConnections,
    private val accounts: ServiceAccounts,
    val services: List<TranslationService>,
    /** Page translations kept on this phone, shown and cleared in the settings; opened when shown. */
    val saved: Lazy<SavedTranslations>? = null,
    /** Whether the library offers the setup sheet; the Play build's. */
    override val offersSetup: Boolean = false,
    private val database: com.chmouel.liseur.data.db.LiseurDatabase? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val beginPassage: (String, Boolean) -> (TranslationError?) -> Unit = { _, _ -> {} },
) : TranslateFeature {
    suspend fun preferences(bookUrl: String?, target: String): BookTranslationPreferences {
        val db = database ?: return BookTranslationPreferences()
        if (bookUrl == null) return BookTranslationPreferences()
        return db.withTransaction {
            BookTranslationPreferences.from(db.bookAiPreferencesDao().get(bookUrl)?.translationDirection.orEmpty(), db.glossaryDao().all(bookUrl), target)
        }
    }

    private suspend fun runPreferences(service: TranslationService, bookUrl: String?, target: String) =
        if (service.supportsPinned) preferences(bookUrl, target) else BookTranslationPreferences()

    private fun preferenceIdentity(identity: String, preferences: BookTranslationPreferences): String =
        identity + preferences.identity.takeIf { it.isNotEmpty() }?.let { "\u0000preferences=$it" }.orEmpty()

    override suspend fun reportingProvider(): String {
        val snapshot = settings.settings.first()
        return com.chmouel.liseur.insights.ReportedProviders.provider(resolve(snapshot).id, snapshot.translationServerConnection?.url)
    }

    override val isAvailable = true

    val service: Flow<TranslationService> = settings.settings.map(::resolve).distinctUntilChanged()

    /** The service the reader chose, by id; null until one is chosen, whatever [service] falls back to. */
    val provider: Flow<String?> = settings.settings.map { it.translationProvider }.distinctUntilChanged()

    override val chosen: StateFlow<Boolean> = provider.map { it != null }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), false)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val ready: StateFlow<Boolean> = settings.settings
        .map { s -> s.translationProvider?.let { resolve(s) } }
        .distinctUntilChanged()
        .flatMapLatest { it?.configured ?: flowOf(false) }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), false)

    override val action: StateFlow<Int> = service.map { it.action }
        .stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), R.string.translation_action)

    override suspend fun refresh() = resolve(settings.settings.first()).refresh()

    /** The services in [answeredBy], as [PageSwap.by] names them, whose translations need a credit beside them. */
    fun credits(answeredBy: Set<String>): List<TranslationService> {
        val ids = answeredBy.mapNotNullTo(mutableSetOf(), ::pageIdentityService)
        return services.filter { it.credited && it.id in ids }
    }

    /** The server translation uses, when it uses one. */
    val server = settings.settings.map { s -> s.translationServerConnection.takeIf { resolve(s).id == ServerSettings.SERVER_PROVIDER } }
        .distinctUntilChanged()

    val servers = connections.servers

    /** What a translation depends on besides its passage and languages: a change asks again. */
    val choice: Flow<List<Any?>> = settings.settings.map(::chosen).distinctUntilChanged()

    private fun chosen(s: AppSettings): List<Any?> {
        val server = s.translationServerConnection
        return listOf(
            resolve(s).id,
            server,
            server?.let { s.translationModels[it.id] },
            identityOptions(s),
            s.translationGeminiModel,
            s.translationBookContext,
        )
    }

    /** How much of the book's earlier text goes with each sentence of a page, for the services that take it. */
    val context: Flow<TranslationContextSize> = settings.settings.map { it.translationContext }.distinctUntilChanged()

    suspend fun setContext(size: TranslationContextSize) = settings.setTranslationContext(size)

    /** Whether the service chosen now sends the book's earlier text with a sentence. */
    val takesContext: Flow<Boolean> = settings.settings.map { resolve(it).usesContext(it) }.distinctUntilChanged()

    /** What the reader wrote to tell an AI translator about the book; null for the default, empty for nothing. */
    val bookContext: Flow<String?> = settings.settings.map { it.translationBookContext }.distinctUntilChanged()

    /** Saves in the feature's scope, so a template typed as the screen closes is still saved. */
    fun setBookContext(template: String?) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { settings.setTranslationBookContext(template) }
    }

    /** Whether the service chosen now is told about the book. */
    val takesBook: Flow<Boolean> = settings.settings.map { resolve(it).usesBook(it) }.distinctUntilChanged()

    /** The language the reader picked to translate into; null follows the app's. */
    val target: Flow<String?> = settings.settings.map { it.translationTarget }.distinctUntilChanged()

    suspend fun setTarget(tag: String?) = settings.setTranslationTarget(tag)

    suspend fun choose(service: TranslationService) = settings.setTranslationProvider(service.id)

    suspend fun chooseServer(id: String) = settings.selectTranslationServer(id)

    /** The model saved for [service] on [server], or for the service when it has none. */
    suspend fun savedModel(service: TranslationService, server: ServerConnection?) =
        service.savedModel(settings.settings.first(), server)

    /** Where [service] sends the text under the current settings, for "Translated by %s.". */
    suspend fun destination(service: TranslationService) = service.destination(settings.settings.first())

    private val requests = TranslationRequests { owner -> connections.generation(owner).value }

    /**
     * [passage] translated by [service], with what the reader chose to say
     * about the [book] it comes from, asked again when its address or key
     * changed while it was asked. Throws [TranslationError].
     */
    suspend fun translate(
        service: TranslationService,
        passage: String,
        source: String?,
        target: String,
        book: BookFacts? = null,
        bookUrl: String? = null,
        test: Boolean = false,
    ): String {
        val configured = settings.settings.first()
        val provider = com.chmouel.liseur.insights.ReportedProviders.provider(service.id, configured.translationServerConnection?.url)
        val report = beginPassage(provider, test)
        return try {
            val result = requests.run({ service.owner(settings.settings.first()) }) {
                val about = TranslationBookContext.render(bookOf(service, settings.settings.first()), book)
                val run = service.open(source, target, settings.settings.first(), runPreferences(service, bookUrl, target))
                try { run.translate(passage, null, about) } finally { run.close() }
            }
            runCatching { report(null) }
            result
        } catch (error: TranslationError) {
            runCatching { report(error) }
            throw error
        }
    }

    /** A whole-book run stays with the approved provider and language pair. */
    suspend fun wholeBookIdentity(source: String?, target: String, bookUrl: String? = null, literary: Boolean = false): String {
        val snapshot = settings.settings.first()
        val service = wholeBookService(snapshot)
        if (!service.configured.first()) throw TranslationError.NotSetUp()
        val identity = pageIdentity(snapshot, service.id, service.model(snapshot), source, target,
            contextOf(service, snapshot), bookOf(service, snapshot))
        return editionIdentity(preferenceIdentity(identity, runPreferences(service, bookUrl, target)), literary)
    }

    suspend fun wholeBookConfiguration(source: String?, target: String, bookUrl: String? = null): String {
        val snapshot = settings.settings.first()
        val service = wholeBookService(snapshot)
        if (!service.configured.first()) throw TranslationError.NotSetUp()
        val recipe = pinnedRecipe(snapshot, service, source, target)
        val preferences = runPreferences(service, bookUrl, target)
        // Changing the units or their context changes checkpoint keys and requires a fresh preview.
        val history = when {
            service.id == ML_KIT_PROVIDER -> "\u0000inline-v1"
            contextOf(service, snapshot) == TranslationContextSize.OFF -> ""
            else -> "\u0000sentences-v1"
        }
        return translationKey("$recipe\u0000${preferences.identity}$history")
    }

    // Only compare within the process that prepared a preview. Persist the recipe separately.
    suspend fun wholeBookGeneration(): Int? {
        val snapshot = settings.settings.first()
        return wholeBookService(snapshot).owner(snapshot)?.let { connections.generation(it).value }
    }

    suspend fun openPinned(
        source: String?, target: String, expectedIdentity: String? = null, bookUrl: String? = null,
        literary: Boolean = false,
    ): PinnedTranslator {
        if (source != null && TranslationLanguages.same(source, target)) throw WholeBookSameLanguageException(target)
        val snapshot = settings.settings.first()
        val service = wholeBookService(snapshot)
        if (!service.configured.first()) throw TranslationError.NotSetUp()
        val preferences = runPreferences(service, bookUrl, target)
        val base = pageIdentity(snapshot, service.id, service.model(snapshot), source, target, contextOf(service, snapshot), bookOf(service, snapshot))
        val identity = editionIdentity(preferenceIdentity(base, preferences), literary)
        if (expectedIdentity != null && identity != expectedIdentity) throw TranslationError.SettingsChanged()
        val owner = service.owner(snapshot)
        val generation = owner?.let { connections.generation(it).value }
        val recipe = pinnedRecipe(snapshot, service, source, target)
        val context = contextOf(service, snapshot)
        val template = bookOf(service, snapshot)

        suspend fun guard() {
            val current = settings.settings.first()
            if (current.translationProvider != service.id ||
                recipe != pinnedRecipe(current, service, source, target) ||
                runPreferences(service, bookUrl, target) != preferences ||
                owner?.let { connections.generation(it).value } != generation
            ) {
                throw TranslationError.SettingsChanged()
            }
        }

        guard()
        val run = if (service.supportsPinned) {
            service.openPinned(source, target, snapshot, ::guard, preferences)
        } else {
            if (source == null) throw TranslationError.Unsupported()
            when (service.targets(source)?.stateFor(target)) {
                PairState.Ready -> service.open(source, target, snapshot, preferences)
                PairState.NeedsDownload -> throw TranslationError.NotDownloaded()
                else -> throw TranslationError.Unsupported()
            }
        }
        try {
            guard()
            if (literary && (run.editor == null || !run.batches || context == TranslationContextSize.OFF)) {
                throw TranslationError.Unsupported()
            }
        } catch (e: Exception) {
            run.close()
            throw e
        }
        return object : PinnedTranslator {
            override val editor = run.editor.takeIf { run.batches && context != TranslationContextSize.OFF }
            override val source = source
            override val target = target
            override val destination = service.destination(snapshot)
            override val model = service.model(snapshot)
            override val serialRequests = !service.supportsPinned

            private suspend fun check(wanted: String = identity) {
                guard()
                checkIdentity(wanted)
            }

            private fun checkIdentity(wanted: String) {
                if (wanted != identity) throw TranslationError.SettingsChanged()
            }

            override suspend fun answering(): String {
                check()
                return identity
            }

            override suspend fun contextSize(identity: String): TranslationContextSize {
                // These inputs are frozen; answering() and every submission check current settings.
                checkIdentity(identity)
                return context
            }

            override suspend fun book(identity: String, facts: BookFacts?): String? {
                checkIdentity(identity)
                return TranslationBookContext.render(template, facts)
            }

            override suspend fun translate(sentence: String, context: String?, identity: String, book: BookFacts?): Translated {
                check(identity)
                val text = run.translate(sentence, context, TranslationBookContext.render(template, book))
                check(identity)
                return Translated(text, identity)
            }

            override val batches = run.batches

            override suspend fun translateBatch(sentences: List<String>, context: String?, identity: String, book: BookFacts?): List<Translated> {
                check(identity)
                val texts = run.translateBatch(sentences, context, TranslationBookContext.render(template, book))
                check(identity)
                if (texts.size != sentences.size) throw TranslationError.Malformed("wrong number of translations")
                return texts.map { Translated(it, identity) }
            }

            override fun cached(count: Int) = run.cached(count)

            override fun close() = run.close()
        }
    }

    /** Fetches model metadata only; an unadvertised price stays unknown. */
    suspend fun wholeBookPrice(): TextPrice? {
        val s = settings.settings.first()
        return wholeBookService(s).wholeBookPrice(s)
    }

    /** The actual prompt size, frozen for a preview without submitting any book text. */
    suspend fun wholeBookPrompt(source: String?, target: String, bookUrl: String? = null): (SentenceRequest) -> Int {
        val s = settings.settings.first()
        val service = wholeBookService(s)
        val preferences = runPreferences(service, bookUrl, target)
        return { request -> service.requestCharacters(s, source, target, request, preferences) }
    }

    private fun wholeBookService(s: AppSettings): TranslationService =
        services.firstOrNull { it.id == s.translationProvider }
            ?.takeIf { !it.detectsLanguage || (it.supportsPinned && it.model(s) != null && it.owner(s) != null) }
            ?: throw TranslationError.NotSetUp()

    private fun pinnedRecipe(s: AppSettings, service: TranslationService, source: String?, target: String): List<Any?> =
        listOf(
            pageIdentity(s, service.id, service.model(s), source, target, contextOf(service, s), bookOf(service, s)),
            s.translationProvider,
            service.owner(s),
            s.translationServerConnection?.takeIf { service.id == ServerSettings.SERVER_PROVIDER }?.let {
                listOf(it.url, s.translationStates[it.id]?.keepAlive)
            },
        )

    /**
     * A translator that follows the settings: each sentence goes to the
     * service and model chosen when it is asked, so one picked from the
     * bar after a refusal takes over the run.
     */
    override suspend fun openPage(source: String?, target: String, bookUrl: String?): SentenceTranslator? {
        // A book left translated before translation was opt-in waits for the reader to choose.
        if (settings.settings.first().translationProvider == null) return null

        class Bound(
            val identity: String,
            val service: TranslationService,
            val run: TranslationRun,
            destination: String?,
            val owner: String?,
            val model: String?,
            var choice: List<Any?>,
            val context: TranslationContextSize,
            val book: String?,
        ) {
            var destination by mutableStateOf(destination)
            private var pairDialogue = run.batches

            suspend fun translate(sentence: String, context: String?, facts: BookFacts?): String {
                val details = TranslationBookContext.render(book, facts)
                // Translating the preceding line alongside a short reply can disambiguate it.
                // Only the reply is shown, spoken or cached. Never read ahead.
                if (pairDialogue && !context.isNullOrBlank() && shortDialogue(sentence)) {
                    val previous = context.substringAfterLast('\n')
                    if (previous.length in 2..180 && TranslationPrompt.batchable(previous)) {
                        val earlier = context.dropLast(previous.length).trimEnd().ifEmpty { null }
                        try {
                            return run.translateBatch(listOf(previous, sentence), earlier, details).last()
                        } catch (e: TranslationError.Malformed) {
                            if (e is TranslationError.Protocol) throw e
                            // Some servers cannot follow the numbering. Use single passages for this run.
                            pairDialogue = false
                        }
                    }
                }
                return run.translate(sentence, context, details)
            }
        }

        data class Wanted(val service: TranslationService, val identity: String, val settings: AppSettings, val preferences: BookTranslationPreferences)

        suspend fun wanted(): Wanted {
            // One read, so the service and the identity it is known by come from the same settings.
            val s = settings.settings.first()
            val service = resolve(s)
            val preferences = runPreferences(service, bookUrl, target)
            val identity = preferenceIdentity(pageIdentity(s, service.id, service.model(s), source, target, contextOf(service, s), bookOf(service, s)), preferences)
            return Wanted(service, identity, s, preferences)
        }

        // Opened last, after the suspending calls, so a cancelled bind holds nothing open.
        suspend fun bind(w: Wanted? = null): Bound {
            val (service, identity, s, preferences) = w ?: wanted()
            val destination = service.destination(s)
            return Bound(
                identity,
                service,
                service.open(source, target, s, preferences),
                destination,
                service.owner(s),
                service.model(s),
                chosen(s),
                contextOf(service, s),
                bookOf(service, s),
            )
        }

        var bound by mutableStateOf(bind())

        suspend fun rebound(): Bound {
            val w = wanted()
            val (service, identity, s) = w
            if (identity != bound.identity) {
                val next = bind(w)
                bound.run.close()
                bound = next
            } else if (chosen(s) != bound.choice) {
                // Only what the bar shows changed, such as the server's name: the same run goes on.
                bound.choice = chosen(s)
                bound.destination = service.destination(s)
            }
            return bound
        }

        return object : SentenceTranslator {
            override val source = source
            override val target = target
            override val destination get() = bound.destination
            override val model get() = bound.model

            override suspend fun answering() = rebound().identity

            override suspend fun contextSize(identity: String) =
                rebound().takeIf { it.identity == identity }?.context ?: TranslationContextSize.OFF

            override suspend fun book(identity: String, facts: BookFacts?) =
                TranslationBookContext.render(rebound().takeIf { it.identity == identity }?.book, facts)

            override suspend fun translate(sentence: String, context: String?, identity: String, book: BookFacts?): Translated? {
                var moved = false
                // Judged by the settings the run asks with: a change while it is out binds again, and the new one is only asked under the identity looked up.
                val (current, text) = requests.run(::rebound, Bound::owner) {
                    moved = it.identity != identity
                    if (moved) "" else it.translate(sentence, context, book)
                }
                return if (moved) null else Translated(text, current.identity)
            }

            override fun close() = bound.run.close()
        }
    }

    override suspend fun pageLanguages(declared: List<String>, app: Locale): PageTranslationModes.Mode? {
        val s = settings.settings.first()
        if (s.translationProvider == null || s.translationTarget == null) return null
        val service = resolve(s)
        service.refresh()
        val source = TranslationLanguages.source(declared)
        val target = TranslationLanguages.target(s.translationTarget, app)
        val step = TranslationStep.languages(service.configured.first(), service.detectsLanguage, source, target, service.targets(source))
        return PageTranslationModes.Mode(source, target).takeIf { step == TranslationStep.Translate }
    }

    private fun resolve(s: AppSettings): TranslationService {
        val wanted = when (val provider = s.translationProvider) {
            ServerSettings.SERVER_PROVIDER -> provider.takeIf { s.translationServerConnection != null }
            else -> provider
        }
        return services.firstOrNull { it.id == wanted } ?: services.first()
    }

    @Composable
    fun ServicesPage(onBack: () -> Unit) = ServicesScreen(connections, accounts, onBack)

    @Composable
    override fun SettingsEntry(onClick: () -> Unit) = TranslationSettingsEntry(this, onClick)

    @Composable
    override fun SettingsScreen(onBack: () -> Unit, services: Boolean) = TranslationSettingsScreen(this, onBack, services)

    @Composable
    override fun SetupSheet(onDismiss: () -> Unit, onMore: () -> Unit) = TranslationSetupSheet(this, onDismiss, onMore)

    @Composable
    override fun Sheet(
        passage: String,
        declared: List<String>,
        onDismiss: () -> Unit,
        onTranslatePage: ((source: String?, target: String) -> Unit)?,
        book: suspend () -> BookFacts?,
        bookUrl: String?,
    ) = TranslationSheet(this, passage, declared, onDismiss, onTranslatePage, book, bookUrl)

    @Composable
    override fun PageBar(
        translator: SentenceTranslator,
        state: PageTranslationState,
        answeredBy: Set<String>,
        theme: ReaderTheme,
        controls: Boolean,
        onRetry: () -> Unit,
        onStop: () -> Unit,
        onChange: (source: String?, target: String, save: suspend () -> Unit) -> Unit,
        modifier: Modifier,
    ) = PageTranslationBar(this, translator, state, answeredBy, theme, controls, onRetry, onStop, onChange, modifier)

    @Composable
    override fun PageCredit(answeredBy: Set<String>, theme: ReaderTheme, modifier: Modifier) {
        val credits = credits(answeredBy)
        if (credits.isEmpty()) return
        Column(modifier) { credits.forEach { it.Credit(theme.background, Modifier) } }
    }

    private companion object {
        const val STOP_AFTER_MS = 5_000L
    }
}

/** How much earlier text [service] takes with a sentence under [s]: none when it uses no context. */
internal fun contextOf(service: TranslationService, s: AppSettings): TranslationContextSize =
    if (service.usesContext(s)) s.translationContext else TranslationContextSize.OFF

/** The template of what [service] is told about the book under [s]; null when it is told nothing. */
internal fun bookOf(service: TranslationService, s: AppSettings): String? =
    if (service.usesBook(s)) TranslationBookContext.template(s.translationBookContext) else null

/**
 * What a page translation by [service] with [model] depends on, written to
 * be kept across versions: the server by its address, never its name, its
 * key, or a model another service would use. The server's options that
 * change a translation join it only once set, so a page translated before
 * they existed keeps its identity. How much earlier text goes with a
 * sentence, [context], joins after them, and only for a service that
 * sends it; so does the template of what it is told about the [book].
 */
internal fun pageIdentity(
    s: AppSettings,
    service: String,
    model: String?,
    source: String?,
    target: String,
    context: TranslationContextSize = TranslationContextSize.OFF,
    book: String? = null,
): String {
    val server = s.translationServerConnection?.takeIf { service == ServerSettings.SERVER_PROVIDER }
    val fields = listOf(IDENTITY_VERSION, TranslationPrompt.version(model), service, server?.id, model, source, target)
    val tuned = server?.let { identityOptions(s, model) }.orEmpty()
    val window = listOfNotNull(context.takeIf { it != TranslationContextSize.OFF }?.let { "context=${it.id}" })
    val about = listOfNotNull(book?.let { "book=${TranslationBookContext.identity(it)}" })
    return (fields + tuned + window + about).joinToString("\u0000") { it?.toString().orEmpty() }
}

/**
 * What of the chosen server's options changes its translations by [model]:
 * not how long it keeps the model loaded, a context TranslateGemma never
 * gets, nor whether the model refused a temperature. Null when none is set.
 */
private fun identityOptions(s: AppSettings, model: String? = null): List<Any?>? {
    val state = s.translationServerConnection?.let { s.translationStates[it.id] } ?: return null
    val context = state.context.takeIf { model == null || !TranslationPrompt.isTranslateGemma(model) }
    return listOf(state.temperature, context, state.instructions, state.maxTokens).takeIf { it.any { field -> field != null } }
}

/** The service a [pageIdentity] names; null for one that is not an identity. */
internal fun pageIdentityService(identity: String): String? = identity.split('\u0000').getOrNull(SERVICE_FIELD)

private const val SERVICE_FIELD = 2

// Raised when the fields of [pageIdentity] change.
private const val IDENTITY_VERSION = 1
