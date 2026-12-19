package com.multistremio

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.LoadResponse.Companion.addDuration
import com.lagradost.cloudstream3.LoadResponse.Companion.addImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.addScore
import com.lagradost.cloudstream3.LoadResponse.Companion.addTrailer
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import java.util.Locale
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

private const val FIRST_BATCH_GRACE_MS = 250L
private const val FIRST_BATCH_MAX_WAIT_MS = 1_200L
private const val SUBTITLE_POST_STREAM_WAIT_CAP_MS = 2_500L
private const val SINGLE_EXTRACTOR_TIMEOUT_MS = 8_000L
private const val EXTRACTOR_POST_STREAM_WAIT_CAP_MS = 4_000L
private val YEAR_REGEX = Regex("""\d{4}""")

/** Use a fresh request gate for independent fan-outs such as search and metadata fallback. */
private suspend fun <T, R> List<T>.boundedAmap(
    maxConcurrent: Int = 8,
    transform: suspend (T) -> R,
): List<R> = boundedConcurrentMap(Semaphore(maxConcurrent.coerceAtLeast(1)), transform)

/**
 * One CloudStream provider that fronts any number of Stremio addons.
 * Addons, filters and sorting are configured in the plugin settings (see SettingsUi).
 */
class MultiStremio : MainAPI() {
    override var name = "Addension"
    override var mainUrl = "https://addension.multistremio.invalid" // never requested directly; only needed by the API
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime, TvType.Live, TvType.AudioBook, TvType.Others)

    /** Running item count per catalog, used as Stremio's `skip` for the next page. */
    private val skipOffsets = CatalogOffsetCache()

    private val noAddonsMessage =
        "No addons configured. Open Settings > Extensions > Addension (gear icon) and add an addon."

    // Row visibility and ordering are shared with Settings > Catalog rows.
    // External extension providers are scanned on a worker thread and served from a short-lived cache.
    override val mainPage: List<MainPageData>
        get() {
            val settings = Config.snapshot()
            // The homepage row list is requested synchronously. Do not gate imported rows on
            // the asynchronous provider scan: saved configuration is enough to register them.
            // getMainPage awaits provider resolution before delegating the actual row request.
            val rows = HomeRows.resolve(settings, null) { Config.manifestOf(it) }
                .asSequence()
                .filter { it.visibleOnHome }
                .mapNotNull { homeRow ->
                    val external = homeRow.external
                    if (external != null) {
                        homeRow.key to MainPageData(
                            HomeRows.homeTitle(homeRow, settings),
                            Json.toJson(ExternalPageRef(homeRow.key)),
                            external.horizontalImages,
                        )
                    } else {
                        val addon = homeRow.addon ?: return@mapNotNull null
                        val type = homeRow.type ?: return@mapNotNull null
                        val id = homeRow.catalogId ?: return@mapNotNull null
                        homeRow.key to MainPageData(
                            HomeRows.homeTitle(homeRow, settings),
                            Json.toJson(CatalogRef(addon.id, type, id)),
                            false,
                        )
                    }
                }
                .toList()

            return if (rows.isEmpty()) listOf(MainPageData("Addension", "{}", false)) else rows.map { it.second }
        }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse? {
        val settings = Config.snapshot()
        // External rows delegate to the provider that originally owns the selected homepage row.
        val externalKey = Json.parse<ExternalPageRef>(request.data)?.key
        if (!externalKey.isNullOrBlank()) {
            val selected = settings.externalRows.firstOrNull {
                it.key == externalKey && it.enabled
            } ?: return newHomePageResponse(request, emptyList(), false)
            // The provider scan runs off the main thread and may not have populated the
            // cache when CloudStream first asks for this homepage row. Await its result rather
            // than returning a permanently empty first page from a cold cache.
            val installed = ExternalHomeRows.resolve(selected, ExternalHomeRowsCache.awaitRows())
                ?: return newHomePageResponse(request, emptyList(), false)

            return try {
                installed.provider.getMainPage(
                    page,
                    MainPageRequest(installed.row.name, installed.row.data, installed.row.horizontalImages),
                ) ?: newHomePageResponse(request, emptyList(), false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A broken external provider row must not take down MultiStremio's other rows.
                newHomePageResponse(request, emptyList(), false)
            }
        }

        val ref = Json.parse<CatalogRef>(request.data)
        val type = ref?.t
        val catalogId = ref?.c
        if (ref == null || type == null || catalogId == null) throw ErrorLoadingException(noAddonsMessage)
        val addon = settings.addons.firstOrNull { it.id == ref.a && it.enabled && it.useCatalogs }
            ?: throw ErrorLoadingException("This addon was removed, disabled or no longer used for catalogs. Pull to refresh the home page.")

        val manifest = Config.manifestOf(addon)
        if (manifest?.supports("catalog", type, null) != true) {
            throw ErrorLoadingException("This addon no longer provides the catalog resource for this content type. Refresh the home page.")
        }
        val catalog = manifest.catalogs?.firstOrNull { it.type == type && it.id == catalogId }
            ?: throw ErrorLoadingException("This catalog is no longer available. Refresh the home page.")
        val supportsSkip = catalog.supportsExtra("skip")
        if (page > 1 && !supportsSkip) return newHomePageResponse(request, emptyList(), false)

        val key = request.data
        if (page <= 1) {
            skipOffsets.remove(key)
            Config.removeCatalogOffset(key)
        }
        // Recover offsets and last page fingerprints persisted before a process kill so deep
        // scrolling resumes cleanly and still stops if an addon repeats page items.
        val skip = if (page <= 1) 0 else (
            skipOffsets.get(key)
                ?: Config.loadCatalogOffsetEntry(key)?.also { (offset, fp) -> skipOffsets.put(key, offset, fp) }?.first
                ?: return newHomePageResponse(request, emptyList(), false)
        )
        val previousFingerprint = if (skip > 0) skipOffsets.getFingerprint(key) else null
        val catalogResult = StremioClient.catalogDetailed(
            addon, type, catalogId, if (skip > 0) "skip=$skip" else null,
            timeoutSec = addon.timeoutSec ?: settings.timeoutSec,
            retryOnce = settings.retryFailedAddonOnce,
        )
        if (catalogResult.failed && skip > 0) {
            // Preserve the existing offset so transient failures on a deep page don't wipe scroll state.
            return newHomePageResponse(request, emptyList(), false)
        }
        val metas = catalogResult.items
        val currentFingerprint = CatalogOffsetCache.fingerprint(metas)
        val repeatedPage = skip > 0 && previousFingerprint != null && currentFingerprint == previousFingerprint
        val hasNext = supportsSkip && metas.isNotEmpty() && !repeatedPage
        if (hasNext) {
            val nextSkip = skip + metas.size
            skipOffsets.put(key, nextSkip, currentFingerprint)
            Config.saveCatalogOffset(key, nextSkip, currentFingerprint)
        } else {
            skipOffsets.remove(key)
            Config.removeCatalogOffset(key)
        }

        val rowCatalogKey = catalogOrderKey(addon.id, type, catalogId)
        val items = if (repeatedPage) emptyList() else metas.mapNotNull { it.toSearchResponse(addon.id, type, catalogKey = rowCatalogKey) }
        return newHomePageResponse(request, items, hasNext)
    }

    override suspend fun search(query: String): List<SearchResponse>? {
        val q = Urls.encodeComponent(query)
        val settings = Config.snapshot()
        val separateCatalogKeys = OtherSearchRows.dedicatedCatalogKeys(settings)
        val jobs = mutableListOf<Triple<AddonConfig, String, String>>() // addon, type, catalog id
        for (addon in settings.addons) {
            if (!addon.enabled || !addon.useCatalogs) continue
            val manifest = Config.manifestOf(addon) ?: continue
            for (c in manifest.catalogs.orEmpty()) {
                val type = c.type ?: continue
                val id = c.id ?: continue
                val rowKey = catalogOrderKey(addon.id, type, id)
                if (
                    rowKey !in separateCatalogKeys &&
                    manifest.supports("catalog", type, null) &&
                    c.isSearchable()
                ) {
                    jobs += Triple(addon, type, id)
                }
            }
        }
        if (jobs.isEmpty()) return emptyList()

        val results = SearchFanout.collect(jobs, settings.maxParallelAddonRequests) { (addon, type, id) ->
            StremioClient.catalog(
                addon, type, id, "search=$q", timeoutSec = addon.timeoutSec ?: settings.timeoutSec,
                retryOnce = settings.retryFailedAddonOnce,
            ).map { Triple(addon.id, type, it) }
        }
        return SearchMetaDeduplication.unique(results)
            .mapNotNull { (addonId, fallbackType, meta) ->
                meta.toSearchResponse(addonId, fallbackType)
            }
    }

    override suspend fun load(url: String): LoadResponse? {
        val ref = Json.parse<ItemRef>(url) ?: throw ErrorLoadingException("Invalid item")
        val type = ref.t ?: "movie"
        val id = ref.i ?: throw ErrorLoadingException("Invalid item id")

        val fetchedMeta = findMeta(ref, type, id)
        val catalogMeta = ref.otherMeta?.toMeta(id, type)
        val meta = if (ref.otherSource) mergeOtherMeta(fetchedMeta, catalogMeta) else fetchedMeta
        val title = meta?.name ?: ref.n ?: id
        val poster = if (ref.otherSource) ref.p ?: meta?.poster else meta?.poster ?: ref.p
        val metaId = meta?.id ?: id
        val tvType = StremioMediaTypes.toCloudStream(type)
        val videos = meta?.videos.orEmpty().filter { !it.id.isNullOrBlank() }
        val yr = yearOf(meta)

        val decorate: suspend LoadResponse.() -> Unit = {
            posterUrl = poster
            backgroundPosterUrl = meta?.background
            logoUrl = meta?.logo
            plot = meta?.description
            this.year = yr
            tags = (meta?.genres ?: meta?.genre)?.filter { it.isNotBlank() }
            addScore(meta?.imdbRating?.toString())
            addDuration(meta?.runtime)
            addActors(meta?.cast?.filter { it.isNotBlank() })
            if (metaId.startsWith("tt")) addImdbId(metaId)
            val trailers = meta?.trailers.orEmpty().mapNotNull { t -> t.source?.takeIf { it.isNotBlank() } } +
                meta?.trailerStreams.orEmpty().mapNotNull { t -> t.ytId?.takeIf { it.isNotBlank() } }
            if (trailers.isNotEmpty()) addTrailer(trailers.distinct().map { "https://www.youtube.com/watch?v=$it" })
        }

        if (tvType == TvType.Live) {
            return newLiveStreamLoadResponse(title, url, Json.toJson(StreamRef(type, metaId, metaId, catalogKey = ref.catalogKey))) { decorate() }
        }
        if (type == "movie" || (type != "series" && videos.isEmpty())) {
            val movieType = if (tvType == TvType.Anime) TvType.AnimeMovie else tvType
            return newMovieLoadResponse(title, url, movieType, Json.toJson(StreamRef(type, metaId, metaId, catalogKey = ref.catalogKey))) { decorate() }
        }

        val episodes = videos.mapIndexed { idx, v ->
            val episodeNumber = v.episode ?: v.number ?: (idx + 1)
            val data = StreamRef(type, v.id, metaId, v.season, episodeNumber, catalogKey = ref.catalogKey)
            newEpisode(data) {
                val upcoming = isUpcoming(v.released?.take(10))
                val episodeTitle = v.name?.takeIf { it.isNotBlank() }
                    ?: v.title?.takeIf { it.isNotBlank() }
                    ?: "Episode $episodeNumber"
                this.name = episodeTitle + if (upcoming) " [UPCOMING]" else ""
                this.season = v.season
                this.episode = episodeNumber
                this.posterUrl = v.thumbnail
                this.description = v.overview ?: v.description
                addDate(v.released?.take(10))
            }
        }.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 }))
        return newTvSeriesLoadResponse(title, url, tvType, episodes) {
            decorate()
            // A missing metadata response is not evidence that a series is upcoming.
            if (meta == null && type == "series") comingSoon = false
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val ref = Json.parse<StreamRef>(data)
        if (ref == null) {
            val runId = StreamDiagnostics.begin()
            StreamDiagnostics.record(
                runId, "Addension", "StreamRef", 0L, "INVALID_STREAM_REF", 0,
                errorType = if (data.isBlank()) "BlankData" else "UnparseableJson",
            )
            StreamDiagnostics.finish(runId, 0, 0, 0, 0, 0)
            return false
        }
        val type = ref.t ?: "movie"
        val id = ref.i?.takeIf { it.isNotBlank() }
        if (id == null) {
            val runId = StreamDiagnostics.begin()
            StreamDiagnostics.record(
                runId, "Addension", "StreamRef", 0L, "MISSING_STREAM_ID", 0,
                errorType = "Type_${type.take(24)}",
            )
            StreamDiagnostics.finish(runId, 0, 0, 0, 0, 0)
            return false
        }
        val settings = Config.snapshot()
        val diagnosticRunId = StreamDiagnostics.begin()
        val requestStartedNanos = System.nanoTime()

        val streamAddons = settings.addons.withIndex()
            .filter { (_, a) -> a.enabled && a.useStreams && Config.manifestOf(a)?.supports("stream", type, id) == true }
        if (streamAddons.isEmpty()) {
            StreamDiagnostics.record(
                diagnosticRunId, "Addension", "Routing", 0L, "NO_MATCHING_STREAM_ADDON", 0,
                errorType = "Type_${type.take(24)}_Enabled_${settings.addons.count { it.enabled && it.useStreams }}",
            )
        }
        val subAddons = if (settings.fetchSubtitles) {
            settings.addons.filter { a ->
                a.enabled && a.useSubtitles && Config.manifestOf(a)?.supports("subtitles", type, id) == true
            }
        } else emptyList()

        // Stream and subtitle providers each have bounded concurrency, kept separate so slow
        // trailing stream addons cannot starve subtitle lookups once a playable link emits.
        val requestLimiter = Semaphore(settings.maxParallelAddonRequests)
        val subtitleLimiter = Semaphore(settings.maxParallelAddonRequests.coerceIn(1, 8))
        StreamDiagnostics.setExpectedStreamAddons(diagnosticRunId, streamAddons.size)

        return try {
            coroutineScope {
            // Each addon publishes its parsed result as soon as it completes. Unlike the old
            // await-all fan-out, a slow addon can no longer block the first playable batch.
            val streamResults = Channel<List<ParsedStream>>(Channel.UNLIMITED)
            val streamJobs = streamAddons.map { (index, addon) ->
                async {
                    val queuedAt = System.nanoTime()
                    val converted = try {
                        requestLimiter.withPermit {
                            val queueWaitMs = (System.nanoTime() - queuedAt) / 1_000_000L
                            val raw = StremioClient.streams(
                                addon, type, id, diagnosticRunId, queueWaitMs,
                                timeoutSec = addon.timeoutSec ?: settings.timeoutSec,
                                retryOnce = settings.retryFailedAddonOnce,
                            )
                            val parseStarted = System.nanoTime()
                            var parseErrors = 0
                            var lastParseErrorType: String? = null
                            val parsed = raw.mapNotNull { stream ->
                                try {
                                    StreamParser.parsed(index, addon.name, stream, addon.id)
                                } catch (e: Exception) {
                                    parseErrors++
                                    lastParseErrorType = e.javaClass.simpleName
                                    null
                                }
                            }
                            if (parseErrors > 0) {
                                StreamDiagnostics.record(
                                    diagnosticRunId, addon.name, "Parse", 0L,
                                    "PARSE_ERROR", parseErrors,
                                    errorType = lastParseErrorType,
                                )
                            }
                            StreamDiagnostics.recordStage(
                                diagnosticRunId, "parse",
                                (System.nanoTime() - parseStarted) / 1_000_000L,
                            )
                            if (parsed.any { it.isDirect || it.isMagnet }) {
                                StreamDiagnostics.markFirstPlayableResult(diagnosticRunId)
                            }
                            parsed
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // One malformed addon must not discard valid results from other addons.
                        StreamDiagnostics.record(
                            diagnosticRunId, addon.name, "Streams", 0L,
                            "PIPELINE_ERROR", 0,
                            errorType = e.javaClass.simpleName,
                        )
                        emptyList()
                    }
                    StreamDiagnostics.recordStreamAddonCompleted(diagnosticRunId)
                    streamResults.send(converted)
                }
            }

            // Do not submit subtitle requests to the shared semaphore yet. Stream addon jobs
            // are given an uncontended first opportunity to return a playable link.
            var subtitleDeferred: Deferred<List<RawSubtitle>>? = null

            val allParsed = ArrayList<ParsedStream>()
            val allPlayable = ArrayList<ParsedStream>()
            val extractorJobs = ArrayList<Job>()
            val extractorLimiter = Semaphore(minOf(4, settings.maxParallelAddonRequests.coerceAtLeast(1)))
            val catalogConfig = ref.catalogKey?.let { settings.catalogFilters[it] }
            val (effectiveFilter, effectiveSort, catalogExtraFilter) =
                resolveCatalogStreamRules(settings.filter, settings.sort, catalogConfig)
            val catalogExtraPrepared = catalogExtraFilter?.let { StreamFilter.PreparedFilter(it) }
            val defaultAddonRule = AddonFilterRule()
            val addonLimits = settings.addonLimits()
            val addonFilterRules = when {
                catalogConfig != null && !catalogConfig.useUniversalFilter && !catalogConfig.useCatalogFilter ->
                    settings.addons.withIndex().associate { (index, addon) ->
                        index to AddonFilterRule(
                            useUniversalFilter = false,
                            addonFilter = if (addon.useAddonFilter) addon.addonFilter else null,
                        )
                    }
                catalogConfig != null && !catalogConfig.useUniversalFilter && catalogConfig.useCatalogFilter ->
                    settings.addons.withIndex().associate { (index, addon) ->
                        index to AddonFilterRule(
                            useUniversalFilter = true,
                            addonFilter = if (addon.useAddonFilter) addon.addonFilter else null,
                        )
                    }
                else -> settings.addonFilterRules()
            }
            val universalPrepared = StreamFilter.PreparedFilter(effectiveFilter)
            val preparedAddonFilters = buildMap<Int, StreamFilter.PreparedFilter>(addonFilterRules.size) {
                addonFilterRules.forEach { (addonIndex, rule) ->
                    rule.addonFilter?.let { put(addonIndex, StreamFilter.PreparedFilter(it)) }
                }
            }
            val streamProcessor = IncrementalStreamProcessor(
                filter = effectiveFilter,
                sort = effectiveSort,
                addonFilters = addonFilterRules,
                preparedUniversal = universalPrepared,
                preparedAddonFilters = preparedAddonFilters,
            )
            val emissionTracker = StreamEmissionTracker(effectiveFilter, addonLimits, addonFilterRules)
            val wantedSubs = settings.subtitleLanguages.map { subtitleKey(it) }.toSet()
            val sentSubs = HashSet<String>()
            val fallbackSubs = LinkedHashMap<String, String>()
            val callbackLock = Any()
            var emitted = false
            var emittedLinks = 0
            var completedAddons = 0
            var firstBatchEmitted = false
            var firstPlayableDeadlineNanos: Long? = null
            val subtitleStartGate = SubtitleRequestStartGate()

            val safeSubtitleCallback: (SubtitleFile) -> Unit = { sub ->
                synchronized(callbackLock) { subtitleCallback(sub) }
            }
            val safeLinkCallback: (ExtractorLink) -> Unit = { link ->
                synchronized(callbackLock) { callback(link) }
            }

            // Start subtitle lookups only after a playable callback has been sent. When no link
            // exists, subtitle tracks cannot be used and should not delay the no-results response.
            val startSubtitleRequestsIfReady: () -> Unit = {
                if (subtitleStartGate.tryStart(firstPlayableLinkEmitted = emittedLinks > 0)) {
                    subtitleDeferred = async {
                        subAddons.map { addon ->
                            async {
                                val queuedAt = System.nanoTime()
                                try {
                                    subtitleLimiter.withPermit {
                                        val queueWaitMs = (System.nanoTime() - queuedAt) / 1_000_000L
                                        StreamDiagnostics.markSubtitleRequestsStarted(diagnosticRunId)
                                        StremioClient.subtitles(
                                            addon, type, id, diagnosticRunId, queueWaitMs,
                                            timeoutSec = addon.timeoutSec ?: settings.timeoutSec,
                                            retryOnce = settings.retryFailedAddonOnce,
                                        )
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    emptyList()
                                }
                            }
                        }.awaitAll().flatten()
                    }
                }
            }

            fun launchExternalBatch(candidates: List<ParsedStream>) {
                if (candidates.isEmpty()) return
                val targets = candidates.sortedBy { it.addonIndex }.mapNotNull { stream ->
                    val yt = stream.raw.ytId
                    val external = stream.raw.externalUrl
                    val hasPrimaryTarget = !stream.raw.url.isNullOrBlank() || !stream.raw.infoHash.isNullOrBlank()
                    val target = when {
                        hasPrimaryTarget -> null
                        !yt.isNullOrBlank() -> "https://www.youtube.com/watch?v=$yt"
                        !external.isNullOrBlank() -> external
                        else -> null
                    } ?: return@mapNotNull null
                    val rule = addonFilterRules[stream.addonIndex] ?: defaultAddonRule
                    if (!StreamFilter.passes(stream, universalPrepared, rule, preparedAddonFilters[stream.addonIndex])) {
                        return@mapNotNull null
                    }
                    if (catalogExtraPrepared != null && !StreamFilter.passes(stream, catalogExtraPrepared, defaultAddonRule, null)) {
                        return@mapNotNull null
                    }
                    if (!emissionTracker.tryTakeExternal(stream)) return@mapNotNull null
                    target
                }
                val extractorTimeoutMs = minOf(
                    settings.timeoutSec.coerceIn(5, 180) * 1_000L,
                    SINGLE_EXTRACTOR_TIMEOUT_MS,
                )
                for (target in targets) {
                    extractorJobs += launch {
                        val singleStarted = System.nanoTime()
                        val extractorLoaded = try {
                            extractorLimiter.withPermit {
                                withTimeoutOrNull(extractorTimeoutMs) {
                                    loadExtractor(target, safeSubtitleCallback, safeLinkCallback)
                                } ?: false
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                        StreamDiagnostics.recordStage(
                            diagnosticRunId, "extractors",
                            (System.nanoTime() - singleStarted) / 1_000_000L,
                        )
                        if (extractorLoaded) {
                            synchronized(callbackLock) {
                                emitted = true
                                emittedLinks++
                                startSubtitleRequestsIfReady()
                            }
                        }
                    }
                }
            }

            suspend fun emitAvailablePlayable(reserveForPending: Boolean = true) {
                val pipelineStarted = System.nanoTime()
                val pendingAddons = (streamJobs.size - completedAddons).coerceAtLeast(0)
                val reserveSlots = if (reserveForPending && pendingAddons > 0 && effectiveFilter.maxTotal > 1) {
                    minOf(pendingAddons, effectiveFilter.maxTotal / 2)
                } else 0
                val newLinks = streamProcessor.nextSortedBatch(emissionTracker, reserveGlobalSlots = reserveSlots)
                StreamDiagnostics.recordStage(
                    diagnosticRunId, "pipeline",
                    (System.nanoTime() - pipelineStarted) / 1_000_000L,
                )
                if (newLinks.isEmpty()) return
                val emissionStarted = System.nanoTime()
                for (stream in newLinks) {
                    emitStream(
                        stream, settings, sentSubs, fallbackSubs, wantedSubs, callbackLock,
                        subtitleCallback, callback, diagnosticRunId,
                        overrideAppQuality = effectiveSort.overrideAppQuality,
                    )
                    synchronized(callbackLock) {
                        emitted = true
                        emittedLinks++
                        startSubtitleRequestsIfReady()
                    }
                }
                StreamDiagnostics.recordStage(
                    diagnosticRunId, "emission",
                    (System.nanoTime() - emissionStarted) / 1_000_000L,
                )
            }

            // Collect addon results until the first playable result arrives. Then gather a
            // short grace batch so nearby fast addons can contribute before the initial sort
            // without waiting for slow endpoints.
            while (completedAddons < streamJobs.size) {
                var timedOut = false
                val result = if (!firstBatchEmitted && firstPlayableDeadlineNanos != null) {
                    val remainingNanos = firstPlayableDeadlineNanos!! - System.nanoTime()
                    val remainingMs = if (remainingNanos <= 0L) 0L
                        else (remainingNanos + 999_999L) / 1_000_000L
                    if (remainingMs == 0L) {
                        timedOut = true
                        null
                    } else {
                        withTimeoutOrNull(remainingMs) { streamResults.receive() }.also {
                            if (it == null) timedOut = true
                        }
                    }
                } else {
                    streamResults.receive()
                }

                if (result != null) {
                    completedAddons++
                    allParsed.addAll(result)
                    val batchPlayable = ArrayList<ParsedStream>()
                    val batchExternal = ArrayList<ParsedStream>()
                    for (stream in result) {
                        if (stream.isDirect || stream.isMagnet) {
                            allPlayable += stream
                            if (catalogExtraPrepared == null || StreamFilter.passes(stream, catalogExtraPrepared, defaultAddonRule, null)) {
                                batchPlayable += stream
                            }
                        } else if (!stream.raw.ytId.isNullOrBlank() || !stream.raw.externalUrl.isNullOrBlank()) {
                            batchExternal += stream
                        }
                    }
                    // Resolve YouTube/external targets immediately as addons finish so slow
                    // trailing stream addons do not block external extractors.
                    if (batchExternal.isNotEmpty()) launchExternalBatch(batchExternal)
                    val batchHasPlayable = batchPlayable.isNotEmpty()
                    if (batchHasPlayable) {
                        val ingestStarted = System.nanoTime()
                        streamProcessor.ingest(batchPlayable)
                        StreamDiagnostics.recordStage(
                            diagnosticRunId, "pipeline",
                            (System.nanoTime() - ingestStarted) / 1_000_000L,
                        )
                    }
                    if (
                        settings.progressiveLinks &&
                        !firstBatchEmitted &&
                        firstPlayableDeadlineNanos == null &&
                        batchHasPlayable
                    ) {
                        val graceDeadline = System.nanoTime() + FIRST_BATCH_GRACE_MS * 1_000_000L
                        val maximumDeadline = requestStartedNanos + FIRST_BATCH_MAX_WAIT_MS * 1_000_000L
                        firstPlayableDeadlineNanos = minOf(graceDeadline, maximumDeadline)
                    }
                }

                if (
                    !firstBatchEmitted &&
                    firstPlayableDeadlineNanos != null &&
                    (timedOut || completedAddons >= streamJobs.size)
                ) {
                    val beforeFirstBatch = synchronized(callbackLock) { emittedLinks }
                    emitAvailablePlayable()
                    val afterFirstBatch = synchronized(callbackLock) { emittedLinks }
                    StreamDiagnostics.markFirstBatchLinks(
                        diagnosticRunId, afterFirstBatch - beforeFirstBatch,
                    )
                    firstBatchEmitted = true
                } else if (firstBatchEmitted && result != null) {
                    // Later addons append their new, locally sorted links as they finish.
                    emitAvailablePlayable()
                }
            }

            // A lookup with no playable results, or no eligible stream addons, still records
            // completion. Ensure all children have returned and flush any reserved global slots.
            streamJobs.forEach { it.await() }
            val beforeFinalFlush = synchronized(callbackLock) { emittedLinks }
            emitAvailablePlayable(reserveForPending = false)
            if (!firstBatchEmitted) {
                val afterFinalFlush = synchronized(callbackLock) { emittedLinks }
                StreamDiagnostics.markFirstBatchLinks(
                    diagnosticRunId, afterFinalFlush - beforeFinalFlush,
                )
            }
            val keptAfterFilters = emissionTracker.emittedCount

            if (extractorJobs.isNotEmpty()) {
                val extractorWaitCapMs = minOf(
                    settings.timeoutSec.coerceIn(5, 180) * 1_000L,
                    EXTRACTOR_POST_STREAM_WAIT_CAP_MS,
                )
                withTimeoutOrNull(extractorWaitCapMs) { extractorJobs.joinAll() }
                    ?: extractorJobs.forEach { it.cancel() }
            }
            // Includes external/YouTube extractor links as well as direct and magnet links.
            StreamDiagnostics.markAllPlayableLinksEmitted(diagnosticRunId)

            // Keep the previous completion contract for subtitle callbacks, but bound trailing waits
            // so a hung subtitle addon cannot hold the player spinner open indefinitely.
            val subtitleWaitStarted = System.nanoTime()
            val subtitlesWereRequested = subtitleDeferred != null
            val subtitleWaitCapMs = minOf(settings.timeoutSec.coerceIn(5, 180) * 1_000L, SUBTITLE_POST_STREAM_WAIT_CAP_MS)
            val subtitles = subtitleDeferred?.let { deferred ->
                withTimeoutOrNull(subtitleWaitCapMs) { deferred.await() }
                    ?: run {
                        deferred.cancel()
                        emptyList()
                    }
            }.orEmpty()
            StreamDiagnostics.recordStage(
                diagnosticRunId, "subtitle_wait",
                (System.nanoTime() - subtitleWaitStarted) / 1_000_000L,
            )
            if (subtitlesWereRequested) {
                StreamDiagnostics.markSubtitleCompletion(diagnosticRunId, subAddons.size)
            }
            val pendingSubtitles = mutableListOf<Pair<String, String>>()
            synchronized(callbackLock) {
                for (subtitle in subtitles) {
                    val url = subtitle.url?.takeIf { it.isNotBlank() } ?: continue
                    val code = subtitle.lang ?: "und"
                    val label = subtitleName(code)
                    if (wantedSubs.isNotEmpty() && subtitleKey(code) !in wantedSubs) {
                        fallbackSubs.putIfAbsent(url, label)
                        continue
                    }
                    if (!sentSubs.add(url)) continue
                    pendingSubtitles += label to url
                }
                if (wantedSubs.isNotEmpty() && sentSubs.isEmpty() && fallbackSubs.isNotEmpty()) {
                    fallbackSubs.forEach { (url, label) ->
                        if (sentSubs.add(url)) {
                            pendingSubtitles += label to url
                        }
                    }
                }
            }
            for ((label, url) in pendingSubtitles) {
                val subFile = newSubtitleFile(label, url)
                synchronized(callbackLock) { subtitleCallback(subFile) }
            }

            val finalEmittedLinks = synchronized(callbackLock) { emittedLinks }
            val finalEmitted = synchronized(callbackLock) { emitted }
            StreamDiagnostics.finish(
                diagnosticRunId,
                rawStreams = allParsed.size,
                addonSubtitles = subtitles.size,
                playableCandidates = allPlayable.size,
                keptAfterFilters = keptAfterFilters,
                emittedLinks = finalEmittedLinks,
                filterCandidates = allPlayable,
            )
            finalEmitted
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val frame = t.stackTrace.firstOrNull { it.className.startsWith("com.multistremio.") }
            val location = frame?.let { "${it.fileName ?: it.className.substringAfterLast('.')}:${it.lineNumber}" }
            StreamDiagnostics.record(
                diagnosticRunId, "Addension", "Runtime", 0L, "UNHANDLED_ERROR", 0,
                errorType = listOfNotNull(t.javaClass.simpleName, location).joinToString("@").take(80),
            )
            StreamDiagnostics.finish(diagnosticRunId, 0, 0, 0, 0, 0)
            false
        }
    }

    private suspend fun emitStream(
        p: ParsedStream,
        settings: Settings,
        sentSubs: MutableSet<String>,
        fallbackSubs: MutableMap<String, String>,
        wantedSubs: Set<String>,
        callbackLock: Any,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
        diagnosticRunId: Long,
        overrideAppQuality: Boolean = settings.sort.overrideAppQuality,
    ) {
        val label = StreamLabels.build(p, settings.detailedLabels, settings.streamFormat)
        val quality = StreamLabels.linkQuality(p.info.resolution, overrideAppQuality)
            ?: Qualities.Unknown.value
        val hints = p.raw.behaviorHints
        val headers = StreamRequestHeaders.from(hints)
        val referer = StreamRequestHeaders.referer(headers)

        val url = p.raw.url
        if (!url.isNullOrBlank()) {
            val link = newExtractorLink(p.addonName, label, url) {
                this.quality = quality
                this.headers = headers
                this.referer = referer
            }
            synchronized(callbackLock) { callback(link) }
        } else if (!p.raw.infoHash.isNullOrBlank()) {
            val magnet = Urls.magnet(
                p.raw.infoHash,
                hints?.filename ?: p.raw.title?.lineSequence()?.firstOrNull(),
                p.raw.sources,
                p.raw.fileIdx,
            )
            val link = newExtractorLink(p.addonName, label, magnet, ExtractorLinkType.MAGNET) {
                this.quality = quality
            }
            synchronized(callbackLock) { callback(link) }
        }
        // Timestamp immediately after the playable callback, before any inline subtitle work.
        StreamDiagnostics.markFirstPlayableLink(diagnosticRunId)
        val inlineSubtitles = mutableListOf<Pair<String, String>>()
        synchronized(callbackLock) {
            for (s in p.raw.subtitles.orEmpty()) {
                val su = s.url?.takeIf { it.isNotBlank() } ?: continue
                val language = s.lang ?: "und"
                val subLabel = subtitleName(language)
                if (wantedSubs.isNotEmpty() && subtitleKey(language) !in wantedSubs) {
                    fallbackSubs.putIfAbsent(su, subLabel)
                    continue
                }
                if (!sentSubs.add(su)) continue
                inlineSubtitles += subLabel to su
            }
        }
        for ((subLabel, su) in inlineSubtitles) {
            val subFile = newSubtitleFile(subLabel, su)
            synchronized(callbackLock) { subtitleCallback(subFile) }
        }
    }

    // ---- helpers ------------------------------------------------------------------------

    private fun mergeOtherMeta(primary: Meta?, catalog: Meta?): Meta? {
        if (primary == null) return catalog
        if (catalog == null) return primary
        return primary.copy(
            id = primary.id ?: catalog.id,
            type = primary.type ?: catalog.type,
            name = primary.name?.takeIf { it.isNotBlank() } ?: catalog.name,
            // The catalog endpoint is the authoritative source for its search-card poster.
            poster = catalog.poster?.takeIf { it.isNotBlank() } ?: primary.poster,
            background = primary.background ?: catalog.background,
            logo = primary.logo ?: catalog.logo,
            description = primary.description?.takeIf { it.isNotBlank() } ?: catalog.description,
            releaseInfo = primary.releaseInfo ?: catalog.releaseInfo,
            runtime = primary.runtime ?: catalog.runtime,
            imdbRating = primary.imdbRating ?: catalog.imdbRating,
            year = primary.year ?: catalog.year,
            genres = primary.genres?.takeIf { it.isNotEmpty() } ?: catalog.genres,
            genre = primary.genre?.takeIf { it.isNotEmpty() } ?: catalog.genre,
            cast = primary.cast?.takeIf { it.isNotEmpty() } ?: catalog.cast,
        )
    }

    /** Origin addon first (with a brief head start), then fallback meta addons in parallel. */
    private suspend fun findMeta(ref: ItemRef, type: String, id: String): Meta? {
        val settings = Config.snapshot()
        val candidates = settings.addons
            .filter { it.enabled && it.useMeta && Config.manifestOf(it)?.supports("meta", type, id) == true }
        val origin = candidates.firstOrNull { it.id == ref.a }
        val alternatives = candidates.filter { it.id != origin?.id }
        return MetadataResolver.resolve(
            origin = origin,
            alternatives = alternatives,
            otherSource = ref.otherSource,
            maxConcurrent = settings.maxParallelAddonRequests,
        ) { addon ->
            StremioClient.meta(
                addon, type, id, addon.timeoutSec ?: settings.timeoutSec, settings.retryFailedAddonOnce,
            )
        }
    }

    internal fun Meta.toSearchResponse(
        addonId: String,
        fallbackType: String,
        otherSource: Boolean = false,
        catalogKey: String? = null,
    ): SearchResponse? {
        val metaId = id ?: return null
        val title = name ?: return null
        val t = type?.takeIf { it.isNotBlank() } ?: fallbackType
        val url = Json.toJson(
            ItemRef(
                addonId, t, metaId, title, poster,
                otherSource = otherSource,
                otherMeta = if (otherSource) toPreview() else null,
                catalogKey = catalogKey,
            ),
        )
        val tvType = StremioMediaTypes.toCloudStream(t)
        return if (tvType == TvType.Live) {
            newLiveSearchResponse(title, url, tvType, fix = false) { posterUrl = poster }
        } else {
            newMovieSearchResponse(title, url, tvType, fix = false) {
                posterUrl = poster
                year = yearOf(this@toSearchResponse)
                score = Score.from10(imdbRating?.toString())
            }
        }
    }

    private fun typeLabel(t: String): String = when (t.lowercase()) {
        "movie" -> "Movies"
        "series" -> "Series"
        "anime" -> "Anime"
        "tv" -> "TV"
        "channel" -> "Channels"
        "audiobook", "audio_book", "book", "books" -> "Audiobooks"
        else -> t.replaceFirstChar { it.uppercase() }
    }

    private fun yearOf(m: Meta?): Int? {
        if (m == null) return null
        val fromYear = m.year?.toString()?.let { YEAR_REGEX.find(it)?.value }
        val fromInfo = m.releaseInfo?.let { YEAR_REGEX.find(it)?.value }
        return (fromYear ?: fromInfo)?.toIntOrNull()
    }

    private fun resolveSubtitleLanguageName(code: String): String? {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return null
        return Locale.forLanguageTag(trimmed.replace('_', '-'))
            .getDisplayLanguage(Locale.ENGLISH)
            .takeIf { it.isNotBlank() && !it.equals(trimmed, ignoreCase = true) }
    }

    private fun subtitleName(code: String): String =
        resolveSubtitleLanguageName(code) ?: code

    /** Canonicalize ISO codes, BCP-47 tags, display names and CloudStream language aliases. */
    private fun subtitleKey(code: String): String {
        val raw = code.trim()
        return Langs.normalize(resolveSubtitleLanguageName(raw) ?: raw)
    }
}
