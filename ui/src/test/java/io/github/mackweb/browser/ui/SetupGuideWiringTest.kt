package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.GuideBlock
import io.github.mackweb.browser.engine.GuideEnv
import io.github.mackweb.browser.engine.GuideSetting
import io.github.mackweb.browser.engine.GuideText
import io.github.mackweb.browser.engine.SetupGuide
import io.github.mackweb.browser.shields.ShieldsMode
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The setup guide's wiring, read from the source: what a JVM cannot run (views, the activity, the role request) is held here by its text. */
class SetupGuideWiringTest {
    private fun ui(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private fun engine(name: String) = File("../engine/src/main/java/io/github/mackweb/browser/engine/$name").readText()
    private val overlay = ui("OverlayHost.kt")
    private val view = ui("SetupGuideView.kt")
    private val browser = ui("BrowserView.kt")
    private val activity = File("../app/src/main/java/io/github/mackweb/browser/MainActivity.kt").readText()
    /** The code without its comments, so a sentence in a comment is never mistaken for a string on screen. */
    private fun code(src: String) = src.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").lines().joinToString("\n") { it.substringBefore(" // ").let { l -> if (l.trimStart().startsWith("//")) "" else l } }
    /** Every string literal of the code. An annotation's text is for the compiler, not the screen, so it is left out. */
    private fun literals(src: String) = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(code(src).replace(Regex("@Deprecated\\(\"[^\"]*\"\\)"), "")).map { it.groupValues[1] }.toList()

    // ---- preference keys and the upgrade rule ----

    @Test fun prefKeys() {
        assertEquals("onboarded_v1", PrefKeys.ONBOARDED); assertEquals("onboarded_v2", PrefKeys.ONBOARDED_V2)
        assertEquals("setup_step", PrefKeys.SETUP_STEP); assertEquals("whats_new_seen", PrefKeys.WHATS_NEW_SEEN)
    }
    @Test fun theOldFlagIsOnlyReadNeverWritten() {
        File("src/main/java").walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            assertFalse(f.name, Regex("put\\w+\\(PrefKeys\\.ONBOARDED\\s*,").containsMatchIn(f.readText()))
        }
        assertTrue(overlay.contains("prefs.getBoolean(PrefKeys.ONBOARDED, false)"))
    }
    @Test fun launchAsksTheEngineRuleWithBothFlagsTheSavedStepAndTheLink() {
        val launch = overlay.substringAfter("fun launch(launchHasLink: Boolean) {").substringBefore("\n    }")
        assertTrue(launch.contains("val v1 = prefs.getBoolean(PrefKeys.ONBOARDED, false); val v2 = prefs.getBoolean(PrefKeys.ONBOARDED_V2, false)"))
        assertTrue(launch.contains("GuideLaunch.decide(v1, v2, prefs.getString(PrefKeys.SETUP_STEP, null), launchHasLink, session.profiles.isGuest)"))
        assertTrue(launch.contains("is GuideLaunch.Action.Guide -> guide.open(a.welcome, a.resumeId)"))
        // whoever finished the old tour: the flag, silently, and the card; the guide is not opened on this branch
        assertTrue(launch.contains("GuideLaunch.Action.MarkUpgraded -> prefs.edit { putBoolean(PrefKeys.ONBOARDED_V2, true) }"))
        assertTrue(launch.contains("offerWhatsNew()"))
        assertEquals("the guide opens by itself from one place only", 1, Regex("guide\\.open\\(a\\.welcome").findAll(overlay).count())
    }
    @Test fun startOpensThePageFirstAndReadsTheLaunchIntentBeforeTheGuide() {
        val start = browser.substringAfter("fun start(launchIntent: Intent?, launch: LaunchAction? = null) {").substringBefore("\n    }")
        assertTrue(start.indexOf("c.profileSession.start { handleIntent(launchIntent) }") in 0 until start.indexOf("overlays.launch("))
        assertTrue(start.contains("launchIntent?.takeIf { it.action == Intent.ACTION_VIEW }?.dataString"))
        assertTrue("posted, so the first page is never waited for", start.contains("ui.postDelayed({ overlays.launch(launchHasLink = link) }, 700)"))
        assertFalse(browser.contains("onboarding")); assertFalse(overlay.contains("onboarding")); assertFalse(File("src/main/java/io/github/mackweb/browser/ui/Onboarding.kt").exists())
    }
    @Test fun everyWayOutMarksTheGuideSeenAndClearsTheSavedStep() {
        assertTrue(overlay.contains("private fun markGuideSeen() = prefs.edit { putBoolean(PrefKeys.ONBOARDED_V2, true); putInt(PrefKeys.WHATS_NEW_SEEN, versionCode()) }"))
        assertTrue(overlay.contains("override fun reachedEnd() = markGuideSeen()")); assertTrue(overlay.contains("override fun closed() { markGuideSeen();"))
        val close = view.substringAfter("private fun close() {").substringBefore("\n    }")
        assertTrue(close.contains("host.savedStep = null; host.closed()")); assertTrue(close.contains("host.reserve(0); host.blockBrowser(false)"))
        assertTrue(view.contains("host.savedStep = step.id")); assertTrue(view.contains("if (step.id == SetupGuide.DONE) host.reachedEnd()"))
        assertTrue(overlay.contains("if (v == null) remove(PrefKeys.SETUP_STEP) else putString(PrefKeys.SETUP_STEP, v)"))
    }

    // ---- real settings only ----

    @Test fun everyGuideSettingIsReadFromAndWrittenToARealStore() {
        val read = overlay.substringAfter("override fun read(setting: GuideSetting): String = when (setting) {").substringBefore("\n        }")
        val write = overlay.substringAfter("override fun write(setting: GuideSetting, value: String) {").substringBefore("settings.refresh()")
        GuideSetting.entries.forEach { s -> assertTrue("read ${s.name}", read.contains("GuideSetting.${s.name} ->")); assertTrue("write ${s.name}", write.contains("GuideSetting.${s.name} ->")) }
        assertTrue(read.contains("layoutPrefs.materialYou") && read.contains("theme.choice.name") && read.contains("layoutPrefs.tabLayout.name") && read.contains("layoutPrefs.addressBar.name") && read.contains("shields.sites.defaultMode.name") && read.contains("downloadPrefs.threads"))
        assertTrue(write.contains("layoutPrefs.materialYou = value == SetupGuide.START_MY") && write.contains("theme.setChoice(it)") && write.contains("shields.sites.defaultMode = ShieldsMode.parse(value)") && write.contains("downloadPrefs.threads ="))
        // the two layout choices re-lay the chrome at once, as Settings does
        assertTrue(write.contains("layoutPrefs.tabLayout = io.github.mackweb.browser.engine.TabBarPosition.parse(value); shell.applyLayout()"))
        assertTrue(write.contains("layoutPrefs.addressBar = io.github.mackweb.browser.engine.AddressBarPosition.parse(value); shell.applyLayout()"))
        assertTrue("an open Settings page and the Start Pages follow", overlay.contains("settings.refresh(); pushStartPages()"))
    }
    @Test fun theLevelsAndThemesTheGuideOffersAreTheRealEnums() {
        val steps = SetupGuide.steps(GuideEnv(touchChrome = true, sideTabs = false))
        val segs = steps.flatMap { it.blocks }.filterIsInstance<GuideBlock.Segments>()
        segs.first { it.setting == GuideSetting.SHIELDS }.options.forEach { o -> val m = ShieldsMode.valueOf(o.value); assertNotEquals(ShieldsMode.OFF, m); assertEquals(m.label, o.label) }
        segs.first { it.setting == GuideSetting.THEME }.options.forEach { o -> assertEquals(ThemeChoice.valueOf(o.value).label, o.label) }
        assertEquals(ThemeChoice.entries.map { it.name }, segs.first { it.setting == GuideSetting.THEME }.options.map { it.value })
        assertEquals(ShieldsMode.STANDARD, ShieldsMode.parse(SetupGuide.DEFAULTS[GuideSetting.SHIELDS]))
    }
    @Test fun tabsAreOfferedOnlyWhereTheLayoutPolicyGivesASidePanelAndTheHelperStateIsRealAndFresh() {
        val env = overlay.substringAfter("override fun env(): GuideEnv {").substringBefore("\n        }")
        assertTrue(env.contains("SetupGuide.sideTabsAvailable(!touch, windowWidthDp())")); assertTrue(env.contains("val touch = touchProbe()"))
        assertTrue(env.contains("if (layoutPrefs.tabLayout.isSide) layoutPrefs.tabLayout else layoutPrefs.tabLayoutLastSide"))
        assertTrue(env.contains("HelperState.of(io.github.mackweb.browser.screenshare.MackDexPresence.isMackDexInstalled(context), io.github.mackweb.browser.screenshare.MackDexPresence.isMackDexTrusted(context))"))
        assertTrue(env.contains("host.browserRole()"))
        assertTrue(browser.contains("overlays.windowWidthDp = { (width / resources.displayMetrics.density).toInt() }"))
    }
    @Test fun theGuideShowsWhatIsSetNowNotItsOwnMemory() {
        assertTrue(view.contains("val sel = options.indexOfFirst { it.value == host.read(setting) }"))
        assertTrue(view.contains("SetupGuide.summary(env, host::read)"))
        assertTrue(view.contains("private fun choose(setting: GuideSetting, value: String) { if (session.choose(setting, value)) refresh() }"))
        assertTrue("a reopened guide starts a new session over the live stores", view.contains("session = GuideSession(host::read, host::write)"))
        assertTrue(view.contains("if (r.restore) session.restore(leaving)")); assertTrue(view.contains("index = r.index; session.enter(step)"))
    }

    // ---- beside the live browser ----

    @Test fun inTheDesktopLayoutTheGuideIsA420DpPanelAndTheBrowserKeepsTheRest() {
        assertTrue(view.contains("sideForm = SetupGuide.sidePanelForm(env.touchChrome, widthDp())")); assertTrue(view.contains("val panelW = dp(SetupGuide.PANEL_WIDTH_DP)"))
        assertTrue(view.contains("FrameLayout.LayoutParams(panelW + insetEnd, MATCH, Gravity.END)")); assertTrue(view.contains("host.reserve(if (sideForm) panelW else 0)"))
        assertTrue(browser.contains("overlays.reserveForGuide = { setGuideReserve(it) }"))
        assertTrue(browser.contains("super.setPadding(left + (if (rtl) guideReserve else 0), top, right + (if (rtl) 0 else guideReserve), bottom)"))
        // the phone-or-desktop decision still reads the whole window, so reserving the panel's width cannot flip the layout under the guide
        assertTrue(ui("LayoutResolver.kt").contains("val w = v.width / d"))
        assertTrue(browser.contains("overlays.guide.layoutChanged()"))
    }
    @Test fun theGuideLivesAboveTheWholeChromeAndFollowsThemeAndWindow() {
        assertTrue(overlay.contains("addView(guide.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))"))
        assertTrue(browser.contains("val top = overlays.topLayer")); assertTrue(browser.contains("p.addView(top,"))
        assertTrue(overlay.contains("guide.restyle(k); whatsNew.restyle(k)"))
        assertTrue(view.contains("fun restyle(k: Kit) { kit = k; if (isOpen) root.post { if (isOpen) { applyForm(); render(0, focusTitle = false) } } }"))
        assertTrue(view.contains("override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); if (isOpen) post { layoutChanged() } }"))
        assertTrue("the place is kept by step id across a rotation", view.contains("if (id != null) index = SetupGuide.resumeIndex(steps, id)"))
        assertFalse("the guide is not one of the page-area overlays any more", overlay.substringAfter("val views: List<Pair<View, FrameLayout.LayoutParams>>").substringBefore("private fun full()").contains("guide"))
    }
    @Test fun thumbnailsAreDrawnFromTheThemeNotBundledPictures() {
        val art = ui("GuideArt.kt")
        assertTrue(art.contains("class GuideArt(private val kind: Kind, private val kit: Kit, private val rtl: Boolean) : Drawable()"))
        assertFalse(art.contains("R.drawable") || art.contains("Bitmap") || art.contains("setImageResource"))
        for (c in listOf("kit.canvas", "kit.surfaceChrome", "kit.surfacePill", "kit.accent", "kit.accentSoft", "kit.line")) assertTrue(c, art.contains(c))
        assertTrue("mirrored in a right-to-left layout", art.contains("if (rtl) c.scale(-1f, 1f, b.width() / 2f, 0f)"))
        for (k in listOf("START_CLASSIC", "START_MY", "TABS_TOP", "TABS_SIDE_START", "TABS_SIDE_END", "BAR_SPLIT", "BAR_BOTTOM", "BAR_TOP", "SHIELD")) assertTrue(k, Regex("Kind\\.$k ->").containsMatchIn(art))
        assertTrue(view.contains("GuideArt(kind, kit, rtl)"))
    }

    // ---- Back, keys, focus ----

    @Test fun androidBackIsTheGuidesBackAndWritesNoFlagItself() {
        val closeTop = overlay.substringAfter("fun closeTop(): Boolean {").substringBefore("\n    }")
        assertTrue(closeTop.trimStart().startsWith("if (guide.isOpen) { guide.back(); return true }")); assertFalse(closeTop.contains("prefs.edit"))
        assertTrue(closeTop.contains("if (whatsNew.isOpen) { whatsNew.dismiss(); return true }"))
        val back = browser.substringAfter("fun handleBack(): Boolean {").substringBefore("\n    }")
        assertTrue(back.trimStart().startsWith("if (overlays.guide.isOpen) return overlays.closeTop()"))
        assertTrue(view.contains("fun back() { if (peekOpen) { setPeek(false); render(0, focusTitle = false) } else go(GuideNav.Move.BACK) }"))
    }
    @Test fun theKeyboardBelongsToTheGuideWhileItIsOpen() {
        val key = browser.substringAfter("fun handleKey(event: KeyEvent): Boolean {").substringBefore("return when (ShortcutMap")
        assertTrue(key.contains("if (overlays.guide.isOpen) return overlays.guide.onKey(event)"))
        val onKey = view.substringAfter("fun onKey(event: KeyEvent): Boolean {").substringBefore("\n    }")
        assertTrue(onKey.contains("KeyEvent.KEYCODE_ESCAPE -> { if (peekOpen) back() else skipAll(); true }"))
        assertTrue(onKey.contains("KeyEvent.KEYCODE_DPAD_LEFT && event.isAltPressed -> { back(); true }"))
        assertTrue(onKey.contains("root.findFocus()?.isClickable != true -> { primary(); true }")); assertTrue(onKey.contains("else -> false"))
        // arrows select inside a group, Tab stops once per group, and Skip all comes last
        assertTrue(view.contains("KeyEvent.KEYCODE_DPAD_RIGHT -> if (stacked) 0 else if (rtl) -1 else 1")); assertTrue(view.contains("c.isFocusable = on || (sel < 0 && i == 0)"))
        assertTrue(view.contains("main.nextFocusForwardId = skipAllId")); assertTrue(view.contains("nextFocusForwardId = titleId"))
        // the browser beside the guide takes no focus and is hidden from the screen reader
        assertTrue(browser.contains("descendantFocusability = if (on) FOCUS_BLOCK_DESCENDANTS else FOCUS_BEFORE_DESCENDANTS"))
        assertTrue(browser.contains("View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO"))
        assertTrue(view.contains("root.visibility = View.VISIBLE; root.isClickable = true"))
    }
    @Test fun closingAsksNoQuestion() {
        assertFalse(view.contains("StyledDialog") || view.contains("AlertDialog"))
        assertTrue(view.contains("fun skipAll() = go(GuideNav.Move.SKIP_ALL)"))
        assertTrue(view.contains("step.id == SetupGuide.WELCOME -> footer.addView(textButton(t(GuideText.WELCOME_SKIP), kit.ink, null, \"skipAll\") { skipAll() })"))
    }

    // ---- TalkBack, touch targets, motion, direction ----

    @Test fun accessibilityOfTheGuide() {
        assertTrue(view.contains("isAccessibilityHeading = true; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE"))
        assertTrue(view.contains("panel.accessibilityPaneTitle = progress?.let { t(GuideText.pane(it.first, it.second)) } ?: t(GuideText.DIALOG)"))
        assertTrue(view.contains("c.stateDescription = \"\${if (on) t(GuideText.SELECTED) else t(GuideText.NOT_SELECTED)}, \${t(GuideText.position(i + 1, cells.size))}\""))
        assertTrue(view.contains("c.contentDescription = listOfNotNull(\"\${t(setting.a11y)}: \${t(o.label)}\", o.sub?.let(::t)).joinToString(\". \")"))
        assertTrue(view.contains("info.className = \"android.widget.RadioButton\"; info.isCheckable = true; info.isChecked = v.isSelected"))
        assertTrue(view.contains("title.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)"))
        assertTrue("the line that changes with a choice is announced", Regex("accessibilityLiveRegion = View\\.ACCESSIBILITY_LIVE_REGION_POLITE").findAll(view).count() >= 5)
        assertTrue("the chart is one sentence", view.contains("isScreenReaderFocusable = true; contentDescription = \"\${t(b.a11y)}. \${t(b.caption)}\""))
        assertTrue(view.contains("row.contentDescription = \"\${t(r.label)}: \${t(cell)}\""))
        assertTrue(view.contains("contentDescription = context.getString(R.string.guide_summary_a11y, t(r.label), t(r.value), t(r.where))"))
        assertEquals("%1\$s: %2\$s. Change it in %3\$s.", StringResources.en("guide_summary_a11y"))
    }
    @Test fun touchTargetsAre48DpAndNothingHasAFixedHeightThatLargeTextCouldOverflow() {
        assertEquals(3, Regex("minHeight = dp\\(48\\)|minimumHeight = dp\\(48\\)").findAll(view.substringAfter("private fun textButton").substringBefore("private val asButton")).count())
        assertTrue(view.contains("minimumHeight = dp(48) }")) // the segmented track
        assertTrue(view.contains("gravity = Gravity.CENTER; minHeight = dp(48); maxLines = 2"))
        assertTrue(view.contains("class FlowRow(context: Context) : ViewGroup(context)")); assertTrue(view.contains("private val footer = FlowRow(context)"))
        assertTrue(view.contains("private val bigText get() = context.resources.configuration.fontScale >= 1.5f"))
        assertTrue("the middle scrolls, the buttons stay", view.contains("panel.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))"))
        assertFalse("text sizes are sp (Kit.text), never pixels", view.contains("COMPLEX_UNIT_PX") || view.contains("COMPLEX_UNIT_DIP"))
    }
    @Test fun reducedMotionAndStartEndOnly() {
        assertTrue(view.contains("if (dir != 0 && ValueAnimator.areAnimatorsEnabled())"))
        assertTrue(ui("WhatsNewCard.kt").contains("if (android.animation.ValueAnimator.areAnimatorsEnabled())"))
        val c = code(view).substringBefore("class FlowRow") // FlowRow lays out by hand and mirrors itself
        for (bad in listOf("Gravity.LEFT", "Gravity.RIGHT", "leftMargin", "rightMargin", "setPadding(dp(20), 0, 0")) assertFalse(bad, c.contains(bad))
        assertTrue(c.contains("setPaddingRelative(") && c.contains("marginEnd") && c.contains("Gravity.END"))
        assertTrue(view.contains("val rtl = layoutDirection == LAYOUT_DIRECTION_RTL"))
        assertFalse("nothing loops", view.contains("repeatCount") || view.contains("INFINITE"))
    }

    // ---- honesty: the logo, the words, the network ----

    @Test fun theExactLogoNeverALetter() {
        assertTrue(view.contains("if (kit.dark) setImageResource(R.drawable.brand_logo_clear)")); assertTrue(view.contains("setImageResource(R.drawable.brand_logo); setBackgroundColor(Color.WHITE)"))
        assertFalse(view.contains("letterBadge") || view.contains("kit.avatar"))
        assertTrue(File("src/main/res/drawable-nodpi/brand_logo_clear.webp").exists() && File("src/main/res/drawable-nodpi/brand_logo.png").exists())
        assertTrue(view.contains("if (step.id == SetupGuide.WELCOME) column.addView(logo()"))
    }
    @Test fun theViewsHoldNoSentenceOfTheirOwn() {
        for (name in listOf("SetupGuideView.kt", "WhatsNewCard.kt", "GuideArt.kt")) literals(ui(name)).forEach { raw ->
            val lit = raw.replace(Regex("\\$\\{[^}]*\\}|\\$[A-Za-z_]+"), "")
            assertFalse("$name holds its own words: \"$raw\"", Regex("[A-Za-z]{3,}\\s+[A-Za-z]{2,}").containsMatchIn(lit))
        }
        assertTrue(view.contains("GuideText.")); assertTrue(ui("WhatsNewCard.kt").contains("GuideText.NEW_TITLE"))
    }
    @Test fun nothingIsFetchedOrSent() {
        val files = listOf(view, ui("WhatsNewCard.kt"), ui("GuideArt.kt"), engine("SetupGuide.kt"), engine("GuideText.kt"))
        for (bad in listOf("HttpURLConnection", "URL(", "http://", "https://", "Socket", "openConnection", "WebView", "loadUrl", "Intent(")) files.forEach { assertFalse(bad, it.contains(bad)) }
    }

    // ---- extras ----

    @Test fun theDefaultBrowserQuestionIsAndroidsOwnAskedOnlyFromATap() {
        val req = activity.substringAfter("override fun requestBrowserRole(done: (Boolean) -> Unit) {").substringBefore("\n    }")
        assertTrue(req.indexOf("isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER)") in 0 until req.indexOf("createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER)"))
        assertTrue(req.contains("if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)) { done(true); return }"))
        assertTrue("refused at once by Android: its Default apps screen is what is left", req.contains("android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS"))
        assertTrue(activity.contains("override fun browserRole(): Pair<Boolean, Boolean>"))
        // the only callers: the guide's button, the Settings button and OverlayHost (the menus and the daily question's button)
        assertEquals(1, Regex("host\\.requestBrowserRole").findAll(view).count())
        assertTrue(view.contains("GuideAction.DEFAULT_BROWSER -> { askedDefault = true; host.requestBrowserRole {"))
        assertTrue(view.contains("\"act:\${b.action.name}\") { act(b.action) }"))
        val settings = ui("SettingsPage.kt")
        assertEquals(1, Regex("host\\.requestBrowserRole").findAll(settings).count())
        assertTrue(settings.contains("kit.smallButton(context.said(GuideText.DEFAULT_BUTTON)) { host.requestBrowserRole { refresh() } }"))
        assertTrue("hidden where Android has no such role", settings.contains("host.browserRole().takeIf { it.first }?.let"))
        for (f in listOf(browser, ui("BrowserComponent.kt"), ui("MainMenu.kt"), ui("NewTabController.kt"), ui("WhatsNewCard.kt"))) assertFalse(f.contains("requestBrowserRole"))
    }
    @Test fun bookmarkImportIsOneSharedImplementation() {
        val imp = ui("BookmarkImporter.kt")
        assertTrue(imp.contains("class BookmarkImporter(")); assertTrue(imp.contains("val buf = ByteArray(8_000_000)"))
        assertTrue(imp.contains("val added = store().importBookmarks(marks) { noRoom = it }; Result.Done(added, marks.size, noRoom)"))
        val panels = ui("SidebarPanels.kt")
        assertTrue(panels.contains("BookmarkImporter(context, env.host, env.ui) { store }.pick { r ->")); assertFalse(panels.contains("BookmarkIO.parse"))
        assertTrue(panels.contains("env.toast(context.getString(R.string.file_unreadable))") && panels.contains("env.toast(context.getString(R.string.no_bookmarks_in_file))"))
        assertEquals(StringResources.en("file_unreadable"), GuideText.IMPORT_UNREADABLE); assertEquals(StringResources.en("no_bookmarks_in_file"), GuideText.IMPORT_EMPTY)
        assertTrue(overlay.contains("override fun importBookmarks(done: (BookmarkImporter.Result) -> Unit) = importer.pick {"))
        assertTrue(view.contains("is BookmarkImporter.Result.Done -> context.importDone(r.added, r.total, r.noRoom)"))
        assertTrue("a closed picker leaves the row as it was", view.contains("BookmarkImporter.Result.Cancelled -> importResult"))
    }

    // ---- ways back in ----

    @Test fun helpInTheMenuAndOnThePhoneSheet() {
        val menu = ui("MainMenu.kt")
        val help = menu.substringAfter("fun showHelp() {").substringBefore("\n    }")
        assertTrue(help.contains("entry(\"play\", context.said(GuideText.HELP_GUIDE), context.said(GuideText.HELP_GUIDE_SUB)) { overlays.openGuide() }"))
        assertTrue(help.contains("{ showShortcuts() }")); assertTrue(help.contains("{ overlays.showWhatsNew() }"))
        assertTrue(menu.contains("m.pinned(\"help\", context.getString(R.string.help_shortcuts)) { showHelp() }")); assertEquals("Help & shortcuts", StringResources.en("help_shortcuts")); assertTrue(menu.contains("fun showShortcuts() {"))
        val sheet = ui("MobileMenuSheet.kt")
        assertTrue(sheet.contains("var openHelp: (() -> Unit)? = null")); assertTrue(sheet.contains("wideRow(d, \"help\", context.said(io.github.mackweb.browser.engine.GuideText.HELP_PHONE_ROW), help)")); assertTrue(sheet.contains("setOnClickListener { d.dismiss(); action() }")); assertTrue(sheet.contains("minimumHeight = dp(48)"))
        assertTrue(browser.contains("mobileMenu.openHelp = { menu.showHelp() }"))
        assertEquals("Setup guide", GuideText.HELP_GUIDE)
    }
    @Test fun settingsAboutStartsWithTheSetupGuideAndTheSearchFindsIt() {
        val about = ui("SettingsPage.kt").substringAfter("Section.ABOUT -> listOfNotNull(").substringBefore("Entry(\"version\")")
        assertTrue(about.trimStart().startsWith("Entry(\"setup guide tour welcome"))
        assertTrue(about.contains("context.said(GuideText.HELP_GUIDE), context.said(GuideText.HELP_GUIDE_SUB), chevron()) { host.openSetupGuide() }"))
        assertTrue(overlay.contains("override fun openSetupGuide() = openGuide()"))
        assertTrue(overlay.contains("fun openGuide() { whatsNew.dismiss(); shell.hideTransients(); taskManager.close(); guide.open(welcome = false) }"))
    }
    @Test fun bothStartPagesOpenTheGuideAndGetTheirStateFields() {
        val bridge = ui("MaterialYouBridge.kt")
        assertTrue(bridge.contains("message == \"page:tour\" -> startTour()")); assertTrue(bridge.contains("message == \"news:open\" -> openNews()"))
        assertTrue(bridge.indexOf("message == \"news:open\"") < bridge.indexOf("message.startsWith(\"page:\")"))
        val comp = ui("BrowserComponent.kt")
        assertTrue(comp.contains("startChips, { overlays.openGuide() }, { overlays.showWhatsNew() })"))
        assertTrue(comp.contains("newTab.tourAvailable = { true }")); assertTrue(comp.contains("newTab.whatsNew = { overlays.whatsNewState() }")); assertTrue(comp.contains("overlays.pushStartPages = { newTab.pushAll(model.tabs) }"))
        assertTrue(ui("NewTabController.kt").contains("whatsNew()?.let { o.put(\"whatsNew\", it) }"))
        // Classic: a row in its Customize drawer, sent through the same handler every data-page button uses
        val home = File("src/main/res/raw/home.html").readText()
        assertTrue(home.contains("id=\"cz-guide\" data-page=\"page:tour\"><div class=\"t\"><b>Setup guide</b>"))
        assertTrue(home.contains("document.querySelectorAll('#drawer [data-page],"))
        assertTrue(home.indexOf("id=\"cz-guide\"") in home.indexOf("id=\"drawer\"")..home.length)
    }
    @Test fun myStatePassesWhatsNewOnlyWhenTheBrowserHasNotes() {
        fun my(newtab: JSONObject) = MyState.build(newtab, emptyList(), "g", { null }, "missing")
        assertFalse(my(JSONObject()).has("whatsNew"))
        assertTrue(my(JSONObject().put("whatsNew", true)).getBoolean("whatsNew")); assertFalse(my(JSONObject().put("whatsNew", false)).getBoolean("whatsNew"))
        assertTrue(my(JSONObject().put("tour", true)).getBoolean("tour"))
    }
    @Test fun theNewInThisUpdateCardIsShownOnceOnAStartPageAndNeverOverTheGuide() {
        val offer = overlay.substringAfter("fun offerWhatsNew() {").substringBefore("\n    }")
        assertTrue(offer.contains("if (guide.isOpen || whatsNew.isOpen || session.profiles.isGuest || !onStartPage) return"))
        assertTrue(offer.contains("it.url == io.github.mackweb.browser.engine.UrlPolicy.BLANK && !it.isPrivate"))
        assertTrue(overlay.contains("WhatsNew.cardFor(seen, current, prefs.getBoolean(PrefKeys.ONBOARDED, false), prefs.getBoolean(PrefKeys.ONBOARDED_V2, false), WhatsNewItems.since(seen, current))"))
        assertTrue("any dismissal marks the version seen", overlay.contains("onDismissed = { prefs.edit { putInt(PrefKeys.WHATS_NEW_SEEN, versionCode()) }; pushStartPages() }"))
        assertTrue(overlay.contains("onShowMe = { openGuide() }"))
        val card = ui("WhatsNewCard.kt")
        assertTrue(card.contains("button(context.said(GuideText.NEW_LATER), false) { dismiss() }")); assertTrue(card.contains("button(context.said(GuideText.NEW_SHOW), true) { dismiss(); onShowMe() }"))
        assertTrue(card.contains("contentDescription = context.said(GuideText.NEW_CLOSE)")); assertTrue(card.contains("LinearLayout.LayoutParams(dp(48), dp(48))"))
        assertTrue(browser.contains("if (tab.url == UrlPolicy.BLANK) post { overlays.offerWhatsNew() }"))
    }
    @Test fun showMeTheShieldMarksTheRealButtonOrFallsBackToThePicture() {
        assertTrue(browser.contains("overlays.peekShield = { markShield(it) }"))
        assertTrue(browser.contains("if (!on || appliedMode != ChromeMode.DESKTOP || !b.isShown || \"shield\" in toolbar.hiddenSlots) { b.foreground = null; return false }"))
        assertTrue(view.contains("peekOpen = on; peekLive = host.peekShield(on && sideForm) && on"))
        assertTrue(view.contains("if (!peekLive) col.addView(ArtView(context, GuideArt(GuideArt.Kind.SHIELD, kit, rtl)"))
        assertTrue("leaving the step or the guide takes the ring off", view.contains("if (r.restore) session.restore(leaving)\n        setPeek(false)"))
    }
}
