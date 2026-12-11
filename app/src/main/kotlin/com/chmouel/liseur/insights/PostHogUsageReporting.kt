package com.chmouel.liseur.insights

import android.content.Context
import com.chmouel.liseur.BuildConfig
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.posthog.PersonProfiles
import com.posthog.PostHog
import com.posthog.PostHogConfig
import com.posthog.PostHogEvent
import com.posthog.PostHogInterface
import com.posthog.internal.EndpointSpec
import com.posthog.internal.PostHogApiEndpoint
import com.posthog.internal.PostHogQueue
import com.posthog.internal.PostHogQueueInterface
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** How many reports may wait at startup for the settings read. */
private const val HELD_LIMIT = 64

internal class PostHogUsageReporting(
    context: Context,
    private val token: String,
    defaultEnabled: Boolean = true,
    private val requireFossConsent: Boolean = false,
    private val host: String = "https://eu.i.posthog.com",
    private val beforeAdmission: () -> Unit = {},
    private val beforeDispatch: () -> Unit = {},
    private val beforeCrashDispatch: () -> Unit = {},
    private val afterCrashDispatch: () -> Unit = {},
    private val loadProviders: Boolean = true,
) : UsageReporting {
    private val preference = ReportingPreference(context.noBackupFilesDir)
    @Volatile private var choice = preference.read(defaultEnabled, requireFossConsent)
    private val state = MutableStateFlow(choice.enabled)
    override val enabled = state.asStateFlow()
    private val directory = File(context.noBackupFilesDir, "usage-reporting-queue")
    @Volatile private var client: PostHogInterface? = null
    private var transport: OkHttpClient? = null
    @Volatile private var gate = AtomicBoolean(false)
    private val queues = mutableListOf<Pair<PostHogQueueInterface<PostHogEvent>, ExecutorService>>()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private var crashHandler: Thread.UncaughtExceptionHandler? = null
    @Volatile private var currentScreen: String? = null

    private data class Generation(val token: Any, val gate: AtomicBoolean, val client: PostHogInterface, val installation: String)
    private data class Pending(val generation: Generation, val event: UsageEvent, val properties: Map<String, String>)
    private var providers: Map<String, String> = emptyMap()
    private var providerNamesRead = false
    private val held = ArrayDeque<Pending>()
    private val epochLock = Any()
    @Volatile private var epoch: Generation? = null

    init {
        if (loadProviders) CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            AppSettingsRepository(context.applicationContext).settings.collect { settings ->
                providersReady(ReportedProviders.of(settings))
            }
        }
        if (choice.enabled && token.isNotBlank()) startSafely() else directory.deleteRecursively()
    }

    override fun setScreen(screen: String) {
        currentScreen = screen
    }

    override fun beginSession(): (UsageEvent) -> Unit {
        val token = epoch?.token ?: return {}
        return { event ->
            val current = epoch
            if (current?.token === token) admit(current, event, emptyMap())
        }
    }

    override fun beginForeground(): (Map<String, String>) -> Unit {
        val started = epoch ?: return {}
        return { properties -> admit(started, UsageEvent.APP_FOREGROUNDED, properties) }
    }

    override fun capture(event: UsageEvent, properties: Map<String, String>) {
        val started = epoch ?: return
        beforeAdmission()
        admit(started, event, properties)
    }

    private fun admit(started: Generation, event: UsageEvent, properties: Map<String, String>) {
        val pending = synchronized(epochLock) {
            if (epoch !== started || !started.gate.get()) return
            val item = Pending(started, event, properties)
            if (!providerNamesRead) {
                if (held.size < HELD_LIMIT) {
                    held.addLast(item)
                    null
                } else item
            } else item.copy(properties = providers + properties)
        }
        if (pending != null) dispatch(pending)
    }

    private fun dispatch(pending: Pending) {
        beforeDispatch()
        val generation = pending.generation
        if (generation.gate.get()) {
            runCatching {
                generation.client.capture(pending.event.wireName, distinctId = generation.installation, properties = pending.properties)
            }
        }
    }

    internal fun providersReady(values: Map<String, String>) {
        val pending = synchronized(epochLock) {
            providers = values
            providerNamesRead = true
            held.map { it.copy(properties = values + it.properties) }.also { held.clear() }
        }
        pending.forEach(::dispatch)
    }

    override suspend fun setEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        synchronized(this@PostHogUsageReporting) {
            if (choice.enabled == enabled) return@synchronized
            if (!enabled) {
                synchronized(epochLock) {
                    epoch = null
                    gate.set(false)
                    held.clear()
                }
                transport?.dispatcher?.cancelAll()
            }
            val next = ReportingChoice(
                enabled = enabled,
                installation = UUID.randomUUID().toString(),
                fossConsent = when {
                    !enabled -> false
                    requireFossConsent -> true
                    else -> choice.fossConsent
                },
            )
            try {
                preference.write(next)
            } finally {
                if (!enabled) stop()
            }
            choice = next
            state.value = enabled
            if (enabled && token.isNotBlank()) startSafely()
        }
    }

    private fun startSafely() {
        try {
            start()
        } catch (_: Exception) {
            stop()
        }
    }

    @Suppress("DEPRECATION")
    private fun start() {
        // Each identity queues in its own folder, so a write that outlived a
        // previous opt-out can never be sent under the new identity.
        val installation = choice.installation
        val storage = File(directory, installation)
        directory.listFiles()?.filter { it != storage }?.forEach { it.deleteRecursively() }
        val sending = AtomicBoolean(true)
        val crashing = AtomicBoolean(false)
        gate = sending
        val http = OkHttpClient.Builder()
            .callTimeout(5, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                if (!sending.get() || crashing.get() || chain.request().url.encodedPath !in setOf("/batch/", "/batch")) {
                    throw IOException("Reporting disabled")
                }
                chain.proceed(chain.request())
            }.build()
        transport = http
        val config = PostHogConfig(
            projectToken = token,
            host = host,
            preloadFeatureFlags = false,
            remoteConfig = false,
            personProfiles = PersonProfiles.NEVER,
            setDefaultPersonProperties = false,
            sessionReplay = false,
            surveys = false,
            queueProvider = { settings, api, endpoint, prefix, executor ->
                val spec = when (endpoint) {
                    PostHogApiEndpoint.BATCH -> EndpointSpec.batch(settings, api, prefix)
                    PostHogApiEndpoint.SNAPSHOT -> EndpointSpec.snapshot(settings, api, prefix)
                }
                PostHogQueue(settings, spec, executor).also { queues += it to executor }
            },
        ).apply {
            httpClient = http
            storagePrefix = storage.absolutePath
            replayStoragePrefix = File(storage, "replay").absolutePath
            logsStoragePrefix = File(storage, "logs").absolutePath
            persistOptOut = false
            debug = false
            addBeforeSend { event ->
                if (!sending.get()) null else {
                    @Suppress("UNCHECKED_CAST")
                    val exception = event.properties?.get("\$exception_list") as? List<Map<String, Any>>
                    val crashContext = ReportingPayload.crashContext(event.properties)
                    ReportingPayload.properties(
                        event.event,
                        BuildConfig.VERSION_NAME,
                        exception,
                        crashContext,
                        event.properties ?: emptyMap(),
                        BuildConfig.FLAVOR,
                    )?.let {
                        PostHogEvent(event.event, installation, it.toMutableMap(), event.timestamp, event.uuid)
                    }
                }
            }
        }
        val target = PostHog.with(config)
        client = target
        synchronized(epochLock) { epoch = Generation(Any(), sending, target, installation) }
        val priorHandler = Thread.getDefaultUncaughtExceptionHandler()
        previousHandler = priorHandler
        crashHandler = Thread.UncaughtExceptionHandler { thread, error ->
            try {
                if (sending.get() && crashing.compareAndSet(false, true)) {
                    // Uploads share the executor that saves the crash; the
                    // interrupted batch stays on disk for the next launch.
                    http.dispatcher.cancelAll()
                    val runtime = Runtime.getRuntime()
                    val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
                    val maxMb = runtime.maxMemory() / (1024L * 1024L)
                    val crashContext = CrashContext(
                        screen = currentScreen,
                        heapUsedMb = usedMb,
                        heapMaxMb = maxMb,
                    )
                    val worker = Thread({
                        try {
                            beforeCrashDispatch()
                            if (!sending.get()) return@Thread
                            target.capture(
                                "\$exception",
                                distinctId = installation,
                                properties = ReportingPayload.properties(
                                    "\$exception",
                                    BuildConfig.VERSION_NAME,
                                    ReportingPayload.exception(error),
                                    crashContext,
                                    distribution = BuildConfig.FLAVOR,
                                ),
                            )
                        } catch (_: Throwable) {
                        } finally {
                            afterCrashDispatch()
                        }
                    }, "usage-crash-persistence").apply { isDaemon = true }
                    worker.start()
                    worker.join(2_000)
                }
            } catch (_: Throwable) {
            } finally {
                priorHandler?.uncaughtException(thread, error)
            }
        }.also(Thread::setDefaultUncaughtExceptionHandler)
    }

    internal fun flush() {
        client?.flush()
    }

    @Synchronized
    internal fun stop() {
        synchronized(epochLock) {
            epoch = null
            gate.set(false)
            held.clear()
        }
        transport?.dispatcher?.cancelAll()
        if (Thread.getDefaultUncaughtExceptionHandler() === crashHandler) {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
        crashHandler = null
        previousHandler = null
        client?.optOut()
        client?.close()
        client = null
        queues.forEach { (queue, executor) ->
            try {
                queue.clear()
                executor.submit {}.get(5, TimeUnit.SECONDS)
                executor.shutdown()
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) executor.shutdownNow()
            } catch (_: Exception) {
                executor.shutdownNow()
            }
        }
        queues.clear()
        directory.deleteRecursively()
        transport?.connectionPool?.evictAll()
        transport = null
    }
}
