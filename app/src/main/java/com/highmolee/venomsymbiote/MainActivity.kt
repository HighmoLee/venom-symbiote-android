package com.highmolee.venomsymbiote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout

class MainActivity : Activity() {
    companion object {
        private const val TAG = "VenomMain"
        private const val REQ_PERMS = 100
    }

    private lateinit var gameView: GameView
    private lateinit var console: ConsoleOverlay
    private lateinit var root: FrameLayout
    private var lastLandscape = false
    private var lastRotation = Surface.ROTATION_0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LlmWorker.init(applicationContext)
        val rotation = currentDisplayRotation()
        val landscape = isLandscapeRotation(rotation) ||
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        lastRotation = rotation
        lastLandscape = landscape
        NativeBridge.nativeInit(filesDir.absolutePath, landscape)
        // Restore the last theme picked in the debug console (default: design blue).
        val savedTheme = getSharedPreferences("venom_settings", MODE_PRIVATE).getInt("theme", 0)
        NativeBridge.nativeSetTheme(savedTheme)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyNativeSize()

        root = FrameLayout(this)
        gameView = GameView(this)
        root.addView(gameView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        console = ConsoleOverlay(this, gameView)
        console.visibility = android.view.View.VISIBLE
        root.addView(console, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        gameView.onOpenConsole = { console.toggle() }
        setContentView(root)
        gameView.applyDisplayOrientation(landscape, rotation)
        enterImmersive()

        startForegroundService()
        ensurePermissions()
        handleIntentExtras(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentExtras(intent)
    }

    private fun currentDisplayRotation(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }
    }

    private fun isLandscapeRotation(rotation: Int): Boolean {
        return rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val rotation = currentDisplayRotation()
        val landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (landscape == lastLandscape && rotation == lastRotation) return
        Log.i(TAG, "orientation change: landscape=$landscape rotation=$rotation")
        NativeBridge.nativeSetOrientation(landscape)
        lastLandscape = landscape
        lastRotation = rotation
        val wasOpen = console.isExpanded()
        root.removeView(console)
        console.dispose()
        gameView.applyDisplayOrientation(landscape, rotation)
        console = ConsoleOverlay(this, gameView)
        root.addView(console, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        gameView.onOpenConsole = { console.toggle() }
        if (wasOpen) console.show()
        enterImmersive()
    }

    /** External automation hooks (adb am start --es demo crawl etc.). Harmless in normal use. */
    private fun handleIntentExtras(intent: Intent?) {
        if (intent == null) return
        val demo = intent.getStringExtra("demo")
        if (!demo.isNullOrEmpty()) {
            window.decorView.postDelayed({ NativeBridge.nativeDemo(demo) }, 350)
        }
        if (intent.getBooleanExtra("impact", false)) {
            window.decorView.postDelayed({ NativeBridge.nativeTriggerImpactTest() }, 350)
        }
        if (intent.hasExtra("hud")) {
            val hud = intent.getIntExtra("hud", 0)
            window.decorView.postDelayed({
                while (NativeBridge.nativeHudMode() != hud) NativeBridge.nativeToggleHudRepair()
            }, 350)
        }
        if (intent.hasExtra("theme")) {
            val theme = intent.getIntExtra("theme", 0)
            window.decorView.postDelayed({
                NativeBridge.nativeSetTheme(theme)
                getSharedPreferences("venom_settings", MODE_PRIVATE).edit()
                    .putInt("theme", theme).apply()
            }, 350)
        }
        if (intent.getBooleanExtra("settings", false) || intent.getBooleanExtra("console", false)) {
            window.decorView.postDelayed({
                console.show()
            }, 350)
        }
        intent.removeExtra("demo")
        intent.removeExtra("impact")
        intent.removeExtra("hud")
        intent.removeExtra("theme")
        intent.removeExtra("settings")
        intent.removeExtra("console")
    }

    private fun enterImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            val controller = window.insetsController
                ?: window.decorView.windowInsetsController
            controller?.hide(WindowInsets.Type.systemBars())
            controller?.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
                    or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
        val attrs = window.attributes
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            attrs.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            attrs.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.attributes = attrs
    }

    /** Ask the panel to run at its native 1644x3840 mode (Sony resolution switch). */
    private fun applyNativeSize() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val mode = window.windowManager.currentWindowMetrics
                Log.i(TAG, "window bounds=${mode.bounds} density=${resources.displayMetrics.densityDpi}")
            }
        } catch (_: Throwable) {
        }
    }

    private fun startForegroundService() {
        try {
            startForegroundService(Intent(this, VenomService::class.java))
        } catch (t: Throwable) {
            Log.w(TAG, "startForegroundService failed", t)
        }
    }

    private fun ensurePermissions() {
        val wanted = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (wanted.isNotEmpty()) {
            requestPermissions(wanted.toTypedArray(), REQ_PERMS)
        } else {
            maybeStartAudio()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        maybeStartAudio()
    }

    private fun maybeStartAudio() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            AudioReader.start()
        } else {
            Log.i(TAG, "RECORD_AUDIO not granted; microphone features disabled")
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersive()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (this::console.isInitialized && console.handleBack()) return
        super.onBackPressed()
    }

    override fun onDestroy() {
        if (this::console.isInitialized) console.dispose()
        AudioReader.stop()
        try {
            NativeBridge.nativeShutdown()
        } catch (_: Throwable) {
        }
        try {
            stopService(Intent(this, VenomService::class.java))
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
