package io.github.mackweb.browser.ui

/** Which gaps in the top tab strip get a hairline divider (Chrome, Edge and Brave style). Pure, so it is unit-tested. */
object TabDividers {
    enum class Kind { TAB, GROUP_HEADER, OTHER }

    /**
     * True when a divider belongs in the gap right after item [index].
     * Only between two neighbouring plain tabs; never next to the active tab, a hovered or pressed tab, a group name pill or the new-tab button,
     * so a divider never touches the active capsule or doubles up with a group edge.
     */
    fun shouldShowDividerAfter(index: Int, kinds: List<Kind>, activeIndex: Int, hoveredIndex: Int = -1): Boolean {
        val next = index + 1
        if (index < 0 || next >= kinds.size) return false
        if (kinds[index] != Kind.TAB || kinds[next] != Kind.TAB) return false
        if (index == activeIndex || next == activeIndex) return false
        if (index == hoveredIndex || next == hoveredIndex) return false
        return true
    }
}
