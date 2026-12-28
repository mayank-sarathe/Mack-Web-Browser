package io.github.mackweb.browser.engine

/** The real settings the setup guide can change. Each one is read from and written to the store Settings itself uses. */
enum class GuideSetting(val a11y: String) {
    START_PAGE("Start Page"), THEME("Theme"), TAB_LAYOUT("Tab layout"), ADDRESS_BAR("Address bar position"), SHIELDS("Shields level"), TURBO("Turbo speed")
}

/** One value of a [GuideSetting]: [value] is what is saved, [desc] the sentence shown under the control while it is selected. */
data class GuideOption(val value: String, val label: String, val sub: String? = null, val desc: String? = null)

/** A switch on the finish screen: the usage counts, or an Android permission asked for when the guide is finished. */
enum class GuideToggle { USAGE, LOCATION, NOTIFICATIONS }

/** What a row of the extras step, or the link on the finish screen, starts. */
enum class GuideAction { DEFAULT_BROWSER, IMPORT_BOOKMARKS, ABOUT }

/** A part of a step. The view draws each kind once; which parts a step has, in which order and with which words, is decided here. */
sealed interface GuideBlock {
    data class Bullet(val icon: String, val tone: String, val title: String, val body: String)
    /** The three best things on the welcome screen. [Bullet.tone] is `share`, `turbo` or `shields`. */
    data class Bullets(val items: List<Bullet>) : GuideBlock
    /** A choice shown as picture cards (Start Page, tab layout, address bar). The picture is drawn from [GuideOption.value]. */
    data class Cards(val setting: GuideSetting, val options: List<GuideOption>) : GuideBlock
    /** A choice shown as a segmented control, with an optional visible [caption]. */
    data class Segments(val setting: GuideSetting, val caption: String?, val options: List<GuideOption>, val fallbackDesc: String? = null) : GuideBlock
    data class TableRow(val label: String, val cells: Map<String, String>)
    /** What each value of [setting] does, row by row, in words. */
    data class Table(val setting: GuideSetting, val rows: List<TableRow>) : GuideBlock
    data class Bar(val value: String, val label: String, val seconds: Int)
    /** The measured Turbo times. [a11y] reads the whole chart as one sentence. */
    data class Bars(val setting: GuideSetting, val caption: String, val rows: List<Bar>, val a11y: String) : GuideBlock
    /** Numbered tiles: what happens, in order. */
    data class Flow(val steps: List<String>) : GuideBlock
    /** One line of real state (the MackDex helper). */
    data class StateLine(val text: String) : GuideBlock
    data class ActionRow(val action: GuideAction, val title: String, val before: String, val button: String) : GuideBlock
    enum class Tone { PLAIN, STRONG, PROMISE, CREDIT }
    data class Note(val text: String, val tone: Tone = Tone.PLAIN) : GuideBlock
    /** "Show me the shield": [live] is said when the real button is marked beside the guide, [picture] with the drawing. */
    data class Peek(val show: String, val hide: String, val picture: String, val live: String) : GuideBlock
    data class SwitchRow(val toggle: GuideToggle, val title: String, val line: String)
    /** The finish screen's switches, all on to begin with. */
    data class Switches(val rows: List<SwitchRow>) : GuideBlock
    /** What is set now, read back from the real stores ([SetupGuide.summary]). */
    data object Summary : GuideBlock
    data class Link(val text: String, val label: String, val action: GuideAction) : GuideBlock
}

data class GuideStep(
    val id: String,
    /** Counted in "Step n of N". The welcome and the finish screen are not. */
    val counted: Boolean,
    val title: String, val body: String, val blocks: List<GuideBlock>,
    /** The settings this step can change: what Skip and Back put back. */
    val settings: List<GuideSetting>,
    val primary: String, val primaryA11y: String? = null,
)

/** One reading of the window and the device, taken when the guide opens and again whenever the layout changes. */
data class GuideEnv(
    /** The phone layout is applied (the address bar step); false means the desktop layout (the tabs step). */
    val touchChrome: Boolean,
    /** [TabLayoutPolicy] gives this window a side panel when asked: the tabs step is offered only then. */
    val sideTabs: Boolean,
    /** The side the "Side panel" card stands for: the one in use, else the one used last. */
    val side: TabBarPosition = TabBarPosition.SIDE_START,
    val rtl: Boolean = false,
    val helper: HelperState = HelperState.MISSING,
    val roleAvailable: Boolean = false,
    val roleHeld: Boolean = false,
    /** Android has not granted it yet, so the finish screen offers its switch. */
    val askLocation: Boolean = false,
    val askNotifications: Boolean = false,
)

data class SummaryRow(val label: String, val value: String, val where: String)

/**
 * The first-run setup guide as data: which steps there are for a window, the words of each, what each writes and what it puts back.
 * Pure Kotlin. The view only draws the blocks and reports taps; every rule that can be wrong is here, where it is unit-tested.
 */
object SetupGuide {
    const val WELCOME = "welcome"
    const val LOOK = "look"
    const val TABS = "tabs"
    const val BAR = "bar"
    const val SHIELDS = "shields"
    const val TURBO = "turbo"
    const val SHARE = "share"
    const val EXTRAS = "extras"
    const val DONE = "done"

    const val START_CLASSIC = "classic"
    const val START_MY = "my"

    /** What a new install has before anyone chooses, which is also what "Skip all" on a new install leaves. The stores' own defaults, restated so a test can hold them together. */
    val DEFAULTS: Map<GuideSetting, String> = mapOf(
        GuideSetting.START_PAGE to START_CLASSIC, GuideSetting.THEME to "SYSTEM", GuideSetting.TAB_LAYOUT to TabBarPosition.TOP.name,
        GuideSetting.ADDRESS_BAR to AddressBarPosition.parse(null).name, GuideSetting.SHIELDS to "STANDARD", GuideSetting.TURBO to "0",
    )

    /** The panel form (a 420 dp panel beside the live browser) needs the desktop layout and this much window; anything else gets the full-screen form. */
    const val PANEL_MIN_WINDOW_DP = 840
    const val PANEL_WIDTH_DP = 420

    fun sidePanelForm(touchChrome: Boolean, windowWidthDp: Int): Boolean = !touchChrome && windowWidthDp >= PANEL_MIN_WINDOW_DP

    /** Whether asking for side tabs gives this window a side panel at all: the one rule is [TabLayoutPolicy]. */
    fun sideTabsAvailable(desktop: Boolean, windowWidthDp: Int): Boolean =
        TabLayoutPolicy.resolve(TabLayoutPolicy.Request(desktop, windowWidthDp, TabBarPosition.SIDE_START)).panel

    /** The steps for this window. [welcome] is false when the guide is reopened from Help, Settings or a Start Page: it then starts at the first choice. */
    fun steps(env: GuideEnv, welcome: Boolean = true): List<GuideStep> {
        val out = ArrayList<GuideStep>()
        if (welcome) out += GuideStep(WELCOME, false, GuideText.WELCOME_TITLE, GuideText.WELCOME_BODY, listOf(
            GuideBlock.Bullets(listOf(
                GuideBlock.Bullet("meet", "share", GuideText.WELCOME_SHARE_TITLE, GuideText.WELCOME_SHARE_BODY),
                GuideBlock.Bullet("download", "turbo", GuideText.WELCOME_TURBO_TITLE, GuideText.WELCOME_TURBO_BODY),
                GuideBlock.Bullet("shield", "shields", GuideText.WELCOME_SHIELDS_TITLE, GuideText.WELCOME_SHIELDS_BODY),
            )),
            GuideBlock.Note(GuideText.WELCOME_PROMISE, GuideBlock.Tone.PROMISE),
            GuideBlock.Note(GuideText.WELCOME_CREDIT, GuideBlock.Tone.CREDIT),
        ), emptyList(), GuideText.WELCOME_GO, GuideText.WELCOME_GO_A11Y)

        out += GuideStep(LOOK, true, GuideText.LOOK_TITLE, GuideText.LOOK_BODY, listOf(
            GuideBlock.Cards(GuideSetting.START_PAGE, listOf(
                GuideOption(START_CLASSIC, GuideText.LOOK_CLASSIC, GuideText.LOOK_CLASSIC_SUB),
                GuideOption(START_MY, GuideText.LOOK_MY, GuideText.LOOK_MY_SUB),
            )),
            GuideBlock.Segments(GuideSetting.THEME, GuideText.LOOK_THEME, listOf(
                GuideOption("SYSTEM", GuideText.THEME_SYSTEM, desc = GuideText.THEME_SYSTEM_DESC),
                GuideOption("LIGHT", GuideText.THEME_LIGHT, desc = GuideText.THEME_LIGHT_DESC),
                GuideOption("DARK", GuideText.THEME_DARK, desc = GuideText.THEME_DARK_DESC),
            )),
        ), listOf(GuideSetting.START_PAGE, GuideSetting.THEME), GuideText.NEXT)

        if (env.touchChrome) out += GuideStep(BAR, true, GuideText.BAR_TITLE, GuideText.BAR_BODY, listOf(
            GuideBlock.Cards(GuideSetting.ADDRESS_BAR, listOf(
                GuideOption(AddressBarPosition.SPLIT.name, GuideText.BAR_SPLIT, desc = GuideText.BAR_SPLIT_DESC),
                GuideOption(AddressBarPosition.BOTTOM.name, GuideText.BAR_BOTTOM, desc = GuideText.BAR_BOTTOM_DESC),
                GuideOption(AddressBarPosition.TOP.name, GuideText.BAR_TOP, desc = GuideText.BAR_TOP_DESC),
            )),
            GuideBlock.Note(GuideText.BAR_NOTE),
        ), listOf(GuideSetting.ADDRESS_BAR), GuideText.NEXT)
        else if (env.sideTabs) {
            val side = env.side.takeIf { it.isSide } ?: TabBarPosition.SIDE_START
            val onTheLeft = (side == TabBarPosition.SIDE_START) != env.rtl
            out += GuideStep(TABS, true, GuideText.TABS_TITLE, GuideText.TABS_BODY, listOf(
                GuideBlock.Cards(GuideSetting.TAB_LAYOUT, listOf(
                    GuideOption(TabBarPosition.TOP.name, GuideText.TABS_TOP, GuideText.TABS_TOP_SUB),
                    GuideOption(side.name, GuideText.TABS_SIDE, if (onTheLeft) GuideText.TABS_SIDE_SUB_LEFT else GuideText.TABS_SIDE_SUB_RIGHT),
                )),
                GuideBlock.Note(GuideText.TABS_NOTE),
            ), listOf(GuideSetting.TAB_LAYOUT), GuideText.NEXT)
        }

        val levels = listOf(
            GuideOption("STANDARD", GuideText.SHIELDS_STANDARD, desc = GuideText.SHIELDS_STANDARD_DESC),
            GuideOption("STRICT", GuideText.SHIELDS_STRICT, desc = GuideText.SHIELDS_STRICT_DESC),
            GuideOption("MAXIMUM", GuideText.SHIELDS_MAXIMUM, desc = GuideText.SHIELDS_MAXIMUM_DESC),
        )
        fun cells(a: String, b: String, c: String) = mapOf("STANDARD" to a, "STRICT" to b, "MAXIMUM" to c)
        out += GuideStep(SHIELDS, true, GuideText.SHIELDS_TITLE, GuideText.SHIELDS_BODY, listOf(
            GuideBlock.Segments(GuideSetting.SHIELDS, null, levels, GuideText.SHIELDS_OFF_DESC),
            GuideBlock.Table(GuideSetting.SHIELDS, listOf(
                GuideBlock.TableRow(GuideText.SHIELDS_ROW1, cells(GuideText.CELL_BLOCKED, GuideText.CELL_BLOCKED, GuideText.CELL_BLOCKED)),
                GuideBlock.TableRow(GuideText.SHIELDS_ROW2, cells(GuideText.CELL_ALLOWED, GuideText.CELL_BLOCKED, GuideText.CELL_BLOCKED)),
                GuideBlock.TableRow(GuideText.SHIELDS_ROW3, cells(GuideText.CELL_UNUSED, GuideText.CELL_UNUSED, GuideText.CELL_BLOCKED)),
            )),
            GuideBlock.Peek(GuideText.SHIELDS_SHOW, GuideText.SHIELDS_HIDE, GuideText.SHIELDS_PEEK_PICTURE, GuideText.SHIELDS_PEEK_LIVE),
        ), listOf(GuideSetting.SHIELDS), GuideText.NEXT)

        out += GuideStep(TURBO, true, GuideText.TURBO_TITLE, GuideText.TURBO_BODY, listOf(
            GuideBlock.Segments(GuideSetting.TURBO, null, turboOptions()),
            turboChart(),
            GuideBlock.Note(GuideText.TURBO_NOTE),
        ), listOf(GuideSetting.TURBO), GuideText.NEXT)

        out += GuideStep(SHARE, true, GuideText.SHARE_TITLE, GuideText.SHARE_BODY, listOf(
            GuideBlock.Flow(listOf(GuideText.SHARE_STEP1, GuideText.SHARE_STEP2, GuideText.SHARE_STEP3)),
            GuideBlock.StateLine(helperLine(env.helper)),
            GuideBlock.Note(GuideText.SHARE_HONEST, GuideBlock.Tone.STRONG),
        ), emptyList(), GuideText.NEXT)

        val askDefault = env.roleAvailable && !env.roleHeld
        out += GuideStep(EXTRAS, true, if (askDefault) GuideText.EXTRAS_TITLE_TWO else GuideText.EXTRAS_TITLE_ONE, if (askDefault) GuideText.EXTRAS_BODY_TWO else GuideText.EXTRAS_BODY_ONE,
            listOfNotNull(
                if (askDefault) GuideBlock.ActionRow(GuideAction.DEFAULT_BROWSER, GuideText.DEFAULT_TITLE, GuideText.DEFAULT_BEFORE, GuideText.DEFAULT_BUTTON) else null,
                GuideBlock.ActionRow(GuideAction.IMPORT_BOOKMARKS, GuideText.IMPORT_TITLE, GuideText.IMPORT_BEFORE, GuideText.IMPORT_BUTTON),
            ), emptyList(), GuideText.EXTRAS_FINISH)

        out += GuideStep(DONE, false, GuideText.DONE_TITLE, GuideText.DONE_BODY, listOf(
            switches(env), // first, so it is on screen without scrolling
            GuideBlock.Summary,
            GuideBlock.Note(GuideText.DONE_AGAIN),
            GuideBlock.Link(GuideText.DONE_CREDIT, GuideText.DONE_ABOUT, GuideAction.ABOUT),
        ), emptyList(), GuideText.DONE_GO)
        return out
    }

    private fun switches(env: GuideEnv) = GuideBlock.Switches(listOfNotNull(
        GuideBlock.SwitchRow(GuideToggle.USAGE, GuideText.DONE_USAGE_TITLE, GuideText.DONE_USAGE_LINE),
        GuideBlock.SwitchRow(GuideToggle.LOCATION, GuideText.DONE_LOCATION_TITLE, GuideText.DONE_LOCATION_LINE).takeIf { env.askLocation },
        GuideBlock.SwitchRow(GuideToggle.NOTIFICATIONS, GuideText.DONE_NOTIF_TITLE, GuideText.DONE_NOTIF_LINE).takeIf { env.askNotifications },
    ))

    /** What Android is asked for when the guide is finished: each permission on offer whose switch was not turned off. */
    fun permissionsWanted(env: GuideEnv, off: Set<GuideToggle>): List<GuideToggle> = listOfNotNull(
        GuideToggle.LOCATION.takeIf { env.askLocation }, GuideToggle.NOTIFICATIONS.takeIf { env.askNotifications },
    ) - off

    /** The Turbo choices in the order of [TurboDownloads.CHOICES]; each one's sentence is that setting's own measured claim, or the single-stream line. */
    fun turboOptions(): List<GuideOption> = TurboDownloads.CHOICES.map { (threads, label) ->
        GuideOption(threads.toString(), label, desc = TurboDownloads.view(threads).speedup?.let { "$it." } ?: GuideText.TURBO_SINGLE_DESC)
    }

    /** The chart of [TurboDownloads.MEASURED_SECONDS], one bar per choice, rounded to whole seconds. */
    fun turboChart(): GuideBlock.Bars {
        val rows = TurboDownloads.CHOICES.map { (threads, label) ->
            val n = TurboDownloads.view(threads).connections
            GuideBlock.Bar(threads.toString(), label, Math.round(TurboDownloads.MEASURED_SECONDS.getValue(n)).toInt())
        }
        val said = TurboDownloads.CHOICES.zip(rows).joinToString(", ") { (c, r) ->
            val n = TurboDownloads.view(c.first).connections
            "$n ${if (n == 1) "connection" else "connections"} ${r.seconds} seconds"
        }
        return GuideBlock.Bars(GuideSetting.TURBO, GuideText.TURBO_CAPTION, rows, "Measured times: $said")
    }

    fun helperLine(state: HelperState): String = when (state) {
        HelperState.READY -> GuideText.SHARE_STATE_CONNECTED
        HelperState.UNTRUSTED -> GuideText.SHARE_STATE_UNTRUSTED
        HelperState.MISSING -> GuideText.SHARE_STATE_MISSING
    }

    /** The option that [value] selects, or null (Shields saved as Off, a value this window does not offer). */
    fun selected(options: List<GuideOption>, value: String): GuideOption? = options.firstOrNull { it.value == value }

    /** "Step n of N" for the counted steps; null on the welcome and the finish screen. */
    fun progress(steps: List<GuideStep>, index: Int): Pair<Int, Int>? {
        if (steps.getOrNull(index)?.counted != true) return null
        return steps.take(index + 1).count { it.counted } to steps.count { it.counted }
    }

    /**
     * Where to open, given the id saved when the guide was last on screen. The same step when it still exists; the other layout step when
     * the window flipped between the phone and the desktop layout; the step after it when this window has neither; else the first.
     */
    fun resumeIndex(steps: List<GuideStep>, savedId: String?): Int {
        if (savedId == null) return 0
        steps.indexOfFirst { it.id == savedId }.takeIf { it >= 0 }?.let { return it }
        if (savedId == TABS || savedId == BAR) {
            steps.indexOfFirst { it.id == TABS || it.id == BAR }.takeIf { it >= 0 }?.let { return it }
            steps.indexOfFirst { it.id == SHIELDS }.takeIf { it >= 0 }?.let { return it }
        }
        return 0
    }

    /** What is set now and where to change it, in the order of the steps. [read] is the real stores, never the guide's memory. */
    fun summary(env: GuideEnv, read: (GuideSetting) -> String): List<SummaryRow> {
        val out = ArrayList<SummaryRow>()
        out += SummaryRow(GuideText.DONE_START, if (read(GuideSetting.START_PAGE) == START_MY) GuideText.LOOK_MY else GuideText.LOOK_CLASSIC, GuideText.WHERE_START)
        out += SummaryRow(GuideText.DONE_THEME, when (read(GuideSetting.THEME)) { "LIGHT" -> GuideText.THEME_LIGHT; "DARK" -> GuideText.THEME_DARK; else -> GuideText.THEME_SYSTEM }, GuideText.WHERE_APPEARANCE)
        if (env.touchChrome) out += SummaryRow(GuideText.DONE_BAR, AddressBarPosition.parse(read(GuideSetting.ADDRESS_BAR)).label, GuideText.WHERE_APPEARANCE)
        else {
            val pos = TabBarPosition.parse(read(GuideSetting.TAB_LAYOUT))
            out += SummaryRow(GuideText.DONE_TABS, if (pos.isSide) "${GuideText.TABS_SIDE}, ${pos.label(env.rtl).lowercase()}" else GuideText.TABS_TOP, GuideText.WHERE_APPEARANCE)
        }
        out += SummaryRow(GuideText.DONE_SHIELDS, when (read(GuideSetting.SHIELDS)) {
            "STANDARD" -> GuideText.SHIELDS_STANDARD; "STRICT" -> GuideText.SHIELDS_STRICT; "MAXIMUM" -> GuideText.SHIELDS_MAXIMUM; else -> GuideText.SHIELDS_OFF
        }, GuideText.WHERE_SHIELDS)
        out += SummaryRow(GuideText.DONE_TURBO, TurboDownloads.view(read(GuideSetting.TURBO).toIntOrNull() ?: 0).mode, GuideText.WHERE_TURBO)
        if (env.roleAvailable) out += SummaryRow(GuideText.DONE_DEFAULT, if (env.roleHeld) GuideText.DONE_DEFAULT_YES else GuideText.DONE_DEFAULT_NO, GuideText.WHERE_DEFAULT)
        return out
    }
}

/**
 * The choices of one run of the guide. [enter] remembers what a step's settings were when it opened; [restore] puts exactly those back
 * (Skip and Back) and touches nothing else. Everything goes through [read] and [write], the real stores, so a choice applies at once.
 */
class GuideSession(private val read: (GuideSetting) -> String, private val write: (GuideSetting, String) -> Unit) {
    private val opened = HashMap<String, Map<GuideSetting, String>>()

    fun enter(step: GuideStep) { opened[step.id] = step.settings.associateWith(read) }

    /** Writes [value] unless it is already set. True when something was written. */
    fun choose(setting: GuideSetting, value: String): Boolean {
        if (read(setting) == value) return false
        write(setting, value); return true
    }

    /** Puts back what [step] opened with. Returns the settings that were written, in the step's order. */
    fun restore(step: GuideStep): List<GuideSetting> {
        val was = opened[step.id] ?: return emptyList()
        return step.settings.filter { s -> was[s]?.let { v -> read(s) != v && run { write(s, v); true } } == true }
    }
}

/** The four ways to leave a step, and what each means. No Android, so the whole flow is tested as a table. */
object GuideNav {
    enum class Move { NEXT, SKIP, BACK, SKIP_ALL }

    data class Result(
        /** The step to show next (unchanged when [close]). */
        val index: Int,
        /** The guide goes away. Every way of closing marks it as seen: it never opens by itself again. */
        val close: Boolean,
        /** The step being left gets its opening values back first. */
        val restore: Boolean,
    )

    /**
     * Next keeps the choice. Skip and Back put the step's opening values back. Back from the first step, Next from the last and
     * Skip all (Escape, "Start browsing") close, with no question asked; Skip all keeps what was chosen, because the user saw it apply.
     */
    fun move(count: Int, index: Int, move: Move): Result = when (move) {
        Move.NEXT -> if (index >= count - 1) Result(index, close = true, restore = false) else Result(index + 1, false, false)
        Move.SKIP -> if (index >= count - 1) Result(index, close = true, restore = true) else Result(index + 1, false, true)
        Move.BACK -> if (index <= 0) Result(index, close = true, restore = true) else Result(index - 1, false, true)
        Move.SKIP_ALL -> Result(index, close = true, restore = false)
    }
}

/** What a launch does about the guide. */
object GuideLaunch {
    sealed interface Action {
        /** Nothing to show and nothing to write. */
        data object None : Action
        /** Open the guide: at [resumeId] when a run was interrupted, with the welcome screen only on a first run. */
        data class Guide(val resumeId: String?, val welcome: Boolean) : Action
        /** Someone who finished the old three-step tour: mark the new guide as seen without showing it. The "New in this update" card is their invitation. */
        data object MarkUpgraded : Action
    }

    /**
     * [v1] and [v2] are the `onboarded_v1` and `onboarded_v2` flags; [savedStep] is the step a guide was on when the process ended
     * (rotation never ends it, the system or the user can). A launch that carries a link opens the link and leaves the guide for the
     * next plain launch. Guest sessions get nothing.
     */
    fun decide(v1: Boolean, v2: Boolean, savedStep: String?, launchHasLink: Boolean, guest: Boolean): Action = when {
        guest -> Action.None
        savedStep != null -> if (launchHasLink) Action.None else Action.Guide(savedStep, welcome = !v1 && !v2)
        v2 -> Action.None
        v1 -> Action.MarkUpgraded
        launchHasLink -> Action.None
        else -> Action.Guide(null, welcome = true)
    }
}

/** What changed, by the version that brought it. Ships inside the app: nothing is fetched. */
object WhatsNewItems {
    val BY_VERSION: Map<Int, List<String>> = mapOf(
        21100 to listOf(
            "Translate pages on your device, save them offline, read PDFs.",
            "Userscripts, bookmark folders, voice search and a QR scanner.",
            "Encrypted tabs on your other devices, and Share into Mack.",
            "Anonymous usage counts are on. Turn them off in Settings.",
        ),
        21000 to listOf(
            "Lock private tabs with a passcode.",
            "Locked tabs can stay signed in, sign out, or be deleted on close.",
            "Lock now and private settings live inside the Private tabs view.",
            "Phones: Start Pages fit better, one row of shortcuts.",
        ),
        20900 to listOf(
            "Fixed: Mack could close when a sign-in page asked for a passkey.",
            "The search engine list opens upward on phones.",
            "Clearer logs when Google sign-in or Drive sync fails.",
        ),
        20800 to listOf(
            "Share Mack itself as a single app in a meeting.",
            "Set Mack as your default browser from the menu.",
            "A new Material Mack layout for phones held upright.",
        ),
        20700 to listOf(
            "Share your screen in Meet and Teams: one app or the whole screen.",
            "Camera and mic stay on while another app is in front.",
            "Meetings open in the browser on phones, not the app download page.",
        ),
        20600 to listOf(
            "Tabs on top or down the side. Your choice.",
            "A new Classic Start Page.",
            "A one-minute guide to set up your layout, Shields and Turbo.",
        ),
    )

    /** Everything newer than [seen], up to and including [current], oldest version first. */
    fun since(seen: Int, current: Int): List<String> = BY_VERSION.filterKeys { it in (seen + 1)..current }.toSortedMap().values.flatten()

    /** The notes of the newest version up to [current], for "What is new" in Help, which can be opened any time. */
    fun latest(current: Int): List<String> = BY_VERSION.filterKeys { it <= current }.maxByOrNull { it.key }?.value.orEmpty()
}

object WhatsNew {
    /**
     * The items of the "New in this update" card, or null for no card. A new install never gets it (the guide is its introduction);
     * an install that already saw this version's card never gets it again; no items, no card.
     */
    fun cardFor(seen: Int, current: Int, v1Onboarded: Boolean, v2Onboarded: Boolean, items: List<String>): List<String>? = when {
        items.isEmpty() -> null
        !v1Onboarded && !v2Onboarded -> null
        seen >= current -> null
        else -> items
    }
}
