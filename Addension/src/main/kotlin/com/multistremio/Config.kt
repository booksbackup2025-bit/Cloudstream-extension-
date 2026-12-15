package com.multistremio

import android.content.Context
import android.content.SharedPreferences
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

data class ArrayParseResult<T>(val items: List<T>, val status: String)

object Json {
    val mapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)

    inline fun <reified T> parse(text: String?): T? {
        if (text.isNullOrBlank()) return null
        return try {
            mapper.readValue<T>(text)
        } catch (e: Exception) {
            null
        }
    }

    fun toJson(value: Any?): String = mapper.writeValueAsString(value)

    /** Parses element by element and reports malformed responses without discarding valid entries. */
    inline fun <reified T> parseArrayDetailed(text: String?, field: String): ArrayParseResult<T> {
        if (text.isNullOrBlank()) return ArrayParseResult(emptyList(), "EMPTY_BODY")
        val root = try {
            mapper.readTree(text)
        } catch (e: Exception) {
            return ArrayParseResult(emptyList(), "INVALID_JSON")
        }
        val arr = root?.get(field) ?: return ArrayParseResult(emptyList(), "MISSING_ARRAY")
        if (!arr.isArray) return ArrayParseResult(emptyList(), "MISSING_ARRAY")
        if (arr.size() == 0) return ArrayParseResult(emptyList(), "EMPTY")
        val out = ArrayList<T>(arr.size())
        var rejected = 0
        for (node in arr) {
            if (node.isNull) {
                rejected++
                continue
            }
            val item = try {
                mapper.treeToValue(node, T::class.java)
            } catch (e: Exception) {
                null
            }
            if (item == null) rejected++ else out.add(item)
        }
        val status = when {
            out.isEmpty() -> "INVALID_ITEMS"
            rejected > 0 -> "PARTIAL"
            else -> "OK"
        }
        return ArrayParseResult(out, status)
    }
    inline fun <reified T> parseArray(text: String?, field: String): List<T> =
        parseArrayDetailed<T>(text, field).items
}

enum class SimpleHttpStatus {
    OK,
    EMPTY_BODY,
    HTTP_ERROR,
    TIMEOUT,
    DNS_ERROR,
    INVALID_URL,
    BODY_TOO_LARGE,
    NETWORK_ERROR,
}

data class SimpleHttpResult(
    val body: String?,
    val status: SimpleHttpStatus,
    val httpCode: Int? = null,
)

/** Blocking HTTP used only by settings/background threads (the provider uses CloudStream's `app`). */
object SimpleHttp {
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024

    /** Backwards-compatible body-only helper for addon creation and manifest refresh. */
    fun get(url: String, timeoutMs: Int = 20000): String? =
        getDetailed(url, timeoutMs).body

    /** Returns transport outcome and HTTP status without exposing the requested URL. */
    fun getDetailed(url: String, timeoutMs: Int = 20000): SimpleHttpResult {
        val parsedUrl = try {
            URL(url)
        } catch (_: java.net.MalformedURLException) {
            return SimpleHttpResult(null, SimpleHttpStatus.INVALID_URL)
        }

        val conn = try {
            parsedUrl.openConnection() as? HttpURLConnection
        } catch (_: Exception) {
            null
        } ?: return SimpleHttpResult(null, SimpleHttpStatus.INVALID_URL)

        return try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CloudStream-Addension")
            val code = conn.responseCode
            if (code !in 200..299) {
                SimpleHttpResult(null, SimpleHttpStatus.HTTP_ERROR, code)
            } else if (conn.contentLength >= 0 && conn.contentLength > MAX_RESPONSE_BYTES) {
                SimpleHttpResult(null, SimpleHttpStatus.BODY_TOO_LARGE, code)
            } else {
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                conn.inputStream.use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > MAX_RESPONSE_BYTES) {
                            return SimpleHttpResult(null, SimpleHttpStatus.BODY_TOO_LARGE, code)
                        }
                        output.write(buffer, 0, count)
                    }
                }
                val body = output.toString(Charsets.UTF_8.name())
                if (body.isBlank()) SimpleHttpResult(body, SimpleHttpStatus.EMPTY_BODY, code)
                else SimpleHttpResult(body, SimpleHttpStatus.OK, code)
            }
        } catch (_: java.net.SocketTimeoutException) {
            SimpleHttpResult(null, SimpleHttpStatus.TIMEOUT)
        } catch (_: java.net.UnknownHostException) {
            SimpleHttpResult(null, SimpleHttpStatus.DNS_ERROR)
        } catch (_: java.net.MalformedURLException) {
            SimpleHttpResult(null, SimpleHttpStatus.INVALID_URL)
        } catch (_: Exception) {
            SimpleHttpResult(null, SimpleHttpStatus.NETWORK_ERROR)
        } finally {
            conn.disconnect()
        }
    }
}

object Hashing {
    fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        val hex = "0123456789abcdef"
        return buildString(bytes.size * 2) {
            for (byte in bytes) {
                val unsigned = byte.toInt() and 0xff
                append(hex[unsigned ushr 4])
                append(hex[unsigned and 0x0f])
            }
        }
    }
}

object Config {
    private const val PREFS = "multistremio"
    private const val KEY = "settings_v1"
    private const val CATALOG_OFFSETS_PREFS = "multistremio_catalog_offsets"
    private const val CATALOG_OFFSETS_KEY = "offsets_v1"
    private const val CATALOG_OFFSET_TTL_MS = 30L * 60L * 1_000L
    private const val CATALOG_OFFSET_MAX_ENTRIES = 128
    const val CINEMETA_URL = "https://v3-cinemeta.strem.io"
    private const val DAILY_REFRESH_MS = 24L * 60 * 60 * 1000
    private const val WEEKLY_REFRESH_MS = 7L * DAILY_REFRESH_MS

    // Small built-in copy so the home page works on first launch; replaced by the live manifest.
    private const val CINEMETA_MANIFEST =
        """{"id":"com.linvo.cinemeta","name":"Cinemeta","version":"3.0.0","resources":["catalog","meta"],""" +
            """"types":["movie","series"],"idPrefixes":["tt"],"catalogs":[""" +
            """{"type":"movie","id":"top","name":"Popular","extra":[{"name":"search"},{"name":"genre"},{"name":"skip"}]},""" +
            """{"type":"series","id":"top","name":"Popular","extra":[{"name":"search"},{"name":"genre"},{"name":"skip"}]}]}"""

    private var prefs: SharedPreferences? = null
    private var offsetPrefs: SharedPreferences? = null
    private val offsetLock = Any()
    private var cachedOffsetStore: SharedPreferences? = null
    private var cachedOffsets: LinkedHashMap<String, SavedCatalogOffset>? = null

    private data class SavedCatalogOffset(
        val offset: Int = 0,
        val savedAtMs: Long = 0L,
        val fingerprint: String? = null,
    )

    @Volatile
    var settings: Settings = Settings()
        private set

    private val parsedCache = ConcurrentHashMap<String, Pair<String, Manifest?>>()
    private val manifestRefreshRunning = AtomicBoolean(false)
    private val persistGeneration = AtomicLong(0L)
    private val persistExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "multistremio-config-persist").apply { isDaemon = true }
    }
    @Volatile private var settingsChangeListener: (() -> Unit)? = null

    fun setOnSettingsChanged(listener: (() -> Unit)?) {
        settingsChangeListener = listener
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext
        prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val newOffsetPrefs = appCtx.getSharedPreferences(CATALOG_OFFSETS_PREFS, Context.MODE_PRIVATE)
        offsetPrefs = newOffsetPrefs
        synchronized(offsetLock) {
            cachedOffsetStore = null
            cachedOffsets = null
        }
        settings = runCatching {
            Json.parse<Settings>(prefs?.getString(KEY, null))?.sanitized()
        }.getOrNull() ?: Settings()
        pruneManifestCache()
        if (!settings.seeded) {
            settings.seeded = true
            if (settings.addons.isEmpty()) {
                settings.addons.add(
                    AddonConfig(
                        id = idFor(CINEMETA_URL), url = CINEMETA_URL, name = "Cinemeta",
                        useStreams = false, useSubtitles = false,
                        manifest = CINEMETA_MANIFEST, manifestFetchedAt = 0L,
                    ),
                )
            }
            save()
        }
        refreshStaleManifestsInBackground()
        thread(start = true, isDaemon = true, name = "multistremio-backup-warmup") {
            runCatching { AutomaticBackupStore(appCtx).list() }
        }
    }

    @Synchronized
    fun save() {
        persistGeneration.incrementAndGet()
        prefs?.edit()?.putString(KEY, Json.toJson(settings))?.apply()
    }

    /** Serializes and persists settings off the caller/UI thread while coalescing rapid edits. */
    private fun scheduleSaveLocked(snapshot: Settings) {
        val targetPrefs = prefs ?: return
        val generation = persistGeneration.incrementAndGet()
        persistExecutor.execute {
            if (persistGeneration.get() != generation) return@execute
            val encoded = Json.toJson(snapshot)
            if (persistGeneration.get() != generation) return@execute
            targetPrefs.edit().putString(KEY, encoded).apply()
        }
    }

    private fun runtimeCacheSignature(s: Settings): List<Any?> = listOf(
        s.timeoutSec,
        s.retryFailedAddonOnce,
        s.addons.map { listOf(it.id, it.url, it.enabled, it.timeoutSec, it.manifestFetchedAt) },
    )

    fun update(block: Settings.() -> Unit) {
        // Persist the change off the main thread while updating Config's in-memory state under lock,
        // and invoke the listener afterwards to prevent lock-order inversions during manifest refresh.
        val (listener, runtimeChanged) = synchronized(this) {
            val previousFilter = settings.filter.deepCopy()
            val previousSort = settings.sort.deepCopy()
            val previousPreset = settings.filterPreset
            val previousActiveProfile = settings.activeProfile
            val previousProfileState = settings.profileSnapshot()
            val previousRuntime = runtimeCacheSignature(settings)
            settings.block()
            if (settings.activeProfile == previousActiveProfile &&
                (previousFilter != settings.filter || previousSort != settings.sort) &&
                settings.filterPreset == previousPreset
            ) {
                settings.filterPreset = "CUSTOM"
            }
            if (settings.activeProfile == previousActiveProfile &&
                settings.activeProfile.isNotBlank() &&
                previousProfileState != settings.profileSnapshot()
            ) {
                settings.profiles[settings.activeProfile] = settings.profileSnapshot()
            }
            pruneManifestCache()
            if (prefs != null) scheduleSaveLocked(settings.snapshot())
            settingsChangeListener to (previousRuntime != runtimeCacheSignature(settings))
        }
        if (runtimeChanged) {
            StremioResponseCache.clear()
            AddonCircuitBreaker.clear()
        }
        notifySettingsChanged(listener)
    }

    fun replace(newSettings: Settings) {
        val listener = synchronized(this) {
            settings = newSettings.sanitized()
            pruneManifestCache()
            if (prefs != null) scheduleSaveLocked(settings.snapshot())
            settingsChangeListener
        }
        StremioResponseCache.clear()
        AddonCircuitBreaker.clear()
        notifySettingsChanged(listener)
    }

    private fun notifySettingsChanged(listener: (() -> Unit)?) {
        try {
            listener?.invoke()
        } catch (error: Exception) {
            android.util.Log.e("MultiStremio", "Settings-change listener failed", error)
        }
    }

    /** Safe read copy for provider work running alongside UI/settings updates. */
    @Synchronized
    fun snapshot(): Settings = settings.snapshot()

    /** Drop parsed manifests for removed addons so repeated add/remove cycles do not leak cache entries. */
    private fun pruneManifestCache() {
        val currentIds = settings.addons.mapTo(HashSet()) { it.id }
        parsedCache.keys.toList().forEach { id ->
            if (id !in currentIds) parsedCache.remove(id)
        }
    }

    /** Collision-resistant ID for newly added addons. Existing saved IDs are not rewritten. */
    fun idFor(url: String): String = Hashing.sha256(url)

    /** Parsed manifest of an addon, cached per manifest text. */
    fun manifestOf(addon: AddonConfig): Manifest? {
        val raw = addon.manifest ?: return null
        val cached = parsedCache[addon.id]
        if (cached != null && cached.first == raw) return cached.second
        val parsed = Json.parse<Manifest>(raw)
        parsedCache[addon.id] = raw to parsed
        return parsed
    }

    /** Downloads and stores a fresh manifest. Blocking; call off the main thread. */
    fun refreshManifest(addon: AddonConfig): Boolean {
        val timeoutMs = ((addon.timeoutSec ?: snapshot().timeoutSec) * 1_000).coerceIn(5_000, 180_000)
        val text = SimpleHttp.get(Urls.manifest(addon.url), timeoutMs = timeoutMs) ?: return false
        val m = Json.parse<Manifest>(text) ?: return false
        if (!m.isUsableByMultiStremio()) return false
        var updated = false
        update {
            // A refresh can finish after the user removes an addon or restores a different backup.
            // Update only the matching addon that is still part of the current settings.
            val current = addons.firstOrNull { it.id == addon.id && it.url == addon.url }
                ?: return@update
            current.manifest = text
            current.manifestFetchedAt = System.currentTimeMillis()
            if (current.name.isBlank()) current.name = m.name ?: current.url
            updated = true
        }
        return updated
    }

    private fun refreshStaleManifestsInBackground() {
        val settingsSnapshot = snapshot()
        val refreshAfterMs = when (settingsSnapshot.manifestRefreshSchedule) {
            "WEEKLY" -> WEEKLY_REFRESH_MS
            "DAILY" -> DAILY_REFRESH_MS
            else -> return
        }
        val now = System.currentTimeMillis()
        val stale = settingsSnapshot.addons.filter { now - it.manifestFetchedAt > refreshAfterMs }
        if (stale.isEmpty() || !manifestRefreshRunning.compareAndSet(false, true)) return

        thread(start = true, isDaemon = true, name = "multistremio-refresh") {
            val executor = Executors.newFixedThreadPool(minOf(3, stale.size))
            try {
                // A few parallel requests avoid waiting through one full timeout per addon while
                // keeping startup network and connection usage bounded on mobile devices.
                val tasks = stale.map { addon ->
                    executor.submit<Boolean> { runCatching { refreshManifest(addon) }.getOrDefault(false) }
                }
                tasks.forEach { runCatching { it.get() } }
            } finally {
                executor.shutdown()
                manifestRefreshRunning.set(false)
            }
        }
    }

    fun refreshManifestsIfDue() = refreshStaleManifestsInBackground()

    fun loadCatalogOffsetEntry(key: String, nowMs: Long = System.currentTimeMillis()): Pair<Int, String?>? = synchronized(offsetLock) {
        val store = offsetPrefs ?: return@synchronized null
        val map = readSavedOffsets(store, nowMs)
        map[key]?.let { it.offset to it.fingerprint }
    }

    fun loadCatalogOffset(key: String, nowMs: Long = System.currentTimeMillis()): Int? =
        loadCatalogOffsetEntry(key, nowMs)?.first

    fun saveCatalogOffset(key: String, offset: Int, nowMs: Long = System.currentTimeMillis()) =
        saveCatalogOffset(key, offset, null, nowMs)

    fun saveCatalogOffset(
        key: String,
        offset: Int,
        fingerprint: String?,
        nowMs: Long = System.currentTimeMillis(),
    ) = synchronized(offsetLock) {
        val store = offsetPrefs ?: return@synchronized
        val map = readSavedOffsets(store, nowMs)
        map.remove(key)
        map[key] = SavedCatalogOffset(
            offset = offset.coerceAtLeast(0),
            savedAtMs = nowMs,
            fingerprint = fingerprint,
        )
        while (map.size > CATALOG_OFFSET_MAX_ENTRIES) {
            val eldest = map.keys.firstOrNull() ?: break
            map.remove(eldest)
        }
        store.edit().putString(CATALOG_OFFSETS_KEY, Json.toJson(map)).apply()
    }

    fun removeCatalogOffset(key: String, nowMs: Long = System.currentTimeMillis()) = synchronized(offsetLock) {
        val store = offsetPrefs ?: return@synchronized
        val map = readSavedOffsets(store, nowMs)
        if (map.remove(key) != null) {
            store.edit().putString(CATALOG_OFFSETS_KEY, Json.toJson(map)).apply()
        }
    }

    private fun readSavedOffsets(store: SharedPreferences, nowMs: Long): LinkedHashMap<String, SavedCatalogOffset> {
        val base = if (cachedOffsetStore === store && cachedOffsets != null) {
            cachedOffsets!!
        } else {
            val raw = store.getString(CATALOG_OFFSETS_KEY, null)
            val parsed = if (raw == null) linkedMapOf() else runCatching {
                Json.mapper.readValue(
                    raw,
                    object : com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, SavedCatalogOffset>>() {},
                )
            }.getOrNull() ?: linkedMapOf()
            cachedOffsetStore = store
            cachedOffsets = parsed
            parsed
        }
        val iterator = base.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            val age = nowMs - entry.savedAtMs
            if (age !in 0L..CATALOG_OFFSET_TTL_MS || entry.offset <= 0) {
                iterator.remove()
            }
        }
        return base
    }
}
