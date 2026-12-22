package io.github.mackdex.browser

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.content.pm.PackageManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import io.github.mackdex.browser.engine.webview.WebViewEngine
import io.github.mackdex.browser.screenshare.FrameClient
import io.github.mackdex.browser.shields.NativeShields
import io.github.mackdex.browser.shields.ShieldsRequestFilter
import io.github.mackdex.browser.ui.BrowserHost
import io.github.mackdex.browser.ui.BrowserView

class MainActivity : AppCompatActivity(), BrowserHost {
    private lateinit var browser: BrowserView
    private var permissionDone: ((Boolean) -> Unit)? = null
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        permissionDone?.invoke(result.values.all { it }); permissionDone = null
    }

    override fun hasPermission(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    override fun requestPermissions(permissions: Array<String>, done: (Boolean) -> Unit) {
        permissionDone = done
        permissionLauncher.launch(permissions)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = WebViewEngine(this, ShieldsRequestFilter(), BrowserView.bridges())
        browser = BrowserView(this, engine, this)
        setContentView(browser)
        ViewCompat.setOnApplyWindowInsetsListener(browser) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!browser.handleBack()) { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        browser.start(if (savedInstanceState == null) intent else null)
        Log.i(TAG, "engine=${engine.name} shields=${NativeShields.version()} mackdexTrusted=${FrameClient.isMackDexTrusted(this)}")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        browser.handleIntent(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = browser.handleKey(event) || super.dispatchKeyEvent(event)
    override fun onPause() { browser.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); browser.onResume() }
    override fun onDestroy() { browser.destroy(); super.onDestroy() }

    private companion object { const val TAG = "MackDexBrowser" }
}
