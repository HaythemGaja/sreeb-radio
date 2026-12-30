package com.mizan.sreebradio

import org.junit.Assert.*
import org.junit.Test

class RadioTest {
    @Test fun fullscreenTakesPriorityOverBrowseRequests() {
        for (pending in listOf(null, EntryFocus.GRID, EntryFocus.SEARCH, EntryFocus.BAR)) {
            assertEquals(EntryFocus.FULLSCREEN, playerEntryFocus(true, pending))
        }
    }

    @Test fun barEntryHonorsExplicitSearchAndGridOnlyWhenRequested() {
        assertEquals(EntryFocus.BAR, playerEntryFocus(false, null))
        assertEquals(EntryFocus.BAR, playerEntryFocus(false, EntryFocus.BAR))
        assertEquals(EntryFocus.SEARCH, playerEntryFocus(false, EntryFocus.SEARCH))
        assertEquals(EntryFocus.GRID, playerEntryFocus(false, EntryFocus.GRID))
    }

    @Test fun saverDelayCyclesInOrderIncludingOff() {
        assertEquals(listOf(15, 30, 60, 120, 0, 15),
            generateSequence(15, ::nextSaverDelay).take(6).toList())
    }

    private val fixture = """[
      {"stationuuid":"u1","name":"WFIU 103.7","url":"http://x/1","url_resolved":"https://x/1.mp3","favicon":"https://x/f.png","tags":"news,classical","country":"United States","countrycode":"US","language":"english","codec":"MP3","bitrate":128,"votes":10,"clickcount":99,"lastcheckok":1,"state":"Indiana","geo_lat":39.1,"has_extended_info":false},
      {"stationuuid":"u2","name":"راديو ليبيا \"الأول\"","url_resolved":"https://x/2.aac","favicon":"","tags":"arabic","country":"Libya","countrycode":"LY","language":"arabic","codec":"AAC","bitrate":64,"votes":5,"clickcount":50,"lastcheckok":1,"state":""},
      {"stationuuid":"u3","name":"Dead","url_resolved":"https://x/3","lastcheckok":0},
      {"stationuuid":"u4","name":"","url_resolved":"https://x/4","lastcheckok":1},
      {"stationuuid":"u5","name":"NoUrl","url_resolved":"","lastcheckok":1}
    ]"""

    @Test fun parseFixture() {
        val s = StationJson.parse(fixture)
        assertEquals(2, s.size)
        assertEquals("WFIU 103.7", s[0].name); assertEquals("https://x/1.mp3", s[0].url)
        assertEquals(128, s[0].bitrate); assertEquals("Indiana", s[0].state)
        assertTrue(s[1].name.contains("الأول")); assertEquals("LY", s[1].countryCode)
    }
    @Test fun parseGarbage() { assertTrue(StationJson.parse("not json").isEmpty()); assertTrue(StationJson.parse("[]").isEmpty()) }
    @Test fun encodeRoundTrip() {
        val s = StationJson.parse(fixture)
        assertEquals(s, StationJson.decode(StationJson.encode(s)))
        assertTrue(StationJson.decode(null).isEmpty())
    }
    @Test fun categoryQueries() {
        val local = Queries.forCategory(Category.LOCAL, "Bloomington, IN, USA")
        assertTrue(local.any { it.contains("state" to "Indiana") })
        assertTrue(local.any { it.contains("name" to "WFIU") })
        assertTrue(local.all { it.contains("hidebroken" to "true") })
        assertTrue(Queries.forCategory(Category.LIBYA).any { it.contains("countrycode" to "LY") })
        assertTrue(Queries.forCategory(Category.ARABIC).any { it.contains("language" to "arabic") })
        assertTrue(Queries.forCategory(Category.QURAN).any { it.contains("tag" to "quran") })
        Category.entries.forEach { assertTrue(it.label, Queries.forCategory(it).isNotEmpty()) }
    }
    @Test fun queryUrlEncoding() {
        val u = Queries.url("https://de1.api.radio-browser.info/json",
            listOf("name" to "radio libya", "hidebroken" to "true"))
        assertEquals("https://de1.api.radio-browser.info/json/stations/search?name=radio+libya&hidebroken=true", u)
    }
    @Test fun searchQueries() {
        assertTrue(Queries.search("  ").isEmpty())
        assertEquals(5, Queries.search("WFIU").size)
    }
    private fun st(id: String) = Station(id, "S$id", "https://x/$id")
    @Test fun queueZapWraps() {
        val q = QueueLogic(); q.setList(listOf(st("a"), st("b"), st("c")))
        assertEquals("a", q.current!!.uuid)
        assertEquals("b", q.next()!!.uuid); assertEquals("c", q.next()!!.uuid)
        assertEquals("a", q.next()!!.uuid); assertEquals("c", q.prev()!!.uuid)
    }
    @Test fun queueFailAdvanceBounded() {
        val q = QueueLogic(); q.setList(listOf(st("a"), st("b"), st("c")))
        assertEquals("b", q.onFailure()!!.uuid)
        assertEquals("c", q.onFailure()!!.uuid)
        assertNull(q.onFailure()) // all failed once -> stop
    }
    @Test fun queueSuccessResetsFailures() {
        val q = QueueLogic(); q.setList(listOf(st("a"), st("b")))
        assertEquals("b", q.onFailure()!!.uuid); q.onSuccess()
        assertEquals(0, q.failedCount); assertEquals("a", q.onFailure()!!.uuid)
    }
    @Test fun queueEmpty() {
        val q = QueueLogic(); q.setList(emptyList())
        assertNull(q.next()); assertNull(q.prev()); assertNull(q.onFailure())
    }
    @Test fun favoritesToggleAndRecent() {
        var favs = Library.toggleFavorite(emptyList(), st("a"))
        favs = Library.toggleFavorite(favs, st("b")); assertEquals(listOf("b", "a"), favs.map { it.uuid })
        favs = Library.toggleFavorite(favs, st("a")); assertEquals(listOf("b"), favs.map { it.uuid })
        var rec = Library.pushRecent(emptyList(), st("a")); rec = Library.pushRecent(rec, st("b"))
        rec = Library.pushRecent(rec, st("a")); assertEquals(listOf("a", "b"), rec.map { it.uuid })
        assertEquals(50, (1..60).fold(emptyList<Station>()) { acc, i -> Library.pushRecent(acc, st("$i")) }.size)
    }
    @Test fun visibleAndMerge() {
        val merged = Library.merge(listOf(listOf(st("a"), st("b")), listOf(st("b"), st("c"))))
        assertEquals(listOf("a", "b", "c"), merged.map { it.uuid })
        assertEquals(listOf("a", "c"), Library.visible(merged, setOf("b")).map { it.uuid })
    }
    @Test fun outsideFilterStartsAtBoundary() {
        val q = QueueLogic()
        val rows = listOf(st("a"), st("b"), st("c"))
        q.setList(rows, null)
        assertEquals(st("a"), q.next())
        q.setList(rows, "outside")
        assertNull(q.current)
        assertEquals(st("a"), q.next())
        q.setList(rows, "outside")
        assertEquals(st("c"), q.prev())
        q.setList(rows, "outside")
        assertEquals(st("a"), q.onFailure())
    }
    @Test fun failuresStayInTheirQueue() {
        val q = QueueLogic()
        q.setList(listOf(st("a"), st("b")))
        q.onFailure()
        q.setList(listOf(st("c"), st("d")), "c")
        assertEquals(st("d"), q.onFailure())
        assertNull(q.onFailure())
    }
    @Test fun duplicateEndAndRetry() {
        val attempt = PlaybackAttempt()
        attempt.start()
        val ended = attempt.failure()!!
        assertNull(attempt.failure())
        attempt.start()
        assertFalse(attempt.active(ended))
        assertNotNull(attempt.failure())
    }
    @Test fun relaunchHonorsHiddenAndKeepsFilter() {
        val last = StationJson.decode(StationJson.encode(listOf(st("x")))).single()
        val rows = listOf(st("a"))
        assertEquals(last, Library.autoplay(last, emptySet(), rows))
        assertEquals(st("a"), Library.autoplay(last, setOf("x"), rows))
        assertNull(Library.autoplay(last, setOf("x"), emptyList()))
    }
}

class PlacesTest {
    @Test fun parseAndPinCountries() {
        val json = """[{"name":"Germany","iso_3166_1":"DE","stationcount":100},
          {"name":"Libya","iso_3166_1":"LY","stationcount":6},
          {"name":"The United States Of America","iso_3166_1":"US","stationcount":12314},
          {"name":"Nowhere","iso_3166_1":"","stationcount":1}]"""
        val pinned = Places.pinCountries(Places.parseCountries(json))
        assertEquals(listOf("US", "LY", "DE"), pinned.map { it.code })
        assertEquals("USA", pinned[0].displayName)
        assertEquals("🇱🇾", pinned[1].flag)
        assertEquals(1, Places.filterCountries(pinned, "lib").size)
        assertEquals(1, Places.filterCountries(pinned, "usa").size)
    }
    @Test fun parseStatesAndGroupCities() {
        val json = """[{"name":"Indiana","countrycode":"US","stationcount":190},
          {"name":"California","countrycode":"US","stationcount":1034},
          {"name":"Bavaria","countrycode":"DE","stationcount":50}]"""
        val us = Places.parseStates(json, "US")
        assertEquals(listOf("California", "Indiana"), us.map { it.name })
        val grouped = Places.groupCities(listOf(
            Station("a", "A", "u", state = "Banghāzī"), Station("b", "B", "u", state = ""),
            Station("c", "C", "u", state = "Banghāzī"), Station("d", "D", "u", state = "Az Zāwiyah")))
        assertEquals(listOf("Banghāzī" to 2, "Az Zāwiyah" to 1), grouped.map { it.name to it.stationCount })
        assertEquals(1, Places.filterCities(grouped, "bang").size)
    }
    @Test fun curatedBloomingtonAndTripoli() {
        assertEquals("Bloomington", Places.curatedCities("US")[0].name)
        assertEquals("Tripoli", Places.curatedCities("LY")[0].name)
        val us = Country("The United States Of America", "US", 12314)
        val q = Places.cityQueries(us, CityEntry("Bloomington", 0, true))
        assertTrue(q.any { it.contains("name" to "WFIU") })
        assertTrue(q.all { it.contains("countrycode" to "US") })
        val ly = Country("Libya", "LY", 6)
        assertTrue(Places.cityQueries(ly, CityEntry("Tripoli", 0, true))
            .all { it.contains("countrycode" to "LY") })
        // plain city = state query; all = country query
        assertTrue(Places.cityQueries(us, CityEntry("Indiana", 190))[0].contains("state" to "Indiana"))
        assertTrue(Places.cityQueries(ly, null)[0].contains("countrycode" to "LY"))
    }
    @Test fun breadcrumbAndBackStack() {
        val nav = PlacesNav()
        assertEquals("Places", nav.breadcrumb()); assertFalse(nav.back())
        nav.pickCountry(Country("Libya", "LY", 6))
        assertEquals("Places › Libya", nav.breadcrumb()); assertEquals(1, nav.level)
        nav.pickCity(CityEntry("Tripoli", 2, true))
        assertEquals("Places › Libya › Tripoli", nav.breadcrumb()); assertEquals(2, nav.level)
        assertTrue(nav.back()); assertEquals(1, nav.level)
        assertEquals("Places › Libya", nav.breadcrumb())
        assertTrue(nav.back()); assertEquals(0, nav.level); assertNull(nav.country)
        assertFalse(nav.back())
        nav.pickCountry(Country("The United States Of America", "US", 1)); nav.pickCity(null)
        assertEquals("Places › USA › All stations", nav.breadcrumb())
    }
    @Test fun pickerStartsClean() {
        val nav = PlacesNav()
        nav.pickCountry(Country("Libya", "LY", 2))
        nav.pickCity(null)
        nav.reset()
        assertFalse(nav.allStations)
        assertNull(nav.country)
        assertFalse(nav.back())
    }
    @Test fun localUsesPickedPlace() {
        assertTrue(Queries.forCategory(Category.LOCAL, "Tripoli, Libya").all { "countrycode" to "LY" in it })
        val region = Queries.forCategory(Category.LOCAL, "Ontario, Canada", "CA").single()
        assertTrue("state" to "Ontario" in region)
        assertTrue("countrycode" to "CA" in region)
        assertNotEquals(Queries.cacheKey("search", "راديو"), Queries.cacheKey("search", "أخبار"))
    }
    @Test fun uniquePlacesKeys() {
        val c = Country("Canada", "CA", 1)
        assertEquals(listOf(c), Places.pinCountries(listOf(c, c)))
        val row = """{"countrycode":"CA","name":"Ontario"}"""
        assertEquals(1, Places.parseStates("[$row,$row]", "CA").size)
    }

    @Test fun pressNormalIsPauseLongIsFavorite() {
        val p = LongPressLogic()
        p.onDown(1000); assertEquals(LongPressLogic.Action.TOGGLE, p.onUp(1150))
        p.onDown(2000); assertEquals(LongPressLogic.Action.NONE, p.onRepeat(2300))
        assertEquals(LongPressLogic.Action.FAVORITE, p.onRepeat(2600))
        assertEquals(LongPressLogic.Action.NONE, p.onUp(2700)) // no double action after long press
        p.onDown(3000); assertEquals(LongPressLogic.Action.FAVORITE, p.onUp(3700)) // no repeats: held release
        p.onDown(4000); p.cancel(); assertEquals(LongPressLogic.Action.NONE, p.onUp(4100))
    }
    @Test fun searchIncludesCityAndCountry() {
        val q = Queries.search("Bloomington")
        assertTrue(q.any { "state" to "Bloomington" in it })
        assertTrue(q.any { "country" to "Bloomington" in it })
        assertTrue(q.any { "name" to "Bloomington" in it })
    }
}

class V13Test {
    private fun st(id: String) = Station(id, "S$id", "https://x/$id")

    @Test fun okOnPlayingTileTogglesPauseNeverRestarts() {
        assertEquals(StationActions.Tap.TOGGLE_PAUSE, StationActions.tap("a", "a"))
        assertEquals(StationActions.Tap.PLAY, StationActions.tap("a", "b"))
        assertEquals(StationActions.Tap.PLAY, StationActions.tap(null, "a"))
    }
    @Test fun holdOkOnTileIsFavoriteNotHide() {
        assertEquals("favorite", StationActions.longPress())
        val p = LongPressLogic()
        p.onDown(0); assertEquals(LongPressLogic.Action.TOGGLE, p.onUp(120))
        p.onDown(1000); assertEquals(LongPressLogic.Action.FAVORITE, p.onRepeat(1600))
        assertEquals(LongPressLogic.Action.NONE, p.onUp(1700))
    }
    @Test fun alphaRailJumpsToLetter() {
        val countries = Places.pinCountries(listOf(
            Country("Latvia", "LV", 10), Country("Libya", "LY", 6),
            Country("The United States Of America", "US", 12314),
            Country("Germany", "DE", 100), Country("Egypt", "EG", 50),
            Country("Lebanon", "LB", 20)))
        // pinned first, rest alphabetical
        assertEquals(listOf("US", "LY", "EG", "DE", "LV", "LB"), countries.map { it.code })
        assertEquals(1, Places.alphaIndex(countries, 'L')) // L -> Libya
        assertEquals(0, Places.alphaIndex(countries, 'U')) // U -> USA
        assertEquals(3, Places.alphaIndex(countries, 'g'))
        assertEquals(-1, Places.alphaIndex(countries, 'Z'))
        assertEquals(setOf('U', 'L', 'G', 'E'), Places.alphaLetters(countries))
    }
    @Test fun voiceQueryArabicVariants() {
        assertEquals(listOf("طرابلس"), VoiceQuery.variants("طرابلس"))
        assertEquals(listOf("إذاعة ليبيا", "اذاعه ليبيا"), VoiceQuery.variants("إذاعة ليبيا"))
        assertEquals(listOf("WFIU"), VoiceQuery.variants("  WFIU "))
        assertTrue(VoiceQuery.variants("  ").isEmpty())
        assertEquals("راديو طرابلس", VoiceQuery.pick(listOf("", " راديو   طرابلس ")))
        assertNull(VoiceQuery.pick(emptyList()))
        assertNull(VoiceQuery.pick(null))
        // search expands Arabic spellings, English stays one name query
        assertTrue(Queries.search("إذاعة").any { "name" to "اذاعه" in it })
        assertEquals(5, Queries.search("WFIU").size)
    }
    @Test fun voiceLangFollowsKeyboardArabicAndEnglish() {
        assertEquals("ar-EG" to "en-US", VoiceLang.resolve("ar-EG", "en-US"))
        assertEquals("ar-EG" to "en-US", VoiceLang.resolve("ar", "en-US"))
        assertEquals("en-US" to "ar-EG", VoiceLang.resolve("en-US", "ar-EG"))
        assertEquals("ar-EG" to "en-US", VoiceLang.resolve("", "ar-LY"))
        assertEquals("en-US" to "ar-EG", VoiceLang.resolve("", ""))
        assertEquals("en-US" to "ar-EG", VoiceLang.resolve("not a tag!", ""))
    }
}

class V14Test {
    @Test fun adHostDetection() {
        assertTrue(AdHosts.isAdHost("https://stream.zeno.fm/z9wfrdpmgg0uv"))
        assertTrue(AdHosts.isAdHost("https://stream-177.surfernetwork.com/z9?zt=x"))
        assertTrue(AdHosts.isAdHost("https://playerservices.streamtheworld.com/api/livestream-redirect/X.mp3"))
        assertTrue(AdHosts.isAdHost("http://stream.adswizz.com/x"))
        assertFalse(AdHosts.isAdHost("https://live.munir.ly/proxy/almunirtip/stream"))
        assertFalse(AdHosts.isAdHost("http://proxima.shoutca.st:8946/stream"))
        assertFalse(AdHosts.isAdHost("https://notzeno.fm.evil.example/x"))
        assertFalse(AdHosts.isAdHost("https://example.com/zeno.fm"))
        assertEquals("stream.zeno.fm", AdHosts.hostOf("https://user@stream.zeno.fm:8443/x?y=1"))
        assertTrue(AdHosts.isHls("https://x/live.m3u8?token=1"))
        assertFalse(AdHosts.isHls("https://x/live.mp3"))
    }
    @Test fun alternateStreamPreference() {
        val zeno = Station("a", "Radio Arts Tripoli", "https://stream.zeno.fm/abc", countryCode = "LY")
        val clean = Station("b", "radio arts  tripoli!", "https://live.example.ly/stream",
            countryCode = "LY", clickCount = 5)
        val otherCountry = Station("c", "Radio Arts Tripoli", "https://x.example/s", countryCode = "EG")
        val alsoAd = Station("d", "Radio Arts Tripoli", "https://stream.zeno.fm/def", countryCode = "LY")
        assertEquals("b", AlternateStream.find(zeno, listOf(alsoAd, otherCountry, clean))!!.uuid)
        assertNull(AlternateStream.find(zeno, listOf(alsoAd, otherCountry)))
        assertNull(AlternateStream.find(clean, listOf(zeno))) // already clean: no switch
    }
    @Test fun muteUntilContentPreRoll() {
        val m = AdMuteMachine()
        m.start(isAdHost = true, muteEnabled = true, now = 0)
        assertTrue(m.muted)
        assertFalse(m.onMetadata("Song A", 1_000)); assertTrue(m.muted) // too early: still pre-roll
        assertTrue(m.onMetadata("Song A", 7_000)); assertFalse(m.muted) // content after min window
        // title change unmutes even before min window ends
        val m2 = AdMuteMachine(); m2.start(true, true, 0)
        assertFalse(m2.onMetadata("Advertisement", 500)); assertTrue(m2.muted)
        assertTrue(m2.onMetadata("Real Program", 2_000)); assertFalse(m2.muted)
        // cap fails open, never permanently muted
        val m3 = AdMuteMachine(); m3.start(true, true, 0)
        assertFalse(m3.tick(34_000)); assertTrue(m3.muted)
        assertTrue(m3.tick(35_000)); assertFalse(m3.muted)
        // clean host / setting off: never muted
        val m4 = AdMuteMachine(); m4.start(false, true, 0); assertFalse(m4.muted)
        val m5 = AdMuteMachine(); m5.start(true, false, 0); assertFalse(m5.muted)
        // after reconnect: short mute, cap soon
        val m6 = AdMuteMachine(); m6.startAfterReconnect(true, 100_000)
        assertTrue(m6.muted); assertTrue(m6.tick(104_500)); assertFalse(m6.muted)
    }
    @Test fun markedMidRollMute() {
        val m = AdMuteMachine(); m.start(false, true, 0)
        assertFalse(m.onMetadata("Mohamed Hassan - Song", 10_000)); assertFalse(m.muted)
        assertTrue(m.onMetadata("Advertisement", 20_000)); assertTrue(m.muted)
        assertFalse(m.onMetadata("Commercial break", 30_000)); assertTrue(m.muted)
        assertTrue(m.onMetadata("Mohamed Hassan - Song", 45_000)); assertFalse(m.muted)
        assertTrue(AdMuteMachine.isAdTitle("Ad - Bloomington Motors"))
        assertFalse(AdMuteMachine.isAdTitle("Adel - Ya Lili"))
    }
    @Test fun skipAdDecisionOrder() {
        assertEquals(SkipAd.Action.SEEK_PAST, SkipAd.decide(true, true, false))
        assertEquals(SkipAd.Action.ALTERNATE, SkipAd.decide(false, true, false))
        assertEquals(SkipAd.Action.RECONNECT, SkipAd.decide(false, false, false))
        assertEquals(SkipAd.Action.FAIL_OPEN, SkipAd.decide(false, false, true))
    }
    @Test fun screensaverTimerLogic() {
        assertTrue(ScreensaverLogic.shouldShow(31_000, 0, playing = true, 30, blocked = false))
        assertFalse(ScreensaverLogic.shouldShow(29_000, 0, true, 30, false))
        assertFalse(ScreensaverLogic.shouldShow(60_000, 0, playing = false, 30, false))
        assertFalse(ScreensaverLogic.shouldShow(60_000, 0, true, 30, blocked = true))
        assertFalse(ScreensaverLogic.shouldShow(60_000, 0, true, 0, false))
        assertFalse(ScreensaverLogic.shouldShow(60_000, 55_000, true, 30, false)) // input reset
    }
    @Test fun pcmLevelsBandsAndSilence() {
        val silence = PcmLevels.compute(FloatArray(1024))
        assertEquals(0f, silence.rms, 0.001f)
        fun sine(freq: Double, rate: Int = 44100, n: Int = 4096): FloatArray =
            FloatArray(n) { (0.8 * kotlin.math.sin(2 * Math.PI * freq * it / rate)).toFloat() }
        val bass = PcmLevels.compute(sine(60.0))
        val treble = PcmLevels.compute(sine(9000.0))
        assertTrue("bass ${bass.bass} > treble-band ${bass.treble}", bass.bass > bass.treble)
        assertTrue("treble ${treble.treble} > bass-band ${treble.bass}", treble.treble > treble.bass)
        assertTrue(bass.rms > 0.3f); assertTrue(treble.rms > 0.3f)
        assertTrue(bass.peak <= 1f && treble.peak <= 1f)
    }
    @Test fun pcmDecodeMono16AndFloat() {
        val buf = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.nativeOrder())
        buf.putShort(16384); buf.putShort(-16384); buf.putShort(32767); buf.putShort(32767)
        buf.flip()
        val out = FloatArray(4)
        assertEquals(2, PcmLevels.decodeMono(buf, 2, 2, out))
        assertEquals(0f, out[0], 0.01f); assertEquals(1f, out[1], 0.01f)
        val fbuf = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.nativeOrder())
        fbuf.putFloat(0.5f); fbuf.putFloat(1.5f); fbuf.flip()
        assertEquals(2, PcmLevels.decodeMono(fbuf, 1, 4, out))
        assertEquals(0.5f, out[0], 0.01f); assertEquals(1f, out[1], 0.01f) // clamped
        assertEquals(0, PcmLevels.decodeMono(fbuf, 2, 99, out)) // unknown encoding: safe
    }
    @Test fun blockExcludesEverywhere() {
        fun st(id: String) = Station(id, "S$id", "https://x/$id")
        val rows = listOf(st("a"), st("b"), st("c"))
        assertEquals(listOf("a", "c"), Library.visible(rows, emptySet(), setOf("b")).map { it.uuid })
        assertEquals("a", Library.autoplay(st("b"), emptySet(), rows, setOf("b"))!!.uuid)
        assertNull(Library.autoplay(st("b"), emptySet(), listOf(st("b")), setOf("b")))
        // hidden behaviour unchanged
        assertEquals(listOf("b", "c"), Library.visible(rows, setOf("a")).map { it.uuid })
    }
}

class V15Test {
    @Test fun doublePressWindow() {
        val d = DoublePressLogic()
        assertFalse(d.press("tile:a", 1000))
        assertTrue(d.press("tile:a", 1300))          // second OK inside 400ms
        assertFalse(d.press("tile:a", 1400))         // reset after firing
        assertFalse(d.press("tile:b", 1500))         // different key
        assertFalse(d.press("tile:b", 2000))         // too slow = single again
        assertTrue(d.press("tile:b", 2350))
    }
    @Test fun longKeyFiresOnceAtThreshold() {
        val l = LongKeyLogic()
        l.onDown(0)
        assertFalse(l.onRepeat(300))
        assertTrue(l.onRepeat(650))
        assertFalse(l.onRepeat(900))                 // once only
        assertTrue(l.onUp())
        l.onDown(2000)
        assertFalse(l.onRepeat(2300))
        assertFalse(l.onUp())                        // short press = normal action
    }
    @Test fun programHistoryDedupesAndOrders() {
        val h = ProgramHistory()
        assertTrue(h.record("s1", "Morning Show", 1000))
        assertFalse(h.record("s1", "morning show", 2000))   // duplicate title
        assertTrue(h.record("s1", "Song A", 3000))
        assertTrue(h.record("s2", "Other Station Show", 4000))
        assertEquals("Song A", h.now("s1")!!.title)
        assertEquals(listOf("Morning Show"), h.before("s1").map { it.title })
        assertEquals("Other Station Show", h.now("s2")!!.title)
        assertTrue(h.before("s2").isEmpty())
        val restored = ProgramHistory().apply { restore(ProgramHistory.decode(h.encode())) }
        assertEquals("Song A", restored.now("s1")!!.title)
        assertTrue(ProgramHistory.scheduleLine("").contains("not provided"))
        assertTrue(ProgramHistory.scheduleLine("https://x.fm").contains("https://x.fm"))
    }
    @Test fun waveSmootherIsSlowerThanRaw() {
        val sm = WaveSmoother()
        val loud = AudioLevels(1f, 1f, 1f, 1f)
        val first = sm.next(loud)
        assertTrue(first.rms in 0.2f..0.5f)          // attack does not jump to full
        var cur = first
        repeat(20) { cur = sm.next(loud) }
        assertTrue(cur.rms > 0.95f)                  // converges while loud
        val decay = sm.next(AudioLevels())
        assertTrue(decay.rms > 0.8f)                 // slow release, no instant flat
        repeat(40) { cur = sm.next(AudioLevels()) }
        assertTrue(cur.rms < 0.05f)                  // eventually flat when silent
    }
    @Test fun homepageRoundTripAndLegacyDecode() {
        val s = Station("u", "Name", "https://x/1", homepage = "https://station.example")
        val back = StationJson.decode(StationJson.encode(listOf(s))).single()
        assertEquals("https://station.example", back.homepage)
        // v1.4-encoded line (13 fields, no homepage) still decodes
        val legacy = listOf("u", "Name", "https://x/1", "", "", "", "", "", "MP3",
            "128", "0", "0", "").joinToString("\u001f")
        assertEquals("", StationJson.decode(legacy).single().homepage)
        val parsed = StationJson.parse(
            """[{"stationuuid":"u","name":"N","url_resolved":"https://x/1","homepage":"https://h.example","lastcheckok":1}]""")
        assertEquals("https://h.example", parsed.single().homepage)
    }
}

class WeatherTest {
    @Test fun unitConversionBothShown() {
        assertEquals(32.0, Weather.cToF(0.0), 0.001)
        assertEquals(212.0, Weather.cToF(100.0), 0.001)
        assertEquals("34°F / 1°C", Weather.bothUnits(1.0, primaryF = true))
        assertEquals("1°C / 34°F", Weather.bothUnits(1.0, primaryF = false))
        assertEquals("Clear", Weather.condition(0))
        assertEquals("Snow", Weather.condition(71))
        assertEquals(Weather.Icon.STORM, Weather.icon(95, true))
        assertEquals(Weather.Icon.MOON, Weather.icon(0, false))
    }
    @Test fun parseOpenMeteoFixture() {
        val json = """{"latitude":39.16,"longitude":-86.52,
          "current":{"time":"2026-12-19T01:30","temperature_2m":1.2,"weather_code":2,"is_day":0},
          "hourly":{"time":["2026-12-19T00:00","2026-12-19T01:00","2026-12-19T02:00","2026-12-19T03:00"],
            "temperature_2m":[0.5,1.2,0.8,0.1],
            "precipitation_probability":[10,20,60,80],
            "weather_code":[1,2,61,71]},
          "daily":{"time":["2026-12-19","2026-12-20"],
            "temperature_2m_max":[4.0,6.0],"temperature_2m_min":[-2.0,0.0],
            "weather_code":[61,0],"precipitation_probability_max":[70,10]}}"""
        val w = WeatherJson.parseForecast(json, "Bloomington, IN, USA", 1234L, "2026-12-19T01")!!
        assertEquals(1.2, w.tempC, 0.001)
        assertEquals(2, w.code); assertFalse(w.isDay)
        assertEquals(3, w.hours.size)
        assertEquals("2026-12-19T01:00", w.hours[0].time)
        assertEquals(61, w.hours[1].code)
        assertEquals(60, w.hours[1].precipPct)
        assertEquals(2, w.days.size)
        assertEquals(4.0, w.days[0].hiC, 0.001)
        assertEquals(-2.0, w.days[0].loC, 0.001)
        assertEquals(70, w.days[0].precipPct)
        assertEquals(0, w.days[1].code)
        assertEquals(1234L, w.fetchedAt)
        assertNull(WeatherJson.parseForecast("not json", "X", 0L))
        val geo = WeatherJson.parseGeocode(
            """{"results":[{"latitude":32.89,"longitude":13.19,"name":"Tripoli"}]}""")!!
        assertEquals(32.89, geo.first, 0.001)
        assertEquals(39.1653, Weather.knownCoords("Bloomington, IN, USA")!!.first, 0.001)
    }
}
