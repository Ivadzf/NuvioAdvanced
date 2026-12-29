package com.nuvio.app.features.usenet

import co.touchlab.kermit.Logger
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamSubtitle
import com.nuvio.app.features.streams.epochMs
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.contentLength
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Runs the engine for [UsenetSidecar]: a child process on Android, a library inside the app on iOS,
 * where an app cannot start one. Either way the engine serves its loopback HTTP API.
 */
internal interface UsenetEngineHost {
    /** Where the engine keeps downloaded NZBs. */
    val nzbCacheDir: String

    /** PEM certificates the engine is to trust; empty when it reads the system's itself. */
    fun certificates(): List<String>

    /**
     * Starts the engine with [bootstrap], the record it reads at startup, and returns its readiness
     * record, {"protocol":1,"port":N}. Throws when it does not start; [mark] names startup steps.
     * Blocks the calling thread.
     */
    fun start(bootstrap: String, mark: (String) -> Unit): String

    fun isRunning(): Boolean

    /** Stops the engine; its sessions and sockets go with it. */
    fun stop()

    fun clearNzbCache()
}

/**
 * Opens Usenet streams in the engine and owns its sessions. All media remains in the engine.
 * Provider secrets only cross an authenticated loopback control request.
 */
internal class UsenetSidecar(
    private val host: UsenetEngineHost,
    private val settings: () -> UsenetConfiguration,
    private val unplayable: UnplayableReleases,
    /** Counts NZB downloads, outcomes and what each provider did; null in unit tests that do not look. */
    private val stats: UsenetSourceStats? = null,
) {
    private val mutex = Mutex()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = createUsenetHttpClient(socketTimeoutMillis = 120_000, requestTimeoutMillis = 150_000)
    /** Downloads an NZB to inject a typed archive password; an NZB is small next to a session open. */
    private val nzbHttp = createUsenetHttpClient(socketTimeoutMillis = 20_000, requestTimeoutMillis = 30_000)
    /** The loopback NZB of the live session, when it opened with a typed password. Guarded by mutex. */
    private var nzbServer: UsenetNzbServerHandle? = null
    private var processProfile: String? = null
    private var endpoint: String? = null
    private var token: String? = null
    private var sessionId: String? = null
    @Volatile private var playbackUrl: String? = null
    private var idleStop: Job? = null
    private val retiredSessions = mutableSetOf<String>() // guarded by mutex

    /** A live session's servers, in the order its open sent them, and what it plays. */
    private class SessionStats(val servers: List<String>, val kind: ContentKind)

    /** By session id; the engine reports each session's providers when it closes. Guarded by mutex. */
    private val sessionStats = mutableMapOf<String, SessionStats>()

    private val _liveMonitor = MutableStateFlow<UsenetLiveMonitor?>(null)

    /**
     * The live session for the monitor (player info and statistics page), updated from the
     * engine's diagnostics while it plays and kept as its summary once it ends. Display names
     * and counts only: no server URL, host or credential is ever put in it.
     */
    val liveMonitor: StateFlow<UsenetLiveMonitor?> = _liveMonitor.asStateFlow()
    private var monitorJob: Job? = null
    private var monitorSessionId: String? = null
    private var monitorProviderNames: List<String> = emptyList()
    private var retirementJob: Job? = null
    private val preparationGuard = SynchronizedObject()
    private var preparationJob: Job? = null
    private var preparationOwner: Any? = null
    private var preparationKey: PreparationKey? = null
    private var preparationGeneration: Any? = null
    // A prefetched session waiting for its Play. Guarded by mutex; the session itself holds the
    // parsed NZB and cached articles, so nothing is kept twice.
    private var preparedStream: StreamItem? = null
    private var preparedKey: PreparationKey? = null
    private var preparedGeneration: Any? = null
    private var preparedExpiry: Job? = null

    /** What makes a prepared session the one a later Play asks for. */
    private data class PreparationKey(
        val nzb: String?, val servers: List<String>, val headers: Map<String, String>,
        val fileIdx: Int?, val selector: String?, val season: Int?, val episode: Int?,
        val configuration: UsenetConfiguration, val profileId: Int?,
        /** Hash of the archive password this open injects, never the password itself. */
        val archivePasswordHash: String?,
    )

    private fun preparationKey(
        stream: StreamItem,
        season: Int?,
        episode: Int?,
        profileId: Int?,
        archivePassword: String? = null,
    ): PreparationKey {
        val configuration = settings()
        val (engineSeason, engineEpisode) = engineEpisode(stream, season, episode)
        return PreparationKey(stream.nzbUrl, stream.nzbServers, nzbHeaders(stream, configuration), stream.fileIdx,
            stream.fileMustInclude, engineSeason, engineEpisode, configuration, profileId,
            archivePassword?.let { UsenetText.sha256Hex(it) })
    }

    /** The release each recent engine URL plays, so playback outcomes reach its entry. */
    private val playingLock = SynchronizedObject()
    private val playing = LruMap<String, StreamItem>(8)

    /** Open timings by engine URL, logged once the first frame shows. */
    private val tracesLock = SynchronizedObject()
    private val traces = LruMap<String, Trace>(4)

    private class Trace(val fast: Boolean, val fastNzb: Boolean) {
        private val lock = SynchronizedObject()
        private val start = TimeSource.Monotonic.markNow()
        val recordedAt = epochMs()
        private val marks = LinkedHashMap<String, Long>()
        var engine: JsonObject = JsonObject(emptyMap())

        fun mark(name: String) = synchronized(lock) {
            if (name !in marks) marks[name] = start.elapsedNow().inWholeMilliseconds
        }

        fun value(name: String, value: Long) = synchronized(lock) {
            if (name !in marks) marks[name] = value
        }

        fun marksJson(): JsonObject = synchronized(lock) { JsonObject(marks.mapValues { JsonPrimitive(it.value) }) }
    }

    /** The player reached step [name] with the engine URL [url]; only its first time counts. */
    fun markStartup(url: String, name: String) {
        synchronized(tracesLock) { traces[url] }?.mark(name)
    }

    /** A measured [value] for the startup of [url], such as how long the video decoder took to set up. */
    fun markStartupValue(url: String, name: String, value: Long) {
        synchronized(tracesLock) { traces[url] }?.value(name, value)
    }

    /** Shares the session mutex so launch and Play cannot start duplicate engines. */
    fun prewarm(): Job = cleanup.launch {
        mutex.withLock {
            if (sessionId != null) return@withLock
            if (!appForeground || !settings().prewarmOnLaunch) {
                stopLocked()
                return@withLock
            }
            try {
                start()
                // Visibility can change while the blocking bootstrap runs.
                if (!appForeground) stopLocked()
            } catch (_: Exception) {
                // Optional startup must not crash browsing; Play retries and reports the error.
                stopLocked()
            }
        }
    }

    /** Results have made Usenet relevant. Warm only Go and its trust roots, for two idle minutes. */
    fun prewarmForSources(): Job = cleanup.launch {
        mutex.withLock {
            if (!appForeground || sessionId != null) return@withLock
            try {
                start()
                if (!appForeground) { stopLocked(); return@withLock }
                if (!settings().prewarmOnLaunch) {
                    idleStop = cleanup.launch {
                        delay(120_000)
                        mutex.withLock { if (sessionId == null) stopLocked() }
                    }
                }
            } catch (_: Exception) { stopLocked() }
        }
    }

    /**
     * Opens [stream] now and keeps it ready for two minutes, so its Play starts from an open
     * session. Only one candidate may own a prepared session; [owner] is the screen asking.
     */
    fun prefetch(owner: Any, stream: StreamItem, season: Int?, episode: Int?, profileId: Int?): Job {
        val key = preparationKey(stream, season, episode, profileId)
        if (!key.configuration.prefetchResults) return Job().apply { complete() }
        return synchronized(preparationGuard) {
            if (preparationOwner === owner && preparationKey == key) return@synchronized preparationJob!!
            preparationJob?.cancel()
            preparationOwner = owner
            preparationKey = key
            val generation = Any()
            preparationGeneration = generation
            cleanup.launch {
                mutex.withLock {
                    // A session that plays is never replaced by a guess.
                    if (!appForeground || !settings().prefetchResults || (sessionId != null && preparedStream == null)) {
                        return@withLock
                    }
                    if (preparedStream != null) releaseSessionLocked()
                    try {
                        val resolved = openLocked(stream, season, episode, profileId)
                        preparedStream = resolved
                        preparedKey = key
                        preparedGeneration = generation
                        preparedExpiry = cleanup.launch {
                            delay(PREPARED_LIFETIME_MS)
                            mutex.withLock {
                                if (preparedGeneration === generation) {
                                    preparedExpiry = null
                                    releaseSessionLocked()
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Optional preparation is silent; Play retries it and reports the error.
                    }
                }
            }.also { preparationJob = it }
        }
    }

    /** Drops the prepared session of [owner], or of anyone when null; a session that plays stays. */
    fun cancelPrefetch(owner: Any? = null): Job {
        val generation = synchronized(preparationGuard) {
            if (owner != null && preparationOwner !== owner) return Job().apply { complete() }
            preparationJob?.cancel()
            preparationJob = null; preparationOwner = null; preparationKey = null
            preparationGeneration.also { preparationGeneration = null }
        }
        return cleanup.launch {
            mutex.withLock { if (generation != null && preparedGeneration === generation) releaseSessionLocked() }
        }
    }

    suspend fun resolve(
        stream: StreamItem,
        season: Int?,
        episode: Int?,
        profileId: Int?,
        archivePassword: String? = null,
        injectedCacheScope: String? = null,
    ): StreamItem {
        var resolved: StreamItem? = null
        try {
            return withContext(Dispatchers.IO) {
                resolveLocked(stream, season, episode, profileId, archivePassword, injectedCacheScope)
                    .also { resolved = it }
            }
        } catch (cancelled: CancellationException) {
            // withContext can discard a successful result when its caller is cancelled during
            // dispatcher handoff. No screen can own it then.
            release(resolved?.url)
            throw cancelled
        }
    }

    private suspend fun resolveLocked(
        stream: StreamItem,
        season: Int?,
        episode: Int?,
        profileId: Int?,
        archivePassword: String?,
        injectedCacheScope: String?,
    ): StreamItem {
        val key = preparationKey(stream, season, episode, profileId, archivePassword)
        val pending = synchronized(preparationGuard) {
            if (preparationKey != key) preparationJob?.cancel()
            preparationJob
        }
        // Joined outside the session mutex, so Play shares an open that is already running.
        pending?.join()
        return mutex.withLock {
            synchronized(preparationGuard) {
                if (preparationJob === pending) {
                    preparationJob = null; preparationOwner = null; preparationKey = null; preparationGeneration = null
                }
            }
            val cached = preparedStream
            if (cached != null && preparedKey == key && host.isRunning()) {
                clearPreparedLocked()
                cached.url?.let { url -> synchronized(tracesLock) { traces[url] }?.mark("prepared_session_reused") }
                return@withLock cached
            }
            if (preparedStream != null) releaseSessionLocked()
            openLocked(stream, season, episode, profileId, archivePassword, injectedCacheScope)
        }
    }

    /**
     * The engine downloads the NZB with these. An addon's User-Agent takes precedence over the
     * download setting; searches have their own independent setting.
     */
    private fun nzbHeaders(stream: StreamItem, configuration: UsenetConfiguration): Map<String, String> {
        val headers = stream.behaviorHints.proxyHeaders?.request.orEmpty()
        return if (headers.keys.any { it.equals(USER_AGENT, ignoreCase = true) }) headers
        else headers + (USER_AGENT to configuration.downloadAgent)
    }

    /**
     * Downloads [stream]'s NZB with the headers the engine would have used, injects [password]
     * into its head, and serves that copy over loopback for the engine to fetch. The download
     * counts as the indexer's grab, once. Failures say what happened without the link, which
     * carries the indexer key, and never carry the password.
     */
    private suspend fun downloadInjectedNzb(
        stream: StreamItem,
        configuration: UsenetConfiguration,
        password: String,
    ): UsenetNzbServerHandle {
        if (!usenetNzbLoopbackSupported) {
            throw UsenetPreparationException(
                "archive-password-unsupported", UsenetPreparationException.Scope.SOURCE,
                failure = "archive-password-unsupported",
            )
        }
        fun failed(detail: String): Nothing = throw UsenetPreparationException(
            "nzb-download:$detail", UsenetPreparationException.Scope.SOURCE, failure = "nzb-download",
        )
        val link = stream.nzbUrl?.takeIf { it.isNotBlank() } ?: failed("no NZB link")
        val url = httpUrlOrNull(link) ?: failed("invalid NZB link")
        if (!url.user.isNullOrEmpty() || !url.password.isNullOrEmpty()) failed("invalid NZB link")
        val response = try {
            nzbHttp.get(link) {
                for ((name, value) in nzbHeaders(stream, configuration)) {
                    // Host and length are the client's to write; an Accept-Encoding of our own
                    // would stop the client decoding a gzipped answer transparently.
                    if (name.equals("Host", true) || name.equals("Content-Length", true) ||
                        name.equals("Accept-Encoding", true)
                    ) continue
                    header(name, value)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed("network error")
        }
        if (!response.status.isSuccess()) failed("HTTP ${response.status.value}")
        if ((response.contentLength() ?: 0) > MAX_NZB_BYTES) failed("NZB too large")
        val bytes = try {
            response.bodyAsChannel().readRemaining(MAX_NZB_BYTES + 1L).readByteArray()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed("network error")
        }
        if (bytes.size > MAX_NZB_BYTES) failed("NZB too large")
        // A gzipped file served as itself, not as a content encoding, is not an NZB to inject into.
        if (bytes.size >= 2 && bytes[0] == 0x1F.toByte() && bytes[1] == 0x8B.toByte()) {
            failed("not an NZB document")
        }
        val injected = try {
            injectNzbPassword(bytes.toLatin1Text(), password).toLatin1Bytes()
        } catch (_: IllegalArgumentException) {
            failed("not an NZB document")
        }
        stats?.grabbed(stream.nzbUrl)
        return try {
            serveUsenetNzb(injected) ?: throw UsenetPreparationException(
                "archive-password-unsupported", UsenetPreparationException.Scope.SOURCE,
                failure = "archive-password-unsupported",
            )
        } catch (e: UsenetPreparationException) {
            throw e
        } catch (_: Exception) {
            failed("local server failed")
        }
    }

    private suspend fun openLocked(
        stream: StreamItem,
        season: Int?,
        episode: Int?,
        profileId: Int?,
        archivePassword: String? = null,
        injectedCacheScope: String? = null,
    ): StreamItem {
        val configuration = settings()
        val trace = Trace(configuration.fastMkvStartup, configuration.fastNzbFetch)
        var previousId = sessionId
        var openedId: String? = null
        // The loopback NZB this open serves, once it has one; the live session's stays up until
        // this open replaces it, and a failed open closes only its own.
        var injectedServer: UsenetNzbServerHandle? = null
        return try {
            trace.mark("resolve_lock_acquired")
            // With a typed password the app downloads the NZB and injects it before the engine is
            // touched, so a failed download leaves a playing session exactly as it was.
            val injectedUrl = archivePassword?.let { password ->
                trace.mark("nzb_download")
                downloadInjectedNzb(stream, configuration, password).also { injectedServer = it }.url
            }
            start(trace)
            previousId = sessionId
            trace.mark("engine_ready")
            val request = buildJsonObject {
                put("keepSessionId", previousId ?: "")
                if (archivePassword == null) {
                    // The NZB URL carries the indexer key, so profiles of one account share its cache
                    // entry and a profile switch does not download it again.
                    put("cacheScope", "unscoped")
                    put("legacyCacheScope", profileId?.toString() ?: "unscoped")
                } else {
                    // The cached NZB carries the typed password in its index: its scope names the
                    // link without its key and the password, both hashed, so another password
                    // never reads this copy and this one is never read for another.
                    val scope = injectedCacheScope
                        ?: archivePasswordCacheScope(stream.nzbUrl.orEmpty(), archivePassword)
                    put("cacheScope", scope)
                    put("legacyCacheScope", scope)
                }
                put("nzbUrl", injectedUrl ?: stream.nzbUrl)
                put("servers", JsonArray(stream.nzbServers.map(::JsonPrimitive)))
                stream.fileIdx?.let { put("fileIdx", it) }
                stream.fileMustInclude?.let { put("fileMustInclude", it) }
                // A pack's file is picked by the numbering the release was searched by.
                val (engineSeason, engineEpisode) = engineEpisode(stream, season, episode)
                engineSeason?.let { put("season", it) }
                engineEpisode?.let { put("episode", it) }
                // The loopback copy needs no indexer headers, and none are sent to it.
                val headers = if (archivePassword == null) nzbHeaders(stream, configuration) else emptyMap()
                put("headers", JsonObject(headers.mapValues { JsonPrimitive(it.value) }))
                putJsonObject("config") {
                    put("profile", configuration.profile)
                    put("readAhead", configuration.readAhead)
                    put("maxConnections", configuration.maxConnections)
                    put("fastMkvStartup", configuration.fastMkvStartup)
                    put("fastNzbFetch", configuration.fastNzbFetch)
                    put("cacheNzb", configuration.cacheNzb)
                    // Only the loopback copy may come from a private address, and only in this request.
                    put("allowPrivateNetwork", archivePassword != null || configuration.allowPrivateNetwork)
                    put("holeFilling", configuration.holeFilling)
                    put("maxMissingArticles", configuration.maxMissingArticles)
                    put("maxConsecutiveMissing", configuration.maxConsecutiveMissing)
                }
            }
            trace.mark("session_request")
            val result = Json.parseToJsonElement(control("/sessions", request)).jsonObject
            trace.mark("session_response")
            val newId = result.getValue("id").jsonPrimitive.content
            val newPath = result.getValue("path").jsonPrimitive.content
            require(newId.matches(Regex("[0-9a-f]{48}")) && newPath.startsWith("/stream/$newId/"))
            openedId = newId
            // The engine reconciled abandoned sessions before this open.
            retiredSessions.clear()
            val engineUrl = requireNotNull(endpoint)
            val url = UsenetEngineUrls.stream(engineUrl, newId, newPath)
            val nativeSubtitles = (result["subtitles"] as? JsonArray)?.map { element ->
                val item = element.jsonObject
                val subtitleId = item.getValue("id").jsonPrimitive.content
                require(subtitleId.toIntOrNull() != null)
                val filename = item.optString("filename")
                StreamSubtitle(
                    url = "$engineUrl/subtitle/$newId/$subtitleId/${filename.encodeURLParameter()}",
                    language = item.optString("lang", "und"),
                    name = filename.takeIf { it.isNotBlank() },
                )
            }.orEmpty()
            trace.mark("resolved")
            // The NZB stays as the stream's identity; with a URL it is no longer prepared again.
            // The servers carry credentials and are not needed any more.
            val resolved = stream.copy(
                url = url,
                nzbServers = emptyList(),
                externalUrl = null,
                infoHash = null,
                externalSubtitles = stream.externalSubtitles + nativeSubtitles,
                behaviorHints = stream.behaviorHints.copy(
                    proxyHeaders = null,
                    filename = result.getValue("filename").jsonPrimitive.content,
                    videoSize = result.getValue("size").jsonPrimitive.long,
                ),
            )
            // Validate the entire response before replacing a working session.
            currentCoroutineContext().ensureActive()
            sessionId = newId
            playbackUrl = url
            // The new session's loopback NZB replaces the old session's, which is retired below.
            nzbServer?.takeIf { it !== injectedServer }?.close()
            nzbServer = injectedServer
            injectedServer = null
            sessionStats[newId] = SessionStats(stream.nzbServers, if (episode != null) ContentKind.SHOW else ContentKind.MOVIE)
            startMonitorLocked(stream, newId)
            synchronized(playingLock) { playing[url] = stream }
            trace.engine = result["startup"] as? JsonObject ?: JsonObject(emptyMap())
            // Only an NZB the engine says it fetched counts as a download from the indexer. An
            // injected copy was already counted when the app downloaded it, never twice.
            val nzbLookup = (trace.engine["nzbCache"] as? JsonObject)?.optString("lookup")
            if (archivePassword == null && (nzbLookup == "miss" || nzbLookup == "disabled")) {
                stats?.grabbed(stream.nzbUrl)
            }
            synchronized(tracesLock) { traces[url] = trace }
            previousId?.let(::retireSessionLocked)
            resolved
        } catch (e: Exception) {
            // Prefetches open here too, so a release found unplayable before it was chosen counts.
            (e as? UsenetPreparationException)?.failure?.let {
                unplayable.record(stream, it)
                if (it in UnplayableReleases.KINDS) stats?.unavailable(stream.nzbUrl)
            }
            // An open the engine refused never becomes a session to close: what its providers did,
            // such as the articles they lacked, came with the refusal.
            (e as? UsenetPreparationException)?.providers?.let { report ->
                runCatching {
                    stats?.providerSession(stream.nzbServers, if (episode != null) ContentKind.SHOW else ContentKind.MOVIE,
                        report, refused = true, failure = e.failure)
                }
            }
            if (e !is CancellationException) runCatching {
                Logger.withTag("UsenetPrepare").i {
                    "open failed source=\"${stream.name}\" release=\"${stream.title?.lineSequence()?.firstOrNull()}\" " +
                        "kind=${(e as? UsenetPreparationException)?.failure ?: "-"} error=${e::class.simpleName}: " +
                        redacted(e.message.orEmpty())
                }
            }
            // This open never became the session: its loopback NZB goes with it. The playing
            // session's own server is untouched while that session is kept.
            injectedServer?.close()
            if (previousId != null && sessionId == previousId && host.isRunning()) {
                openedId?.let(::retireSessionLocked)
            } else {
                stopLocked()
            }
            throw e
        }
    }

    /**
     * Retry bounded cleanup without delaying playback. A later open also reconciles these IDs,
     * including lost open responses.
     */
    private fun retireSessionLocked(id: String) {
        retiredSessions += id
        if (retirementJob?.isActive == true) return
        retirementJob = cleanup.launch {
            repeat(3) { attempt ->
                if (attempt > 0) delay(1_000L * attempt)
                mutex.withLock {
                    for (retired in retiredSessions.toList()) {
                        val answer = runCatching {
                            withTimeoutOrNull(2_000L) { control("/sessions/$retired", null, delete = true) }
                        }.getOrNull()
                        if (answer != null) {
                            retiredSessions.remove(retired)
                            reportSessionLocked(retired, answer)
                        }
                    }
                }
            }
        }
    }

    /** The release behind [url] showed its first frame: remember it, and log how the open went. */
    fun firstFrame(url: String) {
        synchronized(playingLock) { playing[url] }?.let {
            unplayable.recordPlayed(it)
            stats?.played(it.nzbUrl)
        }
        val trace = synchronized(tracesLock) { traces.remove(url) } ?: return
        trace.mark("first_frame")
        cleanup.launch {
            val engine = mutex.withLock {
                val id = sessionId?.takeIf { url == playbackUrl } ?: return@withLock null
                runCatching {
                    // Diagnostics are optional and this holds the session lock: never wait long.
                    val response = http.get("$endpoint/sessions/$id/diagnostics") {
                        header("Authorization", "Bearer $token")
                        timeout { requestTimeoutMillis = 5_000 }
                    }
                    if (response.status.isSuccess()) Json.parseToJsonElement(response.bodyAsText()).jsonObject else null
                }.getOrNull()
            } ?: trace.engine
            val marks = trace.marksJson()
            runCatching {
                Logger.withTag("UsenetStartup").i {
                    buildJsonObject {
                        put("marksMs", marks)
                        engine["marksMs"]?.let { put("engineMarksMs", it) }
                    }.toString()
                }
            }
            runCatching {
                UsenetStartupReports.save(
                    buildJsonObject {
                        put("fastMkvStartup", trace.fast)
                        put("fastNzbFetch", trace.fastNzb)
                        put("recordedAtMs", trace.recordedAt)
                        put("marksMs", marks)
                        put("engine", engine)
                    }.toString(),
                )
            }
        }
    }

    /** Playback of [url] failed with the engine's [failure] kind; repeatable kinds are remembered. */
    fun playbackFailed(url: String, failure: String?) {
        synchronized(playingLock) { playing[url] }?.let {
            unplayable.record(it, failure)
            if (failure in UnplayableReleases.KINDS) stats?.unavailable(it.nzbUrl)
        }
    }

    /**
     * Only release the session owned by the exiting player. An older screen must not tear down a
     * newer playback session during navigation.
     */
    fun release(url: String?) {
        cleanup.launch { mutex.withLock { if (url != null && url == playbackUrl) releaseSessionLocked() } }
    }

    private suspend fun releaseSessionLocked() {
        clearPreparedLocked()
        val id = sessionId
        sessionId = null; playbackUrl = null
        try {
            if (id != null) {
                val answer = withTimeoutOrNull(2_000L) { control("/sessions/$id", null, delete = true) }
                if (answer == null) { stopLocked(); return }
                reportSessionLocked(id, answer)
            }
        } catch (_: Exception) { stopLocked(); return }
        // The session ending takes its loopback NZB with it.
        nzbServer?.close(); nzbServer = null
        if (!appForeground) { stopLocked(); return }
        idleStop?.cancel()
        if (settings().prewarmOnLaunch) { idleStop = null; return }
        // Keep the initialized Go runtime and trust roots across episode changes, while dropping
        // all provider sockets, credentials and article buffers.
        idleStop = cleanup.launch { delay(30_000); mutex.withLock { if (sessionId == null) stopLocked() } }
    }

    /** Adds what a closed session's providers did, as the engine answered its close, to their statistics. */
    private fun reportSessionLocked(id: String, answer: String) {
        if (id == monitorSessionId) endMonitorLocked(answer)
        val session = sessionStats.remove(id) ?: return
        runCatching { stats?.providerSession(session.servers, session.kind, answer) }
    }

    /**
     * Starts the live monitor for [id]: the indexer that listed the release and each provider's
     * display name are resolved once, from the profile's own sources; an addon's servers, which
     * are no configured provider's, are plain numbered providers. Then the engine's diagnostics
     * are polled while the session lives. Guarded by mutex.
     */
    private fun startMonitorLocked(stream: StreamItem, id: String) {
        monitorJob?.cancel()
        val sources = runCatching { UsenetRepository.sources() }.getOrNull()
        val indexerName = stats?.indexerKeyFor(stream.nzbUrl)
            ?.let { key -> sources?.indexers?.firstOrNull { it.id == key }?.name }
            ?.takeIf { it.isNotBlank() }
        monitorProviderNames = stream.nzbServers.mapIndexed { index, server ->
            val provider = stats?.providerKeyFor(server)
                ?.let { key -> sources?.providers?.firstOrNull { it.id == key } }
            provider?.name?.takeIf { it.isNotBlank() } ?: "Provider ${index + 1}"
        }
        monitorSessionId = id
        val now = epochMs()
        _liveMonitor.value = UsenetLiveMonitor(
            indexerName = indexerName,
            providers = monitorProviderNames.map { UsenetLiveProvider(name = it) },
            startedAtMs = now,
            updatedAtMs = now,
        )
        monitorJob = cleanup.launch {
            while (isActive) {
                delay(MONITOR_POLL_MS)
                val target = mutex.withLock {
                    if (monitorSessionId != id || sessionId != id) return@withLock null
                    val base = endpoint ?: return@withLock null
                    val secret = token ?: return@withLock null
                    base to secret
                } ?: break
                // Diagnostics are optional: a slow or missing answer keeps the last counts.
                val body = runCatching {
                    withTimeoutOrNull(5_000L) {
                        val response = http.get("${target.first}/sessions/$id/diagnostics") {
                            header("Authorization", "Bearer ${target.second}")
                            timeout { requestTimeoutMillis = 5_000 }
                        }
                        if (response.status.isSuccess()) response.bodyAsText() else null
                    }
                }.getOrNull() ?: continue
                mutex.withLock {
                    if (monitorSessionId != id) return@withLock
                    val current = _liveMonitor.value ?: return@withLock
                    _liveMonitor.value = mergeUsenetDiagnostics(
                        current, parseUsenetDiagnostics(body), monitorProviderNames, epochMs(),
                    )
                }
            }
        }
    }

    /** The session ended: fold its close report in and keep the counts as its summary. Guarded by mutex. */
    private fun endMonitorLocked(answer: String? = null) {
        monitorJob?.cancel(); monitorJob = null
        monitorSessionId = null
        val current = _liveMonitor.value ?: return
        val merged = answer?.let {
            mergeUsenetDiagnostics(current, parseUsenetDiagnostics(it), monitorProviderNames, epochMs())
        } ?: current
        _liveMonitor.value = merged.copy(live = false, bytesPerSecond = 0, updatedAtMs = epochMs())
    }

    fun onAppBackgrounded() {
        cancelPrefetch()
        cleanup.launch { mutex.withLock { if (sessionId == null) stopLocked() } }
    }

    private fun clearPreparedLocked() {
        preparedExpiry?.cancel(); preparedExpiry = null
        preparedStream = null; preparedKey = null
        preparedGeneration = null
    }

    fun settingsChanged(): Job {
        // An unused prepared session was opened with the old settings; playback keeps its own.
        val invalidation = cancelPrefetch()
        return cleanup.launch {
            invalidation.join()
            mutex.withLock {
                if (!settings().cacheNzb) runCatching { host.clearNzbCache() }
            }
            prewarm().join()
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun start(trace: Trace? = null) {
        idleStop?.cancel(); idleStop = null
        val cfg = settings()
        // A settings change must not restart the engine underneath the playing source while its
        // replacement is still being prepared. The new memory target applies once no session owns it.
        if (host.isRunning() && endpoint != null &&
            (processProfile == cfg.profile || sessionId != null)) {
            trace?.mark("sidecar_reused")
            return
        }
        trace?.mark("sidecar_starting")
        stopLocked()
        // From the platform's secure random generator.
        val secret = Uuid.random().toHexString() + Uuid.random().toHexString()
        val bootstrap = buildJsonObject {
            put("token", secret)
            put("nzbCacheDir", host.nzbCacheDir)
            put("memoryMiB", when (cfg.profile) {
                UsenetConfiguration.PROFILE_LOW_MEMORY -> 96
                UsenetConfiguration.PROFILE_THROUGHPUT -> 224
                else -> 144
            })
            put("certificates", JsonArray(host.certificates().map(::JsonPrimitive)))
        }.toString()
        try {
            processProfile = cfg.profile
            val record = Json.parseToJsonElement(host.start(bootstrap) { trace?.mark(it) }).jsonObject
            require(record.getValue("protocol").jsonPrimitive.int == 1)
            val port = record.getValue("port").jsonPrimitive.int; require(port in 1..65535)
            endpoint = "http://127.0.0.1:$port"; token = secret
            UsenetEngineUrls.remember(port)
            trace?.mark("sidecar_ready")
        } catch (e: UsenetPreparationException) {
            stopLocked()
            throw e
        } catch (_: Exception) {
            stopLocked()
            throw UsenetPreparationException("The Usenet engine could not start.", UsenetPreparationException.Scope.ENGINE)
        }
    }

    private suspend fun control(path: String, payload: JsonObject?, delete: Boolean = false): String {
        val response = try {
            http.request("$endpoint$path") {
                method = if (delete) HttpMethod.Delete else HttpMethod.Post
                header("Authorization", "Bearer $token")
                if (!delete) setBody(TextContent(payload.toString(), ContentType.Application.Json))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw UsenetPreparationException("Could not reach the Usenet engine.", UsenetPreparationException.Scope.ENGINE)
        }
        val text = try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw IOException("The Usenet engine stopped answering.")
        }
        if (response.status.isSuccess()) return text
        val failure = response.headers["X-Usenet-Failure"]
        val scope = when (failure) {
            "configuration" -> UsenetPreparationException.Scope.ENGINE
            "provider" -> UsenetPreparationException.Scope.PROVIDER
            // Busy can be the previous cancelled open still unwinding.
            else -> UsenetPreparationException.Scope.SOURCE
        }
        throw UsenetPreparationException(
            text.take(240).ifBlank { "The Usenet engine answered HTTP ${response.status.value}." }, scope, failure,
            providers = response.headers["X-Usenet-Providers"],
        )
    }

    private fun stopLocked() {
        clearPreparedLocked()
        retirementJob?.cancel(); retirementJob = null
        retiredSessions.clear()
        // A stopped engine reports nothing more for its sessions.
        sessionStats.clear()
        idleStop?.cancel(); idleStop = null
        endMonitorLocked()
        processProfile = null; endpoint = null; token = null; sessionId = null; playbackUrl = null
        nzbServer?.close(); nzbServer = null
        runCatching { host.stop() }
    }

    companion object {
        const val NZB_CACHE_DIR = "usenet-nzb"
        private const val PREPARED_LIFETIME_MS = 120_000L
        /** How often the live monitor asks the engine what its providers have done. */
        private const val MONITOR_POLL_MS = 2_000L
        /** Largest NZB the app downloads to inject a password into; the engine's own limit is higher. */
        private const val MAX_NZB_BYTES = 64 * 1024 * 1024

        /** [message] with each URL cut to its scheme and host: no path, query, key or login reaches the log. */
        internal fun redacted(message: String): String = redactUrls(message)

        @Volatile var appForeground = true

        /** As org.json's optString: the value as text, or [fallback] when it is absent. */
        private fun JsonObject.optString(name: String, fallback: String = ""): String =
            (this[name] as? JsonPrimitive)?.content ?: fallback
    }
}
