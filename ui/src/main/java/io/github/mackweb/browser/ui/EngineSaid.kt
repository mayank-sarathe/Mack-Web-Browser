package io.github.mackweb.browser.ui

import android.content.Context
import io.github.mackweb.browser.engine.BackgroundPlayback
import io.github.mackweb.browser.engine.ClearOnClose
import io.github.mackweb.browser.engine.DefaultBrowserPrompt
import io.github.mackweb.browser.engine.GpcInfo
import io.github.mackweb.browser.engine.HttpAuthPolicy
import io.github.mackweb.browser.engine.PrivateLock
import io.github.mackweb.browser.engine.ProfilePolicy
import io.github.mackweb.browser.engine.ProfileLinkOffer
import io.github.mackweb.browser.engine.ProxySettings
import io.github.mackweb.browser.engine.UploadFlow

/**
 * Text the engine makes, in the user's language. The engine has no Android in it, so it speaks English and what it says is looked
 * up here as it is shown. One that is not listed is shown as it came.
 */
internal fun Context.said(english: String): String {
    (SAID[english] ?: GUIDE_WORDS[english])?.let { return getString(it) }
    guideSentence(english)?.let { return it }
    for ((pattern, id) in SAID_PATTERNS) pattern.matchEntire(english)?.let { return getString(id, *it.groupValues.drop(1).toTypedArray()) }
    SAID_ENTRIES.matchEntire(english)?.let { m -> return m.groupValues[1].toInt().let { resources.getQuantityString(R.plurals.crashes_many, it, it) } }
    if (english.endsWith(MEMORY_NOTE)) return getString(R.string.memory_not_crashes, said(english.removeSuffix(MEMORY_NOTE)))
    return english
}

/** How the last filter update went, as the filter manager keeps it: "2 updated, 1 failed (kept the previous copy)". */
internal fun Context.filterSummary(english: String): String {
    val m = FILTER_SUMMARY.matchEntire(english) ?: return english
    val (changed, failed) = m.destructured
    val done = if (changed.isEmpty()) getString(R.string.filter_up_to_date) else getString(R.string.filter_updated, changed)
    return if (failed.isEmpty()) done else getString(R.string.filter_summary_failed, done, failed)
}

private val FILTER_SUMMARY = Regex("(?:(\\d+) updated|up to date)(?:, (\\d+) failed \\(kept the previous copy\\))?")

private const val MEMORY_NOTE = " Memory closes are not crashes."
private val SAID_ENTRIES = Regex("(\\d+) entries, newest first\\.")

private val SAID_PATTERNS = listOf(
    Regex("The list is full \\((\\d+) tasks\\)\\. Complete or delete one to add more\\.") to R.string.todo_list_full,
    Regex("Tab limit reached \\((\\d+)\\)\\. The page's new window was not opened\\.") to R.string.popup_refused,
    Regex("It calls this area (.*)\\.") to R.string.auth_area,
    Regex("The address is for another kind of proxy\\. Leave out (.*)://") to R.string.proxy_other_kind,
    Regex("\"(.*)\" is not a host\\. Use names such as router\\.lan or \\*\\.example\\.com\\.") to R.string.proxy_not_host,
    Regex("(@.*) is already used") to R.string.keyword_used,
    // the filter engine's name and the passkey status, on About and in Settings
    Regex("adblock-rust (.*) \\(([^)]*) rules\\)") to R.string.filter_engine_rules,
    Regex("adblock-rust (.*) \\(([^)]*) rules, loading lists\\)") to R.string.filter_engine_loading,
    Regex("host list \\(([^)]*) rules\\)") to R.string.filter_host_list,
    Regex("Not available: WebView (.*) does not offer WEB_AUTHENTICATION") to R.string.passkeys_not_offered,
    Regex("Off in this browser \\(mode (.*)\\); sites use your password\\. WebView (.*) could support passkeys") to R.string.passkeys_off_could,
    Regex("Off in this browser; sites use your password \\(WebView (.*)\\)") to R.string.passkeys_off,
)

private val SAID = mapOf(
    ProfilePolicy.createBlockedReason(false)!! to R.string.profiles_blocked,
    "That address is not an image" to R.string.image_not_image,
    "The image is empty" to R.string.image_empty,
    "This image is too large to share (over 20 MB)" to R.string.image_too_large,
    "downloaded" to R.string.filter_source_downloaded,
    "bundled copy" to R.string.filter_source_bundled,
    "not downloaded yet" to R.string.filter_source_missing,
    "Chosen folder" to R.string.chosen_folder,
    "1 entry." to R.string.crashes_one,
    DefaultBrowserPrompt.MENU_ITEM to R.string.set_default_browser,
    DefaultBrowserPrompt.TITLE to R.string.default_prompt_title,
    DefaultBrowserPrompt.MESSAGE to R.string.default_prompt_message,
    DefaultBrowserPrompt.YES to R.string.default_prompt_yes,
    DefaultBrowserPrompt.NO to R.string.default_prompt_no,
    DefaultBrowserPrompt.READ_MORE to R.string.read_more,
    "Share your screen in web meetings, with no meeting app" to R.string.reason_share_screen,
    "Built-in ad and tracker blocking" to R.string.reason_blocking,
    "Turbo downloads over parallel connections" to R.string.reason_turbo,
    "Desktop-style tabs, plus split view on big screens" to R.string.reason_tabs,
    ProfileLinkOffer.TEXT to R.string.link_offer,
    ProfileLinkOffer.YES to R.string.link_offer_yes,
    ClearOnClose.TITLE to R.string.clear_on_close,
    ClearOnClose.NOTE to R.string.clear_on_close_note,
    ClearOnClose.HISTORY_NOTE to R.string.close_history_note,
    ClearOnClose.COOKIES to R.string.close_cookies,
    ClearOnClose.COOKIES_NOTE to R.string.close_cookies_note,
    ClearOnClose.TABS to R.string.close_tabs,
    ClearOnClose.TABS_NOTE to R.string.close_tabs_note,
    HttpAuthPolicy.UNENCRYPTED to R.string.auth_unencrypted,
    HttpAuthPolicy.REFUSED to R.string.auth_refused,
    "This site asks you to sign in." to R.string.auth_asks,
    "Installed & trusted \u00b7 Work Mode IPC ready" to R.string.mackdex_ready_status,
    "This window was opened from MackDex Work Mode." to R.string.mackdex_from_work,
    "Work Mode is ready, but this window was not opened from it. Nothing is being streamed." to R.string.mackdex_not_from_work,
    "Meeting links opened from MackDex land straight in Mack." to R.string.mackdex_links,
    "Screen sharing uses Android's own screen capture and always asks you first." to R.string.mackdex_capture,
    "Mack runs as a freeform window next to your other apps on the MackDex desktop." to R.string.mackdex_freeform,
    "A signature check means only the MackDex you installed is trusted." to R.string.mackdex_signature,
    "Open MackDex" to R.string.open_mackdex,
    "Close" to R.string.said_close,
    "MackDex is not trusted" to R.string.mackdex_untrusted_title,
    "Installed, but not signed with the same key as Mack" to R.string.mackdex_untrusted_status,
    "Mack refuses Work Mode handoffs from it, so meetings open in this browser only." to R.string.mackdex_refused,
    "Install a MackDex build from the official Releases page, signed with the same key." to R.string.mackdex_install_official,
    "Until then Mack works as a normal standalone browser." to R.string.mackdex_until_then,
    "Download MackDex" to R.string.download_mackdex,
    "Get MackDex" to R.string.get_mackdex,
    "Turn your Android tablet or phone into a real desktop, with Mack as its browser." to R.string.mackdex_pitch,
    "A real desktop workspace and taskbar on Android tablets and phones." to R.string.mackdex_workspace,
    "Work Mode hands meeting links straight into Mack." to R.string.mackdex_hands_links,
    "Screen sharing in meetings works with or without it, using Android's own capture." to R.string.mackdex_share_either,
    "Dock and freeform window integration, so Mack sits beside your other apps." to R.string.mackdex_dock,
    "Maybe later" to R.string.maybe_later,
    GpcInfo.TITLE to R.string.gpc_title,
    GpcInfo.SENDS[0] to R.string.gpc_header,
    GpcInfo.SENDS[1] to R.string.gpc_property,
    GpcInfo.LIMITS[0] to R.string.gpc_no_subresources,
    GpcInfo.LIMITS[1] to R.string.gpc_no_redirects,
    GpcInfo.LIMITS[2] to R.string.gpc_request,
    GpcInfo.LIMITS[3] to R.string.gpc_requested_with,
    GpcInfo.SETTINGS_LINK to R.string.gpc_settings_link,
    ProxySettings.UNREACHABLE to R.string.proxy_unreachable,
    "Proxies that need a name and password are not supported." to R.string.proxy_no_auth,
    "Enter the proxy as host:port, for example 192.168.1.10:8080." to R.string.proxy_format,
    "PDF search needs the latest Google Play system update" to R.string.pdf_needs_update,
    "Searching and selecting text in a PDF needs Android 12 or newer" to R.string.pdf_needs_android,
    UploadFlow.NO_PERMISSION to R.string.upload_no_permission,
    UploadFlow.NO_CAMERA_APP to R.string.upload_no_camera,
    UploadFlow.NO_PICKER to R.string.upload_no_picker,
    UploadFlow.KEPT_PHOTO to R.string.upload_kept_photo,
    UploadFlow.KEPT_VIDEO to R.string.upload_kept_video,
    UploadFlow.LOST to R.string.upload_lost,
    BackgroundPlayback.READING to R.string.reading_aloud,
    BackgroundPlayback.PLAYING to R.string.playing_audio,
    BackgroundPlayback.TITLE to R.string.background_play,
    BackgroundPlayback.NOTE to R.string.background_play_note,
    "No crashes recorded." to R.string.no_crashes,
    "Give the engine a name" to R.string.engine_needs_name,
    "Keyword: @ plus 1 to 12 letters or digits, like @yt" to R.string.engine_keyword_rule,
    "Query URL must start with https:// and contain %s once" to R.string.engine_url_rule,
    "You just chose Not now. Try sharing again in a moment." to R.string.share_cooling,
    "Screen sharing was cancelled." to R.string.share_cancelled,
    "The screen capture stopped unexpectedly." to R.string.share_stopped,
    "This device cannot capture the screen" to R.string.share_unsupported,
    "No screen-capture permission" to R.string.share_no_permission,
    "Could not start screen capture" to R.string.share_start_failed,
    PrivateLock.AREA_TITLE to R.string.private_area_title,
    PrivateLock.AREA_NOTE to R.string.private_area_note,
    ProfileLinkOffer.NO to R.string.link_offer_no,
    ClearOnClose.HISTORY to R.string.close_history,
)

/** The sign-in question a server's password prompt shows: the engine's sentences, one by one. */
internal fun Context.authMessage(english: String): String = english.split("\n\n").joinToString("\n\n") { part ->
    val asks = "This site asks you to sign in."
    if (!part.startsWith(asks)) said(part)
    else part.removePrefix(asks).trim().let { area -> if (area.isEmpty()) said(asks) else said(asks) + " " + said(area) }
}
