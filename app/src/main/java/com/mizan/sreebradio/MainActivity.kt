package com.mizan.sreebradio

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Screen { BOOT, HOME, SETTINGS, SETUP, PLACES }
enum class PlayerMode { BAR, FULLSCREEN }
enum class Rail { HOME, PLACES, FAVORITES, RECENT, SEARCH, SETTINGS }

@UnstableApi
class Controller(private val ctx: android.content.Context) {
    val prefs = Prefs(ctx)
    val queue = QueueLogic()
    var screen by mutableStateOf(Screen.BOOT)
    var rail by mutableStateOf(Rail.HOME)
    var category by mutableStateOf(Category.FOR_YOU)
    var stations by mutableStateOf<List<Station>>(emptyList())
    var listTitle by mutableStateOf("For You")
    var loading by mutableStateOf(false)
    var statusMsg by mutableStateOf("")
    var toast by mutableStateOf("")
    var toastTick by mutableStateOf(0)
    var current by mutableStateOf<Station?>(null)
    var playState by mutableStateOf(PlayState.IDLE)
    var playLabel by mutableStateOf("")
    var icy by mutableStateOf("")
    var favorites by mutableStateOf(prefs.favorites)
    var recent by mutableStateOf(prefs.recent)
    var hidden by mutableStateOf(prefs.hidden)
    var blocked by mutableStateOf(prefs.blocked)
    var muteAds by mutableStateOf(prefs.muteAds)
    var preferNoAd by mutableStateOf(prefs.preferNoAd)
    var screensaverSec by mutableStateOf(prefs.screensaverSec)
    var backgroundPlay by mutableStateOf(prefs.backgroundPlay)
    var weather by mutableStateOf<WeatherData?>(null)
    var weatherPrimaryF by mutableStateOf(prefs.weatherPrimaryF)
    private var weatherJob: Job? = null
    var focusArea by mutableStateOf("tiles")
    val programHistory = ProgramHistory().apply {
        restore(ProgramHistory.decode(prefs.programHistory)) }
    var programTick by mutableStateOf(0)
    var onBackgroundApp: () -> Unit = {}
    var onExitApp: () -> Unit = {}
    private val doublePress = DoublePressLogic()
    private var pendingToggle: Job? = null
    var playerMode by mutableStateOf(PlayerMode.BAR)
    var screensaver by mutableStateOf(false)
    var adMuted by mutableStateOf(false)
    var levels by mutableStateOf(AudioLevels())
    var levelHistory by mutableStateOf(FloatArray(56))
    var searchFieldFocused by mutableStateOf(false)
    var voiceActive by mutableStateOf(false)
    @Volatile var lastInputAt = System.currentTimeMillis()
    private val adMachine = AdMuteMachine()
    private var adJob: Job? = null
    private var reconnectedForAd = false
    var autoplay by mutableStateOf(prefs.autoplay)
    var setupStep by mutableStateOf(0)
    var setupReturn by mutableStateOf(Screen.HOME)
    var searchQuery by mutableStateOf("")
    var searching by mutableStateOf(false)
    var pendingFocus by mutableStateOf<EntryFocus?>(null)
    private var autoplayDone = false
    private var booted = false
    private val attempt = PlaybackAttempt()
    private var listJob: Job? = null
    private var searchJob: Job? = null
    private var successJob: Job? = null
    private val scope = kotlinx.coroutines.CoroutineScope(Dispatchers.Main)

    val player = RadioPlayer(ctx,
        onState = { st, label ->
            playState = st; playLabel = label
            successJob?.cancel()
            if (st == PlayState.PLAYING) successJob = scope.launch {
                kotlinx.coroutines.delay(5000)
                if (playerReady()) queue.onSuccess()
            }
        },
        onIcy = { title, stationUuid ->
            // Reject stale callbacks from a station we already left.
            if (title.isNotBlank() && current != null &&
                stationUuid == current?.uuid &&
                programHistory.record(current!!.uuid, title, System.currentTimeMillis())) {
                prefs.programHistory = programHistory.encode(); programTick++
            }
            icy = title
            if (title.isNotBlank() && adMachine.onMetadata(title, System.currentTimeMillis()))
                applyAdMute()
        },
        onError = { msg -> handleError(msg) })

    private fun playerReady(): Boolean = player.isPlaying

    fun noteInput() { lastInputAt = System.currentTimeMillis() }

    /** Weather for the setup/Settings place. Cached first (shown with its
     *  time), refreshed in background, never blocks playback or UI. */
    fun loadWeather() {
        val place = prefs.place
        if (weather == null && prefs.weatherCachePlace == place &&
            prefs.weatherCache.isNotBlank()) {
            weather = WeatherJson.parseForecast(prefs.weatherCache, place,
                prefs.weatherCacheAt, nowHourLabel())
        }
        weatherJob?.cancel()
        weatherJob = scope.launch {
            try {
                val coords = Weather.knownCoords(place) ?: run {
                    val cached = prefs.weatherCoords.split("|")
                    if (cached.size == 3 && cached[0] == place)
                        cached[1].toDoubleOrNull()?.let { la ->
                            cached[2].toDoubleOrNull()?.let { lo -> la to lo } }
                    else Net.fetchUrl(Weather.geocodeUrl(place))
                        ?.let { WeatherJson.parseGeocode(it) }
                        ?.also { prefs.weatherCoords = "$place|${it.first}|${it.second}" }
                } ?: return@launch
                val body = Net.fetchUrl(Weather.forecastUrl(coords.first, coords.second))
                    ?: return@launch
                val data = WeatherJson.parseForecast(body, place,
                    System.currentTimeMillis(), nowHourLabel()) ?: return@launch
                weather = data
                prefs.weatherCache = body
                prefs.weatherCacheAt = data.fetchedAt
                prefs.weatherCachePlace = place
            } catch (_: Exception) { /* offline: keep cached weather */ }
        }
    }
    private fun nowHourLabel(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(Date())

    private fun applyAdMute() {
        adMuted = adMachine.muted
        player.setMuted(adMuted)
        if (adMuted) showToast("Ad — muted")
    }
    private fun startAdWatch() {
        adJob?.cancel()
        if (!adMachine.muted) return
        adJob = scope.launch {
            while (adMachine.muted) {
                kotlinx.coroutines.delay(1000)
                if (adMachine.tick(System.currentTimeMillis())) { applyAdMute(); break }
            }
        }
    }
    val currentIsAdHost: Boolean get() = current?.let { AdHosts.isAdHost(it.url) } == true

    /** Skip the current ad: seekable HLS, else clean alternate, else reconnect once. */
    fun skipAd(manual: Boolean = false) {
        val cur = current ?: return
        if (manual) {
            prefs.adHeavy = prefs.adHeavy + cur.uuid
            adMachine.start(true, muteAds, System.currentTimeMillis()); applyAdMute(); startAdWatch()
        }
        val pool = stations + queue.list + favorites + recent
        val alt = AlternateStream.find(cur, pool)
        when (SkipAd.decide(player.hlsSeekable, alt != null, reconnectedForAd)) {
            SkipAd.Action.SEEK_PAST -> {
                if (player.seekAhead(30)) {
                    adMachine.stop(); applyAdMute(); showToast("Skipped ad")
                } else { reconnectedForAd = true; reconnectForAd(cur) }
            }
            SkipAd.Action.ALTERNATE -> {
                showToast("Same station, no-ad stream")
                play(alt!!, fromQueue = true)
            }
            SkipAd.Action.RECONNECT -> { reconnectedForAd = true; reconnectForAd(cur) }
            SkipAd.Action.FAIL_OPEN -> {
                adMachine.stop(); applyAdMute()
                showToast("Ad can't be skipped on this stream — Block removes the station")
            }
        }
    }
    private fun reconnectForAd(cur: Station) {
        attempt.start()
        adMachine.startAfterReconnect(muteAds, System.currentTimeMillis())
        applyAdMute(); startAdWatch()
        player.play(cur)
        showToast("Reconnecting past the ad…")
    }

    /** Block: stronger than Hide — never in lists, queue or autoplay. Unblock in Settings. */
    fun block(s: Station?) {
        if (s == null) return
        val index = stations.indexOfFirst { it.uuid == s.uuid }
        blocked = blocked + s.uuid; prefs.blocked = blocked
        favorites = favorites.filter { it.uuid != s.uuid }; prefs.favorites = favorites
        stations = Library.visible(stations, hidden, blocked); queue.setList(stations, current?.uuid)
        if (current?.uuid == s.uuid) {
            val next = stations.getOrNull(index) ?: stations.firstOrNull()
            if (next != null) play(next) else {
                attempt.start(); player.stop(); current = null; playState = PlayState.IDLE
                adMachine.stop(); applyAdMute(); prefs.lastStation = null
            }
        }
        showToast("Blocked “${s.name}” (Settings can unblock)")
    }

    fun release() { scope.cancel(); player.release() }

    fun showToast(msg: String) { toast = msg; toastTick++ }

    fun finishBoot() {
        if (booted) return
        booted = true
        screen = if (prefs.setupDone) Screen.HOME else Screen.SETUP
        if (screen == Screen.HOME) { maybeAutoplay(); loadWeather(); pendingFocus = EntryFocus.GRID }
    }

    private fun handleError(msg: String) {
        if (playState == PlayState.PAUSED) return
        val token = attempt.failure() ?: return
        successJob?.cancel()
        scope.launch { if (attempt.active(token)) advance(msg) }
    }

    private fun advance(msg: String) {
        val cur = current ?: return
        val next = queue.onFailure()
        if (next != null) {
            Log.w("SreebRadio", "fail-advance ${cur.name} -> ${next.name}")
            play(next, fromQueue = true)
            statusMsg = "“${cur.name}” failed ($msg) — trying next station"
        } else {
            playState = PlayState.STOPPED_ALL_FAILED
            playLabel = "All stations in this list failed"
            statusMsg = "Every station in this list failed once — stopped. Pick another station or category."
        }
    }

    fun play(s0: Station, fromQueue: Boolean = false) {
        var s = s0
        if (preferNoAd && AdHosts.isAdHost(s.url)) {
            AlternateStream.find(s, stations + queue.list + favorites + recent)?.let {
                s = it; showToast("Same station, no-ad stream")
            }
        }
        autoplayDone = true
        reconnectedForAd = false
        adMachine.start(AdHosts.isAdHost(s.url), muteAds, System.currentTimeMillis())
        applyAdMute(); startAdWatch()
        attempt.start()
        if (!fromQueue) {
            queue.onSuccess()
            val idx = queue.list.indexOfFirst { it.uuid == s.uuid }
            if (idx >= 0) queue.select(idx) else queue.setList(stations, s.uuid)
        }
        current = s; statusMsg = ""
        startBackgroundService()
        recent = Library.pushRecent(recent, s); prefs.recent = recent
        prefs.lastStation = s
        player.play(s)
    }
    fun togglePlay() {
        if (current == null) stations.firstOrNull()?.let { play(it) }
        else if (playState == PlayState.STOPPED_ALL_FAILED ||
            playState == PlayState.IDLE) current?.let { play(it) }
        else player.toggle()
    }
    fun startBackgroundService() {
        if (!backgroundPlay) return
        try {
            androidx.core.content.ContextCompat.startForegroundService(ctx,
                android.content.Intent(ctx, PlaybackService::class.java))
        } catch (e: Exception) { Log.w("SreebRadio", "bg service start failed ${e.message}") }
    }
    fun stopBackgroundService() {
        try { ctx.stopService(android.content.Intent(ctx, PlaybackService::class.java)) }
        catch (_: Exception) {}
    }
    /** Notification Stop: stream stops, station stays for resume, service ends. */
    fun stopPlayback() {
        attempt.start(); player.stop()
        playState = PlayState.IDLE; playLabel = "Stopped"
        adMachine.stop(); applyAdMute()
        stopBackgroundService()
    }
    fun maximize() {
        if (current == null) return
        playerMode = PlayerMode.FULLSCREEN
        if (!prefs.gesturesHintSeen) {
            prefs.gesturesHintSeen = true
            showToast("Double OK = back to tiles • hold ←/→ = prev/next station")
        }
    }
    fun minimize() { pendingFocus = EntryFocus.BAR; playerMode = PlayerMode.BAR }
    private fun scheduleToggle() {
        pendingToggle?.cancel()
        pendingToggle = scope.launch {
            kotlinx.coroutines.delay(400); togglePlay()
        }
    }
    /** Double OK on bar Pause = fullscreen; single OK pauses (after double window). */
    fun barPauseOk() {
        if (doublePress.press("barpause", System.currentTimeMillis())) {
            pendingToggle?.cancel(); maximize()
        } else scheduleToggle()
    }
    /** Double OK on fullscreen Pause = minimize; single OK pauses. */
    fun fullscreenPauseOk() {
        if (doublePress.press("fspause", System.currentTimeMillis())) {
            pendingToggle?.cancel(); minimize()
        } else scheduleToggle()
    }
    /** OK on a tile: play it, or pause/resume if it is already the current station. */
    fun playOrToggle(s: Station) {
        val now = System.currentTimeMillis()
        when (StationActions.tap(current?.uuid, s.uuid)) {
            StationActions.Tap.TOGGLE_PAUSE ->
                // Double OK on the playing tile = fullscreen, no pause flicker:
                // the single toggle is delayed past the double window and
                // cancelled if the second OK lands.
                if (doublePress.press("tile:" + s.uuid, now)) {
                    pendingToggle?.cancel(); maximize()
                } else scheduleToggle()
            StationActions.Tap.PLAY -> { doublePress.press("tile:" + s.uuid, now); play(s) }
        }
    }
    fun zap(next: Boolean) {
        queue.onSuccess()
        val s = if (next) queue.next() else queue.prev()
        if (s != null) { play(s, fromQueue = true); showToast(s.name) }
    }
    fun toggleFav(s: Station? = current, announce: Boolean = false) {
        if (s == null) return
        val adding = !isFav(s)
        favorites = Library.toggleFavorite(favorites, s); prefs.favorites = favorites
        if (announce) showToast(if (adding) "♥ Favorite — ${s.name}" else "Removed favorite — ${s.name}")
        if (rail == Rail.FAVORITES && screen == Screen.HOME) showFavorites()
    }
    fun hide(s: Station?) {
        if (s == null) return
        val index = stations.indexOfFirst { it.uuid == s.uuid }
        hidden = hidden + s.uuid; prefs.hidden = hidden
        stations = Library.visible(stations, hidden, blocked); queue.setList(stations, current?.uuid)
        if (current?.uuid == s.uuid) {
            val next = stations.getOrNull(index) ?: stations.firstOrNull()
            if (next != null) play(next) else {
                attempt.start(); player.stop(); current = null; playState = PlayState.IDLE
                adMachine.stop(); applyAdMute()
                prefs.lastStation = null
            }
        }
        showToast("Hidden “${s.name}” (Settings can unhide all)")
    }
    fun isFav(s: Station?) = s != null && favorites.any { it.uuid == s.uuid }

    fun loadCategory(cat: Category) {
        rail = Rail.HOME; category = cat; listTitle = cat.label
        if (screen != Screen.BOOT) screen = Screen.HOME
        val queries = Queries.forCategory(cat, prefs.place, prefs.placeCode)
        val key = if (cat == Category.LOCAL) Queries.cacheKey(cat.name, queries.toString()) else cat.name
        listJob?.cancel(); searchJob?.cancel(); searching = false
        stations = emptyList(); queue.setList(stations); loading = true; statusMsg = ""
        listJob = scope.launch {
            val cached = Library.visible(withContext(Dispatchers.IO) { Net.cached(ctx, key) }, hidden, blocked)
            stations = cached; queue.setList(cached, current?.uuid)
            val fresh = Library.visible(Net.load(ctx, key, queries), hidden, blocked)
            if (rail == Rail.HOME) {
                if (fresh.isNotEmpty()) { stations = fresh; queue.setList(fresh, current?.uuid) }
                loading = false
                if (stations.isEmpty()) statusMsg = "No stations loaded — check connection, then pick the category again."
                maybeAutoplay()
            }
        }
    }
    fun showFavorites() {
        listJob?.cancel(); searchJob?.cancel()
        rail = Rail.FAVORITES; listTitle = "Favorites"; screen = Screen.HOME; loading = false
        stations = Library.visible(favorites, hidden, blocked); queue.setList(stations, current?.uuid)
        statusMsg = if (stations.isEmpty()) "No favorites yet — hold OK on a station tile, or Favorite on the stage." else ""
    }
    fun showRecent() {
        listJob?.cancel(); searchJob?.cancel()
        rail = Rail.RECENT; listTitle = "Recent"; screen = Screen.HOME; loading = false
        stations = Library.visible(recent, hidden, blocked); queue.setList(stations, current?.uuid)
        statusMsg = if (stations.isEmpty()) "Nothing played yet." else ""
    }
    /** Search stations by name/tag/country/language/city-state; results land in the tile panel. */
    fun search() {
        val text = searchQuery.trim(); if (text.isEmpty()) return
        searchJob?.cancel(); listJob?.cancel()
        rail = Rail.SEARCH; screen = Screen.HOME
        listTitle = "Search: $text"; searching = true; loading = true; statusMsg = ""
        stations = emptyList(); queue.setList(stations)
        searchJob = scope.launch {
            val r = Library.visible(Net.load(ctx, Queries.cacheKey("search", text),
                Queries.search(text)), hidden, blocked)
            if (rail != Rail.SEARCH) return@launch
            stations = r; queue.setList(r, current?.uuid)
            searching = false; loading = false
            statusMsg = if (r.isEmpty()) "No stations found for “$text”." else ""
            if (r.isNotEmpty() && screen == Screen.HOME && playerMode == PlayerMode.BAR) pendingFocus = EntryFocus.GRID
        }
    }
    fun maybeAutoplay() {
        if (autoplayDone || screen == Screen.SETUP || screen == Screen.BOOT) return
        if (!prefs.autoplay) { autoplayDone = true; return }
        val target = Library.autoplay(prefs.lastStation, hidden, stations, blocked) ?: return
        play(target)
    }

    // ---- Places: country -> city -> station ----
    val placesNav = PlacesNav()
    var placesLevel by mutableStateOf(0)
    var countries by mutableStateOf<List<Country>>(emptyList())
    var cities by mutableStateOf<List<CityEntry>>(emptyList())
    var placesLoading by mutableStateOf(false)
    var placesFilter by mutableStateOf("")
    var pickPlaceMode by mutableStateOf(false)
    var pickReturn by mutableStateOf(Screen.HOME)
    val placesFocusIndex = intArrayOf(0, 0, 0)
    private var placesJob: Job? = null

    fun openPlaces(pick: Boolean = false, returnTo: Screen = Screen.HOME) {
        placesNav.reset(); placesLevel = 0
        placesLoading = false
        pickPlaceMode = pick; pickReturn = returnTo; screen = Screen.PLACES
        placesFilter = ""
        if (countries.isEmpty()) loadCountries()
    }
    fun loadCountries() {
        if (placesJob?.isActive == true) return
        placesLoading = true
        placesJob = scope.launch {
            val json = Net.fetchPath(ctx, "countries", "countries?hidebroken=true&order=stationcount&reverse=true")
            countries = Places.pinCountries(Places.parseCountries(json))
            placesLoading = false
            if (countries.isEmpty()) statusMsg = "Could not load countries — check connection."
        }
    }
    fun pickCountry(country: Country) {
        placesFocusIndex[1] = 0
        placesNav.pickCountry(country); placesLevel = placesNav.level; placesFilter = ""
        prefs.lastCountry = country.code; cities = Places.curatedCities(country.code); placesLoading = true
        placesJob?.cancel()
        placesJob = scope.launch {
            val json = Net.fetchPath(ctx, "states", "states?hidebroken=true&order=stationcount&reverse=true")
            var list = Places.parseStates(json, country.code)
            if (list.isEmpty()) {
                val sts = Net.load(ctx, "country_" + country.code, Places.cityQueries(country, null))
                list = Places.groupCities(sts)
            }
            val curated = Places.curatedCities(country.code).map { cur ->
                val sts = Library.visible(Net.load(ctx, "curated_" + country.code + "_" + cur.name,
                    Places.cityQueries(country, cur)), hidden, blocked)
                cur.copy(stationCount = sts.size)
            }
            if (placesNav.country?.code == country.code) {
                cities = curated + list.filter { e -> curated.none { it.name.equals(e.name, true) } }
                placesLoading = false
            }
        }
    }
    fun pickCity(city: CityEntry?) {
        val country = placesNav.country ?: return
        if (pickPlaceMode) {
            prefs.placeCode = country.code
            prefs.place = when {
                city == null -> country.displayName
                city.name == "Bloomington" -> "Bloomington, IN, USA"
                city.name == "Tripoli" -> "Tripoli, Libya"
                else -> "${city.name}, ${country.displayName}"
            }
            placesNav.reset(); placesLevel = 0
            pickPlaceMode = false; screen = pickReturn; showToast("Place set to ${prefs.place}"); weather = null; loadWeather()
            if (screen == Screen.SETTINGS && rail == Rail.HOME && category == Category.LOCAL) {
                loadCategory(category); screen = Screen.SETTINGS
            }
            return
        }
        rail = Rail.PLACES
        placesNav.pickCity(city); placesLevel = placesNav.level; placesFilter = ""
        listTitle = city?.name ?: "All stations in ${country.displayName}"
        val key = Queries.cacheKey("place_" + country.code, city?.name.orEmpty())
        listJob?.cancel()
        stations = emptyList(); queue.setList(stations); loading = true; statusMsg = ""
        listJob = scope.launch {
            val cached = Library.visible(withContext(Dispatchers.IO) { Net.cached(ctx, key) }, hidden, blocked)
            stations = cached; queue.setList(cached, current?.uuid)
            val fresh = Library.visible(Net.load(ctx, key, Places.cityQueries(country, city)), hidden, blocked)
            if (rail == Rail.PLACES) {
                if (fresh.isNotEmpty()) { stations = fresh; queue.setList(fresh, current?.uuid) }
                loading = false
                if (stations.isEmpty()) statusMsg = "No stations found here."
            }
        }
    }
    fun placesBack() {
        if (placesLevel == 1) { placesJob?.cancel(); placesLoading = false }
        if (placesNav.back()) { placesLevel = placesNav.level; placesFilter = "" }
        else { pickPlaceMode = false; screen = pickReturn }
    }
    fun finishSetup() {
        prefs.setupDone = true
        val back = setupReturn; setupReturn = Screen.HOME
        loadCategory(category)
        if (back == Screen.SETTINGS) screen = Screen.SETTINGS else maybeAutoplay()
    }
}

@UnstableApi
class MainActivity : ComponentActivity() {
    private var controller: Controller? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val existing = AppHolder.controller
        val c = existing ?: Controller(applicationContext).also { AppHolder.controller = it }
        controller = c
        c.onBackgroundApp = { moveTaskToBack(true) }
        c.onExitApp = { finish() }
        setContent { App(c) }
        if (existing == null && c.prefs.setupDone) c.loadCategory(Category.FOR_YOU)
    }
    override fun onDestroy() {
        // Background playback: leaving/destroying the activity must not kill
        // the player or the shared controller while a station is loaded.
        val c = controller
        if (c != null && !(c.backgroundPlay && c.current != null)) {
            c.stopBackgroundService(); c.release(); AppHolder.controller = null
        }
        super.onDestroy()
    }
}

// ---------- shared glass components ----------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassBox(modifier: Modifier = Modifier, selected: Boolean = false,
             shape: RoundedCornerShape = RoundedCornerShape(16.dp),
             onClick: () -> Unit, onLongClick: (() -> Unit)? = null,
             onFocused: (() -> Unit)? = null, onDirection: ((Key) -> Boolean)? = null,
             content: @Composable BoxScope.() -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val press = remember { LongPressLogic() }
    Box(modifier
        .graphicsLayer { val sc = if (focused) 1.008f else 1f; scaleX = sc; scaleY = sc }
        .glass(shape, focused, selected)
        .onFocusChanged { focused = it.isFocused; if (!it.isFocused) press.cancel()
            if (it.isFocused) onFocused?.invoke() }
        .onPreviewKeyEvent { ev ->
            when {
                ev.type == KeyEventType.KeyDown && ev.key in listOf(
                    Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown) ->
                    onDirection?.invoke(ev.key) == true
                onLongClick != null && ev.key in listOf(
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter) -> {
                    val now = ev.nativeKeyEvent.eventTime
                    when (ev.type) {
                        KeyEventType.KeyDown -> {
                            if (ev.nativeKeyEvent.repeatCount == 0) press.onDown(now)
                            else if (press.onRepeat(now) == LongPressLogic.Action.FAVORITE) onLongClick()
                        }
                        KeyEventType.KeyUp -> when (press.onUp(now)) {
                            LongPressLogic.Action.TOGGLE -> onClick()
                            LongPressLogic.Action.FAVORITE -> onLongClick()
                            LongPressLogic.Action.NONE -> {}
                        }
                    }
                    true
                }
                else -> false
            }
        }
        .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onClick = onClick, onLongClick = onLongClick),
        content = content)
}

@Composable
fun Pill(label: String, selected: Boolean, modifier: Modifier = Modifier,
         onDirection: ((Key) -> Boolean)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Box(modifier.height(36.dp)
        .clip(shape)
        .background(if (selected) Brush.verticalGradient(listOf(G.GoldLight, G.Gold)) else G.glassBrush(focused))
        .border(if (focused) 2.dp else 1.dp,
            if (focused && selected) Color.White else if (focused || selected) G.GoldLight else G.GlassBorder, shape)
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown) onDirection?.invoke(ev.key) == true else false }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }
        .padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) Color(0xFF1A1408) else G.TextPrimary, fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun GlassButton(label: String, icon: IconKind? = null, primary: Boolean = false,
                modifier: Modifier = Modifier, onDirection: ((Key) -> Boolean)? = null,
                onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.height(48.dp)
        .graphicsLayer { val sc = if (focused) 1.04f else 1f; scaleX = sc; scaleY = sc }
        .clip(shape)
        .background(if (primary) Brush.verticalGradient(listOf(G.GoldLight, G.Gold)) else G.glassBrush(focused))
        .border(if (focused) 3.dp else 1.dp, if (focused) G.GoldLight else G.GlassBorder, shape)
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown) onDirection?.invoke(ev.key) == true else false }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }
        .padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            if (icon != null) Icon(icon, 19.dp,
                color = if (primary) Color(0xFF1A1408) else G.TextPrimary,
                accent = if (primary) Color(0xFF1A1408) else G.Gold)
            Text(label, color = if (primary) Color(0xFF1A1408) else G.TextPrimary, fontSize = 15.sp,
                fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
fun WavePhase(): Float {
    val t = rememberInfiniteTransition(label = "wave")
    val phase by t.animateFloat(0f, (2 * Math.PI).toFloat(),
        infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    return phase
}

@UnstableApi
@Composable
fun App(c: Controller) {
    // Real levels -> UI, smoothed slower (attack/release) so the bigger
    // wave glides with the music; decays to flat paused/buffering/ad-muted.
    LaunchedEffect(Unit) { c.loadWeather() }
    LaunchedEffect(Unit) {
        val smoother = WaveSmoother()
        var lastStation: String? = null
        var tick = 0
        while (true) {
            kotlinx.coroutines.delay(50)
            tick++
            if (c.current?.uuid != lastStation) {
                lastStation = c.current?.uuid; smoother.reset()
                c.levelHistory = FloatArray(c.levelHistory.size)
            }
            val active = c.playState == PlayState.PLAYING && !c.adMuted
            val lv = smoother.next(if (active) c.player.levels else AudioLevels())
            if (tick % 2 == 0) { // history scrolls at half rate: calmer wave
                val hist = c.levelHistory.copyOf()
                System.arraycopy(hist, 1, hist, 0, hist.size - 1)
                hist[hist.size - 1] = lv.rms
                c.levelHistory = hist
            }
            c.levels = lv
        }
    }
    // Screensaver: 30s (setting) playing with no remote input. Never while
    // setup/settings/boot, typing/search field, voice, or Places browsing.
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1000)
            if (!c.screensaver) {
                val blockedUi = c.screen == Screen.BOOT || c.screen == Screen.SETUP ||
                    c.screen == Screen.SETTINGS || c.searchFieldFocused || c.voiceActive ||
                    (c.screen == Screen.PLACES && c.placesLevel < 2)
                if (ScreensaverLogic.shouldShow(System.currentTimeMillis(), c.lastInputAt,
                        c.playState == PlayState.PLAYING, c.screensaverSec, blockedUi))
                    c.screensaver = true
            }
        }
    }
    val gestureScope = rememberCoroutineScope()
    val longKeys = remember { mutableMapOf<Key, LongKeyLogic>() }
    val longContext = remember { mutableMapOf<Key, String>() }
    val doubleBack = remember { DoublePressLogic() }
    val doubleMediaNext = remember { DoublePressLogic() }
    var pendingBack by remember { mutableStateOf<Job?>(null) }
    var pendingMediaNext by remember { mutableStateOf<Job?>(null) }
    fun gestureContext(): String? = when {
        c.screen == Screen.SETTINGS || c.screen == Screen.SETUP ||
            c.screen == Screen.BOOT || c.searchFieldFocused || c.voiceActive -> null
        c.screen == Screen.PLACES && c.placesLevel < 2 -> null
        c.playerMode == PlayerMode.FULLSCREEN -> "fullscreen"
        c.focusArea == "bar" -> "bar"
        c.focusArea == "playingTile" -> "playingTile"
        else -> null
    }
    fun adGesture() {
        if (c.adMuted) c.skipAd(manual = false)
        else if (c.currentIsAdHost) c.skipAd(manual = true)
        else c.showToast("No ad to skip on this station")
    }
    Box(Modifier.fillMaxSize()
        .onPreviewKeyEvent { ev ->
            val now = ev.nativeKeyEvent.eventTime
            // Channel Up/Down zap stations everywhere, including screensaver
            // (zap + stay in screensaver, station name updates on screen).
            if (ev.key == Key.ChannelUp || ev.key == Key.ChannelDown) {
                if (ev.type == KeyEventType.KeyDown &&
                    ev.nativeKeyEvent.repeatCount == 0 && !c.searchFieldFocused) {
                    c.noteInput(); c.zap(ev.key == Key.ChannelUp)
                }
                return@onPreviewKeyEvent true
            }
            if (ev.type == KeyEventType.KeyDown) {
                c.noteInput()
                if (c.screensaver) { // any other key exits, action not triggered
                    c.screensaver = false
                    return@onPreviewKeyEvent true
                }
            }
            // --- remote gestures (see Settings > Remote gestures) ---
            when (ev.key) {
                Key.DirectionRight, Key.DirectionLeft, Key.DirectionUp, Key.DirectionDown -> {
                    if (ev.type == KeyEventType.KeyDown) {
                        if (ev.nativeKeyEvent.repeatCount == 0) {
                            longKeys[ev.key] = LongKeyLogic().also { it.onDown(now) }
                            longContext[ev.key] = gestureContext() ?: ""
                            return@onPreviewKeyEvent false // first press = normal navigation
                        }
                        val ctxName = longContext[ev.key].orEmpty()
                        val logic = longKeys[ev.key]
                        if (ctxName.isEmpty() || logic == null) return@onPreviewKeyEvent false
                        // Holding in a gesture context: repeats don't move focus again.
                        if (logic.onRepeat(now)) {
                            when (ev.key) {
                                Key.DirectionRight -> if (ctxName != "fullscreen" ||
                                    c.focusArea == "fullscreen") c.zap(true)
                                Key.DirectionLeft -> c.zap(false)
                                Key.DirectionUp -> c.maximize()
                                Key.DirectionDown -> if (ctxName == "fullscreen") c.minimize()
                                else -> {}
                            }
                        }
                        return@onPreviewKeyEvent true
                    }
                    if (ev.type == KeyEventType.KeyUp) {
                        longKeys.remove(ev.key); longContext.remove(ev.key)
                    }
                    return@onPreviewKeyEvent false
                }
                Key.Back -> {
                    // Double Back on Home backgrounds the app (playback keeps
                    // going); single Back keeps its old meaning after the window.
                    // Fullscreen/Places/Settings/Setup Back is unchanged.
                    if (c.screen != Screen.HOME || c.playerMode != PlayerMode.BAR ||
                        c.searchFieldFocused) return@onPreviewKeyEvent false
                    if (ev.type != KeyEventType.KeyDown ||
                        ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                    if (doubleBack.press("back", now)) {
                        pendingBack?.cancel()
                        c.showToast("Playing in background — double Back again or reopen Sreeb Radio")
                        c.onBackgroundApp()
                    } else {
                        pendingBack = gestureScope.launch {
                            kotlinx.coroutines.delay(400)
                            if (c.rail != Rail.HOME || c.category != Category.FOR_YOU)
                                c.loadCategory(Category.FOR_YOU)
                            else c.onExitApp()
                        }
                    }
                    return@onPreviewKeyEvent true
                }
                Key.MediaPlayPause -> {
                    // Long-press = skip ad / Ad action; short press = play/pause.
                    val logic = longKeys.getOrPut(ev.key) { LongKeyLogic() }
                    when (ev.type) {
                        KeyEventType.KeyDown -> {
                            if (ev.nativeKeyEvent.repeatCount == 0) logic.onDown(now)
                            else if (logic.onRepeat(now)) adGesture()
                        }
                        KeyEventType.KeyUp -> if (!logic.onUp()) c.togglePlay()
                    }
                    return@onPreviewKeyEvent true
                }
                Key.MediaNext -> {
                    if (ev.type != KeyEventType.KeyDown ||
                        ev.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
                    // Double media-next = skip ad; single = next station.
                    if (doubleMediaNext.press("next", now)) {
                        pendingMediaNext?.cancel(); adGesture()
                    } else pendingMediaNext = gestureScope.launch {
                        kotlinx.coroutines.delay(400); c.zap(true)
                    }
                    return@onPreviewKeyEvent true
                }
                Key.MediaPrevious -> {
                    if (ev.type == KeyEventType.KeyDown &&
                        ev.nativeKeyEvent.repeatCount == 0) c.zap(false)
                    return@onPreviewKeyEvent true
                }
                else -> return@onPreviewKeyEvent false
            }
        }) {
        AmbientBackground()
        if (c.playerMode == PlayerMode.FULLSCREEN &&
            (c.screen == Screen.HOME || c.screen == Screen.PLACES)) {
            FullscreenPlayer(c)
        } else when (c.screen) {
            Screen.BOOT -> BootScreen(c)
            Screen.SETUP -> SetupScreen(c)
            Screen.SETTINGS -> SettingsScreen(c)
            Screen.HOME -> HomeScreen(c)
            Screen.PLACES -> PlacesScreen(c)
        }
        if (c.screensaver) Screensaver(c)
        if (c.toast.isNotBlank() && !c.screensaver) {
            LaunchedEffect(c.toastTick) {
                kotlinx.coroutines.delay(2600)
                c.toast = ""
            }
            Box(Modifier.align(Alignment.BottomStart).padding(start = 190.dp, bottom = 24.dp)
                .glass(RoundedCornerShape(50))) {
                Text(c.toast, color = G.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp))
            }
        }
    }
}

@UnstableApi
@Composable
fun BootScreen(c: Controller) {
    val phase = WavePhase()
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1500)
        c.finishBoot()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(520.dp).glass(RoundedCornerShape(28.dp)).padding(40.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            LogoMark(104.dp)
            Spacer(Modifier.height(18.dp))
            Text("Sreeb Radio", color = G.TextPrimary, fontSize = 38.sp,
                fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
            Text("سريب راديو", color = G.GoldLight, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(22.dp))
            SoundWave(Modifier.width(300.dp).height(44.dp), playing = true, phase = phase, bars = 24)
            Spacer(Modifier.height(18.dp))
            Text(if (c.loading) "Loading stations…" else c.prefs.place,
                color = G.TextSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            Text("Country  ›  City  ›  Station", color = G.TextDim, fontSize = 12.sp)
        }
    }
}

@UnstableApi
@Composable
fun Rail(c: Controller, selected: Rail, homeModifier: Modifier = Modifier,
         onHomeRight: (() -> Boolean)? = null) {
    Column(Modifier.width(174.dp).fillMaxHeight().padding(12.dp)
        .glass(RoundedCornerShape(22.dp)).padding(horizontal = 12.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            LogoMark(40.dp)
            Column {
                Text("Sreeb", color = G.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif, lineHeight = 18.sp)
                Text("Radio سريب", color = G.GoldLight, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(24.dp))
        RailItem(IconKind.HOME, "Home", selected == Rail.HOME, modifier = homeModifier,
            onDirection = { key -> if (key == Key.DirectionRight) onHomeRight?.invoke() == true else false }) { c.pickPlaceMode = false; c.loadCategory(c.category) }
        RailItem(IconKind.PLACES, "Places", selected == Rail.PLACES) { c.openPlaces() }
        RailItem(IconKind.FAVORITE, "Favorites", selected == Rail.FAVORITES) { c.pickPlaceMode = false; c.showFavorites() }
        RailItem(IconKind.RECENT, "Recent", selected == Rail.RECENT) { c.pickPlaceMode = false; c.showRecent() }
        RailItem(IconKind.SEARCH, "Search", selected == Rail.SEARCH) {
            c.pickPlaceMode = false
            if (c.screen != Screen.HOME) { c.screen = Screen.HOME }
            c.pendingFocus = EntryFocus.SEARCH
        }
        RailItem(IconKind.SETTINGS, "Settings", selected == Rail.SETTINGS) { c.pickPlaceMode = false; c.screen = Screen.SETTINGS }
        Spacer(Modifier.weight(1f))
        var clock by remember { mutableStateOf("") }
        LaunchedEffect(Unit) { while (true) {
            clock = SimpleDateFormat("h:mm a", Locale.US).format(Date())
            kotlinx.coroutines.delay(20000) } }
        Text(clock, color = G.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(IconKind.PLACES, 13.dp, color = G.Gold, accent = G.Gold)
            Text(c.prefs.place, color = G.TextDim, fontSize = 11.sp, maxLines = 2)
        }
        c.weather?.let { w ->
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WeatherIcon(w.code, w.isDay, 20.dp)
                Text(Weather.bothUnits(w.tempC, c.weatherPrimaryF),
                    color = G.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1)
            }
            Text(Weather.condition(w.code), color = G.TextDim, fontSize = 11.sp, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        Text("v1.5", color = G.TextDim.copy(alpha = 0.7f), fontSize = 10.sp)
    }
}

@Composable
fun RailItem(icon: IconKind, label: String, selected: Boolean, modifier: Modifier = Modifier,
             onDirection: ((Key) -> Boolean)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Box(modifier.fillMaxWidth().height(46.dp)
        .graphicsLayer { val sc = if (focused) 1.03f else 1f; scaleX = sc; scaleY = sc }
        .clip(shape)
        .background(if (selected) Brush.horizontalGradient(
            listOf(G.Gold.copy(alpha = 0.32f), Color.White.copy(alpha = 0.08f))) else G.glassBrush(focused))
        .border(if (focused) 2.dp else if (selected) 1.dp else 0.dp,
            if (focused) G.Gold else G.Gold.copy(alpha = 0.5f), shape)
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown) onDirection?.invoke(ev.key) == true else false }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }) {
        Row(Modifier.fillMaxSize().padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            Icon(icon, 21.dp, color = if (selected || focused) G.GoldLight else G.TextSecondary,
                accent = G.Gold)
            Text(label, color = G.TextPrimary, fontSize = 14.sp, maxLines = 1,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
        }
    }
    Spacer(Modifier.height(6.dp))
}

@UnstableApi
@Composable
fun HomeScreen(c: Controller) {
    BackHandler(enabled = c.rail != Rail.HOME || c.category != Category.FOR_YOU) { c.loadCategory(Category.FOR_YOU) }
    val searchFr = remember { FocusRequester() }
    val pillFr = remember { FocusRequester() }
    val pauseFr = remember { FocusRequester() }
    val railHomeFr = remember { FocusRequester() }
    val tileFocusers = remember { mutableMapOf<String, FocusRequester>() }
    fun focus(fr: FocusRequester): Boolean = try {
        fr.requestFocus()
        true
    } catch (_: IllegalStateException) {
        false // Offscreen lazy pill. Let Compose search visible neighbors.
    }
    Row(Modifier.fillMaxSize()) {
        Rail(c, c.rail, homeModifier = Modifier.focusRequester(railHomeFr),
            onHomeRight = { focus(searchFr); true })
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
            SearchBar(c, searchFr, onDown = { focus(pillFr) })
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Category.entries) { cat ->
                    Pill(cat.label, c.rail == Rail.HOME && c.category == cat,
                        modifier = if (cat == c.category) Modifier.focusRequester(pillFr) else Modifier,
                        onDirection = { key -> when (key) {
                            Key.DirectionDown -> { focus(pauseFr); true }
                            Key.DirectionUp -> { focus(searchFr); true }
                            else -> false } }) { c.loadCategory(cat) }
                }
            }
            Spacer(Modifier.height(12.dp))
            // One-line player bar on top of the station tiles.
            PlayerBar(c, pauseFr,
                onUp = { focus(pillFr) },
                onDown = { c.pendingFocus = EntryFocus.GRID; true },
                onLeftEdge = { focus(railHomeFr); true })
            Spacer(Modifier.height(12.dp))
            TilePanel(c, Modifier.weight(1f).fillMaxWidth(), tileFocusers,
                onTileLeft = { focus(railHomeFr); true },
                onTileUp = { focus(pauseFr); true })
        }
    }
}

@UnstableApi
@Composable
fun SearchBar(c: Controller, searchFr: FocusRequester, onDown: () -> Boolean) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val context = androidx.compose.ui.platform.LocalContext.current
    fun focusSearch() { try { searchFr.requestFocus() } catch (_: Exception) {} }
    LaunchedEffect(c.pendingFocus) {
        if (c.pendingFocus == EntryFocus.SEARCH) {
            focusSearch()
            c.pendingFocus = null
        }
    }
    DisposableEffect(Unit) { onDispose { c.searchFieldFocused = false } }
    fun submit() { keyboard?.hide(); c.search() }
    fun failOpen(msg: String) { c.showToast(msg); focusSearch() }
    // Voice search, Fanous method: mic OK starts the system recognizer directly,
    // language follows the keyboard (Arabic included), any failure lands in typed search.
    val voiceLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        c.voiceActive = false; c.noteInput()
        val spoken = if (result.resultCode == android.app.Activity.RESULT_OK)
            VoiceQuery.pick(result.data?.getStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_RESULTS)) else null
        if (spoken != null) {
            c.searchQuery = spoken; keyboard?.hide(); c.search()
        } else failOpen("Didn't catch that — type your search")
    }
    fun startVoice() {
        try {
            val imm = context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            val kbTag = imm?.currentInputMethodSubtype?.languageTag ?: ""
            val (primary, other) = VoiceLang.resolve(kbTag, java.util.Locale.getDefault().toLanguageTag())
            val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, primary)
                putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, other)
                putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,
                    "Say a station, city or country  •  قل اسم محطة أو مدينة")
                putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            }
            if (intent.resolveActivity(context.packageManager) == null)
                failOpen("Voice search not available — type your search")
            else { c.voiceActive = true; voiceLauncher.launch(intent) }
        } catch (_: Exception) { failOpen("Voice search not available — type your search") }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // Fanous mic icon beside the search bar; OK starts voice search directly.
        GlassBox(Modifier.width(104.dp).height(52.dp), shape = RoundedCornerShape(50),
            onClick = { startVoice() },
            onDirection = { key -> if (key == Key.DirectionDown) onDown() else false }) {
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                Icon(IconKind.MIC, 24.dp, color = G.GoldLight, accent = G.Gold)
                Spacer(Modifier.width(7.dp))
                Text("Voice", color = G.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.weight(1f).height(52.dp)
            .glass(RoundedCornerShape(50), focused = focused)
            .onFocusChanged { focused = it.isFocused; c.searchFieldFocused = it.isFocused }
            .padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(IconKind.SEARCH, 22.dp, color = if (focused) G.GoldLight else G.TextSecondary)
                Box(Modifier.weight(1f)) {
                    if (c.searchQuery.isEmpty())
                        Text("Search stations, city, country…  e.g. WFIU, Tripoli, quran",
                            color = G.TextDim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(c.searchQuery, { c.searchQuery = it }, singleLine = true,
                        textStyle = TextStyle(color = G.TextPrimary, fontSize = 16.sp),
                        cursorBrush = SolidColor(G.Gold),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { submit() }, onDone = { submit() }, onGo = { submit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(searchFr)
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionDown) onDown()
                                else false
                            })
                }
                if (c.searchQuery.isNotEmpty()) {
                    var clearFocused by remember { mutableStateOf(false) }
                    Box(Modifier.size(34.dp).clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = if (clearFocused) 0.22f else 0.10f))
                        .border(if (clearFocused) 2.dp else 0.dp, G.Gold, RoundedCornerShape(50))
                        .onFocusChanged { clearFocused = it.isFocused }
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            c.searchQuery = ""
                        }, contentAlignment = Alignment.Center) {
                        Icon(IconKind.CLOSE, 16.dp)
                    }
                }
            }
        }
        GlassButton(if (c.searching) "Searching…" else "Search", IconKind.SEARCH, primary = true,
            onDirection = { key -> if (key == Key.DirectionDown) onDown() else false }) { submit() }
    }
}

/** Image-4 center stage: artwork behind name/meta, big soundwave, controls row. No floating player. */
@UnstableApi
@Composable
fun Stage(c: Controller, phase: Float, pauseFr: FocusRequester, modifier: Modifier = Modifier,
          onUp: () -> Boolean, onLeftEdge: () -> Boolean, onRightEdge: () -> Boolean,
          onSearch: () -> Unit, onMinimize: (() -> Unit)? = null) {
    val s = c.current ?: c.stations.firstOrNull()
    val playing = c.playState == PlayState.PLAYING
    val shape = RoundedCornerShape(24.dp)
    Box(modifier.clip(shape).border(1.dp, G.GlassBorder, shape)) {
        if (s != null) StationBackdrop(s, Modifier.matchParentSize())
        else Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            listOf(Color(0xFF16202E), Color(0xFF0A0E14)))))
        // visual effects: pulsing gold rings behind the soundwave
        Canvas(Modifier.matchParentSize()) {
            val pulse = if (playing && !c.adMuted) c.levels.bass
                        else 0.5f + 0.5f * kotlin.math.sin(phase) * 0.2f
            val cx = size.width * 0.5f; val cy = size.height * 0.62f
            for (i in 0..2) {
                val r = size.width * (0.16f + i * 0.09f) + if (playing) pulse * 26f else 0f
                drawCircle(G.Gold.copy(alpha = if (playing) 0.16f - i * 0.045f else 0.06f),
                    r, Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
            }
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp)) {
            if (s == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LogoMark(76.dp)
                        Spacer(Modifier.height(14.dp))
                        Text("Sreeb Radio سريب", color = G.TextPrimary, fontSize = 24.sp,
                            fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
                        Text(if (c.loading) "Loading stations…" else "Pick a station tile to play",
                            color = G.TextSecondary, fontSize = 14.sp)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    StationArt(s, 92.dp, corner = 18.dp)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.clip(RoundedCornerShape(50))
                                .background(if (playing) G.Red else Color.White.copy(alpha = 0.18f))) {
                                Text(when {
                                    c.adMuted -> "AD — MUTED"
                                    else -> when (c.playState) {
                                    PlayState.PLAYING -> "● LIVE"
                                    PlayState.BUFFERING -> "BUFFERING…"
                                    PlayState.PAUSED -> "PAUSED"
                                    PlayState.ERROR, PlayState.STOPPED_ALL_FAILED -> "FAILED"
                                    PlayState.IDLE -> "READY" } },
                                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                            }
                            if (c.isFav(s)) Icon(IconKind.FAVORITE_FILLED, 18.dp)
                            Text(c.listTitle, color = G.GoldLight, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(s.name, color = G.TextPrimary, fontSize = 27.sp, fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Serif, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            lineHeight = 31.sp)
                        Text(c.icy.ifBlank { listOf(s.state, s.country).filter { it.isNotBlank() }
                                .joinToString(", ") },
                            color = G.TextSecondary, fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(s.metaLine, color = G.TextDim, fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.weight(1f))
                SoundWaveLevels(Modifier.fillMaxWidth().height(92.dp), c.levelHistory, c.levels,
                    active = playing && !c.adMuted, bars = 56)
                Spacer(Modifier.height(4.dp))
                Text(when {
                    c.adMuted -> "Ad — muted. Sound returns when the station starts, or press Skip ad."
                    playing -> "Now playing"
                    c.playState == PlayState.PAUSED -> "Paused — OK on Pause or on the station tile resumes"
                    c.current == null -> "Press play"
                    else -> c.playLabel },
                    color = G.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (s != null) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().height(104.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(2.1f).fillMaxHeight()) { ProgramPanel(c, s) }
                    WeatherCard(c, Modifier.weight(1.15f).fillMaxHeight())
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().onPreviewKeyEvent {
                it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown
            }, horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Top) {
                ControlButton(IconKind.PREV, "Previous",
                    onDirection = { key -> when (key) {
                        Key.DirectionUp -> onUp(); Key.DirectionLeft -> onLeftEdge(); else -> false } }) { c.zap(false) }
                ControlButton(if (playing || c.playState == PlayState.BUFFERING) IconKind.PAUSE else IconKind.PLAY,
                    if (playing) "Pause" else "Play", primary = true, modifier = playerFocus(c, pauseFr, EntryFocus.FULLSCREEN),
                    onDirection = { key -> if (key == Key.DirectionUp) onUp() else false },
                    onFocused = { c.focusArea = "fullscreen" }) { c.fullscreenPauseOk() }
                ControlButton(IconKind.NEXT, "Next",
                    onDirection = { key -> if (key == Key.DirectionUp) onUp() else false }) { c.zap(true) }
                ControlButton(if (c.isFav(s)) IconKind.FAVORITE_FILLED else IconKind.FAVORITE, "Favorite",
                    onDirection = { key -> if (key == Key.DirectionUp) onUp() else false }) {
                    c.toggleFav(c.current ?: s, announce = true) }
                ControlButton(IconKind.HIDE, "Hide",
                    onDirection = { key -> if (key == Key.DirectionUp) onUp() else false }) {
                    (c.current ?: s)?.let { c.hide(it) } }
                ControlButton(IconKind.BLOCK, "Block",
                    onDirection = { key -> if (key == Key.DirectionUp) onUp() else false }) {
                    c.block(c.current ?: s) }
                if (c.adMuted || c.currentIsAdHost) {
                    ControlButton(IconKind.SKIP, if (c.adMuted) "Skip ad" else "Ad",
                        onDirection = { key -> if (key == Key.DirectionUp) onUp() else false }) {
                        c.skipAd(manual = !c.adMuted) }
                }
                ControlButton(IconKind.SEARCH, "Search",
                    onDirection = { key -> when (key) {
                        Key.DirectionUp -> onUp(); Key.DirectionRight -> onRightEdge(); else -> false } }) { onSearch() }
                if (onMinimize != null) {
                    ControlButton(IconKind.SHRINK, "Minimize",
                        onDirection = { key -> key == Key.DirectionRight || key == Key.DirectionUp }) { onMinimize() }
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun playerFocus(c: Controller, requester: FocusRequester, surface: EntryFocus): Modifier {
    var focused by remember { mutableStateOf(false) }
    val entry = remember(requester) {
        playerEntryFocus(c.playerMode == PlayerMode.FULLSCREEN, c.pendingFocus)
    }
    LaunchedEffect(requester) {
        val waitingForStations = entry == EntryFocus.GRID && c.stations.isEmpty()
        if (entry == surface || waitingForStations) {
            repeat(4) {
                withFrameNanos { }
                if (waitingForStations && c.stations.isNotEmpty()) return@LaunchedEffect
                if (!focused) requester.requestFocus()
                if (focused) {
                    if (!waitingForStations) c.pendingFocus = null
                    return@LaunchedEffect
                }
            }
        }
    }
    return Modifier.focusRequester(requester).onFocusChanged { focused = it.isFocused }
}

/** Drawn weather icon (sun/moon/partly/cloud/fog/rain/snow/storm), gold family. */
@Composable
fun WeatherIcon(code: Int, isDay: Boolean, size: androidx.compose.ui.unit.Dp) {
    val kind = Weather.icon(code, isDay)
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val h = this.size.height
        fun cloud(cx: Float, cy: Float, r: Float, col: Color) {
            drawCircle(col, r, Offset(cx, cy))
            drawCircle(col, r * 0.75f, Offset(cx - r * 0.8f, cy + r * 0.25f))
            drawCircle(col, r * 0.8f, Offset(cx + r * 0.85f, cy + r * 0.25f))
            drawRect(col, Offset(cx - r * 1.4f, cy), androidx.compose.ui.geometry.Size(r * 2.8f, r * 0.7f))
        }
        when (kind) {
            Weather.Icon.SUN -> {
                drawCircle(G.Gold, w * 0.24f, Offset(w / 2, h / 2))
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4
                    drawLine(G.GoldLight,
                        Offset(w / 2 + (kotlin.math.cos(a) * w * 0.34f).toFloat(),
                            h / 2 + (kotlin.math.sin(a) * h * 0.34f).toFloat()),
                        Offset(w / 2 + (kotlin.math.cos(a) * w * 0.46f).toFloat(),
                            h / 2 + (kotlin.math.sin(a) * h * 0.46f).toFloat()),
                        strokeWidth = w * 0.07f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            Weather.Icon.MOON -> {
                drawCircle(G.GoldLight, w * 0.34f, Offset(w * 0.46f, h / 2))
                drawCircle(Color(0xFF10161F), w * 0.3f, Offset(w * 0.66f, h * 0.4f))
            }
            Weather.Icon.PARTLY -> {
                drawCircle(G.Gold, w * 0.2f, Offset(w * 0.36f, h * 0.36f))
                cloud(w * 0.58f, h * 0.62f, w * 0.2f, Color(0xFFB9C4D4))
            }
            Weather.Icon.CLOUD -> cloud(w / 2, h * 0.52f, w * 0.24f, Color(0xFFB9C4D4))
            Weather.Icon.FOG -> {
                cloud(w / 2, h * 0.42f, w * 0.2f, Color(0xFF9FB0C3))
                for (i in 0..2) drawLine(G.TextSecondary,
                    Offset(w * 0.22f, h * (0.72f + i * 0.12f)),
                    Offset(w * 0.78f, h * (0.72f + i * 0.12f)),
                    strokeWidth = w * 0.06f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            Weather.Icon.RAIN -> {
                cloud(w / 2, h * 0.4f, w * 0.22f, Color(0xFFB9C4D4))
                for (i in 0..2) drawLine(Color(0xFF7FB4E8),
                    Offset(w * (0.32f + i * 0.18f), h * 0.68f),
                    Offset(w * (0.26f + i * 0.18f), h * 0.9f),
                    strokeWidth = w * 0.07f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            Weather.Icon.SNOW -> {
                cloud(w / 2, h * 0.4f, w * 0.22f, Color(0xFFD6E2F0))
                for (i in 0..2) drawCircle(Color.White, w * 0.055f,
                    Offset(w * (0.3f + i * 0.2f), h * (0.78f + (i % 2) * 0.1f)))
            }
            Weather.Icon.STORM -> {
                cloud(w / 2, h * 0.38f, w * 0.22f, Color(0xFF8FA1B8))
                val bolt = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.55f, h * 0.58f); lineTo(w * 0.4f, h * 0.82f)
                    lineTo(w * 0.52f, h * 0.82f); lineTo(w * 0.44f, h * 0.98f)
                    lineTo(w * 0.66f, h * 0.72f); lineTo(w * 0.54f, h * 0.72f); close()
                }
                drawPath(bolt, G.Gold)
            }
        }
    }
}

/** Full-screen weather card: current both units, next hours, today/tomorrow. */
@UnstableApi
@Composable
fun WeatherCard(c: Controller, modifier: Modifier = Modifier) {
    val w = c.weather
    Column(modifier.glass(RoundedCornerShape(16.dp)).padding(12.dp)) {
        Text("WEATHER  •  ${c.prefs.place.substringBefore(',').uppercase()}",
            color = G.GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (w == null) {
            Spacer(Modifier.height(6.dp))
            Text("Weather unavailable offline", color = G.TextSecondary, fontSize = 13.sp)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WeatherIcon(w.code, w.isDay, 30.dp)
            Column {
                Text(Weather.bothUnits(w.tempC, c.weatherPrimaryF), color = G.TextPrimary,
                    fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(Weather.condition(w.code), color = G.TextSecondary, fontSize = 12.sp, maxLines = 1)
            }
        }
        val hours = w.hours.take(4).joinToString("   ") { hr ->
            val label = hr.time.substringAfter('T').substringBefore(':').toIntOrNull()
                ?.let { h24 -> val h12 = if (h24 % 12 == 0) 12 else h24 % 12
                    "$h12${if (h24 < 12) "a" else "p"}" } ?: ""
            "$label ${Weather.bothUnits(hr.tempC, c.weatherPrimaryF).substringBefore(" /")}" +
                if (hr.precipPct >= 20) " ${hr.precipPct}%" else ""
        }
        if (hours.isNotBlank()) Text(hours, color = G.TextSecondary, fontSize = 11.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        w.days.forEachIndexed { i, d ->
            Text("${if (i == 0) "Today" else "Tomorrow"}  " +
                "${Weather.bothUnits(d.hiC, c.weatherPrimaryF).substringBefore(" /")} / " +
                "${Weather.bothUnits(d.loC, c.weatherPrimaryF).substringBefore(" /")}  " +
                "${Weather.condition(d.code)}" +
                if (d.precipPct > 0) "  •  ${d.precipPct}% precip" else "",
                color = G.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("updated ${SimpleDateFormat("h:mm a", Locale.US).format(Date(w.fetchedAt))}",
            color = G.TextDim, fontSize = 10.sp)
    }
}

/** Full-screen program panel: Now / Before from observed stream metadata,
 *  schedule only where real data exists (never invented). Non-focus display,
 *  so the fullscreen D-pad trap stays on the controls. */
@UnstableApi
@Composable
fun ProgramPanel(c: Controller, s: Station) {
    @Suppress("UNUSED_EXPRESSION") c.programTick // recompose on new metadata
    val nowEntry = c.programHistory.now(s.uuid)
    val before = c.programHistory.before(s.uuid, limit = 3)
    val timeFmt = SimpleDateFormat("h:mm a", Locale.US)
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1.2f).fillMaxHeight().glass(RoundedCornerShape(16.dp)).padding(12.dp)) {
            Text("NOW", color = G.GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(nowEntry?.title ?: c.icy.ifBlank { "Program info not in stream" },
                color = G.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
            if (nowEntry != null) Text("since ${timeFmt.format(Date(nowEntry.startedAt))}",
                color = G.TextDim, fontSize = 11.sp)
        }
        Column(Modifier.weight(1.2f).fillMaxHeight().glass(RoundedCornerShape(16.dp)).padding(12.dp)) {
            Text("BEFORE", color = G.GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            if (before.isEmpty()) Text("Nothing observed yet this session",
                color = G.TextSecondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            before.forEach { e ->
                Text("${timeFmt.format(Date(e.startedAt))}  ${e.title}",
                    color = G.TextSecondary, fontSize = 12.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().glass(RoundedCornerShape(16.dp)).padding(12.dp)) {
            Text("SCHEDULE", color = G.GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(ProgramHistory.scheduleLine(s.homepage),
                color = G.TextSecondary, fontSize = 12.sp, maxLines = 3,
                overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
        }
    }
}

@Composable
fun ControlButton(icon: IconKind, label: String, primary: Boolean = false,
                  modifier: Modifier = Modifier, onDirection: ((Key) -> Boolean)? = null,
                  onFocused: (() -> Unit)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(66.dp)) {
        Box(modifier.size(if (primary) 62.dp else 52.dp)
            .graphicsLayer { val sc = if (focused) 1.06f else 1f; scaleX = sc; scaleY = sc }
            .clip(RoundedCornerShape(50))
            .background(if (primary && !focused) Brush.verticalGradient(listOf(G.GoldLight, G.Gold))
                        else G.glassBrush(focused))
            .border(if (focused) 3.dp else 1.dp, if (focused) G.GoldLight else G.GlassBorder,
                RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused?.invoke() }
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) onDirection?.invoke(ev.key) == true else false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() },
            contentAlignment = Alignment.Center) {
            Icon(icon, if (primary) 27.dp else 23.dp,
                color = if (primary && !focused) Color(0xFF1A1408) else G.TextPrimary,
                accent = if (primary && !focused) Color(0xFF1A1408) else G.Gold)
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = if (focused) G.GoldLight else G.TextSecondary, fontSize = 11.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}


/** One-line player bar on top of the station tiles. OK on the bar / Expand = fullscreen. */
@UnstableApi
@Composable
fun PlayerBar(c: Controller, pauseFr: FocusRequester,
              onUp: () -> Boolean, onDown: () -> Boolean, onLeftEdge: () -> Boolean) {
    val s = c.current ?: c.stations.firstOrNull()
    val playing = c.playState == PlayState.PLAYING
    Row(Modifier.fillMaxWidth().height(88.dp).glass(RoundedCornerShape(20.dp))
        .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // station identity area: OK maximizes
        GlassBox(Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(14.dp),
            onClick = { c.maximize() },
            onFocused = { c.focusArea = "bar" },
            onDirection = { key -> when (key) {
                Key.DirectionUp -> onUp(); Key.DirectionDown -> onDown()
                Key.DirectionLeft -> onLeftEdge(); else -> false } }) {
            Row(Modifier.fillMaxSize().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (s != null) StationArt(s, 46.dp, corner = 12.dp) else LogoMark(46.dp)
                Column(Modifier.weight(1f)) {
                    Text(s?.name ?: "Sreeb Radio سريب", color = G.TextPrimary, fontSize = 17.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(when {
                        c.adMuted -> "Ad — muted"
                        c.icy.isNotBlank() -> c.icy
                        s == null -> "Pick a station tile to play"
                        playing -> "● LIVE  •  ${s.metaLine}"
                        else -> c.playLabel.ifBlank { s.metaLine } },
                        color = if (c.adMuted) G.GoldLight else G.TextSecondary, fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                SoundWaveLevels(Modifier.width(152.dp).height(46.dp), c.levelHistory, c.levels,
                    active = playing && !c.adMuted, bars = 22)
            }
        }
        BarButton(IconKind.PREV, "Previous",
            onDirection = { key -> when (key) {
                Key.DirectionUp -> onUp(); Key.DirectionDown -> onDown(); else -> false } }) { c.zap(false) }
        BarButton(if (playing || c.playState == PlayState.BUFFERING) IconKind.PAUSE else IconKind.PLAY,
            if (playing) "Pause" else "Play", primary = true, modifier = playerFocus(c, pauseFr, EntryFocus.BAR),
            onDirection = { key -> when (key) {
                Key.DirectionUp -> onUp(); Key.DirectionDown -> onDown(); else -> false } },
            onFocused = { c.focusArea = "bar" }) { c.barPauseOk() }
        BarButton(IconKind.NEXT, "Next",
            onDirection = { key -> when (key) {
                Key.DirectionUp -> onUp(); Key.DirectionDown -> onDown(); else -> false } }) { c.zap(true) }
        BarButton(if (c.isFav(s)) IconKind.FAVORITE_FILLED else IconKind.FAVORITE, "Favorite",
            onDirection = { key -> when (key) {
                Key.DirectionUp -> onUp(); Key.DirectionDown -> onDown(); else -> false } }) {
            c.toggleFav(c.current ?: s, announce = true) }
        if (c.adMuted || c.currentIsAdHost) {
            BarButton(IconKind.SKIP, if (c.adMuted) "Skip ad" else "Ad",
                onDirection = { key -> when (key) {
                    Key.DirectionUp -> onUp(); Key.DirectionDown -> onDown(); else -> false } }) {
                c.skipAd(manual = !c.adMuted) }
        }
        BarButton(IconKind.EXPAND, "Maximize",
            onDirection = { key -> when (key) {
                Key.DirectionUp -> onUp(); Key.DirectionDown -> onDown(); else -> false } }) {
            c.maximize() }
    }
}

@Composable
fun BarButton(icon: IconKind, label: String, primary: Boolean = false,
              modifier: Modifier = Modifier, onDirection: ((Key) -> Boolean)? = null,
              onFocused: (() -> Unit)? = null, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(58.dp)) {
        Box(modifier.size(if (primary) 46.dp else 40.dp)
            .graphicsLayer { val sc = if (focused) 1.06f else 1f; scaleX = sc; scaleY = sc }
            .clip(RoundedCornerShape(50))
            .background(if (primary && !focused) Brush.verticalGradient(listOf(G.GoldLight, G.Gold))
                        else G.glassBrush(focused))
            .border(if (focused) 3.dp else 1.dp, if (focused) G.GoldLight else G.GlassBorder,
                RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused?.invoke() }
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) onDirection?.invoke(ev.key) == true else false }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() },
            contentAlignment = Alignment.Center) {
            Icon(icon, if (primary) 22.dp else 19.dp,
                color = if (primary && !focused) Color(0xFF1A1408) else G.TextPrimary,
                accent = if (primary && !focused) Color(0xFF1A1408) else G.Gold)
        }
        Text(label, color = if (focused) G.GoldLight else G.TextSecondary, fontSize = 10.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Medium, maxLines = 1)
    }
}

/** Full-screen player (maximize). Back/minimize returns to tiles; music never stops. */
@UnstableApi
@Composable
fun FullscreenPlayer(c: Controller) {
    val phase = WavePhase()
    val pauseFr = remember { FocusRequester() }
    fun minimize() = c.minimize()
    BackHandler { minimize() }
    Box(Modifier.fillMaxSize().background(Color(0xFF070A0F)).padding(18.dp)) {
        Stage(c, phase, pauseFr, Modifier.fillMaxSize(),
            onUp = { true }, onLeftEdge = { true }, onRightEdge = { false },
            onSearch = { c.playerMode = PlayerMode.BAR; c.screen = Screen.HOME; c.pendingFocus = EntryFocus.SEARCH },
            onMinimize = { minimize() })
    }
}

/** Screensaver: artwork + real soundwave + clock, slow drift. Any key exits (App). */
@UnstableApi
@Composable
fun Screensaver(c: Controller) {
    val s = c.current
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); tick++ } }
    val driftX = (kotlin.math.sin(tick / 47.0) * 14).toFloat()
    val driftY = (kotlin.math.cos(tick / 61.0) * 9).toFloat()
    Box(Modifier.fillMaxSize().background(Color(0xFF05070B))) {
        if (s != null) StationBackdrop(s, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 28.dp)
            .graphicsLayer { translationX = driftX; translationY = driftY },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Text(SimpleDateFormat("h:mm a", Locale.US).format(Date()),
                color = G.TextPrimary, fontSize = 64.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif)
            Spacer(Modifier.height(10.dp))
            if (s != null) StationArt(s, 120.dp, corner = 24.dp)
            Spacer(Modifier.height(16.dp))
            Text(s?.name ?: "Sreeb Radio", color = G.GoldLight, fontSize = 30.sp,
                fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(c.icy.ifBlank { s?.metaLine ?: "" }, color = G.TextSecondary, fontSize = 16.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(26.dp))
            SoundWaveLevels(Modifier.width(780.dp).height(132.dp), c.levelHistory, c.levels,
                active = !c.adMuted, bars = 56)
            Spacer(Modifier.height(18.dp))
            c.weather?.let { w ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WeatherIcon(w.code, w.isDay, 26.dp)
                    Text("${Weather.bothUnits(w.tempC, c.weatherPrimaryF)}  •  " +
                        "${Weather.condition(w.code)}  •  ${w.place.substringBefore(',')}",
                        color = G.TextSecondary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(if (c.adMuted) "Ad muted  •  Press any key to return" else "Press any key to return",
                color = G.TextSecondary, fontSize = 14.sp)
        }
    }
}

/** Right panel: station tiles (2 columns) — the queue for the selected filter. */
@UnstableApi
@Composable
fun TilePanel(c: Controller, modifier: Modifier = Modifier,
              tileFocusers: MutableMap<String, FocusRequester>,
              onTileLeft: () -> Boolean, onTileUp: () -> Boolean) {
    Column(modifier.glass(RoundedCornerShape(22.dp)).padding(13.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Stations", color = G.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif)
            Spacer(Modifier.width(8.dp))
            Text("· ${c.listTitle}", color = G.GoldLight, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box(Modifier.glass(RoundedCornerShape(50))) {
                Text(if (c.loading) "loading…" else "${c.stations.size}",
                    color = G.TextSecondary, fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
            }
        }
        Text("OK play / pause  •  double OK playing = fullscreen  •  hold OK = favorite  •  Ads = stream inserts ads", color = G.TextDim, fontSize = 11.sp)
        if (c.statusMsg.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(c.statusMsg, color = G.GoldLight, fontSize = 12.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        StationTiles(c, Modifier.weight(1f), tileFocusers, onTileLeft, onTileUp)
    }
}

@UnstableApi
@Composable
fun StationTiles(c: Controller, modifier: Modifier = Modifier,
                 tileFocusers: MutableMap<String, FocusRequester>,
                 onTileLeft: () -> Boolean, onTileUp: () -> Boolean) {
    if (c.stations.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(20.dp)) {
                Icon(if (c.loading) IconKind.RADIO else IconKind.SEARCH, 42.dp, color = G.GoldLight)
                Spacer(Modifier.height(10.dp))
                Text(if (c.loading) "Loading stations…" else "No stations here",
                    color = G.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(5.dp))
                Text(c.statusMsg.ifBlank { "Try another category, place, or search." },
                    color = G.TextSecondary, fontSize = 12.sp)
            }
        }
        return
    }
    val state = rememberLazyGridState()
    // Keep the playing tile in view when the station changes (zap / fail-advance / autoplay).
    LaunchedEffect(c.current?.uuid, c.stations) {
        val idx = c.stations.indexOfFirst { it.uuid == c.current?.uuid }
        if (idx >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
            try { state.animateScrollToItem(idx) } catch (_: Exception) {}
        }
    }
    LaunchedEffect(c.pendingFocus, c.stations) {
        if (c.pendingFocus == EntryFocus.GRID && c.stations.isNotEmpty()) {
            val target = c.current?.uuid?.takeIf { id -> c.stations.any { it.uuid == id } }
                ?: c.stations.first().uuid
            val idx = c.stations.indexOfFirst { it.uuid == target }
            if (idx >= 0) {
                try { state.scrollToItem(idx) } catch (_: Exception) {}
                withFrameNanos { }
                try { tileFocusers[target]?.requestFocus() } catch (_: IllegalStateException) {}
                c.pendingFocus = null
            }
        }
    }
    LazyVerticalGrid(columns = GridCells.Fixed(3), state = state,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 16.dp, top = 4.dp, start = 4.dp, end = 4.dp),
        modifier = modifier.fillMaxWidth()) {
        items(c.stations, key = { it.uuid }) { s ->
            val index = c.stations.indexOf(s)
            val fr = tileFocusers.getOrPut(s.uuid) { FocusRequester() }
            StationTile(c, s, Modifier.focusRequester(fr),
                onDirection = { key -> when {
                    key == Key.DirectionLeft && index % 3 == 0 -> onTileLeft()
                    key == Key.DirectionUp && index < 3 -> onTileUp()
                    else -> false } })
        }
    }
}

@UnstableApi
@Composable
fun StationTile(c: Controller, s: Station, modifier: Modifier = Modifier,
                onDirection: ((Key) -> Boolean)? = null) {
    val isCurrent = s.uuid == c.current?.uuid
    val isPlaying = isCurrent && c.playState == PlayState.PLAYING
    GlassBox(modifier.height(126.dp), selected = isCurrent, shape = RoundedCornerShape(17.dp),
        onClick = { c.playOrToggle(s) },
        onLongClick = { c.toggleFav(s, announce = true) },
        onFocused = { c.focusArea = if (isCurrent) "playingTile" else "tiles" },
        onDirection = onDirection) {
        Column(Modifier.fillMaxSize().padding(11.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                StationArt(s, 46.dp, corner = 12.dp)
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isCurrent) {
                        Box(Modifier.clip(RoundedCornerShape(50))
                            .background(if (isPlaying) G.Red.copy(alpha = 0.92f)
                                        else Color.White.copy(alpha = 0.22f))) {
                            Text(when {
                                isCurrent && c.adMuted -> "AD — MUTED"
                                isPlaying -> "● LIVE"
                                c.playState == PlayState.PAUSED -> "PAUSED"
                                c.playState == PlayState.BUFFERING -> "BUFFERING"
                                else -> c.playLabel.ifBlank { "PAUSED" } },
                                color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                        }
                    }
                    if (AdHosts.isAdHost(s.url)) {
                        Box(Modifier.clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.16f))) {
                            Text("Ads", color = G.GoldLight, fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                        }
                    }
                    if (c.isFav(s)) Icon(IconKind.FAVORITE_FILLED, 17.dp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(s.name, color = if (isCurrent) G.GoldLight else G.TextPrimary, fontSize = 14.sp,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp, modifier = Modifier.height(34.dp))
            val genre = listOf(s.state, s.tags.split(",").firstOrNull()?.trim().orEmpty())
                .filter { it.isNotBlank() }.joinToString("  •  ")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(genre.ifBlank { s.metaLine }, color = G.TextSecondary, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (isCurrent) SoundWaveLevels(Modifier.width(56.dp).height(18.dp),
                    c.levelHistory, c.levels, active = isPlaying && !c.adMuted, bars = 8)
            }
        }
    }
}


@UnstableApi
@Composable
fun PlacesScreen(c: Controller) {
    BackHandler { c.placesBack() }
    Row(Modifier.fillMaxSize()) {
        Rail(c, Rail.PLACES)
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, end = 20.dp, top = 16.dp, bottom = 10.dp)) {
            // Breadcrumb chips
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Crumb("Places", c.placesLevel == 0) { if (c.placesLevel > 0) { c.placesNav.reset(); c.placesLevel = 0 } }
                c.placesNav.country?.let { country ->
                    Text("›", color = G.TextDim, fontSize = 16.sp)
                    Crumb(country.displayName, c.placesLevel == 1) {
                        if (c.placesLevel == 2) c.placesBack()
                    }
                }
                if (c.placesLevel == 2) {
                    Text("›", color = G.TextDim, fontSize = 16.sp)
                    Crumb(c.placesNav.city?.name ?: "All stations", true) {}
                }
                if (c.pickPlaceMode) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.glass(RoundedCornerShape(50))) {
                        Text("Pick your place", color = G.GoldLight, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(when (c.placesLevel) {
                0 -> "Select country"; 1 -> "Select city"; else -> c.listTitle },
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = G.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
            if (c.placesLevel == 1 && c.placesNav.country?.code == "US")
                Text("US entries are states (that's the data Radio Browser has) — Bloomington is curated from its local stations.",
                    color = G.TextDim, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
            if (c.placesLevel < 2) {
                FilterField(c)
                Spacer(Modifier.height(14.dp))
            }
            when (c.placesLevel) {
                0 -> CountryGrid(c, Modifier.weight(1f))
                1 -> CityGrid(c, Modifier.weight(1f))
                else -> {
                    val pauseFr = remember { FocusRequester() }
                    val tileFocusers = remember { mutableMapOf<String, FocusRequester>() }
                    fun focus(fr: FocusRequester?) { try { fr?.requestFocus() } catch (_: Exception) {} }
                    PlayerBar(c, pauseFr, onUp = { false },
                        onDown = { c.pendingFocus = EntryFocus.GRID; true },
                        onLeftEdge = { false })
                    Spacer(Modifier.height(12.dp))
                    TilePanel(c, Modifier.weight(1f).fillMaxWidth(), tileFocusers,
                        onTileLeft = { focus(pauseFr); true }, onTileUp = { focus(pauseFr); true })
                }
            }
            Text("Back goes one level up  •  music keeps playing while you browse",
                color = G.TextDim, fontSize = 11.sp)
        }
    }
}

@Composable
fun Crumb(label: String, active: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Box(Modifier.height(34.dp).clip(shape)
        .background(if (active) Brush.verticalGradient(listOf(G.GoldLight, G.Gold)) else G.glassBrush(focused))
        .border(if (focused) 3.dp else 1.dp, if (focused) G.GoldLight else G.GlassBorder, shape)
        .onFocusChanged { focused = it.isFocused }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClick() }
        .padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        Text(label, color = if (active) Color(0xFF1A1408) else G.TextPrimary, fontSize = 14.sp,
            fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@UnstableApi
@Composable
fun FilterField(c: Controller) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    Box(Modifier.width(560.dp).height(50.dp)
        .glass(RoundedCornerShape(50), focused = focused)
        .onFocusChanged { focused = it.isFocused }
        .padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(IconKind.SEARCH, 20.dp, color = if (focused) G.GoldLight else G.TextSecondary)
            Box(Modifier.weight(1f)) {
                if (c.placesFilter.isEmpty())
                    Text(if (c.placesLevel == 0) "Filter countries…" else "Filter cities…",
                        color = G.TextDim, fontSize = 15.sp)
                BasicTextField(c.placesFilter, { c.placesFilter = it }, singleLine = true,
                    textStyle = TextStyle(color = G.TextPrimary, fontSize = 16.sp),
                    cursorBrush = SolidColor(G.Gold),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = { keyboard?.hide() }, onSearch = { keyboard?.hide() },
                        onGo = { keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth())
            }
            if (c.placesFilter.isNotEmpty()) {
                var clearFocused by remember { mutableStateOf(false) }
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = if (clearFocused) 0.22f else 0.10f))
                    .border(if (clearFocused) 2.dp else 0.dp, G.Gold, RoundedCornerShape(50))
                    .onFocusChanged { clearFocused = it.isFocused }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        c.placesFilter = ""
                    }, contentAlignment = Alignment.Center) { Icon(IconKind.CLOSE, 15.dp) }
            }
        }
    }
}

@UnstableApi
@Composable
fun CountryGrid(c: Controller, modifier: Modifier = Modifier) {
    if (c.placesLoading && c.countries.isEmpty()) {
        Text("Loading countries…", color = G.TextSecondary, fontSize = 15.sp); return
    }
    val list = Places.filterCountries(c.countries, c.placesFilter)
    val state = rememberLazyGridState()
    val focusers = remember { mutableMapOf<String, FocusRequester>() }
    val scope = rememberCoroutineScope()
    fun focusCountry(index: Int) {
        val target = list.getOrNull(index) ?: return
        scope.launch {
            try { state.scrollToItem(index) } catch (_: Exception) {}
            withFrameNanos { }
            try { focusers[target.code]?.requestFocus() } catch (_: Exception) {}
        }
    }
    LaunchedEffect(Unit) {
        focusCountry(c.placesFocusIndex[0].takeIf { it in list.indices } ?: 0)
    }
    if (list.isEmpty()) {
        Text("No countries match “${c.placesFilter}”.", color = G.GoldLight, fontSize = 14.sp)
        return
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyVerticalGrid(columns = GridCells.Fixed(3), state = state,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 16.dp, top = 4.dp, start = 4.dp, end = 4.dp),
            modifier = Modifier.weight(1f).fillMaxHeight()) {
            items(list, key = { it.code }) { country ->
                val i = list.indexOf(country)
                val fr = focusers.getOrPut(country.code) { FocusRequester() }
                GlassBox(Modifier.height(92.dp).focusRequester(fr),
                    selected = country.code == c.prefs.lastCountry,
                    shape = RoundedCornerShape(18.dp),
                    onClick = { c.pickCountry(country) },
                    onFocused = { c.placesFocusIndex[0] = i }) {
                    Row(Modifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        // drawn country-code tile (no flag emoji)
                        Box(Modifier.size(width = 56.dp, height = 44.dp)
                            .glass(RoundedCornerShape(10.dp), selected = country.code in listOf("US", "LY")),
                            contentAlignment = Alignment.Center) {
                            Text(country.code, color = G.GoldLight, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(country.displayName, color = G.TextPrimary, fontSize = 16.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(IconKind.LIVE, 15.dp, color = G.TextDim, accent = G.Gold)
                                Text("${country.stationCount} stations", color = G.TextDim, fontSize = 12.sp)
                            }
                        }
                        if (country.code in listOf("US", "LY"))
                            Icon(IconKind.PLACES, 18.dp, color = G.Gold, accent = G.Gold)
                    }
                }
            }
        }
        // A-Z letter rail: OK on a letter jumps to the first country with that letter.
        Column(Modifier.width(42.dp).fillMaxHeight().glass(RoundedCornerShape(16.dp))
            .padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("A–Z", color = G.TextDim, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            LazyColumn(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(vertical = 4.dp)) {
                items(('A'..'Z').toList(), key = { it }) { letter ->
                    val idx = Places.alphaIndex(list, letter)
                    if (idx < 0) {
                        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                            Text(letter.toString(), color = G.TextDim.copy(alpha = 0.35f),
                                fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        GlassBox(Modifier.size(32.dp), shape = RoundedCornerShape(10.dp),
                            onClick = { focusCountry(idx) },
                            onDirection = { key ->
                                if (key == Key.DirectionLeft) { focusCountry(idx); true } else false }) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(letter.toString(), color = G.GoldLight, fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@UnstableApi
@Composable
fun CityGrid(c: Controller, modifier: Modifier = Modifier) {
    val country = c.placesNav.country
    if (c.placesLoading && c.cities.isEmpty()) {
        Text("Loading cities…", color = G.TextSecondary, fontSize = 15.sp); return
    }
    val list = Places.filterCities(c.cities, c.placesFilter)
    val state = rememberLazyGridState()
    val focusers = remember { mutableMapOf<String, FocusRequester>() }
    LaunchedEffect(Unit) {
        state.scrollToItem(c.placesFocusIndex[1].takeIf { it in 0..list.size } ?: 0)
        withFrameNanos { }
        val target = if (c.placesFocusIndex[1] == 0) "__all"
            else list.getOrNull(c.placesFocusIndex[1] - 1)?.name ?: "__all"
        try { focusers[target]?.requestFocus() } catch (_: Exception) {}
    }
    Column(modifier) {
        LazyVerticalGrid(columns = GridCells.Fixed(3), state = state,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 16.dp, top = 4.dp, start = 4.dp, end = 4.dp),
            modifier = Modifier.weight(1f).fillMaxWidth()) {
            item(key = "__all") {
                val fr = focusers.getOrPut("__all") { FocusRequester() }
                GlassBox(Modifier.height(92.dp).focusRequester(fr), selected = true,
                    shape = RoundedCornerShape(18.dp),
                    onClick = { c.pickCity(null) },
                    onFocused = { c.placesFocusIndex[1] = 0 }) {
                    Row(Modifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(IconKind.GLOBE, 34.dp, color = G.GoldLight)
                        Column(Modifier.weight(1f)) {
                            Text("All stations in ${country?.displayName ?: ""}", color = G.TextPrimary,
                                fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                            Text("${country?.stationCount ?: 0} stations", color = G.TextDim, fontSize = 12.sp)
                        }
                    }
                }
            }
            items(list, key = { it.name }) { city ->
                val i = list.indexOf(city)
                val fr = focusers.getOrPut(city.name) { FocusRequester() }
                GlassBox(Modifier.height(92.dp).focusRequester(fr),
                    selected = city.curated, shape = RoundedCornerShape(18.dp),
                    onClick = { c.pickCity(city) },
                    onFocused = { c.placesFocusIndex[1] = i + 1 }) {
                    Row(Modifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(IconKind.PLACES, 30.dp,
                            color = if (city.curated) G.GoldLight else G.TextSecondary)
                        Column(Modifier.weight(1f)) {
                            Text(city.name, color = G.TextPrimary, fontSize = 16.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (city.stationCount > 0) "${city.stationCount} stations" else "loading…",
                                color = G.TextDim, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        if (!c.placesLoading && list.isEmpty())
            Text("No city/region data for this country — use “All stations” above.",
                color = G.GoldLight, fontSize = 13.sp)
    }
}

@UnstableApi
@Composable
fun SettingsScreen(c: Controller) {
    BackHandler { c.screen = Screen.HOME }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    Row(Modifier.fillMaxSize()) {
        Rail(c, Rail.SETTINGS)
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 8.dp, end = 20.dp, top = 16.dp, bottom = 10.dp)) {
            Text("Settings", color = G.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif)
            Spacer(Modifier.height(16.dp))
            Column(Modifier.width(720.dp).glass(RoundedCornerShape(22.dp)).padding(18.dp)
                .verticalScroll(rememberScrollState())) {
                SettingsHeading("Your stations")
                SettingRow(IconKind.PLACES, "Home country and city", c.prefs.place, Modifier.focusRequester(first)) {
                    c.openPlaces(pick = true, returnTo = Screen.SETTINGS) }
                SettingRow(IconKind.GLOBE, "Languages", c.prefs.languages) {
                    c.setupStep = 1; c.setupReturn = Screen.SETTINGS; c.screen = Screen.SETUP }
                SettingRow(IconKind.FAVORITE, "Followed places", c.prefs.followed) {
                    c.setupStep = 2; c.setupReturn = Screen.SETTINGS; c.screen = Screen.SETUP }
                SettingRow(IconKind.MUSIC, "Favorite categories", c.prefs.favCats) {
                    c.setupStep = 3; c.setupReturn = Screen.SETTINGS; c.screen = Screen.SETUP }
                SettingsHeading("Playback and display")
                SettingRow(IconKind.GLOBE, "Weather units (both shown)",
                    if (c.weatherPrimaryF) "°F first · °C smaller" else "°C first · °F smaller") {
                    c.weatherPrimaryF = !c.weatherPrimaryF
                    c.prefs.weatherPrimaryF = c.weatherPrimaryF }
                SettingRow(IconKind.LIVE, "Background playback",
                    if (c.backgroundPlay) "On · Home keeps radio playing" else "Off") {
                    c.backgroundPlay = !c.backgroundPlay; c.prefs.backgroundPlay = c.backgroundPlay
                    if (c.backgroundPlay) c.startBackgroundService() else c.stopBackgroundService() }
                SettingRow(IconKind.PLAY, "Autoplay last station on launch", if (c.autoplay) "On" else "Off") {
                    c.autoplay = !c.autoplay; c.prefs.autoplay = c.autoplay }
                SettingRow(IconKind.SKIP, "Mute detected ads",
                    if (c.muteAds) "On · Until content starts" else "Off") {
                    c.muteAds = !c.muteAds; c.prefs.muteAds = c.muteAds }
                SettingRow(IconKind.LIVE, "Prefer no-ad streams",
                    if (c.preferNoAd) "On · Same station first" else "Off") {
                    c.preferNoAd = !c.preferNoAd; c.prefs.preferNoAd = c.preferNoAd }
                SettingRow(IconKind.RECENT, "Screensaver while playing",
                    if (c.screensaverSec == 0) "Off" else "After ${c.screensaverSec}s, any key exits") {
                    c.screensaverSec = nextSaverDelay(c.screensaverSec)
                    c.prefs.screensaverSec = c.screensaverSec; c.noteInput() }
                SettingsHeading("Station history and visibility")
                SettingRow(IconKind.HIDE, "Hidden stations", "${c.hidden.size} hidden — OK to unhide all") {
                    c.hidden = emptySet(); c.prefs.hidden = emptySet(); c.showToast("All stations unhidden")
                    if (c.rail == Rail.HOME) { c.loadCategory(c.category); c.screen = Screen.SETTINGS } }
                SettingRow(IconKind.BLOCK, "Blocked stations",
                    "${c.blocked.size} blocked — OK to unblock all") {
                    c.blocked = emptySet(); c.prefs.blocked = emptySet()
                    c.showToast("All stations unblocked") }
                SettingRow(IconKind.RECENT, "Clear recent", "${c.recent.size} stations") {
                    c.recent = emptyList(); c.prefs.recent = emptyList(); c.showToast("Recent cleared")
                    if (c.rail == Rail.RECENT) { c.showRecent(); c.screen = Screen.SETTINGS } }
                SettingsHeading("Remote gestures")
                SettingRow(IconKind.PLAY, "Double OK", "Playing tile / bar = fullscreen · fullscreen = tiles") {
                    c.showToast("Double OK toggles fullscreen") }
                SettingRow(IconKind.FAVORITE, "Hold OK on tile", "Favorite / unfavorite") {
                    c.showToast("Hold OK on a station tile = favorite") }
                SettingRow(IconKind.NEXT, "Hold ← / →", "Previous / next station (bar, fullscreen, playing tile)") {
                    c.showToast("Hold Left or Right to zap stations") }
                SettingRow(IconKind.EXPAND, "Hold ↑ / ↓", "Up = fullscreen · Down in fullscreen = tiles") {
                    c.showToast("Hold Up for fullscreen, hold Down in fullscreen for tiles") }
                SettingRow(IconKind.BACK, "Double Back on Home", "Background app, radio keeps playing") {
                    c.showToast("Double Back backgrounds Sreeb Radio") }
                SettingRow(IconKind.SKIP, "Hold Play/Pause · double Next", "Skip ad / Ad action") {
                    c.showToast("Hold Play/Pause or double-tap Next to skip an ad") }
                SettingRow(IconKind.NEXT, "Channel Up / Down", "Next / previous station, even in screensaver") {
                    c.showToast("Channel Up/Down zaps stations") }
                SettingsHeading("Setup")
                SettingRow(IconKind.SETTINGS, "Run setup again", "4 steps") {
                    c.setupStep = 0; c.setupReturn = Screen.SETTINGS; c.screen = Screen.SETUP }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassButton("Back", IconKind.BACK) { c.screen = Screen.HOME }
                }
                Spacer(Modifier.height(14.dp))
                Text("Sreeb Radio v1.5 • Stations: Radio Browser (free, no account) • No app ads; some stream hosts insert ads (Ads badge)",
                    color = G.TextDim, fontSize = 12.sp)
                Text("Double OK = fullscreen/tiles • Hold OK tile = favorite • Hold ←/→ zap • Double Back = background",
                    color = G.TextDim, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun SettingsHeading(label: String) {
    Text(label, color = G.GoldLight, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 8.dp))
}

@Composable
fun SettingRow(icon: IconKind, title: String, value: String, modifier: Modifier = Modifier,
               onClick: () -> Unit) {
    GlassBox(modifier.fillMaxWidth().heightIn(min = 50.dp), shape = RoundedCornerShape(14.dp), onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Icon(icon, 22.dp, color = G.GoldLight)
            Text(title, color = G.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value.ifBlank { "None" }, color = G.GoldLight, fontSize = 14.sp,
                modifier = Modifier.widthIn(max = 310.dp))
            Box(Modifier.graphicsLayer { rotationZ = 180f }) { Icon(IconKind.BACK, 17.dp, color = G.TextDim) }
        }
    }
    Spacer(Modifier.height(9.dp))
}

@UnstableApi
@Composable
fun SetupScreen(c: Controller) {
    BackHandler(enabled = c.setupStep > 0 || c.setupReturn == Screen.SETTINGS) {
        if (c.setupStep > 0) c.setupStep--
        else { c.setupReturn = Screen.HOME; c.screen = Screen.SETTINGS }
    }
    val first = remember(c.setupStep) { FocusRequester() }
    LaunchedEffect(first) {
        withFrameNanos { }
        first.requestFocus()
    }
    val titles = listOf("Where are you?", "Your languages", "Places you follow", "Favorite categories")
    Box(Modifier.fillMaxSize().padding(36.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.width(820.dp).fillMaxHeight().glass(RoundedCornerShape(26.dp)).padding(34.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LogoMark(52.dp)
                Column {
                    Text("SREEB RADIO  سريب", color = G.GoldLight, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(titles[c.setupStep], color = G.TextPrimary, fontSize = 31.sp,
                        fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
                }
                Spacer(Modifier.weight(1f))
                // drawn step dots
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 0..3) Box(Modifier.size(if (i == c.setupStep) 12.dp else 9.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (i == c.setupStep) G.Gold else Color.White.copy(alpha = 0.25f)))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Step ${c.setupStep + 1} of 4 — change any of this later in Settings.",
                color = G.TextDim, fontSize = 13.sp)
            Spacer(Modifier.height(22.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                var place by remember { mutableStateOf(c.prefs.place) }
                when (c.setupStep) {
                    0 -> {
                        OptionList(first, listOf("Bloomington, IN, USA", "Indianapolis, IN, USA", "Tripoli, Libya", "Benghazi, Libya"),
                            selected = { it == place }) {
                            place = it; c.prefs.placeCode = if (it.endsWith("USA")) "US" else "LY"; c.prefs.place = it }
                        Spacer(Modifier.height(14.dp))
                        Text("Now: $place", color = G.TextSecondary, fontSize = 14.sp)
                        Spacer(Modifier.height(10.dp))
                        GlassButton("Choose country → city…", IconKind.PLACES) {
                            c.openPlaces(pick = true, returnTo = Screen.SETUP) }
                    }
                    1 -> ToggleList(first, listOf("English", "Arabic", "French"), c.prefs.languages) { c.prefs.languages = it }
                    2 -> ToggleList(first, listOf("USA", "Libya", "Egypt", "Tunisia"), c.prefs.followed) { c.prefs.followed = it }
                    else -> ToggleList(first, Category.entries.drop(1).map { it.label }, c.prefs.favCats) { c.prefs.favCats = it }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (c.setupStep > 0) GlassButton("Back", IconKind.BACK) { c.setupStep-- }
                if (c.setupStep < 3) {
                    GlassButton(if (c.setupReturn == Screen.SETTINGS) "Save and exit" else "Skip setup") {
                        c.finishSetup() }
                }
                GlassButton(when {
                    c.setupStep < 3 -> "Next"
                    c.setupReturn == Screen.SETTINGS -> "Done — back to Settings"
                    else -> "Done — start listening" },
                    icon = if (c.setupStep < 3) null else IconKind.PLAY, primary = true) {
                    if (c.setupStep == 3) c.finishSetup() else c.setupStep++ }
            }
        }
    }
}

@Composable
fun OptionList(first: FocusRequester, options: List<String>, selected: (String) -> Boolean, onPick: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        options.forEach { o ->
            GlassBox(Modifier.width(560.dp).height(54.dp)
                .then(if (o == options.first()) Modifier.focusRequester(first) else Modifier), selected = selected(o),
                shape = RoundedCornerShape(14.dp), onClick = { onPick(o) }) {
                Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    // drawn radio circle
                    Box(Modifier.size(22.dp).clip(RoundedCornerShape(50))
                        .border(2.dp, if (selected(o)) G.Gold else G.TextDim, RoundedCornerShape(50)),
                        contentAlignment = Alignment.Center) {
                        if (selected(o)) Box(Modifier.size(11.dp).clip(RoundedCornerShape(50)).background(G.Gold))
                    }
                    Text(o, color = G.TextPrimary, fontSize = 17.sp)
                    if (selected(o)) { Spacer(Modifier.weight(1f)); Icon(IconKind.CHECK, 20.dp) }
                }
            }
        }
    }
}

@Composable
fun ToggleList(first: FocusRequester, options: List<String>, currentCsv: String, onChange: (String) -> Unit) {
    var selected by remember(currentCsv) {
        mutableStateOf(currentCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(options) { o ->
            Pill((if (o in selected) "✓ " else "") + o, o in selected,
                modifier = if (o == options.first()) Modifier.focusRequester(first) else Modifier) {
                selected = if (o in selected) selected - o else selected + o
                onChange(options.filter { it in selected }.joinToString(", "))
            }
        }
    }
}
