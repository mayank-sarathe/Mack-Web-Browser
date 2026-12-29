package io.github.mackweb.browser.ui

import android.content.Context

/**
 * What the userscripts module says to the user, in their language. The module has no words of its own to look up, so it speaks
 * English and what it says is found here as it is shown: why a script was not added, and what the review screen lists. What is not
 * listed (a pattern, an address, a permission's name) is shown as it came.
 */
internal fun Context.scriptSaid(english: String): String {
    val (id, part) = scriptWord(english) ?: return english
    return if (part == null) getString(id) else getString(id, part)
}

/** The string for [english], with the part of it that changes (a number, a pattern, an address), or null when none is listed. */
internal fun scriptWord(english: String): Pair<Int, String?>? {
    EXACT[english]?.let { return it to null }
    for ((pattern, id) in PATTERNS) pattern.matchEntire(english)?.let { return id to it.groupValues[1] }
    return null
}

private val EXACT = mapOf(
    "The script could not be saved." to R.string.userscript_not_saved,
    "Give the script a name." to R.string.userscript_needs_name,
    "Add a URL pattern, for example https://example.com/*, or @match lines in the script." to R.string.userscript_needs_pattern,
    "The script has too many URL patterns, or one that is too long to review." to R.string.userscript_too_many_patterns,
    "The script is empty." to R.string.userscript_empty,
    "The script is larger than 1 MB." to R.string.userscript_too_large,
    "The file is not UTF-8 text" to R.string.userscript_not_utf8,
    "The script could not be downloaded." to R.string.userscript_not_downloaded,
    "That file is not a userscript." to R.string.userscript_not_userscript,
    "Method not supported" to R.string.userscript_method,
    "Not an address this script may use" to R.string.userscript_not_allowed_address,
    "Userscript downloads and requests are off while a proxy is on" to R.string.userscript_proxy_on,
    "That name points into the local network" to R.string.userscript_local_network,
    "The answer is too large" to R.string.userscript_answer_too_large,
    "Too many redirects" to R.string.userscript_redirects,
    "Runs on" to R.string.userscript_title_runs_on,
    "Can" to R.string.userscript_title_can,
    "When" to R.string.userscript_title_when,
    "Also runs this code" to R.string.userscript_title_libraries,
    "Not supported, so it may not work" to R.string.userscript_title_unsupported,
    "Limit" to R.string.userscript_title_limit,
    "Patterns for any site skip the sign-in and payment sites Mack knows." to R.string.userscript_any_site,
    "Read and change everything on those pages, and send what it reads anywhere the page can." to R.string.userscript_read_change,
    "Keep its own data on this device." to R.string.userscript_own_data,
    "Put text on your clipboard (not from private tabs)." to R.string.userscript_clipboard,
    "Open tabs." to R.string.userscript_open_tabs,
    "It asks to contact other servers but names none it may use, so it cannot." to R.string.userscript_names_no_server,
    "Before the page's own scripts." to R.string.userscript_before_page,
    "When the page's structure is ready." to R.string.userscript_page_ready,
    "After the page has loaded." to R.string.userscript_page_loaded,
    "Scripts share the page's own JavaScript world. This is weaker than a browser extension: a page can watch or change what a script does there. Add only scripts you trust, on sites you trust." to R.string.userscript_shared_world,
)

private val PATTERNS = listOf(
    Regex("Too many scripts \\(max (\\d+)\\)\\.") to R.string.userscript_too_many,
    Regex("All scripts together would be larger than (\\d+) MB\\.") to R.string.userscript_all_too_large,
    Regex("\"(.*)\" is not a valid pattern\\. Use https://example\\.com/\\* or https://\\*\\.example\\.com/\\*; in the host, \\* may only be all of it or a leading \\*\\.") to R.string.userscript_bad_pattern,
    Regex("The server answered (-?\\d+)") to R.string.userscript_server_answered,
    Regex("The script needs more than (\\d+) libraries\\.") to R.string.userscript_too_many_libraries,
    Regex("A library is not on a public https address: (.*)") to R.string.userscript_library_address,
    Regex("A library could not be downloaded: (.*)") to R.string.userscript_library_download,
    Regex("A library does not have the hash the script names: (.*)") to R.string.userscript_library_hash,
    Regex("Not on (.*)") to R.string.userscript_not_on,
    Regex("Contact these servers and their subdomains, without your cookies: (.*)") to R.string.userscript_contact,
    Regex("Runs on (.*)") to R.string.userscript_adds_site,
    Regex("No longer excluded: (.*)") to R.string.userscript_adds_excluded,
    Regex("New power: (.*)") to R.string.userscript_adds_power,
    Regex("Sends to (.*)") to R.string.userscript_adds_server,
    Regex("New or changed library: (.*)") to R.string.userscript_adds_library,
)
