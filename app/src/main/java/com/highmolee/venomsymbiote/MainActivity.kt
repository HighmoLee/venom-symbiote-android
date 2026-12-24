package com.highmolee.venomsymbiote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast

class MainActivity : Activity() {
    companion object {
        private const val TAG = "VenomMain"
        private const val REQ_PERMS = 100
        private const val REQ_OVERLAY = 101
        @Volatile var alive: Boolean = false
    }

    private lateinit var gameView: GameView
    private lateinit var console: ConsoleOverlay
    private lateinit var root: FrameLayout
    private var lastLandscape = false
    private var lastRotation = Surface.ROTATION_0
    private var lastViewportW = 0
    private var lastViewportH = 0
    private var pendingDesktopEntry = false
    private var suppressAutoDesktopOnLeave = false
    private var backCallback: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alive = true
        LlmWorker.init(applicationContext)
        PowerPolicy.init(applicationContext)
        val rotation = currentDisplayRotation()
        val vp0 = currentViewportSize()
        val landscape = vp0.first > vp0.second ||
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        var vpW = vp0.first
        var vpH = vp0.second
        if ((vpW > vpH) != landscape) { val t = vpW; vpW = vpH; vpH = t }
        lastRotation = rotation
        lastLandscape = landscape
        lastViewportW = vpW
        lastViewportH = vpH
        Log.i(TAG, "initial viewport ${vpW}x${vpH} rotation=$rotation")
        NativeBridge.nativeInit(filesDir.absolutePath, vpW, vpH)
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
        applyPowerPolicyToWindow()
        enterImmersive()

        startForegroundService()
        ensurePermissions()
        handleIntentExtras(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = android.window.OnBackInvokedCallback { handleSystemBack() }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentExtras(intent)
        // Explicitly leaving desktop mode via a new intent (notification /
        // launcher while already resumed) must also work after <1.5 s; don't
        // rely on onResume only.
        if (DesktopPetMode.active) {
            pendingDesktopEntry = false
            DesktopPetMode.exit(applicationContext)
            if (this::gameView.isInitialized) gameView.resumeTicking()
            if (this::console.isInitialized) syncOrientationFromDisplay()
        }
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

    private fun currentViewportSize(): Pair<Int, Int> {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = windowManager.currentWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) return Pair(b.width(), b.height())
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getRealMetrics(dm)
                if (dm.widthPixels > 0 && dm.heightPixels > 0) return Pair(dm.widthPixels, dm.heightPixels)
            }
        } catch (_: Throwable) {}
        val dm = resources.displayMetrics
        return Pair(dm.widthPixels, dm.heightPixels)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val rotation = currentDisplayRotation()
        val landscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        val vp0 = currentViewportSize()
        var vpW = vp0.first
        var vpH = vp0.second
        if ((vpW > vpH) != landscape) { val t = vpW; vpW = vpH; vpH = t }
        if (landscape == lastLandscape && rotation == lastRotation &&
            vpW == lastViewportW && vpH == lastViewportH) return
        applyOrientationChange(vpW, vpH, landscape, rotation)
    }

    private fun applyOrientationChange(vpW: Int, vpH: Int, landscape: Boolean, rotation: Int) {
        Log.i(TAG, "viewport change: ${vpW}x${vpH} landscape=$landscape rotation=$rotation")
        NativeBridge.nativeSetViewport(vpW, vpH)
        lastLandscape = landscape
        lastRotation = rotation
        lastViewportW = vpW
        lastViewportH = vpH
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

    private fun syncOrientationFromDisplay() {
        val rotation = currentDisplayRotation()
        val vp0 = currentViewportSize()
        var vpW = vp0.first
        var vpH = vp0.second
        val landscape = vpW > vpH ||
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if ((vpW > vpH) != landscape) { val t = vpW; vpW = vpH; vpH = t }
        if (landscape != lastLandscape || rotation != lastRotation ||
            vpW != lastViewportW || vpH != lastViewportH) {
            applyOrientationChange(vpW, vpH, landscape, rotation)
        }
    }

    /** Leaving via Home/task switch/our Back handler should enter desktop-pet mode. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isFinishing || DesktopPetMode.active || pendingDesktopEntry || suppressAutoDesktopOnLeave) return
        if (!Settings.canDrawOverlays(this)) {
            Log.i(TAG, "leave app: overlay permission not granted, staying in normal mode")
            return
        }
        enterDesktopPetMode()
    }

    /** Our own jumps to external settings/browser must not trigger auto desktop mode. */
    override fun startActivity(intent: Intent) {
        suppressAutoDesktopOnLeave = true
        super.startActivity(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int) {
        suppressAutoDesktopOnLeave = true
        super.startActivityForResult(intent, requestCode)
    }

    override fun onResume() {
        super.onResume()
        if (pendingDesktopEntry) {
            // Returned from the overlay permission screen: let this onResume
            // finish first, then enter desktop mode from here (never exit on
            // this same resume).
            pendingDesktopEntry = false
            enterDesktopPetMode()
        } else if (DesktopPetMode.active) {
            DesktopPetMode.exit(applicationContext)
        }
        if (this::gameView.isInitialized) gameView.resumeTicking()
        if (this::console.isInitialized) syncOrientationFromDisplay()
        applyPowerPolicyToWindow()
        maybeStartAudio()
        suppressAutoDesktopOnLeave = false
    }

    override fun onPause() {
        super.onPause()
        if (this::gameView.isInitialized) gameView.pauseTicking()
        // Desktop mode keeps the microphone for audio-reactive behaviour.
        // Normal backgrounding (external browser/settings/screen off) releases
        // the AudioRecord; onResume starts it again if permission remains.
        if (!DesktopPetMode.active) {
            try { AudioReader.stop() } catch (_: Throwable) {}
        }
    }

    /** Called on resume and whenever the console cycles the power mode. */
    fun applyPowerPolicyToWindow() {
        try {
            val lp = window.attributes
            val preferred = PowerPolicy.preferredDisplayHz()
            val display = getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
            val modes = display?.supportedModes
            val dm = resources.displayMetrics
            val modeId = PowerPolicy.pickDisplayModeId(modes, dm.widthPixels, dm.heightPixels)
            if (lp.preferredRefreshRate != preferred || (modeId != 0 && lp.preferredDisplayModeId != modeId)) {
                lp.preferredRefreshRate = preferred
                if (modeId != 0) lp.preferredDisplayModeId = modeId
                window.attributes = lp
            }
        } catch (_: Throwable) {}
    }

    /** Called by the floating console's "桌宠形态" button. */
    fun requestDesktopPetMode() {
        if (DesktopPetMode.active) return
        if (!Settings.canDrawOverlays(this)) {
            try {
                startActivityForResult(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")), REQ_OVERLAY)
            } catch (t: Throwable) {
                Toast.makeText(this, "无法打开悬浮窗权限设置", Toast.LENGTH_SHORT).show()
            }
            return
        }
        enterDesktopPetMode()
    }

    private fun enterDesktopPetMode() {
        if (this::console.isInitialized && console.isExpanded()) console.collapse()
        val ok = DesktopPetMode.enter(applicationContext)
        if (ok) {
            Toast.makeText(this, "桌宠形态已开启 · 点通知可返回应用", Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
        } else {
            Toast.makeText(this, "桌宠形态启动失败（需要悬浮窗权限）", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_OVERLAY) {
            if (Settings.canDrawOverlays(this)) pendingDesktopEntry = true
            else Toast.makeText(this, "未授予「显示在其他应用上层」权限", Toast.LENGTH_SHORT).show()
        }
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
        if (intent.getBooleanExtra("bug", false)) {
            window.decorView.postDelayed({ NativeBridge.nativeSpawnBug() }, 350)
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
        if (intent.getBooleanExtra("desktop", false)) {
            window.decorView.postDelayed({ requestDesktopPetMode() }, 450)
        }
        if (intent.hasExtra("power")) {
            val mode = PowerPolicy.setMode(applicationContext, intent.getIntExtra("power", PowerPolicy.current()))
            Log.i(TAG, "power mode set to ${PowerPolicy.label(mode)} ($mode)")
            applyPowerPolicyToWindow()
        }
        intent.removeExtra("demo")
        intent.removeExtra("bug")
        intent.removeExtra("impact")
        intent.removeExtra("hud")
        intent.removeExtra("theme")
        intent.removeExtra("settings")
        intent.removeExtra("console")
        intent.removeExtra("desktop")
        intent.removeExtra("power")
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
        handleSystemBack()
    }

    /** Android 13+ predictive-back entry point + legacy Back fallback. */
    private fun handleSystemBack() {
        if (this::console.isInitialized && console.handleBack()) return
        // System Back exits into desktop-pet mode instead of finishing the
        // activity; the pet overlay remains, and the notification can close it.
        if (!DesktopPetMode.active) requestDesktopPetMode()
    }

    override fun onDestroy() {
        alive = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                (backCallback as? android.window.OnBackInvokedCallback)?.let {
                    onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
                }
            } catch (_: Throwable) {}
        }
        if (this::console.isInitialized) console.dispose()
        if (DesktopPetMode.active) {
            // The overlay is now the engine host; the foreground service keeps
            // the process and engine alive until the user returns to the app.
            AudioReader.stop()
            super.onDestroy()
            return
        }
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
