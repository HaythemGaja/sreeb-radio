package com.mizan.sreebradio

import java.net.URLEncoder

data class Station(
    val uuid: String, val name: String, val url: String, val favicon: String = "",
    val tags: String = "", val country: String = "", val countryCode: String = "",
    val language: String = "", val codec: String = "", val bitrate: Int = 0,
    val votes: Int = 0, val clickCount: Int = 0, val state: String = "",
    val homepage: String = "",
) {
    val metaLine: String get() = listOf(country, language.replaceFirstChar { it.uppercase() },
        codec, if (bitrate > 0) "$bitrate kbps" else "").filter { it.isNotBlank() }.joinToString("  •  ")
}

enum class Category(val label: String) {
    FOR_YOU("For You"), LOCAL("Local"), NEWS("News & Talk"), MUSIC("Music"),
    ARABIC("Arabic"), LIBYA("Libya"), QURAN("Quran"), CLASSICAL("Classical"),
    JAZZ("Jazz"), SPORTS("Sports"), KIDS("Kids / Family")
}

/** One Radio Browser search: ordered params. */
typealias Query = List<Pair<String, String>>

object Queries {
    private fun q(vararg p: Pair<String, String>): Query =
        listOf("hidebroken" to "true", "order" to "clickcount", "reverse" to "true") + p.toList()

    fun forCategory(cat: Category, place: String = "Bloomington, IN, USA", placeCode: String = ""): List<Query> = when (cat) {
        Category.FOR_YOU -> listOf(
            q("language" to "english", "countrycode" to "US", "limit" to "60"),
            q("language" to "arabic", "limit" to "40"),
            q("countrycode" to "LY", "limit" to "20"))
        Category.LOCAL -> {
            val code = placeCode.ifEmpty { if (place.endsWith("Libya")) "LY" else "US" }
            if (!place.startsWith("Bloomington, IN,")) {
                val region = if (place.endsWith(", IN, USA")) "Indiana" else place.substringBeforeLast(", ")
                val city = if (',' in place) CityEntry(region, 0) else null
                Places.cityQueries(Country("", code, 0), city)
            } else {
                val st = stateOf(place)
                listOf("WFIU", "WFHB", "WTTS", "WBWB").map { q("name" to it, "countrycode" to "US", "limit" to "5") } +
                    listOf(q("state" to st, "countrycode" to "US", "limit" to "100"))
            }
        }
        Category.NEWS -> listOf(q("tag" to "news", "limit" to "80"), q("tag" to "talk", "limit" to "40"))
        Category.MUSIC -> listOf(q("tag" to "music", "limit" to "100"))
        Category.ARABIC -> listOf(q("language" to "arabic", "limit" to "100"))
        Category.LIBYA -> listOf(q("countrycode" to "LY", "limit" to "100"))
        Category.QURAN -> listOf(q("tag" to "quran", "limit" to "80"))
        Category.CLASSICAL -> listOf(q("tag" to "classical", "limit" to "80"))
        Category.JAZZ -> listOf(q("tag" to "jazz", "limit" to "80"))
        Category.SPORTS -> listOf(q("tag" to "sports", "limit" to "80"))
        Category.KIDS -> listOf(q("tag" to "kids", "limit" to "60"), q("tag" to "children", "limit" to "40"))
    }

    fun cacheKey(prefix: String, value: String) =
        prefix + "_" + java.util.UUID.nameUUIDFromBytes(value.toByteArray())

    fun stateOf(place: String): String {
        val parts = place.split(",").map { it.trim() }
        val code = parts.getOrNull(1)?.uppercase().orEmpty()
        return US_STATES[code] ?: parts.getOrNull(1) ?: "Indiana"
    }
    private val US_STATES = mapOf("IN" to "Indiana", "IL" to "Illinois", "OH" to "Ohio", "KY" to "Kentucky",
        "MI" to "Michigan", "CA" to "California", "NY" to "New York", "TX" to "Texas", "FL" to "Florida")

    fun search(text: String): List<Query> {
        val t = text.trim(); if (t.isEmpty()) return emptyList()
        // Voice results may carry Arabic letter variants; search each spelling.
        val names = VoiceQuery.variants(t).map { q("name" to it, "limit" to "60") }
        return names + listOf(q("tag" to t.lowercase(), "limit" to "40"),
            q("country" to t, "limit" to "40"), q("language" to t.lowercase(), "limit" to "40"),
            q("state" to t, "limit" to "40"))
    }

    fun url(base: String, query: Query): String =
        base.trimEnd('/') + "/stations/search?" + query.joinToString("&") {
            URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8")
        }
}

/** Minimal JSON parser for Radio Browser's flat array-of-objects (pure Kotlin, unit-testable). */
object StationJson {
    fun parse(json: String): List<Station> {
        val objs = try { JsonParser(json).parseArrayOfObjects() } catch (e: Exception) { return emptyList() }
        return objs.mapNotNull { m ->
            val url = (m["url_resolved"] as? String)?.takeIf { it.isNotBlank() }
                ?: (m["url"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = (m["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if ((m["lastcheckok"] as? Number)?.toInt() == 0) return@mapNotNull null
            Station(
                uuid = (m["stationuuid"] as? String) ?: url, name = name, url = url,
                favicon = (m["favicon"] as? String) ?: "", tags = (m["tags"] as? String) ?: "",
                country = (m["country"] as? String) ?: "", countryCode = (m["countrycode"] as? String) ?: "",
                language = (m["language"] as? String) ?: "", codec = (m["codec"] as? String) ?: "",
                bitrate = (m["bitrate"] as? Number)?.toInt() ?: 0,
                votes = (m["votes"] as? Number)?.toInt() ?: 0,
                clickCount = (m["clickcount"] as? Number)?.toInt() ?: 0,
                state = (m["state"] as? String) ?: "",
                homepage = (m["homepage"] as? String) ?: "")
        }
    }

    fun encode(stations: List<Station>): String = stations.joinToString("\n") { s ->
        listOf(s.uuid, s.name, s.url, s.favicon, s.tags, s.country, s.countryCode, s.language,
            s.codec, s.bitrate.toString(), s.votes.toString(), s.clickCount.toString(), s.state, s.homepage)
            .joinToString("\u001f") { it.replace("\u001f", " ").replace("\n", " ") }
    }

    fun decode(text: String?): List<Station> {
        if (text.isNullOrBlank()) return emptyList()
        return text.split("\n").mapNotNull { line ->
            val f = line.split("\u001f"); if (f.size < 13) return@mapNotNull null
            Station(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8],
                f[9].toIntOrNull() ?: 0, f[10].toIntOrNull() ?: 0, f[11].toIntOrNull() ?: 0, f[12],
                f.getOrElse(13) { "" })
        }
    }
}

class JsonParser(private val s: String) {
    private var i = 0
    fun parseArrayOfObjects(): List<Map<String, Any?>> {
        skip(); expect('['); val out = mutableListOf<Map<String, Any?>>()
        skip(); if (peek() == ']') { i++; return out }
        while (true) { out.add(parseObject()); skip(); if (peek() == ',') { i++; continue }; expect(']'); break }
        return out
    }
    private fun parseObject(): Map<String, Any?> {
        skip(); expect('{'); val m = mutableMapOf<String, Any?>(); skip()
        if (peek() == '}') { i++; return m }
        while (true) {
            skip(); val k = parseString(); skip(); expect(':'); m[k] = parseValue(); skip()
            if (peek() == ',') { i++; continue }; expect('}'); break
        }; return m
    }
    private fun parseValue(): Any? {
        skip(); return when (peek()) {
            '"' -> parseString()
            '{' -> parseObject()
            '[' -> { // skip nested array, keep raw count only
                var depth = 0; while (i < s.length) { val c = s[i++]
                    if (c == '"') { i--; parseString() } else if (c == '[') depth++
                    else if (c == ']' && --depth == 0) break }; null }
            't' -> { lit("true"); true }; 'f' -> { lit("false"); false }; 'n' -> { lit("null"); null }
            else -> parseNumber()
        }
    }
    private fun parseNumber(): Number {
        val start = i; while (i < s.length && s[i] in "-+0123456789.eE") i++
        val t = s.substring(start, i); return t.toLongOrNull() ?: t.toDoubleOrNull() ?: 0
    }
    private fun parseString(): String {
        expect('"'); val sb = StringBuilder()
        while (i < s.length) { val c = s[i++]; when (c) {
            '"' -> return sb.toString()
            '\\' -> { if (i >= s.length) break; when (val e = s[i++]) {
                'n' -> sb.append('\n'); 't' -> sb.append('\t'); 'r' -> sb.append('\r')
                'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); '/' -> sb.append('/')
                '\\' -> sb.append('\\'); '"' -> sb.append('"')
                'u' -> { if (i + 4 <= s.length) { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 } }
                else -> sb.append(e) } }
            else -> sb.append(c) } }
        return sb.toString()
    }
    private fun lit(w: String) { require(s.startsWith(w, i)); i += w.length }
    private fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun peek(): Char = if (i < s.length) s[i] else '\u0000'
    private fun expect(c: Char) { skip(); require(peek() == c) { "expected $c at $i" }; i++ }
}

/** Queue + bounded fail-advance (Sreeb rule: stop after every station failed once since last success). */
class QueueLogic {
    var list: List<Station> = emptyList(); private set
    var index: Int = -1; private set
    private val failed = mutableSetOf<String>()
    val current: Station? get() = list.getOrNull(index)

    fun setList(stations: List<Station>, keepUuid: String? = current?.uuid ?: stations.firstOrNull()?.uuid) {
        if (stations != list) failed.clear()
        list = stations
        index = stations.indexOfFirst { it.uuid == keepUuid }
    }
    fun select(i: Int): Station? { if (i in list.indices) index = i; return current }
    fun next(): Station? { if (list.isEmpty()) return null; index = (index + 1) % list.size; return current }
    fun prev(): Station? { if (list.isEmpty()) return null; index = (index.coerceAtLeast(0) - 1 + list.size) % list.size; return current }
    fun onSuccess() { failed.clear() }
    /** Returns next station to try, or null when all have failed once. */
    fun onFailure(): Station? {
        current?.let { failed.add(it.uuid) }
        if (failed.size >= list.size) return null
        repeat(list.size) { val n = next() ?: return null; if (n.uuid !in failed) return n }
        return null
    }
    val failedCount: Int get() = failed.size
}

class PlaybackAttempt {
    private var id = 0
    private var failed = false
    fun start() { id++; failed = false }
    fun failure(): Int? {
        if (failed) return null
        failed = true
        return id
    }
    fun active(token: Int) = token == id
}

object Library {
    fun autoplay(last: Station?, hidden: Set<String>, stations: List<Station>,
                 blocked: Set<String> = emptySet()) =
        last?.takeUnless { it.uuid in hidden || it.uuid in blocked }
            ?: stations.firstOrNull { it.uuid !in blocked }

    fun toggleFavorite(favs: List<Station>, s: Station): List<Station> =
        if (favs.any { it.uuid == s.uuid }) favs.filter { it.uuid != s.uuid } else listOf(s) + favs
    fun pushRecent(recent: List<Station>, s: Station, cap: Int = 50): List<Station> =
        (listOf(s) + recent.filter { it.uuid != s.uuid }).take(cap)
    fun visible(stations: List<Station>, hidden: Set<String>,
                blocked: Set<String> = emptySet()): List<Station> =
        stations.filter { it.uuid !in hidden && it.uuid !in blocked }.distinctBy { it.uuid }
    fun merge(lists: List<List<Station>>): List<Station> = lists.flatten().distinctBy { it.uuid }
}

data class Country(val name: String, val code: String, val stationCount: Int) {
    val flag: String get() = flagEmoji(code)
    val displayName: String get() = if (code == "US") "USA" else name
}
data class CityEntry(val name: String, val stationCount: Int, val curated: Boolean = false)

fun flagEmoji(code: String): String {
    if (code.length != 2) return "🌐"
    return code.uppercase().map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
}

object Places {
    fun parseCountries(json: String): List<Country> = try {
        JsonParser(json).parseArrayOfObjects().mapNotNull { m ->
            val name = m["name"] as? String ?: return@mapNotNull null
            val code = (m["iso_3166_1"] as? String)?.uppercase() ?: return@mapNotNull null
            if (code.length != 2) return@mapNotNull null
            Country(name, code, (m["stationcount"] as? Number)?.toInt() ?: 0)
        }
    } catch (_: Exception) { emptyList() }

    fun parseStates(json: String, countryCode: String): List<CityEntry> = try {
        JsonParser(json).parseArrayOfObjects()
            .filter { (it["countrycode"] as? String)?.uppercase() == countryCode.uppercase() }
            .mapNotNull { m -> (m["name"] as? String)?.takeIf { it.isNotBlank() }?.let {
                CityEntry(it, (m["stationcount"] as? Number)?.toInt() ?: 0) } }
            .distinctBy { it.name }.sortedByDescending { it.stationCount }
    } catch (_: Exception) { emptyList() }

    /** City/region entries derived from stations' state field (blank excluded). */
    fun groupCities(stations: List<Station>): List<CityEntry> =
        stations.map { it.state.trim() }.filter { it.isNotEmpty() }
            .groupingBy { it }.eachCount().entries
            .map { CityEntry(it.key, it.value) }.sortedByDescending { it.stationCount }

    fun pinCountries(countries: List<Country>): List<Country> {
        val pinned = listOf("US", "LY").mapNotNull { c -> countries.firstOrNull { it.code == c } }
        return pinned + countries.distinctBy { it.code }.filter { it.code !in listOf("US", "LY") }
            .sortedBy { it.displayName.lowercase() }
    }

    /** Index of the first country starting with [letter] in the displayed list, or -1.
     *  Pinned USA/Libya sit at the top, so L jumps to Libya and U to USA. */
    fun alphaIndex(countries: List<Country>, letter: Char): Int =
        countries.indexOfFirst { it.displayName.firstOrNull()?.uppercaseChar() == letter.uppercaseChar() }

    /** Letters A-Z that have at least one country in the displayed list. */
    fun alphaLetters(countries: List<Country>): Set<Char> =
        countries.mapNotNull { it.displayName.firstOrNull()?.uppercaseChar() }
            .filter { it in 'A'..'Z' }.toSet()

    fun filterCountries(countries: List<Country>, text: String): List<Country> {
        val t = text.trim().lowercase(); if (t.isEmpty()) return countries
        return countries.filter { it.name.lowercase().contains(t) || it.code.lowercase() == t ||
            it.displayName.lowercase().contains(t) }
    }
    fun filterCities(cities: List<CityEntry>, text: String): List<CityEntry> {
        val t = text.trim().lowercase(); if (t.isEmpty()) return cities
        return cities.filter { it.name.lowercase().contains(t) }
    }

    /** Curated city entries where the state field is only region-level (verified live 2026-12-18). */
    fun curatedCities(countryCode: String): List<CityEntry> = when (countryCode.uppercase()) {
        "US" -> listOf(CityEntry("Bloomington", 0, curated = true))
        "LY" -> listOf(CityEntry("Tripoli", 0, curated = true))
        else -> emptyList()
    }
    fun curatedQueries(countryCode: String, city: String): List<Query>? = when {
        countryCode == "US" && city == "Bloomington" ->
            listOf("WFIU", "WFHB", "WTTS", "WBWB", "WHCC", "WIUX", "Bloomington").map {
                listOf("hidebroken" to "true", "order" to "clickcount", "reverse" to "true",
                    "name" to it, "countrycode" to "US", "limit" to "10") }
        countryCode == "LY" && city == "Tripoli" ->
            listOf("Tripoli", "طرابلس").map {
                listOf("hidebroken" to "true", "order" to "clickcount", "reverse" to "true",
                    "name" to it, "countrycode" to "LY", "limit" to "20") }
        else -> null
    }
    fun cityQueries(country: Country, city: CityEntry?): List<Query> {
        if (city == null) return listOf(listOf("hidebroken" to "true", "order" to "clickcount",
            "reverse" to "true", "countrycode" to country.code, "limit" to "200"))
        curatedQueries(country.code, city.name)?.let { return it }
        return listOf(listOf("hidebroken" to "true", "order" to "clickcount", "reverse" to "true",
            "countrycode" to country.code, "state" to city.name, "limit" to "200"))
    }
}

/** Breadcrumb/back-stack for Places: 0=country, 1=city, 2=station. Back = exactly one level. */
class PlacesNav {
    var level by kotlin.properties.Delegates.observable(0) { _, _, _ -> }
        private set
    var country: Country? = null; private set
    var city: CityEntry? = null; private set // null at level 2 = "All stations"
    var allStations = false; private set
    fun reset() { while (back()) {} }
    fun pickCountry(c: Country) { country = c; city = null; allStations = false; level = 1 }
    fun pickCity(c: CityEntry?) { city = c; allStations = c == null; level = 2 }
    /** Returns true if it went back a level, false at top (caller goes Home). */
    fun back(): Boolean = when (level) {
        2 -> { city = null; allStations = false; level = 1; true }
        1 -> { level = 0; country = null; true }
        else -> false
    }
    fun breadcrumb(): String = buildString {
        append("Places")
        country?.let { append(" › ").append(it.displayName) }
        if (level == 2) append(" › ").append(city?.name ?: "All stations")
    }
}

/** Press logic: normal press = play/pause-toggle, long press = favorite.
 *  Pure + unit-testable; the UI feeds it remote key down/repeat/up times. */
class LongPressLogic(private val longMs: Long = 550) {
    enum class Action { NONE, TOGGLE, FAVORITE }
    private var downAt = -1L
    private var fired = false
    fun onDown(now: Long) { downAt = now; fired = false }
    fun onRepeat(now: Long): Action {
        if (downAt >= 0 && !fired && now - downAt >= longMs) { fired = true; return Action.FAVORITE }
        return Action.NONE
    }
    fun onUp(now: Long): Action {
        if (downAt < 0 || fired) { downAt = -1; return Action.NONE }
        val held = now - downAt; downAt = -1
        return if (held >= longMs) Action.FAVORITE else Action.TOGGLE
    }
    fun cancel() { downAt = -1; fired = false }
}

/** What OK / hold-OK on a station tile does. Pure + unit-testable. */
object StationActions {
    enum class Tap { PLAY, TOGGLE_PAUSE }
    /** OK on the station that is already current toggles pause/resume, never restarts it. */
    fun tap(currentUuid: String?, stationUuid: String): Tap =
        if (currentUuid != null && currentUuid == stationUuid) Tap.TOGGLE_PAUSE else Tap.PLAY
    /** Hold-OK on a tile is favorite — never hide. */
    fun longPress(): String = "favorite"
}

/** Voice-search query handling: Arabic letter-variant tolerant spellings. */
object VoiceQuery {
    /** Original first, then a normalized Arabic spelling if it differs. */
    fun variants(text: String): List<String> {
        val t = text.trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty()) return emptyList()
        val norm = normalizeArabic(t)
        return listOf(t, norm).distinct().filter { it.isNotEmpty() }
    }
    fun normalizeArabic(text: String): String = buildString {
        for (ch in text) when (ch) {
            'إ', 'أ', 'آ', 'ٱ' -> append('ا')
            'ى' -> append('ي')
            'ة' -> append('ه')
            'ؤ' -> append('و')
            'ئ' -> append('ي')
            'ـ' -> {} // tatweel
            in 'ً'..'ٟ' -> {} // harakat / diacritics
            else -> append(ch)
        }
    }.trim()
    /** First usable recognizer result, cleaned; null = fail open to typed search. */
    fun pick(results: List<String>?): String? =
        results?.firstOrNull { it.isNotBlank() }?.trim()?.replace(Regex("\\s+"), " ")
}

/** Recognizer language, Fanous method: follow the keyboard, Arabic included. */
object VoiceLang {
    /** Primary listen language + the other of Arabic/English as preference. */
    fun resolve(keyboardTag: String, systemTag: String): Pair<String, String> {
        val kb = clean(keyboardTag); val sys = clean(systemTag)
        val primary = when {
            kb.startsWith("ar") -> "ar-EG"
            kb.startsWith("en") -> if (kb.contains("-")) kb else "en-US"
            sys.startsWith("ar") -> "ar-EG"
            sys.startsWith("en") && sys.contains("-") -> sys
            else -> "en-US"
        }
        return primary to if (primary.startsWith("ar")) "en-US" else "ar-EG"
    }
    fun clean(tag: String): String {
        val t = tag.trim().replace('_', '-')
        if (!Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*").matches(t)) return ""
        val parts = t.split("-")
        return parts[0].lowercase() + parts.drop(1).joinToString("") {
            "-" + if (it.length == 2) it.uppercase() else it.lowercase() }
    }
}

/** Double-press detection (~400ms): second press inside window = double. */
class DoublePressLogic(private val windowMs: Long = 400) {
    private var lastAt = -1L
    private var lastKey = ""
    /** Returns true if this press completes a double for [key]. Resets after firing. */
    fun press(key: String, now: Long): Boolean {
        val isDouble = key == lastKey && lastAt >= 0 && now - lastAt in 1..windowMs
        if (isDouble) { lastAt = -1; lastKey = "" } else { lastAt = now; lastKey = key }
        return isDouble
    }
    fun reset() { lastAt = -1; lastKey = "" }
}

/** Long-press direction/media detection from key repeat times (~600ms, fires once). */
class LongKeyLogic(private val longMs: Long = 600) {
    private var downAt = -1L
    private var fired = false
    fun onDown(now: Long) { downAt = now; fired = false }
    /** Call on repeat events; true exactly once when the hold threshold passes. */
    fun onRepeat(now: Long): Boolean {
        if (downAt >= 0 && !fired && now - downAt >= longMs) { fired = true; return true }
        return false
    }
    fun onUp(): Boolean { val wasFired = fired; downAt = -1; fired = false; return wasFired }
    val isFired: Boolean get() = fired
}

data class ProgramEntry(val stationUuid: String, val title: String, val startedAt: Long)

/** Observed program/song history from stream metadata. Never invents a schedule:
 *  Now = latest metadata, Before = earlier observed entries, Next is unknown
 *  unless a station actually provides schedule data (Radio Browser does not). */
class ProgramHistory(private val cap: Int = 30) {
    private val entries = mutableListOf<ProgramEntry>()
    fun record(stationUuid: String, title: String, now: Long): Boolean {
        val t = title.trim()
        if (t.isEmpty() || stationUuid.isEmpty()) return false
        val last = entries.lastOrNull()
        if (last != null && last.stationUuid == stationUuid &&
            last.title.equals(t, ignoreCase = true)) return false
        entries.add(ProgramEntry(stationUuid, t, now))
        while (entries.size > cap) entries.removeAt(0)
        return true
    }
    fun now(stationUuid: String): ProgramEntry? =
        entries.lastOrNull { it.stationUuid == stationUuid }
    fun before(stationUuid: String, limit: Int = 5): List<ProgramEntry> =
        entries.filter { it.stationUuid == stationUuid }.dropLast(1).takeLast(limit).reversed()
    fun all(): List<ProgramEntry> = entries.toList()
    fun restore(saved: List<ProgramEntry>) {
        entries.clear(); entries.addAll(saved.takeLast(cap))
    }
    fun encode(): String = entries.joinToString("\n") {
        listOf(it.stationUuid, it.startedAt.toString(), it.title)
            .joinToString("\u001f") { f -> f.replace("\u001f", " ").replace("\n", " ") }
    }
    companion object {
        fun decode(text: String?): List<ProgramEntry> {
            if (text.isNullOrBlank()) return emptyList()
            return text.split("\n").mapNotNull { line ->
                val f = line.split("\u001f"); if (f.size < 3) return@mapNotNull null
                ProgramEntry(f[0], f[2], f[1].toLongOrNull() ?: return@mapNotNull null)
            }
        }
        /** Honest schedule line: only real data, never invented programs. */
        fun scheduleLine(homepage: String): String =
            if (homepage.isNotBlank()) "Schedule not in stream — station site: $homepage"
            else "Schedule not provided by station"
    }
}

/** Slower, smoother wave: fast-ish attack, slow release, so bars glide
 *  with the music instead of jittering at raw PCM rate. */
class WaveSmoother(
    private val attack: Float = 0.35f,
    private val release: Float = 0.12f,
) {
    private var cur = AudioLevels()
    fun next(target: AudioLevels): AudioLevels {
        fun s(old: Float, new: Float): Float {
            val k = if (new > old) attack else release
            return (old + (new - old) * k).coerceIn(0f, 1f)
        }
        cur = AudioLevels(s(cur.rms, target.rms), s(cur.bass, target.bass),
            s(cur.mid, target.mid), s(cur.treble, target.treble))
        return cur
    }
    fun reset() { cur = AudioLevels() }
}

enum class EntryFocus { SEARCH, GRID, BAR, FULLSCREEN }

fun playerEntryFocus(fullscreen: Boolean, pending: EntryFocus?): EntryFocus =
    if (fullscreen) EntryFocus.FULLSCREEN else pending ?: EntryFocus.BAR

fun nextSaverDelay(seconds: Int): Int = when (seconds) {
    15 -> 30
    30 -> 60
    60 -> 120
    120 -> 0
    else -> 15
}
