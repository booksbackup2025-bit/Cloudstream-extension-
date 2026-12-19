package com.multistremio

import java.net.URLEncoder
import java.net.URI
import java.util.Locale
import java.util.regex.Pattern

// ---------------------------------------------------------------------------------------------
// Parsing, filtering, deduplicating and sorting of Stremio streams.
// Pure Kotlin (no Android / CloudStream classes) so it can be unit tested on a plain JVM.
// ---------------------------------------------------------------------------------------------

const val MB = 1024L * 1024L
const val GB = 1024L * 1024L * 1024L

data class StreamInfo(
    /** Resolution bucket: 2160, 1440, 1080, 720, 576, 480, 360, 240 or 0 when unknown. */
    val resolution: Int,
    val sizeBytes: Long?,
    val seeders: Int?,
    val codec: String?, // HEVC, AVC, AV1
    val hdr: String?, // DV, HDR10+, HDR10, HDR
    val source: String?, // REMUX, BluRay, WEB-DL, WEBRip, HDTV, DVD, CAM
    val audio: String?,
    /** true = cached on a debrid service, false = needs a download first, null = unknown/not debrid. */
    val cached: Boolean?,
    val isCam: Boolean,
    /** Lower-case 2-letter codes, plus "multi". Empty when nothing could be detected. */
    val languages: Set<String>,
)

class ParsedStream(
    val addonIndex: Int,
    val addonName: String,
    val raw: RawStream,
    /** Lower-case text of name/title/description/filename that keyword filters run against. */
    val text: String,
    val info: StreamInfo,
    val addonId: String = "",
) {
    val isMagnet: Boolean get() = raw.url.isNullOrBlank() && !raw.infoHash.isNullOrBlank()
    val isDirect: Boolean get() = !raw.url.isNullOrBlank()
}

// ---------------------------------------------------------------------------------------------
// Languages
// ---------------------------------------------------------------------------------------------

object Langs {
    private val FLAG_TO_LANG = mapOf(
        "GB" to "en", "US" to "en", "AU" to "en", "CA" to "en", "NZ" to "en",
        "FR" to "fr", "BE" to "fr", "ES" to "es", "MX" to "es", "AR" to "es", "CL" to "es",
        "DE" to "de", "AT" to "de", "CH" to "de", "IT" to "it", "PT" to "pt", "BR" to "pt",
        "RU" to "ru", "JP" to "ja", "KR" to "ko", "CN" to "zh", "TW" to "zh", "HK" to "zh",
        "IN" to "hi", "TR" to "tr", "SA" to "ar", "EG" to "ar", "AE" to "ar",
        "BD" to "bn", "PK" to "ur", "IR" to "fa", "PL" to "pl", "NL" to "nl",
        "SE" to "sv", "NO" to "no", "DK" to "da", "FI" to "fi", "GR" to "el",
        "UA" to "uk", "TH" to "th", "ID" to "id", "VN" to "vi", "IL" to "he",
        "CZ" to "cs", "HU" to "hu", "RO" to "ro", "MY" to "ms", "PH" to "tl",
    )

    /** ISO 639 codes, common subtitle tags and common release-name aliases -> ISO 639-1. */
    private val ALIASES: Map<String, String> = buildMap {
        val rows = listOf(
            "en" to listOf("eng", "english"),
            "hi" to listOf("hin", "hindi"),
            "fr" to listOf("fra", "fre", "french", "francais", "français", "truefrench", "vff", "vfq", "vfi", "vf2"),
            "es" to listOf("spa", "spanish", "espanol", "español", "castellano", "latino", "latam", "esp"),
            "de" to listOf("deu", "ger", "german", "deutsch"),
            "it" to listOf("ita", "italian", "italiano"),
            "pt" to listOf("por", "pob", "portuguese", "portugues", "português", "brazilian portuguese", "dublado"),
            "ru" to listOf("rus", "russian"),
            "ja" to listOf("jpn", "jap", "japanese", "japonais"),
            "ko" to listOf("kor", "korean"),
            "zh" to listOf("zho", "chi", "cmn", "yue", "chinese", "mandarin", "cantonese"),
            "tr" to listOf("tur", "turkish", "turkce", "türkçe"),
            "ar" to listOf("ara", "arabic", "العربية"),
            "bn" to listOf("ben", "beng", "bengali", "bangla", "বাংলা"),
            "ta" to listOf("tam", "tamil"),
            "te" to listOf("tel", "telugu"),
            "ur" to listOf("urd", "urdu", "اردو"),
            "fa" to listOf("fas", "per", "persian", "farsi", "فارسی"),
            "pl" to listOf("pol", "polish", "polski"),
            "nl" to listOf("nld", "dut", "dutch", "nederlands"),
            "sv" to listOf("swe", "swedish"),
            "no" to listOf("nor", "norwegian"),
            "da" to listOf("dan", "danish"),
            "fi" to listOf("fin", "finnish"),
            "el" to listOf("ell", "gre", "greek"),
            "uk" to listOf("ukr", "ukrainian"),
            "th" to listOf("tha", "thai"),
            "id" to listOf("ind", "indonesian", "bahasa"),
            "vi" to listOf("vie", "vietnamese"),
            "he" to listOf("heb", "hebrew"),
            "cs" to listOf("ces", "cze", "czech"),
            "hu" to listOf("hun", "hungarian"),
            "ro" to listOf("ron", "rum", "romanian"),
            "ms" to listOf("msa", "may", "malay"),
            "tl" to listOf("tgl", "fil", "filipino", "tagalog"),
            "multi" to listOf("dual audio", "dual-audio", "multiaudio", "multi audio"),
            "und" to listOf("unknown", "undefined", "undetermined"),
        )
        for ((twoLetter, aliases) in rows) {
            put(twoLetter, twoLetter)
            aliases.forEach { put(it, twoLetter) }
        }
    }

    /** Canonical language codes accepted by the release/subtitle normalizer. */
    fun supportedCodes(): List<String> = ALIASES.values.distinct()
        .filterNot { it == "multi" || it == "und" }
        .sorted()

    fun normalize(input: String): String {
        val raw = input.trim().lowercase(Locale.ROOT).replace('_', '-')
        if (raw.isEmpty()) return ""
        val label = raw.substringBefore('(').substringBefore('[').trim()
        ALIASES[label]?.let { return it }

        // BCP-47 forms such as en-US, pt-BR and zh-Hans share their primary language code.
        val primary = label.substringBefore('-').trim()
        ALIASES[primary]?.let { return it }

        val compact = label.filter { it.isLetterOrDigit() }
        ALIASES[compact]?.let { return it }
        return primary.ifEmpty { label }
    }

    // Release markers are deliberately limited to clear words / 3-letter tags to avoid
    // interpreting ordinary title words such as "it", "no" or "in" as language codes.
    private val WORD_LANGS = listOf(
        Regex("""\b(english|eng)\b""") to "en",
        Regex("""\b(hindi|hin)\b""") to "hi",
        Regex("""\b(french|français|francais|fra|fre|truefrench|vff|vfq|vfi)\b""") to "fr",
        Regex("""\b(spanish|español|espanol|castellano|latino|latam|spa|esp)\b""") to "es",
        Regex("""\b(german|deutsch|deu|ger)\b""") to "de",
        Regex("""\b(italian|italiano|ita)\b""") to "it",
        Regex("""\b(portuguese|português|portugues|dublado|por|pob)\b""") to "pt",
        Regex("""\b(russian|rus)\b""") to "ru",
        Regex("""\b(japanese|jpn|jap)\b""") to "ja",
        Regex("""\b(korean|kor)\b""") to "ko",
        Regex("""\b(chinese|mandarin|cantonese|zho|chi)\b""") to "zh",
        Regex("""\b(turkish|türkçe|tur)\b""") to "tr",
        Regex("""\b(arabic|ara)\b""") to "ar",
        Regex("""\b(bengali|bangla|beng|ben)\b""") to "bn",
        Regex("""\b(tamil|tam)\b""") to "ta",
        Regex("""\b(telugu|tel)\b""") to "te",
        Regex("""\b(urdu|urd)\b""") to "ur",
        Regex("""\b(persian|farsi|fas|per)\b""") to "fa",
        Regex("""\b(polish|polski|pol)\b""") to "pl",
        Regex("""\b(dutch|nederlands|nld|dut)\b""") to "nl",
        Regex("""\b(sweden|swedish|swe)\b""") to "sv",
        Regex("""\b(norwegian|nor)\b""") to "no",
        Regex("""\b(danish|dan)\b""") to "da",
        Regex("""\b(finnish|fin)\b""") to "fi",
        Regex("""\b(greek|ell|gre)\b""") to "el",
        Regex("""\b(ukrainian|ukr)\b""") to "uk",
        Regex("""\b(thai|tha)\b""") to "th",
        Regex("""\b(indonesian|bahasa|ind)\b""") to "id",
        Regex("""\b(vietnamese|vie)\b""") to "vi",
        Regex("""\b(hebrew|heb)\b""") to "he",
        Regex("""\b(czech|ces|cze)\b""") to "cs",
        Regex("""\b(hungarian|hun)\b""") to "hu",
        Regex("""\b(romanian|ron|rum)\b""") to "ro",
        Regex("""\b(malay|msa|may)\b""") to "ms",
        Regex("""\b(filipino|tagalog|fil|tgl)\b""") to "tl",
    )
    private val MULTI = Regex("""\b(multi|dual[ ._\-]?audio|multi[ ._\-]?audio)\b""")

    private val NATIVE_NAMES = listOf(
        "বাংলা" to "bn", "हिंदी" to "hi", "हिन्दी" to "hi", "اردو" to "ur",
        "العربية" to "ar", "فارسی" to "fa", "日本語" to "ja", "한국어" to "ko",
        "中文" to "zh", "français" to "fr", "español" to "es", "português" to "pt",
        "türkçe" to "tr", "русский" to "ru", "deutsch" to "de",
    )

    /** Decode regional-indicator flag emoji (two code points) into ISO country codes. */
    fun flagCountries(text: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val next = i + Character.charCount(cp)
            if (cp in 0x1F1E6..0x1F1FF && next < text.length) {
                val cp2 = text.codePointAt(next)
                if (cp2 in 0x1F1E6..0x1F1FF) {
                    out += "" + ('A' + (cp - 0x1F1E6)) + ('A' + (cp2 - 0x1F1E6))
                    i = next + Character.charCount(cp2)
                    continue
                }
            }
            i = next
        }
        return out
    }

    fun detect(text: String): Set<String> =
        detectNormalized(text, text.lowercase(Locale.ROOT))

    /** Reuses the parser's existing lowercase copy instead of allocating a second one per stream. */
    internal fun detectNormalized(text: String, normalizedText: String): Set<String> {
        val found = linkedSetOf<String>()
        for (country in flagCountries(text)) FLAG_TO_LANG[country]?.let { found += it }
        for ((pattern, code) in WORD_LANGS) if (pattern.containsMatchIn(normalizedText)) found += code
        for ((nativeName, code) in NATIVE_NAMES) {
            if (normalizedText.contains(nativeName)) found += code
        }
        if (MULTI.containsMatchIn(normalizedText)) found += "multi"
        return found
    }
}

// ---------------------------------------------------------------------------------------------
// Parsing
// ---------------------------------------------------------------------------------------------

// Emoji written as escapes so the file survives any source encoding.
const val EMOJI_SEEDER = "\uD83D\uDC64" // person silhouette
const val EMOJI_DISK = "\uD83D\uDCBE" // floppy disk
const val EMOJI_BOLT = "\u26A1" // high voltage

object StreamParser {

    private val RES = Regex("""(?<![0-9])(2160|1440|1080|720|576|480|360|240)[pPiI]""")
    private val FOUR_K = Regex("""\b(4k|uhd)\b""")
    private val FHD = Regex("""\bfhd\b""")
    private val SIZE_AFTER_DISK = Regex("""$EMOJI_DISK\s*(\d+(?:[.,]\d+)?)\s?(tb|gb|gib|mb|mib)\b""")
    private val SIZE_ANY = Regex("""(\d+(?:[.,]\d+)?)\s?(tb|gb|gib|mb|mib)\b""")
    private val SEEDERS_A = Regex("""(?:$EMOJI_SEEDER|seeders?\s*:?|seeds?\s*:?)\s*(\d{1,6})""")
    private val SEEDERS_B = Regex("""(\d{1,6})\s*(?:seeders|seeds)\b""")
    private val HEVC = Regex("""\b(x265|h\.?265|hevc)\b""")
    private val AVC = Regex("""\b(x264|h\.?264|avc)\b""")
    private val AV1 = Regex("""\bav1\b""")
    private val DV = Regex("""\b(dolby[ .\-_]?vision|dovi|dv)\b""")
    private val HDR10P = Regex("""\bhdr10(\+|plus)""")
    private val HDR10 = Regex("""\bhdr10\b""")
    private val HDR = Regex("""\bhdr\b""")
    private val REMUX = Regex("""\b(remux|bdremux)\b""")
    private val BLURAY = Regex("""\b(blu[ .\-_]?ray|bdrip|brrip)\b""")
    private val WEBDL = Regex("""\b(web[ .\-_]?dl|web)\b""")
    private val WEB_DL_STRICT = Regex("""\bweb[ .\-_]?dl\b""")
    private val WEBRIP = Regex("""\bweb[ .\-_]?rip\b""")
    private val ATMOS = Regex("""\batmos\b""")
    private val TRUEHD = Regex("""\btruehd\b""")
    private val DTS_HD = Regex("""\bdts[ .\-_]?(hd|x)\b""")
    private val DTS = Regex("""\bdts\b""")
    private val DD_PLUS = Regex("""\b(ddp|dd\+|e[ \-]?ac-?3)(?![a-z0-9])""")
    private val DD = Regex("""\b(dd[ .\-_]?5|ac-?3|dolby digital)\b""")
    private val AAC = Regex("""\baac\b""")
    private val HDTV = Regex("""\b(hdtv|pdtv|tvrip)\b""")
    private val DVD = Regex("""\b(dvdrip|dvd[ .\-_]?r|dvd)\b""")
    // Unambiguous tags vs. short words that can also appear in titles ("Cam", "TS", "R5").
    private val CAM_STRONG = Regex(
        """\b(camrip|hd[ .\-_]?cam|hdts|hd[ .\-_]?tc|telesync|telecine|dvdscr|screener|workprint|predvd|pdvd)\b""",
    )
    private val CAM_WEAK = Regex(
        """(?<=[\s._\-\[(])(cam|ts|scr|r5)(?=$|[\s._\-\])])""",
    )
    private val CACHED_TAG = Regex("""\[[a-z]{2,4}\+\]""")
    private val UNCACHED_TAG = Regex("""\[[a-z]{2,4}\s?download\]""")
    private val CACHED_WORD = Regex("""\bcached\b""")

    fun parse(raw: RawStream): Pair<StreamInfo, String> {
        val rawText = listOfNotNull(
            raw.name, raw.title, raw.description, raw.behaviorHints?.filename,
        ).joinToString("\n")
        val t = rawText.lowercase(Locale.ROOT)

        val res = RES.find(t)?.groupValues?.get(1)?.toIntOrNull()
            ?: if (FOUR_K.containsMatchIn(t)) 2160 else if (FHD.containsMatchIn(t)) 1080 else 0

        val vs = raw.behaviorHints?.videoSize
        val hintSize = ((vs as? Number)?.toLong() ?: vs?.toString()?.trim()?.toLongOrNull())?.takeIf { it > 0 }
        val size = hintSize ?: parseSize(t)

        val seeders = (SEEDERS_A.find(t) ?: SEEDERS_B.find(t))?.groupValues?.get(1)?.toIntOrNull()

        val codec = when {
            HEVC.containsMatchIn(t) -> "HEVC"
            AV1.containsMatchIn(t) -> "AV1"
            AVC.containsMatchIn(t) -> "AVC"
            else -> null
        }
        val hdr = when {
            DV.containsMatchIn(t) -> "DV"
            HDR10P.containsMatchIn(t) -> "HDR10+"
            HDR10.containsMatchIn(t) -> "HDR10"
            HDR.containsMatchIn(t) -> "HDR"
            else -> null
        }
        val goodSource = REMUX.containsMatchIn(t) || BLURAY.containsMatchIn(t) || WEBRIP.containsMatchIn(t) ||
            WEB_DL_STRICT.containsMatchIn(t) || HDTV.containsMatchIn(t)
        // A weak tag only counts when the release has no proper source tag next to it.
        val cam = CAM_STRONG.containsMatchIn(t) || (CAM_WEAK.containsMatchIn(t) && !goodSource)
        val source = when {
            cam -> "CAM"
            REMUX.containsMatchIn(t) -> "REMUX"
            BLURAY.containsMatchIn(t) -> "BluRay"
            WEBRIP.containsMatchIn(t) -> "WEBRip"
            WEBDL.containsMatchIn(t) -> "WEB-DL"
            HDTV.containsMatchIn(t) -> "HDTV"
            DVD.containsMatchIn(t) -> "DVD"
            else -> null
        }
        val audio = when {
            ATMOS.containsMatchIn(t) -> "Atmos"
            TRUEHD.containsMatchIn(t) -> "TrueHD"
            DTS_HD.containsMatchIn(t) -> "DTS-HD"
            DTS.containsMatchIn(t) -> "DTS"
            DD_PLUS.containsMatchIn(t) -> "DD+"
            DD.containsMatchIn(t) -> "DD"
            AAC.containsMatchIn(t) -> "AAC"
            else -> null
        }
        val cached = when {
            UNCACHED_TAG.containsMatchIn(t) || t.contains("uncached") -> false
            CACHED_TAG.containsMatchIn(t) || t.contains(EMOJI_BOLT) || CACHED_WORD.containsMatchIn(t) -> true
            else -> null
        }
        val info = StreamInfo(
            resolution = res, sizeBytes = size, seeders = seeders, codec = codec, hdr = hdr,
            source = source, audio = audio, cached = cached, isCam = cam, languages = Langs.detectNormalized(rawText, t),
        )
        return info to t
    }

    private fun parseSize(t: String): Long? {
        val m = SIZE_AFTER_DISK.find(t) ?: SIZE_ANY.find(t) ?: return null
        val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val unit = when (m.groupValues[2]) {
            "tb" -> GB * 1024L
            "gb", "gib" -> GB
            else -> MB
        }
        return (value * unit).toLong()
    }

    fun parsed(addonIndex: Int, addonName: String, raw: RawStream, addonId: String = ""): ParsedStream {
        val (info, text) = parse(raw)
        return ParsedStream(addonIndex, addonName, raw, text, info, addonId)
    }
}

// ---------------------------------------------------------------------------------------------
// Filtering
// ---------------------------------------------------------------------------------------------

object StreamFilter {
    private const val MAX_REGEX_LENGTH = 256
    private const val MAX_REGEX_CACHE_ENTRIES = 128
    private const val MAX_KEYWORD_SET_CACHE_ENTRIES = 64
    private const val MAX_REPEAT_BOUND = 256L
    private const val MAX_REPEAT_BUDGET = 1024L
    private val COUNTED_REPEAT_BODY = Regex("""\d+(,\d*)?""")

    private data class CountedRepeat(val endIndex: Int, val maximum: Long)

    // Access-ordered and synchronized: settings can be edited while stream requests are running.
    // Null values are cached too, so invalid/unsafe patterns are not recompiled for every stream.
    private val regexCache = LinkedHashMap<String, Pattern?>(64, 0.75f, true)
    private val keywordSetCache = LinkedHashMap<List<String>, CompiledKeywordSet>(32, 0.75f, true)

    internal class CompiledKeywordSet private constructor(
        val validKeywords: List<String>,
        private val plainLiterals: Array<String>,
        private val combinedPattern: Pattern?,
        private val fallbackPatterns: Array<Pattern>,
    ) {
        val isEmpty: Boolean
            get() = plainLiterals.isEmpty() && combinedPattern == null && fallbackPatterns.isEmpty()

        fun matches(lowerText: String): Boolean {
            for (i in 0 until plainLiterals.size) {
                if (lowerText.contains(plainLiterals[i])) return true
            }
            if (combinedPattern != null) {
                return combinedPattern.matcher(lowerText).find()
            }
            for (i in 0 until fallbackPatterns.size) {
                if (fallbackPatterns[i].matcher(lowerText).find()) return true
            }
            return false
        }

        companion object {
            val EMPTY = CompiledKeywordSet(emptyList(), emptyArray(), null, emptyArray())

            fun of(
                validKeywords: List<String>,
                plainLiterals: Array<String>,
                combinedPattern: Pattern?,
                fallbackPatterns: Array<Pattern>,
            ): CompiledKeywordSet = CompiledKeywordSet(
                validKeywords = validKeywords,
                plainLiterals = plainLiterals,
                combinedPattern = combinedPattern,
                fallbackPatterns = fallbackPatterns,
            )
        }
    }

    private fun isDelimitedRegex(trimmed: String): Boolean =
        trimmed.length > 2 && trimmed[0] == '/' && trimmed[trimmed.length - 1] == '/'

    private fun resolutionBit(resolution: Int): Int = when (resolution) {
        2160 -> 1 shl 0
        1440 -> 1 shl 1
        1080 -> 1 shl 2
        720 -> 1 shl 3
        576 -> 1 shl 4
        480 -> 1 shl 5
        360 -> 1 shl 6
        240 -> 1 shl 7
        0 -> 1 shl 8
        else -> 0
    }

    /** Plain keywords are case-insensitive substrings. Wrap in slashes for a regex: /x26[45]/ */
    fun matchesKeyword(lowerText: String, keyword: String): Boolean {
        val k = keyword.trim()
        if (k.isEmpty()) return false
        if (isDelimitedRegex(k)) {
            return compiledRegex(k)?.matcher(lowerText)?.find() == true
        }
        return lowerText.contains(k.lowercase(Locale.ROOT))
    }

    /**
     * Uses java.util.regex.Pattern (bundled with Android) with pre-compile safety checks.
     * Constructs that risk unbounded match time (lookarounds, backreferences, nested quantifiers,
     * and quantified alternations) are rejected.
     */
    private fun compiledRegex(pattern: String): Pattern? = synchronized(regexCache) {
        if (regexCache.containsKey(pattern)) {
            regexCache[pattern]
        } else {
            val compiled = compileRegex(pattern)
            regexCache[pattern] = compiled
            if (regexCache.size > MAX_REGEX_CACHE_ENTRIES) {
                val eldest = regexCache.entries.iterator()
                if (eldest.hasNext()) {
                    eldest.next()
                    eldest.remove()
                }
            }
            compiled
        }
    }

    private fun compileRegex(delimitedPattern: String): Pattern? {
        val source = delimitedPattern.substring(1, delimitedPattern.length - 1)
        if (
            source.isEmpty() ||
            source.length > MAX_REGEX_LENGTH ||
            hasUnsafeCountedRepetition(source) ||
            hasUnsafeRegexConstruct(source)
        ) {
            return null
        }
        return try {
            Pattern.compile(source, Pattern.CASE_INSENSITIVE)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Precompiles all valid keywords once, deduplicates literals, and fuses multiple valid
     * regexes into a single alternation so bulk filtering scans each stream once without cache locks.
     */
    internal fun compiledKeywords(keywords: List<String>): CompiledKeywordSet {
        if (keywords.isEmpty()) return CompiledKeywordSet.EMPTY
        val key = keywords.toList()
        synchronized(keywordSetCache) {
            keywordSetCache[key]?.let { return it }
        }
        val built = buildCompiledKeywordSet(key)
        synchronized(keywordSetCache) {
            keywordSetCache[key]?.let { return it }
            keywordSetCache[key] = built
            if (keywordSetCache.size > MAX_KEYWORD_SET_CACHE_ENTRIES) {
                val eldest = keywordSetCache.entries.iterator()
                if (eldest.hasNext()) {
                    eldest.next()
                    eldest.remove()
                }
            }
        }
        return built
    }

    private fun buildCompiledKeywordSet(keywords: List<String>): CompiledKeywordSet {
        val validKeywords = ArrayList<String>(keywords.size)
        val literals = ArrayList<String>()
        val seenLiterals = HashSet<String>()
        val regexSources = ArrayList<String>()
        val seenRegexSources = HashSet<String>()
        val compiledPatterns = ArrayList<Pattern>()

        for (raw in keywords) {
            val k = raw.trim()
            if (k.isEmpty()) continue
            if (isDelimitedRegex(k)) {
                val compiled = compiledRegex(k)
                if (compiled != null) {
                    validKeywords += raw
                    val src = k.substring(1, k.length - 1)
                    if (seenRegexSources.add(src)) {
                        regexSources += src
                        compiledPatterns += compiled
                    }
                }
            } else {
                validKeywords += raw
                val lower = k.lowercase(Locale.ROOT)
                if (seenLiterals.add(lower)) {
                    literals += lower
                }
            }
        }

        if (literals.isEmpty() && compiledPatterns.isEmpty()) {
            return CompiledKeywordSet.EMPTY
        }

        var combinedPattern: Pattern? = null
        var fallbackPatterns: Array<Pattern> = emptyArray()
        when (compiledPatterns.size) {
            0 -> Unit
            1 -> combinedPattern = compiledPatterns[0]
            else -> {
                val fused = regexSources.joinToString(separator = ")|(?:", prefix = "(?:", postfix = ")")
                combinedPattern = try {
                    Pattern.compile(fused, Pattern.CASE_INSENSITIVE)
                } catch (_: Exception) {
                    null
                }
                if (combinedPattern == null) {
                    fallbackPatterns = compiledPatterns.toTypedArray()
                }
            }
        }

        return CompiledKeywordSet.of(
            validKeywords = validKeywords,
            plainLiterals = literals.toTypedArray(),
            combinedPattern = combinedPattern,
            fallbackPatterns = fallbackPatterns,
        )
    }

    /**
     * Bounds counted repetitions to prevent excessive match/compile work, including deeply nested
     * counted repetitions that can expand dramatically. Braces inside escaped text or character
     * classes are ignored.
     */
    private fun hasUnsafeCountedRepetition(source: String): Boolean {
        val groupContainsCountedRepeat = ArrayList<Boolean>()
        var inCharacterClass = false
        var escaped = false
        var repeatBudget = 0L
        var index = 0

        while (index < source.length) {
            val char = source[index]
            if (escaped) {
                escaped = false
                index++
                continue
            }
            if (char == '\\') {
                escaped = true
                index++
                continue
            }
            if (inCharacterClass) {
                if (char == ']') inCharacterClass = false
                index++
                continue
            }
            if (char == '[') {
                inCharacterClass = true
                index++
                continue
            }

            when (char) {
                '(' -> groupContainsCountedRepeat.add(false)
                ')' -> {
                    if (groupContainsCountedRepeat.isNotEmpty()) {
                        val nestedCountedRepeat = groupContainsCountedRepeat.removeAt(
                            groupContainsCountedRepeat.lastIndex,
                        )
                        val outerRepeat = countedRepeatAt(source, index + 1)
                        if (nestedCountedRepeat && outerRepeat != null) return true
                        if (nestedCountedRepeat && groupContainsCountedRepeat.isNotEmpty()) {
                            groupContainsCountedRepeat[groupContainsCountedRepeat.lastIndex] = true
                        }
                    }
                }
                '{' -> {
                    val repeat = countedRepeatAt(source, index)
                    if (repeat != null) {
                        if (repeat.maximum > MAX_REPEAT_BOUND) return true
                        repeatBudget += repeat.maximum
                        if (repeatBudget > MAX_REPEAT_BUDGET) return true
                        if (groupContainsCountedRepeat.isNotEmpty()) {
                            groupContainsCountedRepeat[groupContainsCountedRepeat.lastIndex] = true
                        }
                        index = repeat.endIndex + 1
                        continue
                    }
                }
            }
            index++
        }
        return false
    }

    /**
     * Rejects constructs that are unsupported by linear-time regex engines or can cause
     * catastrophic backtracking in java.util.regex.Pattern: lookarounds, backreferences,
     * nested quantifiers such as (a+)+, and quantified alternations such as (a|aa)+.
     */
    private fun hasUnsafeRegexConstruct(source: String): Boolean {
        val groupHasQuantifier = ArrayList<Boolean>()
        val groupHasAlternation = ArrayList<Boolean>()
        var inCharacterClass = false
        var escaped = false
        var index = 0

        while (index < source.length) {
            val char = source[index]
            if (escaped) {
                if (!inCharacterClass && char in '1'..'9') return true
                escaped = false
                index++
                continue
            }
            if (char == '\\') {
                escaped = true
                index++
                continue
            }
            if (inCharacterClass) {
                if (char == ']') inCharacterClass = false
                index++
                continue
            }
            if (char == '[') {
                inCharacterClass = true
                index++
                continue
            }

            when (char) {
                '(' -> {
                    if (index + 1 < source.length && source[index + 1] == '?') {
                        val next = source.getOrNull(index + 2)
                        val after = source.getOrNull(index + 3)
                        if (next == '=' || next == '!') return true
                        if (next == '<' && (after == '=' || after == '!')) return true
                        if (next == ':') {
                            groupHasQuantifier.add(false)
                            groupHasAlternation.add(false)
                            index += 3
                            continue
                        }
                    }
                    groupHasQuantifier.add(false)
                    groupHasAlternation.add(false)
                }
                '|' -> {
                    if (groupHasAlternation.isNotEmpty()) {
                        groupHasAlternation[groupHasAlternation.lastIndex] = true
                    }
                }
                ')' -> {
                    if (groupHasQuantifier.isNotEmpty()) {
                        val innerQuantified = groupHasQuantifier.removeAt(groupHasQuantifier.lastIndex)
                        val innerAlternated = groupHasAlternation.removeAt(groupHasAlternation.lastIndex)
                        val outerChar = source.getOrNull(index + 1)
                        val outerCounted = if (outerChar == '{') countedRepeatAt(source, index + 1) else null
                        val outerRepeatsMoreThanOnce = outerChar == '+' || outerChar == '*' ||
                            (outerCounted != null && outerCounted.maximum > 1L)
                        val outerHasQuantifier = outerRepeatsMoreThanOnce || outerChar == '?'
                        if ((innerQuantified && outerHasQuantifier) || (innerAlternated && outerRepeatsMoreThanOnce)) {
                            return true
                        }
                        if ((innerQuantified || outerHasQuantifier) && groupHasQuantifier.isNotEmpty()) {
                            groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                        }
                    }
                }
                '+', '*', '?' -> {
                    if (groupHasQuantifier.isNotEmpty()) {
                        groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                    }
                }
                '{' -> {
                    val repeat = countedRepeatAt(source, index)
                    if (repeat != null) {
                        if (groupHasQuantifier.isNotEmpty()) {
                            groupHasQuantifier[groupHasQuantifier.lastIndex] = true
                        }
                        index = repeat.endIndex + 1
                        continue
                    }
                }
            }
            index++
        }
        return false
    }

    private fun countedRepeatAt(source: String, start: Int): CountedRepeat? {
        if (source.getOrNull(start) != '{') return null
        val end = source.indexOf('}', start + 1)
        if (end < 0) return null
        val body = source.substring(start + 1, end)
        if (!body.matches(COUNTED_REPEAT_BODY)) return null
        val parts = body.split(',', limit = 2)
        val minimum = parts[0].toLongOrNull() ?: Long.MAX_VALUE
        val maximum = when {
            parts.size == 1 -> minimum
            parts[1].isEmpty() -> minimum
            else -> parts[1].toLongOrNull() ?: Long.MAX_VALUE
        }
        if (maximum < minimum) return null
        return CountedRepeat(end, maximum)
    }

    internal fun regexCacheSizeForTests(): Int = synchronized(regexCache) { regexCache.size }

    internal fun keywordSetCacheSizeForTests(): Int = synchronized(keywordSetCache) { keywordSetCache.size }

    fun anyMatch(lowerText: String, keywords: List<String>): Boolean =
        compiledKeywords(keywords).matches(lowerText)

    /** Finds slash-delimited patterns that are unsupported or exceed the safety limits. */
    fun invalidRegexPatterns(keywords: List<String>): List<String> =
        keywords.map { it.trim() }
            .filter { isDelimitedRegex(it) }
            .filter { pattern -> compiledRegex(pattern) == null }
            .distinct()

    /** Remove malformed legacy required-regex entries once per pipeline, not once per stream. */
    fun validRequiredKeywords(keywords: List<String>): List<String> =
        compiledKeywords(keywords).validKeywords

    class PreparedFilter(val settings: FilterSettings) {
        val wantedLanguages: Set<String> = settings.requireLanguages.map { Langs.normalize(it) }.toSet()
        internal val excludeMatcher: CompiledKeywordSet = compiledKeywords(settings.excludeKeywords)
        internal val requireMatcher: CompiledKeywordSet = compiledKeywords(settings.requireKeywords)
        val validRequiredKeywords: List<String> = requireMatcher.validKeywords
        val checkResolution: Boolean = settings.allowedResolutions.isNotEmpty()
        private val allowedResolutionMask: Int
        private val extraAllowedResolutions: Set<Int>?

        init {
            if (!checkResolution) {
                allowedResolutionMask = 0
                extraAllowedResolutions = null
            } else {
                var mask = 0
                var extras: HashSet<Int>? = null
                for (r in settings.allowedResolutions) {
                    val bit = resolutionBit(r)
                    if (bit != 0) mask = mask or bit
                    else {
                        if (extras == null) extras = HashSet()
                        extras.add(r)
                    }
                }
                allowedResolutionMask = mask
                extraAllowedResolutions = extras
            }
        }

        fun isResolutionAllowed(resolution: Int): Boolean {
            if (!checkResolution) return true
            val bit = resolutionBit(resolution)
            if (bit != 0) return (allowedResolutionMask and bit) != 0
            return extraAllowedResolutions?.contains(resolution) == true
        }
    }

    fun passes(p: ParsedStream, f: FilterSettings): Boolean =
        failureReason(p, PreparedFilter(f)) == null

    fun passes(p: ParsedStream, f: FilterSettings, wantedLanguages: Set<String>): Boolean =
        passes(p, f, wantedLanguages, validRequiredKeywords(f.requireKeywords))

    fun passes(
        p: ParsedStream,
        f: FilterSettings,
        wantedLanguages: Set<String>,
        validRequiredKeywords: List<String>,
    ): Boolean = failureReason(p, f, wantedLanguages, validRequiredKeywords) == null

    fun passes(
        p: ParsedStream,
        universalFilter: FilterSettings,
        addonRule: AddonFilterRule,
    ): Boolean = failureReason(p, universalFilter, addonRule) == null

    internal fun passes(
        p: ParsedStream,
        universalPrepared: PreparedFilter,
        addonRule: AddonFilterRule,
        addonPrepared: PreparedFilter?,
    ): Boolean = failureReason(p, universalPrepared, addonRule, addonPrepared) == null

    /** First matching exclusion reason, shared by runtime filtering and the diagnostics preview. */
    fun failureReason(p: ParsedStream, f: FilterSettings): String? =
        failureReason(p, PreparedFilter(f))

    fun failureReason(
        p: ParsedStream,
        universalFilter: FilterSettings,
        addonRule: AddonFilterRule,
    ): String? = failureReason(
        p,
        PreparedFilter(universalFilter),
        addonRule,
        addonRule.addonFilter?.let(::PreparedFilter),
    )

    internal fun failureReason(
        p: ParsedStream,
        universalPrepared: PreparedFilter,
        addonRule: AddonFilterRule,
        addonPrepared: PreparedFilter?,
    ): String? {
        if (addonRule.useUniversalFilter) {
            val universalReason = failureReason(p, universalPrepared)
            if (universalReason != null) return universalReason
        }
        if (addonPrepared != null) {
            val addonReason = failureReason(p, addonPrepared)
            if (addonReason != null) return addonReason
        }
        return null
    }

    private fun failureReason(p: ParsedStream, prepared: PreparedFilter): String? {
        val f = prepared.settings
        val i = p.info
        if (p.isMagnet && f.hideMagnets) return "Magnet links"
        if (f.hideCam && i.isCam) return "CAM / telesync"
        if (f.hideUncachedDebrid && i.cached == false) return "Uncached debrid"
        if (!prepared.isResolutionAllowed(i.resolution)) return "Resolution"

        if (f.hevcMode == MODE_HIDE && i.codec == "HEVC") return "HEVC mode"
        if (f.hevcMode == MODE_ONLY && i.codec != "HEVC") return "HEVC mode"
        val hasHdr = i.hdr != null
        if (f.hdrMode == MODE_HIDE && hasHdr) return "HDR mode"
        if (f.hdrMode == MODE_ONLY && !hasHdr) return "HDR mode"

        val size = i.sizeBytes
        if (f.minSizeMb > 0 || f.maxSizeGb > 0) {
            if (size == null) {
                if (f.strictSize) return "Unknown file size"
            } else {
                if (f.minSizeMb > 0 && size < f.minSizeMb * MB) return "File size"
                if (f.maxSizeGb > 0 && size > f.maxSizeGb * GB) return "File size"
            }
        }
        val seeders = i.seeders
        if (f.minSeeders > 0) {
            if (seeders == null) {
                if (f.strictSeeders) return "Unknown seeders"
            } else if (seeders < f.minSeeders) {
                return "Seeders"
            }
        }

        if (!prepared.excludeMatcher.isEmpty && prepared.excludeMatcher.matches(p.text)) return "Excluded keyword"
        // Invalid regexes may exist in older backups. Ignore them at runtime rather than allowing
        // one malformed "require" pattern to hide every stream after an upgrade.
        if (!prepared.requireMatcher.isEmpty && !prepared.requireMatcher.matches(p.text)) return "Required keyword"

        val have = i.languages
        if (f.strictLanguage && have.isEmpty()) return "Unknown language"
        if (f.requireLanguages.isNotEmpty()) {
            val ok = when {
                "multi" in have -> true
                have.isEmpty() -> !f.strictLanguage
                else -> have.any { it in prepared.wantedLanguages }
            }
            if (!ok) return "Language"
        }
        return null
    }

    private fun failureReason(
        p: ParsedStream,
        f: FilterSettings,
        wantedLanguages: Set<String>,
        validRequiredKeywords: List<String>,
    ): String? {
        val i = p.info
        if (p.isMagnet && f.hideMagnets) return "Magnet links"
        if (f.hideCam && i.isCam) return "CAM / telesync"
        if (f.hideUncachedDebrid && i.cached == false) return "Uncached debrid"
        if (f.allowedResolutions.isNotEmpty() && i.resolution !in f.allowedResolutions) return "Resolution"

        if (f.hevcMode == MODE_HIDE && i.codec == "HEVC") return "HEVC mode"
        if (f.hevcMode == MODE_ONLY && i.codec != "HEVC") return "HEVC mode"
        val hasHdr = i.hdr != null
        if (f.hdrMode == MODE_HIDE && hasHdr) return "HDR mode"
        if (f.hdrMode == MODE_ONLY && !hasHdr) return "HDR mode"

        val size = i.sizeBytes
        if (f.minSizeMb > 0 || f.maxSizeGb > 0) {
            if (size == null) {
                if (f.strictSize) return "Unknown file size"
            } else {
                if (f.minSizeMb > 0 && size < f.minSizeMb * MB) return "File size"
                if (f.maxSizeGb > 0 && size > f.maxSizeGb * GB) return "File size"
            }
        }
        val seeders = i.seeders
        if (f.minSeeders > 0) {
            if (seeders == null) {
                if (f.strictSeeders) return "Unknown seeders"
            } else if (seeders < f.minSeeders) {
                return "Seeders"
            }
        }

        if (f.excludeKeywords.isNotEmpty() && anyMatch(p.text, f.excludeKeywords)) return "Excluded keyword"
        // Invalid regexes may exist in older backups. Ignore them at runtime rather than allowing
        // one malformed "require" pattern to hide every stream after an upgrade.
        if (validRequiredKeywords.isNotEmpty() && !anyMatch(p.text, validRequiredKeywords)) return "Required keyword"

        val have = i.languages
        if (f.strictLanguage && have.isEmpty()) return "Unknown language"
        if (f.requireLanguages.isNotEmpty()) {
            val ok = when {
                "multi" in have -> true
                have.isEmpty() -> !f.strictLanguage
                else -> have.any { it in wantedLanguages }
            }
            if (!ok) return "Language"
        }
        return null
    }
}
// ---------------------------------------------------------------------------------------------
// Sorting
// ---------------------------------------------------------------------------------------------

object StreamSorter {
    private val SOURCE_RANK = mapOf(
        "REMUX" to 6, "BluRay" to 5, "WEB-DL" to 4, "WEBRip" to 3, "HDTV" to 2, "DVD" to 1, "CAM" to -1,
    )
    private val HDR_RANK = mapOf("DV" to 4, "HDR10+" to 3, "HDR10" to 2, "HDR" to 1)

    private fun res() = compareByDescending<ParsedStream> { it.info.resolution }
    private fun source() = compareByDescending<ParsedStream> { SOURCE_RANK[it.info.source] ?: 0 }
    private fun hdr() = compareByDescending<ParsedStream> { HDR_RANK[it.info.hdr] ?: 0 }
    private fun sizeDesc() = compareByDescending<ParsedStream> { it.info.sizeBytes ?: -1L }
    // Unknown sizes go last when sorting ascending.
    private fun sizeAsc() = compareBy<ParsedStream> { it.info.sizeBytes ?: Long.MAX_VALUE }
    private fun seeders() = compareByDescending<ParsedStream> { it.info.seeders ?: -1 }
    private fun addon() = compareBy<ParsedStream> { it.addonIndex }

    private fun sourceRank(value: String?): Int = when (value?.uppercase(Locale.ROOT)) {
        "REMUX" -> 6
        "BLURAY" -> 5
        "WEB-DL" -> 4
        "WEBRIP" -> 3
        "HDTV" -> 2
        "DVD" -> 1
        "CAM" -> 0
        else -> -1
    }

    private fun hdrRank(value: String?): Int = when (value?.uppercase(Locale.ROOT)) {
        "DV" -> 4
        "HDR10+" -> 3
        "HDR10" -> 2
        "HDR" -> 1
        else -> 0
    }

    private fun canonicalCodec(value: String?): String? = when (value?.trim()?.lowercase(Locale.ROOT)) {
        "hevc", "h265", "h.265", "x265" -> "HEVC"
        "av1" -> "AV1"
        "avc", "h264", "h.264", "x264" -> "AVC"
        else -> null
    }

    private fun canonicalAudio(value: String?): String? = when (value?.trim()?.lowercase(Locale.ROOT)) {
        "atmos", "dolby atmos" -> "Atmos"
        "truehd", "dolby truehd" -> "TrueHD"
        "dts-hd", "dtshd", "dts:x", "dts-x" -> "DTS-HD"
        "dts" -> "DTS"
        "dd+", "ddp", "e-ac-3", "eac3", "dolby digital plus" -> "DD+"
        "dd5.1", "ac3", "ac-3", "dolby digital" -> "DD"
        "aac" -> "AAC"
        else -> null
    }

    fun comparator(s: SortSettings): Comparator<ParsedStream> {
        val chain = mutableListOf<Comparator<ParsedStream>>()
        // Comparator callbacks run O(n log n) times. Cache expensive user preferences once per
        // stream so regex and language matching are O(n), not repeated on every comparison.
        val keywordMatches = java.util.IdentityHashMap<ParsedStream, Boolean>()
        val languageRanks = java.util.IdentityHashMap<ParsedStream, Int>()
        val codecRanks = java.util.IdentityHashMap<ParsedStream, Int>()
        val audioRanks = java.util.IdentityHashMap<ParsedStream, Int>()

        if (s.preferKeywords.isNotEmpty()) {
            val preferMatcher = StreamFilter.compiledKeywords(s.preferKeywords)
            if (!preferMatcher.isEmpty) {
                chain += compareByDescending<ParsedStream> {
                    if (keywordMatches.getOrPut(it) { preferMatcher.matches(it.text) }) 1 else 0
                }
            }
        }
        if (s.preferLanguages.isNotEmpty()) {
            // Preserve the user's language order instead of treating every preferred language
            // as an equal-priority member of a Set. When a release has multiple tracks, its best
            // (earliest) matching preference determines its rank.
            val wanted = s.preferLanguages.map { Langs.normalize(it) }
                .filter { it.isNotBlank() && it != "und" }
                .distinct()
            if (wanted.isNotEmpty()) {
                val positions = wanted.withIndex().associate { it.value to it.index }
                chain += compareBy<ParsedStream> {
                    languageRanks.getOrPut(it) {
                        val have = it.info.languages
                        when {
                            "multi" in have -> -1
                            have.isEmpty() -> wanted.size
                            else -> have.mapNotNull { language -> positions[language] }.minOrNull()
                                ?: wanted.size + 1
                        }
                    }
                }
            }
        }
        if (s.preferCodecs.isNotEmpty()) {
            val ranks = s.preferCodecs.mapNotNull(::canonicalCodec).distinct()
                .withIndex().associate { it.value to it.index }
            if (ranks.isNotEmpty()) {
                chain += compareBy<ParsedStream> {
                    codecRanks.getOrPut(it) {
                        canonicalCodec(it.info.codec)?.let { codec -> ranks[codec] ?: ranks.size + 1 }
                            ?: ranks.size + 2
                    }
                }
            }
        }
        if (s.preferAudio.isNotEmpty()) {
            val ranks = s.preferAudio.mapNotNull(::canonicalAudio).distinct()
                .withIndex().associate { it.value to it.index }
            if (ranks.isNotEmpty()) {
                chain += compareBy<ParsedStream> {
                    audioRanks.getOrPut(it) {
                        canonicalAudio(it.info.audio)?.let { audio -> ranks[audio] ?: ranks.size + 1 }
                            ?: ranks.size + 2
                    }
                }
            }
        }
        if (s.cachedFirst) {
            chain += compareByDescending<ParsedStream> {
                when (it.info.cached) {
                    true -> 2
                    null -> 1
                    false -> 0
                }
            }
        }

        if (s.preset.equals("CUSTOM", ignoreCase = true)) {
            chain.addAll(s.customOrder.map { criterion ->
                val ascending = !criterion.descending
                when (criterion.id) {
                    "resolution" -> if (ascending) compareBy<ParsedStream> { it.info.resolution } else res()
                    "source" -> if (ascending) compareBy<ParsedStream> { sourceRank(it.info.source) } else source()
                    "hdr" -> if (ascending) compareBy<ParsedStream> { hdrRank(it.info.hdr) } else hdr()
                    "seeders" -> if (ascending) compareBy<ParsedStream> { it.info.seeders ?: Int.MAX_VALUE } else seeders()
                    "size" -> if (ascending) sizeAsc() else sizeDesc()
                    "addon" -> if (ascending) addon() else compareByDescending<ParsedStream> { it.addonIndex }
                    else -> addon()
                }
            })
        } else {
            when (SortPreset.from(s.preset)) {
                SortPreset.BEST_QUALITY -> chain.addAll(listOf(res(), source(), hdr(), sizeDesc()))
                SortPreset.QUALITY_SEEDERS -> chain.addAll(listOf(res(), seeders(), sizeDesc()))
                SortPreset.LARGEST -> chain.addAll(listOf(sizeDesc(), res()))
                SortPreset.SMALLEST -> chain.addAll(listOf(sizeAsc(), res()))
                SortPreset.MOST_SEEDERS -> chain.addAll(listOf(seeders(), res()))
                SortPreset.ADDON_ORDER -> chain.addAll(listOf(addon(), res(), sizeDesc()))
            }
        }
        chain += addon() // final, deterministic tie-break
        return chain.reduce { a, b -> a.then(b) }
    }
}

// ---------------------------------------------------------------------------------------------
// URL normalization for safe duplicate detection.
// Query parameters and fragments are preserved because they may contain signed credentials
// or player-specific playback instructions.
// ---------------------------------------------------------------------------------------------

object StreamDeduplication {
    fun normalizeUrl(value: String?): String? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return raw
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return raw
        val rawHost = uri.host ?: return raw
        val host = rawHost.removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
        val renderedHost = if (host.contains(':')) "[$host]" else host
        val port = when {
            uri.port < 0 -> ""
            scheme == "http" && uri.port == 80 -> ""
            scheme == "https" && uri.port == 443 -> ""
            else -> ":${uri.port}"
        }
        val userInfo = uri.rawUserInfo?.let { "$it@" }.orEmpty()
        val path = uri.normalize().rawPath.orEmpty().ifEmpty { "/" }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragment = uri.rawFragment?.let { "#$it" }.orEmpty()
        return "$scheme://$userInfo$renderedHost$port$path$query$fragment"
    }

    fun key(stream: ParsedStream): String? {
        // Match emission precedence: a direct URL wins when an addon mistakenly supplies both
        // a URL and an infoHash. Otherwise separate direct links can be collapsed by a shared hash.
        val url = normalizeUrl(stream.raw.url)
        if (url != null) return "u:$url"
        val hash = stream.raw.infoHash
        if (!hash.isNullOrBlank()) {
            return "h:${hash.lowercase(Locale.ROOT)}:${stream.raw.fileIdx ?: -1}"
        }
        return null
    }

    /** Stable identity for extractor-only targets that do not enter the playable stream pipeline. */
    fun externalKey(stream: ParsedStream): String? {
        stream.raw.ytId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            return "yt:${it}"
        }
        val url = normalizeUrl(stream.raw.externalUrl) ?: return null
        return "external:$url"
    }
}

// ---------------------------------------------------------------------------------------------
// Pipeline: filter -> dedupe -> sort -> limit
// ---------------------------------------------------------------------------------------------


/** Combines addon playback headers using HTTP's case-insensitive header-name rules. */
object StreamRequestHeaders {
    /**
     * Merge maps with [preferred] taking precedence over [fallback].
     * Header names are case-insensitive, and the winning entry keeps its original spelling.
     */
    fun merge(
        preferred: Map<String, String>?,
        fallback: Map<String, String>?,
    ): Map<String, String> {
        val merged = linkedMapOf<String, Pair<String, String>>()
        fallback.orEmpty().forEach { (name, value) ->
            val key = name.trim().lowercase(Locale.ROOT)
            if (key.isNotEmpty()) merged[key] = name.trim() to value
        }
        preferred.orEmpty().forEach { (name, value) ->
            val key = name.trim().lowercase(Locale.ROOT)
            if (key.isNotEmpty()) merged[key] = name.trim() to value
        }
        return merged.values.associate { (name, value) -> name to value }
    }

    /** Proxy request headers override addon headers, while missing addon headers are retained. */
    fun from(hints: BehaviorHints?): Map<String, String> =
        merge(hints?.proxyHeaders?.request, hints?.headers)

    fun referer(headers: Map<String, String>): String =
        headers.entries.firstOrNull { it.key.equals("referer", ignoreCase = true) }?.value.orEmpty()
}

object StreamPipeline {
    private fun dedupeKey(p: ParsedStream): String? = StreamDeduplication.key(p)

    private fun mergeText(first: String?, second: String?): String? {
        val values = listOfNotNull(first?.takeIf { it.isNotBlank() }, second?.takeIf { it.isNotBlank() })
            .distinct()
        return values.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun mergeSubtitles(first: List<RawSubtitle>?, second: List<RawSubtitle>?): List<RawSubtitle>? {
        val values = (first.orEmpty() + second.orEmpty())
            .filter { !it.url.isNullOrBlank() }
            .distinctBy { it.url }
        return values.takeIf { it.isNotEmpty() }
    }

    internal fun mergeForIncremental(first: ParsedStream, second: ParsedStream): ParsedStream =
        mergeDuplicate(first, second)

    private fun mergeDuplicate(first: ParsedStream, second: ParsedStream): ParsedStream {
        val a = first.raw
        val b = second.raw
        val firstHints = a.behaviorHints
        val secondHints = b.behaviorHints
        // Flatten each stream's effective headers first (proxy overrides normal within
        // that stream), then let the primary stream win across both sources.
        // This prevents a secondary proxy map from overriding primary normal headers.
        val headers = StreamRequestHeaders.merge(
            preferred = StreamRequestHeaders.from(firstHints),
            fallback = StreamRequestHeaders.from(secondHints),
        ).takeIf { it.isNotEmpty() }
        val hints = if (firstHints == null && secondHints == null) null else BehaviorHints(
            filename = firstHints?.filename?.takeIf { it.isNotBlank() } ?: secondHints?.filename,
            videoSize = firstHints?.videoSize ?: secondHints?.videoSize,
            bingeGroup = firstHints?.bingeGroup ?: secondHints?.bingeGroup,
            notWebReady = firstHints?.notWebReady ?: secondHints?.notWebReady,
            proxyHeaders = null,
            headers = headers,
        )
        val mergedRaw = a.copy(
            name = mergeText(a.name, b.name),
            title = mergeText(a.title, b.title),
            description = mergeText(a.description, b.description),
            url = a.url?.takeIf { it.isNotBlank() } ?: b.url,
            ytId = a.ytId?.takeIf { it.isNotBlank() } ?: b.ytId,
            externalUrl = a.externalUrl?.takeIf { it.isNotBlank() } ?: b.externalUrl,
            infoHash = a.infoHash?.takeIf { it.isNotBlank() } ?: b.infoHash,
            fileIdx = a.fileIdx ?: b.fileIdx,
            sources = (a.sources.orEmpty() + b.sources.orEmpty()).distinct().takeIf { it.isNotEmpty() },
            subtitles = mergeSubtitles(a.subtitles, b.subtitles),
            behaviorHints = hints,
        )
        val (info, text) = StreamParser.parse(mergedRaw)
        // Keep the first addon's identity and priority, but enrich its metadata and subtitles.
        return ParsedStream(first.addonIndex, first.addonName, mergedRaw, text, info, first.addonId)
    }

    private val DEFAULT_ADDON_RULE = AddonFilterRule()

    private class DedupeGroup(
        var merged: ParsedStream,
        val sources: MutableList<ParsedStream>,
    )

    fun process(
        items: List<ParsedStream>,
        filter: FilterSettings,
        sort: SortSettings,
        applyLimits: Boolean = true,
        addonFilters: Map<Int, AddonFilterRule> = emptyMap(),
        perAddonLimits: Map<Int, Int> = emptyMap(),
        preparedUniversal: StreamFilter.PreparedFilter? = null,
        preparedAddonFilters: Map<Int, StreamFilter.PreparedFilter>? = null,
    ): List<ParsedStream> {
        var alreadySorted = true
        for (idx in 1 until items.size) {
            if (items[idx].addonIndex < items[idx - 1].addonIndex) {
                alreadySorted = false
                break
            }
        }
        val orderedItems = if (alreadySorted) items else items.sortedBy { it.addonIndex }

        // Merge duplicate records first so richer metadata (filename, subtitles, languages) fills gaps,
        // while tracking every addon that supplied the link so per-addon filters still allow any passing copy.
        val positions = HashMap<String, Int>(orderedItems.size)
        val unique = ArrayList<DedupeGroup>(orderedItems.size)
        for (stream in orderedItems) {
            val key = dedupeKey(stream)
            if (key == null) {
                unique += DedupeGroup(stream, mutableListOf(stream))
                continue
            }
            val existingIndex = positions[key]
            if (existingIndex == null) {
                positions[key] = unique.size
                unique += DedupeGroup(stream, mutableListOf(stream))
            } else {
                val group = unique[existingIndex]
                group.merged = mergeDuplicate(group.merged, stream)
                if (group.sources.none { it.addonIndex == stream.addonIndex }) {
                    group.sources += stream
                }
            }
        }

        val universalPrepared = preparedUniversal ?: StreamFilter.PreparedFilter(filter)
        val effectiveAddonPrepared = preparedAddonFilters ?: buildMap<Int, StreamFilter.PreparedFilter>(addonFilters.size) {
            addonFilters.forEach { (addonIndex, rule) ->
                rule.addonFilter?.let { put(addonIndex, StreamFilter.PreparedFilter(it)) }
            }
        }

        val hasAddonPerAddonLimit = addonFilters.values.any { (it.addonFilter?.maxPerAddon ?: 0) > 0 } ||
            perAddonLimits.values.any { it > 0 }
        val needsLimits = applyLimits && (filter.maxPerAddon > 0 || filter.maxTotal > 0 || hasAddonPerAddonLimit)

        val passingSourcesByStream = if (needsLimits) {
            java.util.IdentityHashMap<ParsedStream, List<ParsedStream>>(unique.size)
        } else null
        val filtered = ArrayList<ParsedStream>(unique.size)
        for (group in unique) {
            if (group.sources.size == 1) {
                val only = group.sources[0]
                val rule = addonFilters[only.addonIndex] ?: DEFAULT_ADDON_RULE
                if (!StreamFilter.passes(group.merged, universalPrepared, rule, effectiveAddonPrepared[only.addonIndex])) {
                    continue
                }
                if (passingSourcesByStream != null) {
                    passingSourcesByStream[group.merged] = group.sources
                }
                filtered += group.merged
            } else {
                val passingSources = ArrayList<ParsedStream>(group.sources.size)
                for (source in group.sources) {
                    val rule = addonFilters[source.addonIndex] ?: DEFAULT_ADDON_RULE
                    if (StreamFilter.passes(group.merged, universalPrepared, rule, effectiveAddonPrepared[source.addonIndex])) {
                        passingSources += source
                    }
                }
                if (passingSources.isEmpty()) continue
                val primary = passingSources[0]
                val attributed = if (primary.addonIndex == group.merged.addonIndex) {
                    group.merged
                } else {
                    ParsedStream(
                        primary.addonIndex,
                        primary.addonName,
                        group.merged.raw,
                        group.merged.text,
                        group.merged.info,
                        primary.addonId,
                    )
                }
                if (passingSourcesByStream != null) {
                    passingSourcesByStream[attributed] = passingSources
                }
                filtered += attributed
            }
        }

        val sorted = filtered.sortedWith(StreamSorter.comparator(sort))
        if (!needsLimits) return sorted

        fun capForAddon(addonIndex: Int): Int {
            val rule = addonFilters[addonIndex] ?: DEFAULT_ADDON_RULE
            val universalPerAddon = if (rule.useUniversalFilter) filter.maxPerAddon.takeIf { it > 0 } else null
            val customPerAddon = rule.addonFilter?.maxPerAddon?.takeIf { it > 0 }
            val addonMenuLimit = perAddonLimits[addonIndex]?.takeIf { it > 0 }
            return listOfNotNull(universalPerAddon, customPerAddon, addonMenuLimit).minOrNull() ?: 0
        }

        // Apply both limits in one pass and fall back to an alternate passing addon if the primary hit its cap.
        val perAddon = HashMap<Int, Int>()
        val result = ArrayList<ParsedStream>(minOf(sorted.size, filter.maxTotal.takeIf { it > 0 } ?: sorted.size))
        for (stream in sorted) {
            val passingSources = passingSourcesByStream?.get(stream) ?: listOf(stream)
            val chosenSource = passingSources.firstOrNull { source ->
                val cap = capForAddon(source.addonIndex)
                cap <= 0 || (perAddon[source.addonIndex] ?: 0) < cap
            } ?: continue
            val chosenCap = capForAddon(chosenSource.addonIndex)
            if (chosenCap > 0) {
                perAddon[chosenSource.addonIndex] = (perAddon[chosenSource.addonIndex] ?: 0) + 1
            }
            val finalStream = if (chosenSource.addonIndex == stream.addonIndex) {
                stream
            } else {
                ParsedStream(
                    chosenSource.addonIndex,
                    chosenSource.addonName,
                    stream.raw,
                    stream.text,
                    stream.info,
                    chosenSource.addonId,
                )
            }
            result += finalStream
            if (filter.maxTotal > 0 && result.size >= filter.maxTotal) break
        }
        return result
    }
}

/**
 * Tracks which playable links have already been handed to CloudStream across progressively
 * arriving addon batches. Limits are cumulative even though each update is re-sorted.
 */
internal class StreamEmissionTracker(
    private val filter: FilterSettings,
    private val perAddonLimits: Map<Int, Int> = emptyMap(),
    private val addonFilters: Map<Int, AddonFilterRule> = emptyMap(),
) {
    private val emittedKeys = HashSet<String>()
    private val emittedPerAddon = HashMap<Int, Int>()
    @Volatile
    var emittedCount: Int = 0
        private set

    private fun addonLimitFor(addonIndex: Int, rule: AddonFilterRule): Int = listOfNotNull(
        if (rule.useUniversalFilter) filter.maxPerAddon.takeIf { it > 0 } else null,
        rule.addonFilter?.maxPerAddon?.takeIf { it > 0 },
        perAddonLimits[addonIndex]?.takeIf { it > 0 },
    ).minOrNull() ?: 0

    @Synchronized
    internal fun canTakeAddon(addonIndex: Int): Boolean {
        val rule = addonFilters[addonIndex] ?: AddonFilterRule()
        val addonLimit = addonLimitFor(addonIndex, rule)
        return addonLimit <= 0 || (emittedPerAddon[addonIndex] ?: 0) < addonLimit
    }

    /** [processed] must already be filtered, deduplicated and sorted by [StreamPipeline]. */
    @Synchronized
    fun takeNew(processed: List<ParsedStream>, reserveGlobalSlots: Int = 0): List<ParsedStream> {
        val result = ArrayList<ParsedStream>()
        val effectiveTotalLimit = if (filter.maxTotal > 0) {
            (filter.maxTotal - reserveGlobalSlots.coerceAtLeast(0)).coerceAtLeast(1)
        } else 0
        for (stream in processed) {
            // Direct URLs and magnet hashes are the only inputs to this tracker, so every
            // candidate has a stable identity. Refuse an unidentifiable record rather than
            // risking the same link being emitted more than once.
            val key = StreamDeduplication.key(stream) ?: continue
            if (!emittedKeys.add(key)) continue
            if (effectiveTotalLimit > 0 && emittedCount >= effectiveTotalLimit) continue

            val rule = addonFilters[stream.addonIndex] ?: AddonFilterRule()
            val addonCount = emittedPerAddon[stream.addonIndex] ?: 0
            val addonLimit = addonLimitFor(stream.addonIndex, rule)
            if (addonLimit > 0 && addonCount >= addonLimit) continue

            emittedPerAddon[stream.addonIndex] = addonCount + 1
            emittedCount++
            result += stream
        }
        return result
    }

    @Synchronized
    fun tryTakeExternal(stream: ParsedStream): Boolean {
        val key = StreamDeduplication.externalKey(stream) ?: return false
        if (!emittedKeys.add(key)) return false
        if (filter.maxTotal > 0 && emittedCount >= filter.maxTotal) return false

        val rule = addonFilters[stream.addonIndex] ?: AddonFilterRule()
        val addonCount = emittedPerAddon[stream.addonIndex] ?: 0
        val addonLimit = addonLimitFor(stream.addonIndex, rule)
        if (addonLimit > 0 && addonCount >= addonLimit) return false

        emittedPerAddon[stream.addonIndex] = addonCount + 1
        emittedCount++
        return true
    }
}

/**
 * Incrementally deduplicates, filters, and sorts only unemitted playable streams across
 * progressively arriving addon batches. Once a link is emitted (or filtered out with no new
 * duplicate sources arriving), subsequent batches skip re-processing it.
 */
internal class IncrementalStreamProcessor(
    private val filter: FilterSettings,
    sort: SortSettings,
    private val addonFilters: Map<Int, AddonFilterRule> = emptyMap(),
    private val preparedUniversal: StreamFilter.PreparedFilter = StreamFilter.PreparedFilter(filter),
    private val preparedAddonFilters: Map<Int, StreamFilter.PreparedFilter> = buildMap(addonFilters.size) {
        addonFilters.forEach { (addonIndex, rule) ->
            rule.addonFilter?.let { put(addonIndex, StreamFilter.PreparedFilter(it)) }
        }
    },
) {
    private class PendingGroup(
        var merged: ParsedStream,
        val sources: MutableList<ParsedStream>,
        var dirty: Boolean = true,
        var passingSources: List<ParsedStream> = emptyList(),
        var cachedCandidate: ParsedStream? = null,
    )

    private val defaultRule = AddonFilterRule()
    private val comparator = StreamSorter.comparator(sort)
    private val pendingByKey = HashMap<String, PendingGroup>()
    private val emittedKeys = HashSet<String>()
    private var exhausted = false

    fun ingest(batch: List<ParsedStream>) {
        if (exhausted || batch.isEmpty()) return
        for (stream in batch) {
            val key = StreamDeduplication.key(stream) ?: continue
            if (key in emittedKeys) continue

            val existing = pendingByKey[key]
            if (existing == null) {
                pendingByKey[key] = PendingGroup(
                    merged = stream,
                    sources = mutableListOf(stream),
                    dirty = true,
                )
            } else {
                existing.merged = if (stream.addonIndex < existing.merged.addonIndex) {
                    StreamPipeline.mergeForIncremental(stream, existing.merged)
                } else {
                    StreamPipeline.mergeForIncremental(existing.merged, stream)
                }
                if (existing.sources.none { it.addonIndex == stream.addonIndex }) {
                    existing.sources += stream
                }
                existing.dirty = true
            }
        }
    }

    fun nextSortedBatch(
        tracker: StreamEmissionTracker,
        reserveGlobalSlots: Int = 0,
    ): List<ParsedStream> {
        if (exhausted || pendingByKey.isEmpty()) return emptyList()

        val candidates = ArrayList<ParsedStream>(pendingByKey.size)
        for (group in pendingByKey.values) {
            if (group.dirty) {
                val orderedSources = if (group.sources.size > 1) {
                    group.sources.sortedBy { it.addonIndex }
                } else {
                    group.sources
                }
                val passing = ArrayList<ParsedStream>(orderedSources.size)
                for (source in orderedSources) {
                    val rule = addonFilters[source.addonIndex] ?: defaultRule
                    if (StreamFilter.passes(group.merged, preparedUniversal, rule, preparedAddonFilters[source.addonIndex])) {
                        passing += source
                    }
                }
                group.passingSources = passing
                group.dirty = false
                group.cachedCandidate = passing.firstOrNull()?.let { primary ->
                    attribute(group.merged, primary)
                }
            }

            val passing = group.passingSources
            if (passing.isEmpty()) continue

            val current = group.cachedCandidate
            val selected = if (current != null && tracker.canTakeAddon(current.addonIndex)) {
                current
            } else {
                val fallback = passing.firstOrNull { tracker.canTakeAddon(it.addonIndex) } ?: continue
                attribute(group.merged, fallback).also { group.cachedCandidate = it }
            }
            candidates += selected
        }

        if (candidates.isEmpty()) return emptyList()
        candidates.sortWith(comparator)

        val newlyEmitted = tracker.takeNew(candidates, reserveGlobalSlots = reserveGlobalSlots)
        for (stream in newlyEmitted) {
            StreamDeduplication.key(stream)?.let { key ->
                emittedKeys.add(key)
                pendingByKey.remove(key)
            }
        }
        if (filter.maxTotal > 0 && tracker.emittedCount >= filter.maxTotal) {
            pendingByKey.clear()
            exhausted = true
        }
        return newlyEmitted
    }

    private fun attribute(merged: ParsedStream, source: ParsedStream): ParsedStream =
        if (source.addonIndex == merged.addonIndex) {
            merged
        } else {
            ParsedStream(
                source.addonIndex,
                source.addonName,
                merged.raw,
                merged.text,
                merged.info,
                source.addonId,
            )
        }
}

// ---------------------------------------------------------------------------------------------
// Labels, qualities, magnets, urls
// ---------------------------------------------------------------------------------------------

object StreamLabels {
    fun resolutionLabel(res: Int): String = when (res) {
        0 -> ""
        2160 -> "4K"
        else -> "${res}p"
    }

    fun formatSize(bytes: Long): String =
        if (bytes >= GB) String.format(Locale.US, "%.2f GB", bytes.toDouble() / GB)
        else String.format(Locale.US, "%d MB", bytes / MB)

    private fun firstLine(s: String?): String? =
        s?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }

    // Aggregator addons such as CNCVerse put their inner provider in a formatted
    // "Source: Provider • Host" description. The outer addon name is different.
    private val providerMarker = Regex(
        """(?i)(?:provider(?:\s*name)?|source(?:\s*name)?|indexer|website|site)\s*(?::|=|[-–—])\s*([^•·|;\r\n]+)""",
    )
    private val providerSeparators = Regex("""\s*[•·|]\s*""")
    private val resolutionInRelease = Regex(
        """(?i)(?<![\p{L}\p{N}])(?:2160|1440|1080|720|576|480|360|240)[pi](?![\p{L}\p{N}])|(?<![\p{L}\p{N}])(?:4k|uhd|fhd)(?![\p{L}\p{N}])""",
    )
    private val technicalContext = Regex(
        """(?i)\b(?:2160[pi]|1440p|1080[pi]|720[pi]|576p|480[pi]|360p|240p|4k|uhd|fhd|web[ ._-]?dl|web[ ._-]?rip|blu[ ._-]?ray|remux|hdtv|hdr10?\+?|dolby[ ._-]?vision|hevc|h\.?265|x265|avc|h\.?264|x264|av1)\b""",
    )
    private val technicalProviderTokens = setOf(
        "auto", "2160p", "2160i", "1440p", "1080p", "1080i", "720p", "720i",
        "576p", "480p", "480i", "360p", "240p", "4k", "uhd", "fhd", "hd", "sd",
        "web", "dl", "webrip", "rip", "blu", "ray", "bluray", "remux", "hdtv",
        "hdr", "hdr10", "hdr10+", "dv", "dolby", "vision", "hevc", "h265", "x265",
        "avc", "h264", "x264", "av1", "aac", "atmos", "truehd", "dts", "ddp",
        "dd", "eac3", "ac3", "mkv", "mp4", "m3u8", "cached", "uncached", "magnet",
        "torrent", "direct", "p2p", "debrid", "http", "https", "stream", "source",
        "provider", "indexer",
    )

    private fun cleanProviderCandidate(value: String?, addonName: String): String? {
        val candidate = value
            ?.trim()
            ?.replace(Regex("""^[^\p{L}\p{N}]+"""), "")
            ?.replace(Regex("""[^\p{L}\p{N}+#]+$"""), "")
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()
            ?: return null
        if (
            candidate.isBlank() ||
            candidate.length > 64 ||
            candidate.equals(addonName.trim(), ignoreCase = true) ||
            candidate.contains("://")
        ) return null

        val tokens = Regex("""[\p{L}\p{N}+#]+""")
            .findAll(candidate.lowercase(Locale.ROOT))
            .map { it.value }
            .toList()
        // A field explicitly labelled "Source" can still contain a release source (WEB-DL),
        // codec, resolution, or transport type. Those are not provider names.
        if (tokens.isNotEmpty() && tokens.all { it in technicalProviderTokens }) return null
        if (candidate.length < 2 || candidate.count { it.isLetterOrDigit() } < 2) return null
        return candidate
    }

    private fun looksLikeProviderIdentifier(value: String): Boolean {
        val compact = value.trim()
        if (compact.isBlank() || compact.any { it.isWhitespace() }) return false
        val hasInternalCapital = compact.drop(1).any { it.isUpperCase() }
        val hasLowercase = compact.any { it.isLowerCase() }
        val hasProviderSuffix = compact.endsWith("Provider", ignoreCase = true) ||
            compact.endsWith("Indexer", ignoreCase = true) ||
            compact.endsWith("Source", ignoreCase = true)
        return (hasInternalCapital && hasLowercase) || hasProviderSuffix
    }

    private fun hasAddonContext(prefix: String, addonName: String): Boolean =
        addonName.isNotBlank() && prefix.contains(addonName.trim(), ignoreCase = true)

    /** Provider/source inside an aggregator addon, not the outer addon or release source (WEB-DL). */
    private fun providerName(p: ParsedStream): String? {
        // Stremio standardizes only name/title/description and filename hints; addons commonly put
        // their own provider/indexer marker in any of these fields.
        val metadata = listOfNotNull(
            p.raw.description,
            p.raw.title,
            p.raw.name,
            p.raw.behaviorHints?.filename,
        )
        for (text in metadata) {
            val explicit = providerMarker.findAll(text)
                .mapNotNull { match -> cleanProviderCandidate(match.groupValues[1], p.addonName) }
                .firstOrNull()
            if (explicit != null) return explicit
        }

        val streamName = p.raw.name?.trim()?.replace(Regex("""\s+"""), " ") ?: return null
        val segments = streamName.split(providerSeparators)
            .map { it.trim() }
            .filter { it.isNotBlank() }

        if (segments.size >= 2) {
            // Common aggregator template: "Addon / 1080p • Provider" or "4K • Provider".
            // This works across addon brands when the prefix identifies the addon or carries
            // clear stream-quality metadata; it does not guess from arbitrary movie titles.
            val tail = cleanProviderCandidate(segments.last(), p.addonName)
            val prefix = segments.dropLast(1).joinToString(" ")
            if (
                tail != null &&
                (hasAddonContext(prefix, p.addonName) || technicalContext.containsMatchIn(prefix))
            ) return tail

            // Also accept "Provider • 4K • WEB-DL" when the first segment looks like a provider
            // identifier and every following segment is technical metadata.
            val head = cleanProviderCandidate(segments.first(), p.addonName)
            val suffixIsTechnical = segments.drop(1).all { segment ->
                val tokens = Regex("""[\p{L}\p{N}+#]+""")
                    .findAll(segment.lowercase(Locale.ROOT))
                    .map { it.value }
                    .toList()
                tokens.isNotEmpty() && tokens.all { it in technicalProviderTokens }
            }
            if (head != null && suffixIsTechnical && looksLikeProviderIdentifier(head)) return head
        }

        // Some addons provide only a single provider token, e.g. "VegaMoviesProvider".
        // Avoid treating ordinary titles ("The Batman", "A Movie") as providers.
        if (segments.size == 1) {
            val candidate = cleanProviderCandidate(segments.single(), p.addonName)
            if (candidate != null && looksLikeProviderIdentifier(candidate)) return candidate
        }
        return null
    }

    private fun releaseName(p: ParsedStream, suppressResolution: Boolean = false): String {
        val original = p.raw.behaviorHints?.filename?.takeIf { it.isNotBlank() }
            ?: firstLine(p.raw.title)
            ?: firstLine(p.raw.description)
            ?: ""
        if (!suppressResolution || original.isBlank()) return original.take(90)

        // Quality is already displayed as its own field. Remove only the resolution token,
        // preserving the remaining release name (codec, source, language, file extension, etc.).
        return original
            .replace(resolutionInRelease, " ")
            .replace(Regex("""[._-]+(?:\s+[._-]+)+"""), ".")
            .replace(Regex("""\s{2,}"""), " ")
            .trim(' ', '.', '_', '-')
            .take(90)
    }

    fun build(p: ParsedStream, detailed: Boolean): String {
        if (!detailed) {
            val n = (p.raw.name ?: "").replace('\n', ' ').trim()
            val title = releaseName(p)
            return listOf(p.addonName, n, title).filter { it.isNotBlank() }.joinToString(" ")
        }
        val i = p.info
        val detectedLanguages = i.languages
            .filter { it != "und" }
            .map { if (it == "multi") "MULTI" else it.uppercase(Locale.ROOT) }
            .distinct()
            .sorted()
            .joinToString("/")
        val subtitleLanguages = p.raw.subtitles.orEmpty()
            .mapNotNull { it.lang?.takeIf { lang -> lang.isNotBlank() } }
            .map { Langs.normalize(it) }
            .filter { it != "und" }
            .map { it.uppercase(Locale.ROOT) }
            .distinct()
            .sorted()
            .joinToString("/")
        val tags = listOfNotNull(
            resolutionLabel(i.resolution).ifEmpty { null },
            i.source, i.hdr, i.codec, i.audio,
            detectedLanguages.takeIf { it.isNotBlank() }?.let { "Lang $it" },
            subtitleLanguages.takeIf { it.isNotBlank() }?.let { "Subs $it" },
            i.sizeBytes?.let { formatSize(it) },
            i.seeders?.let { "$EMOJI_SEEDER $it" },
            if (i.cached == true) "$EMOJI_BOLT Cached" else if (i.cached == false) "Uncached" else null,
            if (p.isMagnet) "magnet" else null,
        )
        val head = if (tags.isEmpty()) p.addonName else p.addonName + " · " + tags.joinToString(" · ")
        val title = releaseName(p, suppressResolution = i.resolution > 0)
        return if (title.isBlank()) head else "$head | $title"
    }

    private fun languageList(p: ParsedStream): String = p.info.languages
        .filter { it != "und" }
        .map { if (it == "multi") "MULTI" else it.uppercase(Locale.ROOT) }
        .distinct()
        .sorted()
        .joinToString("/")

    private fun subtitleLanguageList(p: ParsedStream): String = p.raw.subtitles.orEmpty()
        .mapNotNull { it.lang?.takeIf { lang -> lang.isNotBlank() } }
        .map { Langs.normalize(it) }
        .filter { it != "und" }
        .map { it.uppercase(Locale.ROOT) }
        .distinct()
        .sorted()
        .joinToString("/")

    private fun valueFor(
        p: ParsedStream,
        field: String,
        suppressResolutionInRelease: Boolean = false,
    ): String? {
        val info = p.info
        return when (field) {
            "addon" -> p.addonName
            "provider" -> providerName(p)
            "quality" -> resolutionLabel(info.resolution).ifBlank { null }
            "source" -> info.source
            "hdr" -> info.hdr
            "codec" -> info.codec
            "audio" -> info.audio
            "language" -> languageList(p).ifBlank { null }
            "subtitles" -> subtitleLanguageList(p).ifBlank { null }
            "size" -> info.sizeBytes?.let { formatSize(it) }
            "seeders" -> info.seeders?.let { "$it seeders" }
            "cache" -> when (info.cached) { true -> "Cached"; false -> "Uncached"; else -> null }
            "link_type" -> when { p.isMagnet -> "Magnet"; p.isDirect -> "Direct"; else -> null }
            "release" -> releaseName(p, suppressResolution = suppressResolutionInRelease).ifBlank { null }
            else -> null
        }?.takeIf { it.isNotBlank() }
    }

    private fun labelFor(field: String): String = when (field) {
        "addon" -> "Addon"
        "provider" -> "Provider"
        "quality" -> "Quality"
        "source" -> "Source"
        "hdr" -> "HDR"
        "codec" -> "Video codec"
        "audio" -> "Audio"
        "language" -> "Language"
        "subtitles" -> "Subtitles"
        "size" -> "File size"
        "seeders" -> "Seeders"
        "cache" -> "Availability"
        "link_type" -> "Link type"
        "release" -> "Release"
        else -> field
    }

    fun build(p: ParsedStream, format: StreamFormatSettings): String =
        build(p, detailed = true, format = format)

    fun build(p: ParsedStream, detailed: Boolean, format: StreamFormatSettings): String {
        if (!format.enabled) return build(p, detailed = detailed)
        val pieces = format.fields.asSequence()
            .distinct()
            .mapNotNull { field ->
                val value = valueFor(
                    p,
                    field,
                    suppressResolutionInRelease = "quality" in format.fields,
                ) ?: return@mapNotNull null
                if (format.showLabels) "${labelFor(field)}: $value"
                else when (field) {
                    "language" -> "Lang $value"
                    "subtitles" -> "Subs $value"
                    else -> value
                }
            }
            .toList()
        return pieces.joinToString(format.separator.take(8)).ifBlank { p.addonName }
    }

    private fun previewExample(): ParsedStream = StreamParser.parsed(
        0,
        "Example Addon",
        RawStream(
            name = "🌀 CNCVerse 4K • MovieBoxIN",
            title = "Example.Movie.2026.2160p.WEB-DL.HDR10.HEVC.Atmos.BENG.ENG\n🛰️ Source: MovieBoxIN • HubCloud",
            url = "https://example.invalid/movie.mkv",
            subtitles = listOf(
                RawSubtitle(url = "https://example.invalid/en.vtt", lang = "eng"),
                RawSubtitle(url = "https://example.invalid/bn.vtt", lang = "ben"),
            ),
            behaviorHints = BehaviorHints(
                filename = "Example.Movie.2026.2160p.WEB-DL.HDR10.HEVC.Atmos.BENG.ENG.mkv",
                videoSize = 1_500_000_000L,
            ),
        ),
    )

    fun preview(format: StreamFormatSettings): String =
        build(previewExample(), format.copy(enabled = true))

    fun previewDesign(
        preset: String,
        format: StreamFormatSettings,
        example: ParsedStream = previewExample(),
    ): String {
        return when (preset.uppercase(Locale.ROOT)) {
            "SIMPLE" -> build(example, detailed = false)
            "DETAILED" -> build(example, detailed = true)
            "COMPACT" -> build(
                example,
                format.copy(
                    enabled = true,
                    fields = mutableListOf("addon", "quality", "codec", "size", "cache"),
                    separator = " · ",
                    showLabels = false,
                ),
            )
            else -> build(example, format.copy(enabled = true))
        }
    }

    /** Value for ExtractorLink.quality, or null for "unknown" (caller maps it to Qualities.Unknown). */
    fun linkQuality(res: Int, overrideAppOrder: Boolean): Int? {
        if (overrideAppOrder) return null
        return when (res) {
            2160, 1440, 1080, 720, 480, 360, 240 -> res
            576 -> 480
            else -> null
        }
    }
}

object Urls {
    /** encodeURIComponent-like, but keeps ':' readable because many addons use ids like tt123:1:2. */
    fun encodeId(id: String): String =
        URLEncoder.encode(id, "UTF-8").replace("+", "%20").replace("%3A", ":")

    fun encodeComponent(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun resource(base: String, resource: String, type: String, id: String, extra: String? = null): String {
        val seg = encodeId(id)
        val encodedType = encodeId(type)
        val path = if (extra.isNullOrBlank()) {
            "$resource/$encodedType/$seg.json"
        } else {
            "$resource/$encodedType/$seg/$extra.json"
        }
        return appendPath(base, path)
    }

    /**
     * Converts a pasted manifest URL into its addon base URL.
     * Query parameters are retained because addons may use them as access tokens.
     */
    fun normalizeAddonUrl(input: String): String {
        var u = input.trim().replace(Regex("^stremio://", RegexOption.IGNORE_CASE), "https://")
        if (u.isEmpty()) return u
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(u)) u = "https://$u"

        val uri = runCatching { URI(u) }.getOrNull() ?: return u.trimEnd('/')
        val rawAuthority = uri.rawAuthority ?: return u.trimEnd('/')
        val scheme = (uri.scheme ?: "https").lowercase(Locale.ROOT)
        val host = uri.host
        val authority = if (host.isNullOrBlank()) {
            rawAuthority
        } else {
            val normalizedHost = host.lowercase(Locale.ROOT).let {
                if (it.contains(':') && !it.startsWith("[")) "[$it]" else it
            }
            buildString {
                uri.rawUserInfo?.let { append(it).append('@') }
                append(normalizedHost)
                val isDefaultPort = (scheme == "https" && uri.port == 443) ||
                    (scheme == "http" && uri.port == 80)
                if (uri.port >= 0 && !isDefaultPort) append(':').append(uri.port)
            }
        }
        var path = uri.rawPath.orEmpty().trimEnd('/')
        if (path.endsWith("/manifest.json", ignoreCase = true)) {
            path = path.dropLast("/manifest.json".length)
        }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "$scheme://$authority${path.trimEnd('/')}$query"
    }

    /** Checks the URL shape before an addon manifest request is started. */
    fun isValidAddonUrl(input: String): Boolean {
        if (input.isBlank() || input.any(Char::isWhitespace)) return false
        val explicitScheme = Regex("^([a-z][a-z0-9+.-]*):", RegexOption.IGNORE_CASE)
            .find(input.trim())?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)
        if (explicitScheme != null && explicitScheme !in setOf("http", "https", "stremio")) return false
        val normalized = normalizeAddonUrl(input)
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        return scheme in setOf("http", "https") &&
            !uri.host.isNullOrBlank() &&
            (uri.port == -1 || uri.port in 1..65535)
    }

    /** Builds a manifest URL without placing its path after a query string. */
    fun manifest(base: String): String = appendPath(base, "manifest.json")

    private fun appendPath(base: String, path: String): String {
        val withoutFragment = base.substringBefore('#')
        val queryIndex = withoutFragment.indexOf('?')
        val basePath = if (queryIndex >= 0) withoutFragment.substring(0, queryIndex) else withoutFragment
        val query = if (queryIndex >= 0) withoutFragment.substring(queryIndex) else ""
        return "${basePath.trimEnd('/')}/$path$query"
    }

    private val DEFAULT_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.tracker.cl:1337/announce",
        "udp://tracker.openbittorrent.com:6969/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://open.stealth.si:80/announce",
    )

    fun magnet(
        infoHash: String,
        displayName: String?,
        sources: List<String>?,
        fileIdx: Int? = null,
    ): String {
        val addonTrackers = sources.orEmpty()
            .filter { it.startsWith("tracker:") }
            .map { it.removePrefix("tracker:") }
            .filter { it.isNotBlank() }
        val trackers = (addonTrackers + DEFAULT_TRACKERS).distinct()
        val sb = StringBuilder("magnet:?xt=urn:btih:").append(infoHash)
        if (!displayName.isNullOrBlank()) sb.append("&dn=").append(encodeComponent(displayName))
        for (tracker in trackers) sb.append("&tr=").append(encodeComponent(tracker))
        // CloudStream's built-in TorrentStatus.streamUrl reads the "index" parameter from the
        // magnet URI and passes it to TorrServer's stream endpoint. This preserves Stremio fileIdx.
        if (fileIdx != null && fileIdx >= 0) sb.append("&index=").append(fileIdx)
        return sb.toString()
    }
}
