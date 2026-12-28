package io.github.mackweb.browser

import android.app.Application
import io.github.mackweb.browser.ui.CrashReports

/** Only what must be in place before any screen or service: the crash log. */
class MackApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // The isolated process (PDF drawing) has no access to the app's files, so it records nothing.
        if (!android.os.Process.isIsolated()) CrashReports.install(this, BuildConfig.VERSION_NAME)
    }
}
