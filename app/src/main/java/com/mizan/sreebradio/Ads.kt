package com.mizan.sreebradio

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Ad-inserting stream hosts. These platforms splice geo-targeted pre-roll /
 * mid-roll ads into the audio itself (verified 2026-12-19: a Libyan station
 * on zeno.fm played a Bloomington business ad; zeno redirects to
 * surfernetwork.com). Triton/StreamTheWorld, AdsWizz and iHeart run the
 * same server-side insertion model. Detection is by stream-URL host only —
 * the app itself has no ads, and unmarked mid-roll ads inside a stream
 * cannot be auto-detected reliably; manual Ad button / alternate stream /
 * Block are the guarantee for those.
 */
object AdHosts {
    private val HOSTS = listOf(
        "zeno.fm", "surfernetwork.com",
        "streamtheworld.com", "tritondigital.com",
        "adswizz.com", "iheart.com", "iheartmedia.com",
    )

    fun hostOf(url: String): String {
        val afterScheme = url.substringAfter("://", url)
        return afterScheme.substringBefore('/').substringBefore('?')
            .substringAfter('@').substringBefore(':').lowercase()
    }

    fun isAdHost(url: String): Boolean {
        val host = hostOf(url)
        return HOSTS.any { host == it || host.endsWith(".$it") }
    }

    fun isHls(url: String): Boolean =
        url.substringBefore('?').lowercase().endsWith(".m3u8")
}

object AlternateStream {
    fun normalizeName(name: String): String = name.lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        .replace(Regex("\\s+"), " ")

    /**
     * Duplicate of [station] in [pool] (same normalized name + country)
     * whose stream does not come from an ad-inserting host, or null.
     */
    fun find(station: Station, pool: List<Station>): Station? {
        if (!AdHosts.isAdHost(station.url)) return null
        val key = normalizeName(station.name)
        return pool.filter {
            it.uuid != station.uuid && it.url != station.url &&
                normalizeName(it.name) == key &&
                (station.countryCode.isBlank() || it.countryCode.isBlank() ||
                    it.countryCode.equals(station.countryCode, true)) &&
                !AdHosts.isAdHost(it.url)
        }.maxByOrNull { it.clickCount + it.votes }
    }
}

/**
 * Mute-until-content state machine for ad-host stations.
 * Pre-roll: start muted, unmute when metadata shows program content
 * (a content title after the minimum pre-roll window, or a title change),
 * and always fail open at the cap so a station is never left muted.
 * Mid-roll: mute only when metadata marks an ad; unmarked mid-roll is
 * not auto-detectable (manual Ad button covers it).
 */
class AdMuteMachine(
    private val minPreRollMs: Long = 6_000,
    private val preRollCapMs: Long = 35_000,
    private val midRollCapMs: Long = 60_000,
) {
    enum class State { NONE, PRE_ROLL_MUTED, MID_ROLL_MUTED }
    var state: State = State.NONE; private set
    val muted: Boolean get() = state != State.NONE
    private var startedAt = 0L
    private var firstTitle: String? = null

    fun start(isAdHost: Boolean, muteEnabled: Boolean, now: Long) {
        firstTitle = null
        state = if (isAdHost && muteEnabled) State.PRE_ROLL_MUTED else State.NONE
        startedAt = now
    }

    /** After a skip-ad reconnect: short mute only, we aim to land past the ad. */
    fun startAfterReconnect(muteEnabled: Boolean, now: Long) {
        firstTitle = null
        state = if (muteEnabled) State.PRE_ROLL_MUTED else State.NONE
        startedAt = now - (preRollCapMs - 4_000).coerceAtLeast(0)
    }

    fun stop() { state = State.NONE; firstTitle = null }

    /** Feed ICY titles. Returns true if mute state changed. */
    fun onMetadata(title: String, now: Long): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        return when (state) {
            State.NONE -> if (isAdTitle(t)) {
                state = State.MID_ROLL_MUTED; startedAt = now; true
            } else false
            State.PRE_ROLL_MUTED -> {
                if (isAdTitle(t)) { firstTitle = t; false }
                else {
                    val changed = firstTitle != null && !t.equals(firstTitle, true)
                    if (firstTitle == null) firstTitle = t
                    if (changed || now - startedAt >= minPreRollMs) {
                        state = State.NONE; true
                    } else false
                }
            }
            State.MID_ROLL_MUTED -> if (!isAdTitle(t)) { state = State.NONE; true } else false
        }
    }

    /** Periodic check. Returns true if the cap failed open (unmuted). */
    fun tick(now: Long): Boolean {
        val cap = when (state) {
            State.PRE_ROLL_MUTED -> preRollCapMs
            State.MID_ROLL_MUTED -> midRollCapMs
            State.NONE -> return false
        }
        if (now - startedAt >= cap) { state = State.NONE; return true }
        return false
    }

    companion object {
        private val AD_PATTERNS = listOf(
            "advertisement", "advertising", "ad break", "commercial break",
            "sponsored", "your ad here", "ad server", "preroll", "pre-roll",
        )
        fun isAdTitle(title: String): Boolean {
            val t = title.trim().lowercase()
            if (t == "ad" || t.startsWith("ad -") || t.startsWith("ad:") ||
                t.startsWith("ads -")) return true
            return AD_PATTERNS.any { t.contains(it) }
        }
    }
}

object SkipAd {
    enum class Action { SEEK_PAST, ALTERNATE, RECONNECT, FAIL_OPEN }
    /** Order: marked/seekable HLS first, then clean alternate, then one reconnect. */
    fun decide(hlsSeekable: Boolean, hasAlternate: Boolean, alreadyReconnected: Boolean): Action = when {
        hlsSeekable -> Action.SEEK_PAST
        hasAlternate -> Action.ALTERNATE
        !alreadyReconnected -> Action.RECONNECT
        else -> Action.FAIL_OPEN
    }
}

object ScreensaverLogic {
    fun shouldShow(now: Long, lastInputAt: Long, playing: Boolean,
                   delaySec: Int, blocked: Boolean): Boolean =
        playing && !blocked && delaySec > 0 && now - lastInputAt >= delaySec * 1000L
}

/** Real audio levels from decoded PCM: loudness + bass/mid/treble energy. */
data class AudioLevels(val rms: Float = 0f, val bass: Float = 0f,
                       val mid: Float = 0f, val treble: Float = 0f) {
    val peak: Float get() = maxOf(rms, bass, mid, treble)
}

object PcmLevels {
    /**
     * Lightweight band split without FFT: bass = energy of a moving-average
     * (low-pass) signal, treble = energy of the sample-to-sample difference
     * (high-pass), mid = remaining energy. Samples are mono floats in [-1,1].
     */
    fun compute(samples: FloatArray, count: Int = samples.size): AudioLevels {
        val n = minOf(count, samples.size)
        if (n < 8) return AudioLevels()
        var sumSq = 0.0; var lowSq = 0.0; var highSq = 0.0
        var low = 0.0; var prev = samples[0].toDouble()
        val alpha = 0.08 // ~low-pass corner for typical 44.1kHz, scaled by content not rate
        for (i in 0 until n) {
            val x = samples[i].toDouble().coerceIn(-1.0, 1.0)
            sumSq += x * x
            low += alpha * (x - low)
            lowSq += low * low
            val d = x - prev; prev = x
            highSq += d * d
        }
        val rms = sqrt(sumSq / n).toFloat()
        val bass = sqrt(lowSq / n).toFloat()
        val treble = (sqrt(highSq / n) * 0.7).toFloat()
        val mid = sqrt(abs(rms * rms - bass * bass * 0.6f - treble * treble * 0.4f)).toFloat()
        fun norm(v: Float) = (v * 2.6f).coerceIn(0f, 1f) // typical stream RMS -> visible range
        return AudioLevels(norm(rms), norm(bass), norm(mid), norm(treble))
    }

    /** Decode interleaved PCM16 / float32 to mono floats (max [maxSamples]). */
    fun decodeMono(buffer: java.nio.ByteBuffer, channels: Int, encoding: Int,
                   out: FloatArray): Int {
        val ch = channels.coerceIn(1, 8)
        val dup = buffer.duplicate().order(java.nio.ByteOrder.nativeOrder())
        var frames = 0
        when (encoding) {
            2 -> { // C.ENCODING_PCM_16BIT
                val frameBytes = 2 * ch
                while (dup.remaining() >= frameBytes && frames < out.size) {
                    var acc = 0f
                    for (c in 0 until ch) acc += dup.short / 32768f
                    out[frames++] = acc / ch
                }
            }
            4 -> { // C.ENCODING_PCM_FLOAT
                val frameBytes = 4 * ch
                while (dup.remaining() >= frameBytes && frames < out.size) {
                    var acc = 0f
                    for (c in 0 until ch) acc += dup.float
                    out[frames++] = (acc / ch).coerceIn(-1f, 1f)
                }
            }
            else -> return 0
        }
        return frames
    }
}
