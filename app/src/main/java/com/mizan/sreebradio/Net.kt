package com.mizan.sreebradio

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Net {
    private val BASES = listOf(
        "https://de1.api.radio-browser.info/json",
        "https://de2.api.radio-browser.info/json",
        "https://nl1.api.radio-browser.info/json")
    const val UA = "SreebRadio/1.5 (Android TV)"

    private fun fetch(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 12000
                setRequestProperty("User-Agent", UA); setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) { Log.w("SreebRadio", "fetch fail $url ${e.message}"); null }
        finally { conn?.disconnect() }
    }

    /** Try mirrors in order for one query. */
    private fun fetchQuery(q: Query): List<Station> {
        for (base in BASES) {
            val body = fetch(Queries.url(base, q)) ?: continue
            val stations = StationJson.parse(body)
            if (stations.isNotEmpty()) return stations
        }
        return emptyList()
    }

    suspend fun load(ctx: Context, cacheKey: String, queries: List<Query>): List<Station> =
        withContext(Dispatchers.IO) {
            val fresh = Library.merge(queries.map { ensureActive(); fetchQuery(it) })
            ensureActive()
            val cache = File(ctx.filesDir, "cache_$cacheKey.txt")
            if (fresh.isNotEmpty()) {
                try { cache.writeText(StationJson.encode(fresh)) } catch (_: Exception) {}
                fresh
            } else {
                try { StationJson.decode(if (cache.isFile) cache.readText() else null) }
                catch (_: Exception) { emptyList() }
            }
        }

    suspend fun fetchPath(ctx: Context, cacheKey: String, path: String): String =
        withContext(Dispatchers.IO) {
            val cache = File(ctx.filesDir, "cache_$cacheKey.json")
            for (base in BASES) {
                val body = fetch("$base/$path") ?: continue
                try { cache.writeText(body) } catch (_: Exception) {}
                return@withContext body
            }
            try { if (cache.isFile) cache.readText() else "" } catch (_: Exception) { "" }
        }

    /** Plain GET for Open-Meteo weather/geocoding (free, no key). Null offline. */
    suspend fun fetchUrl(url: String): String? = withContext(Dispatchers.IO) { fetch(url) }

    fun cached(ctx: Context, cacheKey: String): List<Station> = try {
        val f = File(ctx.filesDir, "cache_$cacheKey.txt")
        if (f.isFile) StationJson.decode(f.readText()) else emptyList()
    } catch (_: Exception) { emptyList() }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("sreebradio", Context.MODE_PRIVATE)
    var setupDone: Boolean get() = p.getBoolean("setupDone", false); set(v) = p.edit().putBoolean("setupDone", v).apply()
    var placeCode: String get() = p.getString("placeCode", "").orEmpty(); set(v) = p.edit().putString("placeCode", v).apply()
    var place: String get() = p.getString("place", "Bloomington, IN, USA")!!; set(v) = p.edit().putString("place", v).apply()
    var languages: String get() = p.getString("languages", "English, Arabic")!!; set(v) = p.edit().putString("languages", v).apply()
    var followed: String get() = p.getString("followed", "USA, Libya")!!; set(v) = p.edit().putString("followed", v).apply()
    var favCats: String get() = p.getString("favCats", "News & Talk, Arabic, Libya")!!; set(v) = p.edit().putString("favCats", v).apply()
    var autoplay: Boolean get() = p.getBoolean("autoplay", true); set(v) = p.edit().putBoolean("autoplay", v).apply()
    var favorites: List<Station> get() = StationJson.decode(p.getString("favorites", null))
        set(v) = p.edit().putString("favorites", StationJson.encode(v)).apply()
    var recent: List<Station> get() = StationJson.decode(p.getString("recent", null))
        set(v) = p.edit().putString("recent", StationJson.encode(v)).apply()
    var hidden: Set<String> get() = p.getStringSet("hidden", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("hidden", v).apply()
    var blocked: Set<String> get() = p.getStringSet("blocked", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("blocked", v).apply()
    var adHeavy: Set<String> get() = p.getStringSet("adHeavy", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("adHeavy", v).apply()
    var muteAds: Boolean get() = p.getBoolean("muteAds", true); set(v) = p.edit().putBoolean("muteAds", v).apply()
    var preferNoAd: Boolean get() = p.getBoolean("preferNoAd", true); set(v) = p.edit().putBoolean("preferNoAd", v).apply()
    var screensaverSec: Int get() = p.getInt("screensaverSec", 30); set(v) = p.edit().putInt("screensaverSec", v).apply()
    var lastCountry: String get() = p.getString("lastCountry", "US")!!; set(v) = p.edit().putString("lastCountry", v).apply()
    var programHistory: String get() = p.getString("programHistory", "")!!
        set(v) = p.edit().putString("programHistory", v).apply()
    var weatherPrimaryF: Boolean get() = p.getBoolean("weatherPrimaryF", true)
        set(v) = p.edit().putBoolean("weatherPrimaryF", v).apply()
    var weatherCache: String get() = p.getString("weatherCache", "")!!
        set(v) = p.edit().putString("weatherCache", v).apply()
    var weatherCacheAt: Long get() = p.getLong("weatherCacheAt", 0)
        set(v) = p.edit().putLong("weatherCacheAt", v).apply()
    var weatherCachePlace: String get() = p.getString("weatherCachePlace", "")!!
        set(v) = p.edit().putString("weatherCachePlace", v).apply()
    var weatherCoords: String get() = p.getString("weatherCoords", "")!!
        set(v) = p.edit().putString("weatherCoords", v).apply()
    var backgroundPlay: Boolean get() = p.getBoolean("backgroundPlay", true)
        set(v) = p.edit().putBoolean("backgroundPlay", v).apply()
    var gesturesHintSeen: Boolean get() = p.getBoolean("gesturesHintSeen", false)
        set(v) = p.edit().putBoolean("gesturesHintSeen", v).apply()
    var lastStation: Station? get() = StationJson.decode(p.getString("last", null)).firstOrNull()
        set(v) = p.edit().putString("last", v?.let { StationJson.encode(listOf(it)) }).apply()
}
