package com.multistremio

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.TvType

// ---------------------------------------------------------------------------------------------
// Stremio addon protocol models (https://github.com/Stremio/stremio-addon-sdk)
// Every field is nullable/defaulted because addons in the wild are sloppy.
// ---------------------------------------------------------------------------------------------

@JsonIgnoreProperties(ignoreUnknown = true)
data class Manifest(
    @param:JsonProperty("id") val id: String? = null,
    @param:JsonProperty("name") val name: String? = null,
    @param:JsonProperty("version") val version: String? = null,
    @param:JsonProperty("description") val description: String? = null,
    @param:JsonProperty("logo") val logo: String? = null,
    /** Either plain strings ("stream") or objects {name, types, idPrefixes}. */
    @param:JsonProperty("resources") val resources: List<Any>? = null,
    @param:JsonProperty("types") val types: List<String>? = null,
    @param:JsonProperty("idPrefixes") val idPrefixes: List<String>? = null,
    @param:JsonProperty("catalogs") val catalogs: List<ManifestCatalog>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ManifestCatalog(
    @param:JsonProperty("type") val type: String? = null,
    @param:JsonProperty("id") val id: String? = null,
    @param:JsonProperty("name") val name: String? = null,
    @param:JsonProperty("extra") val extra: List<ExtraProp>? = null,
    /** Legacy form of `extra`. */
    @param:JsonProperty("extraSupported") val extraSupported: List<String>? = null,
    @param:JsonProperty("extraRequired") val extraRequired: List<String>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ExtraProp(
    @param:JsonProperty("name") val name: String? = null,
    @param:JsonProperty("isRequired") val isRequired: Boolean? = null,
    @param:JsonProperty("options") val options: List<String>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class MetaResponse(
    @param:JsonProperty("meta") val meta: Meta? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class Meta(
    @param:JsonProperty("id") val id: String? = null,
    @param:JsonProperty("type") val type: String? = null,
    @param:JsonProperty("name") val name: String? = null,
    @param:JsonProperty("poster") val poster: String? = null,
    @param:JsonProperty("background") val background: String? = null,
    @param:JsonProperty("logo") val logo: String? = null,
    @param:JsonProperty("description") val description: String? = null,
    @param:JsonProperty("releaseInfo") val releaseInfo: String? = null,
    @param:JsonProperty("runtime") val runtime: String? = null,
    /** Sometimes a string, sometimes a number. */
    @param:JsonProperty("imdbRating") val imdbRating: Any? = null,
    @param:JsonProperty("year") val year: Any? = null,
    @param:JsonProperty("genres") val genres: List<String>? = null,
    @param:JsonProperty("genre") val genre: List<String>? = null,
    @param:JsonProperty("cast") val cast: List<String>? = null,
    @param:JsonProperty("trailers") val trailers: List<MetaTrailer>? = null,
    @param:JsonProperty("trailerStreams") val trailerStreams: List<MetaTrailerStream>? = null,
    @param:JsonProperty("videos") val videos: List<Video>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class MetaTrailer(
    @param:JsonProperty("source") val source: String? = null,
    @param:JsonProperty("type") val type: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class MetaTrailerStream(
    @param:JsonProperty("ytId") val ytId: String? = null,
    @param:JsonProperty("title") val title: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class Video(
    @param:JsonProperty("id") val id: String? = null,
    @param:JsonProperty("title") val title: String? = null,
    @param:JsonProperty("name") val name: String? = null,
    @param:JsonProperty("season") val season: Int? = null,
    @param:JsonProperty("episode") val episode: Int? = null,
    @param:JsonProperty("number") val number: Int? = null,
    @param:JsonProperty("released") val released: String? = null,
    @param:JsonProperty("thumbnail") val thumbnail: String? = null,
    @param:JsonProperty("overview") val overview: String? = null,
    @param:JsonProperty("description") val description: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class RawSubtitle(
    @param:JsonProperty("id") val id: String? = null,
    @param:JsonProperty("url") val url: String? = null,
    @param:JsonProperty("lang") val lang: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class RawStream(
    @param:JsonProperty("name") val name: String? = null,
    @param:JsonProperty("title") val title: String? = null,
    @param:JsonProperty("description") val description: String? = null,
    @param:JsonProperty("url") val url: String? = null,
    @param:JsonProperty("ytId") val ytId: String? = null,
    @param:JsonProperty("externalUrl") val externalUrl: String? = null,
    @param:JsonProperty("infoHash") val infoHash: String? = null,
    @param:JsonProperty("fileIdx") val fileIdx: Int? = null,
    @param:JsonProperty("sources") val sources: List<String>? = null,
    @param:JsonProperty("subtitles") val subtitles: List<RawSubtitle>? = null,
    @param:JsonProperty("behaviorHints") val behaviorHints: BehaviorHints? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class BehaviorHints(
    @param:JsonProperty("filename") val filename: String? = null,
    @param:JsonProperty("videoSize") val videoSize: Any? = null, // number or numeric string
    @param:JsonProperty("bingeGroup") val bingeGroup: String? = null,
    @param:JsonProperty("notWebReady") val notWebReady: Boolean? = null,
    @param:JsonProperty("proxyHeaders") val proxyHeaders: ProxyHeaders? = null,
    @param:JsonProperty("headers") val headers: Map<String, String>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ProxyHeaders(
    @param:JsonProperty("request") val request: Map<String, String>? = null,
)

// ---------------------------------------------------------------------------------------------
// References that travel through CloudStream as JSON strings (search url / episode data).
// Short keys keep the strings small.
// ---------------------------------------------------------------------------------------------

/** Points at an external installed extension homepage row; stored as MainPageData.data. */
data class ExternalPageRef(
    @param:JsonProperty("key") val key: String = "",
)

/** Points at a catalog entry; stored as the SearchResponse url. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ItemRef(
    @param:JsonProperty("a") val a: String? = null, // addon id the entry came from
    @param:JsonProperty("t") val t: String? = null, // stremio type
    @param:JsonProperty("i") val i: String? = null, // stremio id
    @param:JsonProperty("n") val n: String? = null, // name (fallback if no meta addon answers)
    @param:JsonProperty("p") val p: String? = null, // poster (fallback)
    @param:JsonProperty("o") val otherSource: Boolean = false, // do not mix in unrelated metadata providers
    @param:JsonProperty("x") val otherMeta: MetaPreview? = null, // small catalog-owned metadata fallback
    @param:JsonProperty("k") val catalogKey: String? = null, // homepage catalog row key for per-catalog filters
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class MetaPreview(
    @param:JsonProperty("name") val name: String? = null,
    @param:JsonProperty("poster") val poster: String? = null,
    @param:JsonProperty("background") val background: String? = null,
    @param:JsonProperty("logo") val logo: String? = null,
    @param:JsonProperty("description") val description: String? = null,
    @param:JsonProperty("releaseInfo") val releaseInfo: String? = null,
    @param:JsonProperty("runtime") val runtime: String? = null,
    @param:JsonProperty("imdbRating") val imdbRating: Any? = null,
    @param:JsonProperty("year") val year: Any? = null,
    @param:JsonProperty("genres") val genres: List<String>? = null,
    @param:JsonProperty("genre") val genre: List<String>? = null,
    @param:JsonProperty("cast") val cast: List<String>? = null,
)

fun Meta.toPreview(): MetaPreview = MetaPreview(
    name = name,
    poster = poster,
    background = background,
    logo = logo,
    description = description,
    releaseInfo = releaseInfo,
    runtime = runtime,
    imdbRating = imdbRating,
    year = year,
    genres = genres,
    genre = genre,
    cast = cast,
)

fun MetaPreview.toMeta(id: String, type: String): Meta = Meta(
    id = id,
    type = type,
    name = name,
    poster = poster,
    background = background,
    logo = logo,
    description = description,
    releaseInfo = releaseInfo,
    runtime = runtime,
    imdbRating = imdbRating,
    year = year,
    genres = genres,
    genre = genre,
    cast = cast,
)

/** Points at something playable; stored as the loadLinks `data` string. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class StreamRef(
    @param:JsonProperty("t") val t: String? = null, // stremio type
    @param:JsonProperty("i") val i: String? = null, // id to request streams for (video id for series)
    @param:JsonProperty("m") val m: String? = null, // parent meta id
    @param:JsonProperty("s") val s: Int? = null,
    @param:JsonProperty("e") val e: Int? = null,
    @param:JsonProperty("k") val catalogKey: String? = null, // homepage catalog row key for per-catalog filters
)

/** Points at one catalog on one addon; stored as MainPageData.data. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class CatalogRef(
    @param:JsonProperty("a") val a: String? = null,
    @param:JsonProperty("t") val t: String? = null,
    @param:JsonProperty("c") val c: String? = null,
)

/**
 * Maps Stremio's free-form media types to CloudStream's concrete content types.
 *
 * Stremio addons can define custom media types such as "audiobook". Leaving those as generic
 * Others makes CloudStream treat them as an unrelated media category and can hide the results
 * when the provider does not advertise that concrete type.
 */
object StremioMediaTypes {
    /** Canonical Stremio content type, kept independent of the CloudStream API for testing. */
    fun canonicalType(type: String?): String = when (
        type?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')
    ) {
        "movie" -> "movie"
        "series" -> "series"
        "anime" -> "anime"
        "tv", "channel" -> "tv"
        "audiobook", "audio_book", "book", "books" -> "audiobook"
        else -> "other"
    }

    fun toCloudStream(type: String?): TvType = when (canonicalType(type)) {
        "movie" -> TvType.Movie
        "series" -> TvType.TvSeries
        "anime" -> TvType.Anime
        "tv" -> TvType.Live
        "audiobook" -> TvType.AudioBook
        else -> TvType.Others
    }
}

// ---------------------------------------------------------------------------------------------
// Manifest helpers (extension functions so Jackson never sees them)
// ---------------------------------------------------------------------------------------------

private fun typeAndPrefixMatch(
    types: List<String>?,
    prefixes: List<String>?,
    type: String?,
    id: String?,
): Boolean {
    if (type != null && !types.isNullOrEmpty() && types.none { it.equals(type, ignoreCase = true) }) return false
    if (id != null && !prefixes.isNullOrEmpty() && prefixes.none { id.startsWith(it) }) return false
    return true
}

/** Does this addon offer [resource] ("stream", "meta", "subtitles", "catalog") for this type/id? */
fun Manifest.supports(resource: String, type: String?, id: String?): Boolean {
    val list = resources ?: return false
    for (r in list) {
        when (r) {
            is String ->
                if (r == resource && typeAndPrefixMatch(types, idPrefixes, type, id)) return true
            is Map<*, *> ->
                if (r["name"] == resource) {
                    val t = (r["types"] as? List<*>)?.filterIsInstance<String>() ?: types
                    val p = (r["idPrefixes"] as? List<*>)?.filterIsInstance<String>() ?: idPrefixes
                    if (typeAndPrefixMatch(t, p, type, id)) return true
                }
        }
    }
    return false
}

fun Manifest.hasResource(resource: String): Boolean {
    val list = resources ?: return false
    return list.any { (it is String && it == resource) || (it is Map<*, *> && it["name"] == resource) }
}

/** Minimum manifest shape needed to show and route a Stremio addon in MultiStremio. */
fun Manifest.isUsableByMultiStremio(): Boolean =
    !name.isNullOrBlank() && !resources.isNullOrEmpty()

/**
 * Drops unusable metadata before deduplicating search results. Some addons return an item with
 * an ID but no title; that must not reserve the ID and suppress a usable result from another addon.
 */
object SearchMetaDeduplication {
    fun unique(items: List<Triple<String, String, Meta>>): List<Triple<String, String, Meta>> {
        val seen = HashSet<String>()
        return items.filter { (_, fallbackType, meta) ->
            val id = meta.id?.takeIf { it.isNotBlank() } ?: return@filter false
            if (meta.name.isNullOrBlank()) return@filter false
            val type = meta.type?.takeIf { it.isNotBlank() } ?: fallbackType
            seen.add("$type:$id")
        }
    }
}

/** Names of all extras this catalog accepts (modern `extra` plus legacy `extraSupported`). */
fun ManifestCatalog.extraNames(): Set<String> =
    (extra.orEmpty().mapNotNull { it.name } + extraSupported.orEmpty()).toSet()

fun ManifestCatalog.supportsExtra(name: String): Boolean = name in extraNames()

/** Extras that MUST be sent (e.g. search-only catalogs). */
fun ManifestCatalog.requiredExtras(): Set<String> =
    (extra.orEmpty().filter { it.isRequired == true }.mapNotNull { it.name } + extraRequired.orEmpty()).toSet()

/** True when the catalog can be shown as a plain home-page row (no mandatory extras). */
fun ManifestCatalog.isHomeCatalog(): Boolean = requiredExtras().isEmpty()

/** True when the catalog can answer a free-text search. */
fun ManifestCatalog.isSearchable(): Boolean = supportsExtra("search") && (requiredExtras() - "search").isEmpty()
