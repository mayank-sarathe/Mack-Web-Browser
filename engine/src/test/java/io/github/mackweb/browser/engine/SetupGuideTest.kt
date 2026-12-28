package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class SetupGuideTest {
    private val phone = GuideEnv(touchChrome = true, sideTabs = false)
    private val desktop = GuideEnv(touchChrome = false, sideTabs = true)
    private val narrowDesktop = GuideEnv(touchChrome = false, sideTabs = false)
    private fun ids(env: GuideEnv, welcome: Boolean = true) = SetupGuide.steps(env, welcome).map { it.id }
    private inline fun <reified T : GuideBlock> List<GuideStep>.blocks() = flatMap { it.blocks }.filterIsInstance<T>()
    private val everyEnv = listOf(phone, desktop, narrowDesktop, desktop.copy(rtl = true, side = TabBarPosition.SIDE_END), phone.copy(roleAvailable = true), desktop.copy(roleAvailable = true, roleHeld = true),
        desktop.copy(helper = HelperState.READY), phone.copy(helper = HelperState.UNTRUSTED))

    /** A settings store in a map, with a log of every write. */
    private class Store(vararg start: Pair<GuideSetting, String>) {
        val values = HashMap(SetupGuide.DEFAULTS).apply { putAll(start) }
        val writes = ArrayList<Pair<GuideSetting, String>>()
        val session = GuideSession({ values.getValue(it) }, { s, v -> values[s] = v; writes += s to v })
    }

    // ---- which steps ----

    @Test fun phoneLayoutGetsTheAddressBarStepAndDesktopTheTabsStep() {
        assertEquals(listOf("welcome", "look", "bar", "shields", "turbo", "share", "extras", "done"), ids(phone))
        assertEquals(listOf("welcome", "look", "tabs", "shields", "turbo", "share", "extras", "done"), ids(desktop))
        everyEnv.forEach { e -> assertFalse("never both layout steps", "tabs" in ids(e) && "bar" in ids(e)) }
    }
    @Test fun sixCountedStepsWhenALayoutStepAppliesFiveWhenTheWindowHasNoSideTabs() {
        assertEquals(6, SetupGuide.steps(phone).count { it.counted }); assertEquals(6, SetupGuide.steps(desktop).count { it.counted })
        assertEquals(listOf("welcome", "look", "shields", "turbo", "share", "extras", "done"), ids(narrowDesktop))
        assertEquals(5, SetupGuide.steps(narrowDesktop).count { it.counted })
    }
    @Test fun tabsStepFollowsTheLayoutPolicy() {
        assertTrue(SetupGuide.sideTabsAvailable(desktop = true, windowWidthDp = 1280)); assertTrue(SetupGuide.sideTabsAvailable(true, TabLayoutPolicy.MIN_WINDOW_DP))
        assertFalse(SetupGuide.sideTabsAvailable(true, TabLayoutPolicy.MIN_WINDOW_DP - 1)); assertFalse(SetupGuide.sideTabsAvailable(false, 1280))
        for (w in listOf(320, 599, 600, 840, 1600)) for (d in listOf(true, false))
            assertEquals(TabLayoutPolicy.resolve(TabLayoutPolicy.Request(d, w, TabBarPosition.SIDE_START)).panel, SetupGuide.sideTabsAvailable(d, w))
    }
    @Test fun aReopenedGuideHasNoWelcomeAndStartsAtTheFirstChoice() {
        assertEquals("look", ids(phone, welcome = false).first()); assertFalse("welcome" in ids(desktop, welcome = false))
        assertEquals(ids(desktop).drop(1), ids(desktop, welcome = false))
    }
    @Test fun welcomeAndFinishAreNotCountedAndChangeNothing() {
        val s = SetupGuide.steps(desktop)
        assertFalse(s.first().counted); assertFalse(s.last().counted); assertTrue(s.first().settings.isEmpty() && s.last().settings.isEmpty())
        assertTrue(s.subList(1, s.size - 1).all { it.counted })
    }
    @Test fun panelFormNeedsTheDesktopLayoutAndAWideWindow() {
        assertTrue(SetupGuide.sidePanelForm(touchChrome = false, windowWidthDp = 1280)); assertTrue(SetupGuide.sidePanelForm(false, 840))
        assertFalse(SetupGuide.sidePanelForm(false, 839)); assertFalse(SetupGuide.sidePanelForm(true, 1280))
        assertEquals(420, SetupGuide.PANEL_WIDTH_DP)
    }

    // ---- what each step writes ----

    @Test fun everyStepNamesExactlyTheSettingsItsControlsChange() {
        everyEnv.forEach { e -> SetupGuide.steps(e).forEach { st ->
            val controls = st.blocks.mapNotNull { when (it) { is GuideBlock.Cards -> it.setting; is GuideBlock.Segments -> it.setting; else -> null } }
            assertEquals(st.id, controls, st.settings)
        } }
        assertEquals(listOf(GuideSetting.START_PAGE, GuideSetting.THEME), SetupGuide.steps(phone)[1].settings)
    }
    @Test fun everySettingIsOfferedSomewhereAndNoneTwiceInOneGuide() {
        val all = (SetupGuide.steps(phone) + SetupGuide.steps(desktop)).flatMap { it.settings }.toSet()
        assertEquals(GuideSetting.entries.toSet(), all)
        everyEnv.forEach { e -> val l = SetupGuide.steps(e).flatMap { it.settings }; assertEquals(l.size, l.toSet().size) }
    }
    @Test fun optionValuesAreTheNamesTheRealStoresParse() {
        val bar = SetupGuide.steps(phone).blocks<GuideBlock.Cards>().first { it.setting == GuideSetting.ADDRESS_BAR }
        assertEquals(AddressBarPosition.entries.map { it.name }, bar.options.map { it.value })
        bar.options.forEach { assertEquals(it.value, AddressBarPosition.parse(it.value).name); assertEquals(AddressBarPosition.parse(it.value).label, it.label) }
        val tabs = SetupGuide.steps(desktop).blocks<GuideBlock.Cards>().first { it.setting == GuideSetting.TAB_LAYOUT }
        assertEquals(listOf("TOP", "SIDE_START"), tabs.options.map { it.value }); tabs.options.forEach { assertEquals(it.value, TabBarPosition.parse(it.value).name) }
        val turbo = SetupGuide.steps(phone).blocks<GuideBlock.Segments>().first { it.setting == GuideSetting.TURBO }
        assertEquals(TurboDownloads.CHOICES.map { it.first.toString() }, turbo.options.map { it.value }); assertEquals(TurboDownloads.CHOICES.map { it.second }, turbo.options.map { it.label })
        turbo.options.forEach { assertEquals(it.value.toInt(), TurboDownloads.normalize(it.value.toInt())) }
        val theme = SetupGuide.steps(phone).blocks<GuideBlock.Segments>().first { it.setting == GuideSetting.THEME }
        assertEquals(listOf("SYSTEM", "LIGHT", "DARK"), theme.options.map { it.value })
        val start = SetupGuide.steps(phone).blocks<GuideBlock.Cards>().first { it.setting == GuideSetting.START_PAGE }
        assertEquals(listOf("classic", "my"), start.options.map { it.value })
    }
    @Test fun shieldsOffersThreeLevelsAndNeverOff() {
        everyEnv.forEach { e ->
            val seg = SetupGuide.steps(e).blocks<GuideBlock.Segments>().first { it.setting == GuideSetting.SHIELDS }
            assertEquals(listOf("STANDARD", "STRICT", "MAXIMUM"), seg.options.map { it.value }); assertFalse(seg.options.any { it.value == "OFF" || it.label == "Off" })
            assertNull("a saved Off selects nothing", SetupGuide.selected(seg.options, "OFF")); assertEquals(GuideText.SHIELDS_OFF_DESC, seg.fallbackDesc)
        }
    }
    @Test fun shieldsTableSaysInWordsWhatEachLevelBlocks() {
        val t = SetupGuide.steps(phone).blocks<GuideBlock.Table>().single()
        assertEquals(3, t.rows.size)
        assertEquals(listOf("Blocked", "Allowed", "Not used"), t.rows.map { it.cells.getValue("STANDARD") })
        assertEquals(listOf("Blocked", "Blocked", "Not used"), t.rows.map { it.cells.getValue("STRICT") })
        assertEquals(listOf("Blocked", "Blocked", "Blocked"), t.rows.map { it.cells.getValue("MAXIMUM") })
    }
    @Test fun sidePanelCardStandsForTheSideInUseAndNamesTheEdgeTheEyeSees() {
        fun side(e: GuideEnv) = SetupGuide.steps(e).blocks<GuideBlock.Cards>().first { it.setting == GuideSetting.TAB_LAYOUT }.options[1]
        assertEquals("SIDE_START" to GuideText.TABS_SIDE_SUB_LEFT, side(desktop).let { it.value to it.sub })
        assertEquals("SIDE_END" to GuideText.TABS_SIDE_SUB_RIGHT, side(desktop.copy(side = TabBarPosition.SIDE_END)).let { it.value to it.sub })
        assertEquals("SIDE_START" to GuideText.TABS_SIDE_SUB_RIGHT, side(desktop.copy(rtl = true)).let { it.value to it.sub })
        assertEquals("SIDE_END" to GuideText.TABS_SIDE_SUB_LEFT, side(desktop.copy(rtl = true, side = TabBarPosition.SIDE_END)).let { it.value to it.sub })
        assertEquals("a saved Top never becomes the side card", "SIDE_START", side(desktop.copy(side = TabBarPosition.TOP)).value)
    }
    @Test fun defaultsAreTheStoresOwnDefaults() {
        assertEquals(GuideSetting.entries.toSet(), SetupGuide.DEFAULTS.keys)
        assertEquals(AddressBarPosition.parse(null).name, SetupGuide.DEFAULTS[GuideSetting.ADDRESS_BAR]); assertEquals(TabBarPosition.parse(null).name, SetupGuide.DEFAULTS[GuideSetting.TAB_LAYOUT])
        assertEquals("classic", SetupGuide.DEFAULTS[GuideSetting.START_PAGE]); assertEquals("SYSTEM", SetupGuide.DEFAULTS[GuideSetting.THEME])
        assertEquals("STANDARD", SetupGuide.DEFAULTS[GuideSetting.SHIELDS]); assertEquals(TurboDownloads.normalize(-5).toString(), SetupGuide.DEFAULTS[GuideSetting.TURBO])
        // every default is a value some guide offers, so a new install always opens with something selected
        val offered = (SetupGuide.steps(phone) + SetupGuide.steps(desktop)).flatMap { it.blocks }.flatMap { when (it) { is GuideBlock.Cards -> it.options.map { o -> it.setting to o.value }; is GuideBlock.Segments -> it.options.map { o -> it.setting to o.value }; else -> emptyList() } }.toSet()
        SetupGuide.DEFAULTS.forEach { (s, v) -> assertTrue("$s=$v", (s to v) in offered) }
    }

    // ---- choosing, skipping, going back ----

    @Test fun choosingWritesOnceAndNotAtAllWhenNothingChanges() {
        val st = Store()
        assertTrue(st.session.choose(GuideSetting.THEME, "DARK")); assertFalse(st.session.choose(GuideSetting.THEME, "DARK"))
        assertEquals(listOf(GuideSetting.THEME to "DARK"), st.writes)
        assertFalse(st.session.choose(GuideSetting.SHIELDS, "STANDARD")); assertEquals(1, st.writes.size)
    }
    @Test fun skipPutsBackExactlyTheStepsSettingsAndNothingElse() {
        val st = Store(GuideSetting.SHIELDS to "STRICT")
        val look = SetupGuide.steps(phone)[1]
        st.session.enter(look)
        st.session.choose(GuideSetting.START_PAGE, "my"); st.session.choose(GuideSetting.THEME, "DARK"); st.session.choose(GuideSetting.THEME, "LIGHT")
        st.values[GuideSetting.TURBO] = "16" // changed elsewhere while the step was open: not this step's to undo
        assertEquals(listOf(GuideSetting.START_PAGE, GuideSetting.THEME), st.session.restore(look))
        assertEquals("classic", st.values[GuideSetting.START_PAGE]); assertEquals("SYSTEM", st.values[GuideSetting.THEME])
        assertEquals("16", st.values[GuideSetting.TURBO]); assertEquals("STRICT", st.values[GuideSetting.SHIELDS])
    }
    @Test fun skipWritesNothingWhenNothingWasChanged() {
        val st = Store(); val shields = SetupGuide.steps(phone).first { it.id == "shields" }
        st.session.enter(shields); assertTrue(st.session.restore(shields).isEmpty()); assertTrue(st.writes.isEmpty())
    }
    @Test fun aStepRestoresToWhatItOpenedWithNotToTheDefault() {
        val st = Store(GuideSetting.TURBO to "16"); val turbo = SetupGuide.steps(phone).first { it.id == "turbo" }
        st.session.enter(turbo); st.session.choose(GuideSetting.TURBO, "1"); st.session.restore(turbo)
        assertEquals("16", st.values[GuideSetting.TURBO])
    }
    @Test fun aStepOpenedAgainRemembersTheValueOfThatVisit() {
        val st = Store(); val shields = SetupGuide.steps(phone).first { it.id == "shields" }
        st.session.enter(shields); st.session.choose(GuideSetting.SHIELDS, "STRICT")          // Next keeps Strict
        st.session.enter(shields); st.session.choose(GuideSetting.SHIELDS, "MAXIMUM"); st.session.restore(shields)
        assertEquals("STRICT", st.values[GuideSetting.SHIELDS])
    }
    @Test fun restoringAStepThatWasNeverOpenedOrChangesNothingIsHarmless() {
        val st = Store(GuideSetting.THEME to "DARK")
        assertTrue(st.session.restore(SetupGuide.steps(phone)[1]).isEmpty()); assertEquals("DARK", st.values[GuideSetting.THEME])
        val share = SetupGuide.steps(phone).first { it.id == "share" }; st.session.enter(share); assertTrue(st.session.restore(share).isEmpty())
    }
    @Test fun nextMovesOnAndKeepsBackAndSkipRestore() {
        assertEquals(GuideNav.Result(3, close = false, restore = false), GuideNav.move(8, 2, GuideNav.Move.NEXT))
        assertEquals(GuideNav.Result(3, close = false, restore = true), GuideNav.move(8, 2, GuideNav.Move.SKIP))
        assertEquals(GuideNav.Result(1, close = false, restore = true), GuideNav.move(8, 2, GuideNav.Move.BACK))
    }
    @Test fun backFromTheFirstStepNextFromTheLastAndSkipAllClose() {
        assertTrue(GuideNav.move(8, 0, GuideNav.Move.BACK).close); assertTrue(GuideNav.move(8, 7, GuideNav.Move.NEXT).close)
        for (i in 0..7) GuideNav.move(8, i, GuideNav.Move.SKIP_ALL).let { assertTrue(it.close); assertFalse("Skip all keeps what the user saw apply", it.restore); assertEquals(i, it.index) }
        for (i in 1..7) assertFalse(GuideNav.move(8, i, GuideNav.Move.BACK).close)
        for (i in 0..6) assertFalse(GuideNav.move(8, i, GuideNav.Move.NEXT).close)
    }
    @Test fun aFullRunOfNextVisitsEveryStepInOrderAndEnds() {
        val steps = SetupGuide.steps(desktop); var i = 0; val seen = ArrayList<String>()
        while (true) { seen += steps[i].id; val r = GuideNav.move(steps.size, i, GuideNav.Move.NEXT); if (r.close) break; i = r.index }
        assertEquals(steps.map { it.id }, seen)
    }

    // ---- progress and resume ----

    @Test fun progressCountsOnlyTheCountedSteps() {
        val s = SetupGuide.steps(phone)
        assertNull(SetupGuide.progress(s, 0)); assertEquals(1 to 6, SetupGuide.progress(s, 1)); assertEquals(6 to 6, SetupGuide.progress(s, 6)); assertNull(SetupGuide.progress(s, 7))
        assertNull(SetupGuide.progress(s, 99)); assertNull(SetupGuide.progress(s, -1))
        val again = SetupGuide.steps(phone, welcome = false)
        assertEquals(1 to 6, SetupGuide.progress(again, 0))
        assertEquals(3 to 5, SetupGuide.progress(SetupGuide.steps(narrowDesktop), 3))
        assertEquals("Step 2 of 6", GuideText.progress(2, 6)); assertEquals("Set up Mack, step 2 of 6", GuideText.pane(2, 6))
    }
    @Test fun resumeReturnsToTheSavedStep() {
        val s = SetupGuide.steps(phone)
        assertEquals(0, SetupGuide.resumeIndex(s, null)); assertEquals(4, SetupGuide.resumeIndex(s, "turbo")); assertEquals(7, SetupGuide.resumeIndex(s, "done"))
        assertEquals(0, SetupGuide.resumeIndex(s, "no-such-step"))
        assertEquals("a reopened guide has no welcome to return to", 0, SetupGuide.resumeIndex(SetupGuide.steps(phone, false), "welcome"))
    }
    @Test fun resumeAfterTheLayoutFlippedGoesToTheOtherLayoutStep() {
        assertEquals("tabs", SetupGuide.steps(desktop)[SetupGuide.resumeIndex(SetupGuide.steps(desktop), "bar")].id)
        assertEquals("bar", SetupGuide.steps(phone)[SetupGuide.resumeIndex(SetupGuide.steps(phone), "tabs")].id)
        val narrow = SetupGuide.steps(narrowDesktop)
        assertEquals("shields", narrow[SetupGuide.resumeIndex(narrow, "bar")].id); assertEquals("shields", narrow[SetupGuide.resumeIndex(narrow, "tabs")].id)
        // every other step keeps its place whatever the layout does
        for (id in listOf("look", "shields", "turbo", "share", "extras", "done")) for (e in everyEnv) assertEquals(id, SetupGuide.steps(e)[SetupGuide.resumeIndex(SetupGuide.steps(e), id)].id)
    }

    // ---- the launch rule ----

    @Test fun aNewInstallGetsTheWholeGuideOnAPlainLaunch() {
        assertEquals(GuideLaunch.Action.Guide(null, welcome = true), GuideLaunch.decide(v1 = false, v2 = false, savedStep = null, launchHasLink = false, guest = false))
    }
    @Test fun aLaunchThatCarriesALinkOpensTheLinkAndTheGuideWaits() {
        assertEquals(GuideLaunch.Action.None, GuideLaunch.decide(false, false, null, launchHasLink = true, guest = false))
        assertEquals(GuideLaunch.Action.None, GuideLaunch.decide(false, false, "turbo", launchHasLink = true, guest = false))
    }
    @Test fun whoFinishedTheOldTourNeverGetsTheWholeGuide() {
        assertEquals(GuideLaunch.Action.MarkUpgraded, GuideLaunch.decide(v1 = true, v2 = false, savedStep = null, launchHasLink = false, guest = false))
        assertEquals("the flag is written even when the launch carried a link", GuideLaunch.Action.MarkUpgraded, GuideLaunch.decide(true, false, null, true, false))
        assertEquals(GuideLaunch.Action.None, GuideLaunch.decide(true, true, null, false, false)); assertEquals(GuideLaunch.Action.None, GuideLaunch.decide(false, true, null, false, false))
    }
    @Test fun anInterruptedRunResumesAtItsStep() {
        assertEquals(GuideLaunch.Action.Guide("shields", welcome = true), GuideLaunch.decide(false, false, "shields", false, false))
        // reopened from Help by someone who is already set up, then the process was ended: back to the step, without the welcome
        assertEquals(GuideLaunch.Action.Guide("turbo", welcome = false), GuideLaunch.decide(false, true, "turbo", false, false))
        assertEquals(GuideLaunch.Action.Guide("look", welcome = false), GuideLaunch.decide(true, true, "look", false, false))
    }
    @Test fun guestGetsNothing() {
        for (v1 in listOf(true, false)) for (v2 in listOf(true, false)) for (s in listOf(null, "look")) for (l in listOf(true, false))
            assertEquals(GuideLaunch.Action.None, GuideLaunch.decide(v1, v2, s, l, guest = true))
    }

    // ---- New in this update ----

    @Test fun newInThisUpdateCard() {
        val items = listOf("a", "b")
        assertNull("a new install has the guide instead", WhatsNew.cardFor(0, 20600, v1Onboarded = false, v2Onboarded = false, items = items))
        assertEquals("the old tour's user is told once", items, WhatsNew.cardFor(0, 20600, true, false, items))
        assertEquals(items, WhatsNew.cardFor(20500, 20600, true, true, items)); assertEquals(items, WhatsNew.cardFor(20500, 20600, false, true, items))
        assertNull("the same version twice", WhatsNew.cardFor(20600, 20600, true, true, items)); assertNull(WhatsNew.cardFor(20700, 20600, true, true, items))
        assertNull("no items, no card", WhatsNew.cardFor(0, 20600, true, false, emptyList()))
    }
    @Test fun whatsNewItemsAreKeyedByVersion() {
        assertEquals(3, WhatsNewItems.since(0, 20600).size); assertTrue(WhatsNewItems.since(20600, 20600).isEmpty()); assertTrue(WhatsNewItems.since(0, 20599).isEmpty())
        assertEquals(WhatsNewItems.BY_VERSION.getValue(20600), WhatsNewItems.latest(20600)); assertEquals(WhatsNewItems.BY_VERSION.getValue(21000), WhatsNewItems.latest(99999)); assertTrue(WhatsNewItems.latest(100).isEmpty())
        WhatsNewItems.BY_VERSION.values.flatten().forEach { assertTrue(it, it.length <= 70 && it.endsWith(".") && !it.contains("!")) }
    }

    // ---- honesty ----

    @Test fun turboSentencesAreEachSettingsOwnMeasuredClaim() {
        val o = SetupGuide.turboOptions().associateBy { it.value }
        for (t in listOf(4, 0, 16)) assertEquals(TurboDownloads.view(t).speedup + ".", o.getValue(t.toString()).desc)
        assertEquals(GuideText.TURBO_SINGLE_DESC, o.getValue("1").desc); assertFalse("no number is claimed for one connection", o.getValue("1").desc!!.any { it.isDigit() })
    }
    @Test fun turboChartIsTheMeasuredSetRoundedAndNothingElse() {
        val c = SetupGuide.turboChart()
        assertEquals(listOf("1" to 210, "4" to 53, "0" to 27, "16" to 15), c.rows.map { it.value to it.seconds })
        assertEquals(TurboDownloads.CHOICES.map { it.second }, c.rows.map { it.label })
        assertEquals(mapOf(1 to 210.2, 4 to 53.3, 8 to 27.4, 16 to 14.7), TurboDownloads.MEASURED_SECONDS)
        assertEquals("Measured times: 1 connection 210 seconds, 4 connections 53 seconds, 8 connections 27 seconds, 16 connections 15 seconds", c.a11y)
        assertTrue(c.caption.contains("100 MiB") && c.caption.contains("500 KB/s per connection"))
    }
    @Test fun theSpeedUpClaimsAreTheMeasuredRatiosRoundedDown() {
        val base = TurboDownloads.MEASURED_SECONDS.getValue(1)
        for ((threads, n) in listOf(4 to 4, 0 to 8, 16 to 16)) {
            val ratio = Math.floor(base / TurboDownloads.MEASURED_SECONDS.getValue(n)).toInt()
            assertEquals("Up to $ratio\u00D7 faster on capped mirrors", TurboDownloads.view(threads).speedup)
        }
    }
    @Test fun screenSharingShowsTheRealHelperStateAndIsNeverCalledReady() {
        HelperState.entries.forEach { h ->
            val step = SetupGuide.steps(phone.copy(helper = h)).first { it.id == "share" }
            val line = step.blocks.filterIsInstance<GuideBlock.StateLine>().single().text
            assertEquals(SetupGuide.helperLine(h), line)
            val all = (listOf(step.title, step.body, line) + step.blocks.filterIsInstance<GuideBlock.Note>().map { it.text } + step.blocks.filterIsInstance<GuideBlock.Flow>().flatMap { it.steps }).joinToString(" ").lowercase()
            assertFalse(all, Regex("\\bready\\b|\\bworks\\b|guarantee").containsMatchIn(all))
            assertTrue("a live call is named as the real test", all.contains("the real test is a live call"))
        }
        assertEquals(3, HelperState.entries.map { SetupGuide.helperLine(it) }.toSet().size)
        assertTrue(SetupGuide.helperLine(HelperState.MISSING).contains("not installed")); assertTrue(SetupGuide.helperLine(HelperState.UNTRUSTED).contains("not trusted"))
        assertEquals(listOf(GuideText.SHARE_STEP1, GuideText.SHARE_STEP2, GuideText.SHARE_STEP3), SetupGuide.steps(phone).blocks<GuideBlock.Flow>().single().steps)
    }
    @Test fun theWelcomeNamesThreeThingsCreditsTheMakerAndClaimsNoYouTubeBlocking() {
        val w = SetupGuide.steps(phone).first()
        val b = w.blocks.filterIsInstance<GuideBlock.Bullets>().single().items
        assertEquals(listOf("share", "turbo", "shields"), b.map { it.tone })
        val notes = w.blocks.filterIsInstance<GuideBlock.Note>()
        assertEquals("Made by Mayank Sarathe.", notes.single { it.tone == GuideBlock.Tone.CREDIT }.text)
        assertEquals("No account needed. No Mack server. Usage counts are anonymous and optional.", notes.single { it.tone == GuideBlock.Tone.PROMISE }.text)
        val text = (listOf(w.title, w.body) + b.flatMap { listOf(it.title, it.body) }).joinToString(" ")
        assertFalse(text.contains("YouTube", ignoreCase = true)); assertTrue(text.contains("ads and trackers"))
        assertEquals("Blocks ads and trackers", GuideText.WELCOME_SHIELDS_TITLE)
    }
    @Test fun noStepInventsANumber() {
        // the only digits on screen are the measured Turbo figures, "16 connections", "1 min" and the step counter
        everyEnv.forEach { e -> SetupGuide.steps(e).filter { it.id != "turbo" }.forEach { st ->
            val text = (listOf(st.title, st.body) + st.blocks.flatMap { b -> when (b) {
                is GuideBlock.Note -> listOf(b.text); is GuideBlock.StateLine -> listOf(b.text); is GuideBlock.Flow -> b.steps; is GuideBlock.ActionRow -> listOf(b.title, b.before, b.button)
                is GuideBlock.Bullets -> b.items.flatMap { listOf(it.title, it.body) }; else -> emptyList() } }).joinToString(" ")
            assertEquals(st.id, if (st.id == "welcome") listOf("16") else emptyList<String>(), Regex("\\d+").findAll(text).map { it.value }.toList())
        } }
    }

    // ---- extras ----

    @Test fun defaultBrowserRowIsLeftOutWhenTheRoleIsHeldOrMissingAndImportStays() {
        fun rows(e: GuideEnv) = SetupGuide.steps(e).blocks<GuideBlock.ActionRow>().map { it.action }
        assertEquals(listOf(GuideAction.DEFAULT_BROWSER, GuideAction.IMPORT_BOOKMARKS), rows(phone.copy(roleAvailable = true, roleHeld = false)))
        assertEquals(listOf(GuideAction.IMPORT_BOOKMARKS), rows(phone.copy(roleAvailable = true, roleHeld = true)))
        assertEquals(listOf(GuideAction.IMPORT_BOOKMARKS), rows(phone.copy(roleAvailable = false, roleHeld = false)))
        assertEquals("a role that does not exist cannot be held", listOf(GuideAction.IMPORT_BOOKMARKS), rows(phone.copy(roleAvailable = false, roleHeld = true)))
    }
    @Test fun extrasTitleCountsTheRowsItShows() {
        fun extras(e: GuideEnv) = SetupGuide.steps(e).first { it.id == "extras" }
        assertEquals("Two optional extras", extras(phone.copy(roleAvailable = true)).title); assertEquals("One optional extra", extras(phone).title)
        assertEquals("Finish", extras(phone).primary); assertTrue(extras(phone).settings.isEmpty())
    }
    @Test fun importResultIsWordedFromTheRealCounts() {
        assertEquals("Imported 42 new bookmarks.", GuideText.importDone(42, 42)); assertEquals("Imported 1 new bookmark.", GuideText.importDone(1, 1))
        assertEquals("Imported 3 new bookmarks. 2 were already saved.", GuideText.importDone(3, 5)); assertEquals("Imported 0 new bookmarks. 1 was already saved.", GuideText.importDone(0, 1))
        assertEquals("Imported 2 new bookmarks. 1 was already saved. 3 were left out: Mack keeps 2000 bookmarks.", GuideText.importDone(2, 6, noRoom = 3))
        assertEquals("Imported 0 new bookmarks. 1 was left out: Mack keeps 2000 bookmarks.", GuideText.importDone(0, 1, noRoom = 1))
        assertEquals("Imported 2 new bookmarks.", GuideText.importDone(2, 1))
    }

    // ---- the finish screen ----

    @Test fun summaryReadsTheRealValuesAndSaysWhereToChangeEach() {
        val v = HashMap(SetupGuide.DEFAULTS)
        val rows = SetupGuide.summary(phone.copy(roleAvailable = true), { v.getValue(it) })
        assertEquals(listOf("Start Page", "Theme", "Address bar", "Shields", "Turbo", "Default browser"), rows.map { it.label })
        assertEquals(listOf("Classic", "System", "Split", "Standard", "Auto 8\u00D7", "Not set"), rows.map { it.value })
        assertTrue(rows.all { it.where.isNotBlank() })
        v[GuideSetting.START_PAGE] = "my"; v[GuideSetting.THEME] = "DARK"; v[GuideSetting.TAB_LAYOUT] = "SIDE_END"; v[GuideSetting.SHIELDS] = "MAXIMUM"; v[GuideSetting.TURBO] = "16"
        val d = SetupGuide.summary(desktop.copy(roleAvailable = true, roleHeld = true), { v.getValue(it) })
        assertEquals(listOf("Start Page", "Theme", "Tabs", "Shields", "Turbo", "Default browser"), d.map { it.label })
        assertEquals(listOf("Material Mack", "Dark", "Side panel, right", "Maximum", "16\u00D7", "Mack"), d.map { it.value })
        assertEquals("Side panel, left", SetupGuide.summary(desktop.copy(rtl = true), { v.getValue(it) })[2].value)
    }
    @Test fun summaryIsHonestAboutValuesTheGuideDoesNotOffer() {
        val v = HashMap(SetupGuide.DEFAULTS).apply { put(GuideSetting.SHIELDS, "OFF"); put(GuideSetting.TURBO, "garbage"); put(GuideSetting.TAB_LAYOUT, "TOP") }
        val rows = SetupGuide.summary(desktop, { v.getValue(it) }).associate { it.label to it.value }
        assertEquals("Off", rows["Shields"]); assertEquals("Auto 8\u00D7", rows["Turbo"]); assertEquals("Top strip", rows["Tabs"])
        assertFalse("no default-browser row where Android has no such role", "Default browser" in rows)
    }
    @Test fun theFinishScreenSaysHowToComeBackAndCreditsTheMakerOnce() {
        val done = SetupGuide.steps(desktop).last()
        assertEquals("done", done.id); assertEquals("Start browsing", done.primary)
        assertTrue(done.blocks.first() is GuideBlock.Switches)
        assertTrue(done.blocks[1] is GuideBlock.Summary)
        assertTrue(done.blocks.filterIsInstance<GuideBlock.Note>().any { it.text.contains("Menu, Help") })
        val link = done.blocks.filterIsInstance<GuideBlock.Link>().single()
        assertEquals("Mack is made by Mayank Sarathe." to GuideAction.ABOUT, link.text to link.action)
        // no list is promised that the Start Pages do not show
        assertFalse(done.blocks.filterIsInstance<GuideBlock.Note>().any { it.text.contains("Get started") })
    }

    @Test fun theFinishScreenOffersTheUsageSwitchAlwaysAndAPermissionOnlyWhileItIsNotGranted() {
        fun toggles(e: GuideEnv) = SetupGuide.steps(e).last().blocks.filterIsInstance<GuideBlock.Switches>().single().rows.map { it.toggle }
        val all = phone.copy(askLocation = true, askNotifications = true)
        assertEquals(listOf(GuideToggle.USAGE, GuideToggle.LOCATION, GuideToggle.NOTIFICATIONS), toggles(all))
        assertEquals(listOf(GuideToggle.USAGE), toggles(phone))
        assertEquals("all on: both are asked", listOf(GuideToggle.LOCATION, GuideToggle.NOTIFICATIONS), SetupGuide.permissionsWanted(all, emptySet()))
        assertEquals(listOf(GuideToggle.NOTIFICATIONS), SetupGuide.permissionsWanted(all, setOf(GuideToggle.LOCATION)))
        assertEquals("nothing to ask for", emptyList<GuideToggle>(), SetupGuide.permissionsWanted(phone, emptySet()))
    }

    // ---- copy rules ----

    @Test fun copyStaysInsideItsBudgetsInSentenceCaseWithNoExclamationMarks() {
        val steps = everyEnv.flatMap { SetupGuide.steps(it) }
        steps.forEach { assertTrue(it.title, it.title.length <= 34); assertTrue(it.primary, it.primary.length <= 24) }
        val options = steps.flatMap { it.blocks }.flatMap { when (it) { is GuideBlock.Cards -> it.options; is GuideBlock.Segments -> it.options; else -> emptyList() } }
        options.forEach { assertTrue(it.label, it.label.length <= 14) }
        val buttons = listOf(GuideText.BACK, GuideText.SKIP, GuideText.NEXT, GuideText.SKIP_ALL, GuideText.WELCOME_SKIP, GuideText.WELCOME_GO, GuideText.EXTRAS_FINISH, GuideText.DONE_GO, GuideText.DEFAULT_BUTTON,
            GuideText.IMPORT_BUTTON, GuideText.IMPORT_AGAIN, GuideText.SHIELDS_SHOW, GuideText.SHIELDS_HIDE, GuideText.NEW_SHOW, GuideText.NEW_LATER, GuideText.DONE_ABOUT)
        buttons.forEach { assertTrue(it, it.length <= 24) }
        val everything = steps.flatMap { st -> listOf(st.title, st.body, st.primary) + st.blocks.flatMap { b -> when (b) {
            is GuideBlock.Note -> listOf(b.text); is GuideBlock.StateLine -> listOf(b.text); is GuideBlock.Flow -> b.steps; is GuideBlock.ActionRow -> listOf(b.title, b.before, b.button)
            is GuideBlock.Bullets -> b.items.flatMap { listOf(it.title, it.body) }; is GuideBlock.Cards -> b.options.flatMap { listOfNotNull(it.label, it.sub, it.desc) }
            is GuideBlock.Segments -> b.options.flatMap { listOfNotNull(it.label, it.sub, it.desc) } + listOfNotNull(b.caption, b.fallbackDesc); is GuideBlock.Table -> b.rows.flatMap { listOf(it.label) + it.cells.values }
            is GuideBlock.Bars -> listOf(b.caption, b.a11y); is GuideBlock.Peek -> listOf(b.show, b.hide, b.picture, b.live); is GuideBlock.Link -> listOf(b.text, b.label); is GuideBlock.Switches -> b.rows.flatMap { listOf(it.title, it.line) }; GuideBlock.Summary -> emptyList() } } } + buttons +
            listOf(GuideText.DEFAULT_YES, GuideText.DEFAULT_NO, GuideText.IMPORT_UNREADABLE, GuideText.IMPORT_EMPTY, GuideText.NEW_TITLE, GuideText.HELP_GUIDE, GuideText.HELP_GUIDE_SUB, GuideText.SKIP_ALL_A11Y, GuideText.SKIP_A11Y)
        everything.toSet().forEach { t ->
            assertFalse(t, t.contains('!')); assertTrue(t, t.isNotBlank())
            assertFalse("all capitals: $t", t.any { it.isLetter() } && t.length > 3 && t == t.uppercase())
            assertTrue("starts with a capital or a digit: $t", t.first().isUpperCase() || t.first().isDigit())
        }
    }
    @Test fun aDescriptionExistsForEverySegmentSoTheLineUnderTheControlIsNeverEmpty() {
        everyEnv.flatMap { SetupGuide.steps(it) }.flatMap { it.blocks }.filterIsInstance<GuideBlock.Segments>().forEach { s -> s.options.forEach { assertFalse(it.label, it.desc.isNullOrBlank()) } }
        SetupGuide.steps(phone).flatMap { it.blocks }.filterIsInstance<GuideBlock.Cards>().first { it.setting == GuideSetting.ADDRESS_BAR }.options.forEach { assertFalse(it.desc.isNullOrBlank()) }
    }
}
