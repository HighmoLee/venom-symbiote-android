package com.highmolee.venomsymbiote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LlmWorker.init(applicationContext)
        NativeBridge.nativeInit(filesDir.absolutePath)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyNativeSize()

        val root = FrameLayout(this)
        gameView = GameView(this)
        root.addView(gameView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)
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
                var guard = 0
                while (NativeBridge.nativeTheme() != theme && guard++ < 8) NativeBridge.nativeNextTheme()
            }, 350)
        }
        if (intent.getBooleanExtra("settings", false)) {
            window.decorView.postDelayed({
                startActivity(Intent(this, SettingsActivity::class.java))
            }, 500)
        }
        intent.removeExtra("demo")
        intent.removeExtra("impact")
        intent.removeExtra("hud")
        intent.removeExtra("theme")
        intent.removeExtra("settings")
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

    override fun onDestroy() {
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
