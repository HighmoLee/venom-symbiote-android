package com.highmolee.venomsymbiote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.app.Activity
import android.view.Choreographer
import android.view.WindowManager
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import kotlin.math.hypot

/**
 * Full-screen native-resolution canvas. The C++ engine rasterises into a
 * 1644x3840 RGB565 buffer at logical coordinates scaled to panel pixels; this
 * view copies that buffer into a Bitmap and blits it 1:1 on the panel.
 */
class GameView(context: Context) : View(context), SensorEventListener {
    companion object {
        const val FRAME_W = 1644
        const val FRAME_H = 3840
        const val LOGICAL_W = 258f
        const val LOGICAL_H = 603f
        private const val TAG = "VenomGameView"
        private const val G = 9.80665f
    }

    var frameBitmap: Bitmap = Bitmap.createBitmap(FRAME_W, FRAME_H, Bitmap.Config.RGB_565)
        private set
    private var frameW = FRAME_W
    private var frameH = FRAME_H
    private var logicalW = LOGICAL_W
    private var logicalH = LOGICAL_H
    @Volatile private var displayRotation = Surface.ROTATION_0

    private val paint = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
        isDither = false
    }
    private val dst = Rect()

    private var lastNs = 0L
    private var frameCount = 0
    private var fpsWindowStart = 0L
    private var sensorStarted = false
    private val sensorManager by lazy { context.getSystemService(Context.SENSOR_SERVICE) as SensorManager }

    @Volatile var ax = 0f
    @Volatile var ay = 1f
    @Volatile var az = 0f
    /** Set by MainActivity: four-finger tap toggles the floating console. */
    var onOpenConsole: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var longPressFired = false
    private var maxPointers = 1
    private val touchSlop = 24f

    private var tapCount = 0
    private var lastTapUp = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var pendingTap = false
    private var lastInteractionMs = SystemClock.uptimeMillis()
    private var dimmed = false
    private var swallowUp = false

    // VSYNC-aligned frame pacer (replaces unbounded postInvalidateOnAnimation,
    // which ran at the panel's full 120 Hz and kept a CPU core busy).
    private val choreographer by lazy { Choreographer.getInstance() }
    private var frameLoopRunning = false
    private var lastTickFrameNs = 0L
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!frameLoopRunning) return
            if (!DesktopPetMode.active) {
                val targetNs = if (dimmed) PowerPolicy.GAME_DIMMED_INTERVAL_NS
                else PowerPolicy.gameIntervalNs()
                if (lastTickFrameNs == 0L || frameTimeNanos - lastTickFrameNs >= targetNs) {
                    lastTickFrameNs = frameTimeNanos
                    invalidate()
                }
            }
            if (frameLoopRunning) choreographer.postFrameCallback(this)
        }
    }

    private val vibrator: Vibrator by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }

    private val longPressRunnable = Runnable {
        if (!longPressFired && isAttachedToWindow) {
            longPressFired = true
            tapCount = 0
            pendingTap = false
            NativeBridge.nativeToggleHudRepair()
            Log.i(TAG, "long-press: HUD toggle + screen repair")
        }
    }

    private val dispatchTapRunnable = Runnable {
        if (pendingTap && tapCount > 0) {
            pendingTap = false
            val c = tapCount
            tapCount = 0
            NativeBridge.nativeTapAt(lastTapX, lastTapY, c)
        }
    }

    init {
        isFocusable = true
        isClickable = true
        setBackgroundColor(android.graphics.Color.BLACK)
    }

    // ---------------------------------------------------------------- lifecycle
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startSensors()
        lastNs = 0L
        lastInteractionMs = SystemClock.uptimeMillis()
        fpsWindowStart = 0L
        frameCount = 0
        startFrameLoop()
    }

    override fun onDetachedFromWindow() {
        stopFrameLoop()
        stopSensors()
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) startFrameLoop() else stopFrameLoop()
    }

    private fun startFrameLoop() {
        if (frameLoopRunning || !isAttachedToWindow || DesktopPetMode.active) return
        frameLoopRunning = true
        lastTickFrameNs = 0L
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        if (!frameLoopRunning) return
        frameLoopRunning = false
        choreographer.removeFrameCallback(frameCallback)
    }

    /** MainActivity.onPause: stop both VSYNC callbacks and the accelerometer. */
    fun pauseTicking() {
        stopFrameLoop()
        stopSensors()
    }

    fun startSensors() {
        if (sensorStarted) return
        val acc = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (acc != null) {
            sensorManager.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME)
            sensorStarted = true
            Log.i(TAG, "accelerometer registered: ${acc.name}")
        } else {
            Log.w(TAG, "no accelerometer on device")
        }
    }

    fun stopSensors() {
        if (!sensorStarted) return
        sensorManager.unregisterListener(this)
        sensorStarted = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val v = event.values
            val rx = v[0] / G
            val ry = v[1] / G
            val rz = v[2] / G
            // Accelerometer axes are fixed to the natural portrait hardware.
            // Rotate the vector into the current screen frame so world +y is
            // always "down on the display" in landscape too.
            when (displayRotation) {
                Surface.ROTATION_90 -> { ax = -ry; ay = rx; az = rz }
                Surface.ROTATION_180 -> { ax = -rx; ay = -ry; az = rz }
                Surface.ROTATION_270 -> { ax = ry; ay = -rx; az = rz }
                else -> { ax = rx; ay = ry; az = rz }
            }
        }
    }

    /**
     * Called by MainActivity on start and whenever the display rotates.
     * The native viewport/framebuffer must already be switched with
     * NativeBridge.nativeSetViewport(width, height) / nativeInit(...).
     */
    fun applyDisplayOrientation(landscape: Boolean, rotation: Int) {
        displayRotation = rotation
        // Viewport-adaptive: the native side computes logical dimensions and
        // the framebuffer size from the actual display (not hardcoded 1644x3840).
        val newW = NativeBridge.nativeFrameWidth()
        val newH = NativeBridge.nativeFrameHeight()
        val lw = NativeBridge.nativeLogicalWidth()
        val lh = NativeBridge.nativeLogicalHeight()
        if (lw > 0 && lh > 0) { logicalW = lw.toFloat(); logicalH = lh.toFloat() }
        if (newW <= 0 || newH <= 0) return
        if (newW != frameBitmap.width || newH != frameBitmap.height) {
            val old = frameBitmap
            frameBitmap = Bitmap.createBitmap(newW, newH, Bitmap.Config.RGB_565)
            old.recycle()
        }
        frameW = newW
        frameH = newH
        lastNs = 0L
        fpsWindowStart = 0L
        frameCount = 0
        dst.set(0, 0, width, height)
        lastTickFrameNs = 0L
        startFrameLoop()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ------------------------------------------------------------------- drawing
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dst.set(0, 0, w, h)
    }

    override fun onDraw(canvas: Canvas) {
        // While desktop-pet mode is active, DesktopPetMode's overlay owns the
        // native tick loop. The Activity is normally in the background there;
        // when the user returns, onResume() exits desktop mode and kicks us.
        if (DesktopPetMode.active) return
        val now = System.nanoTime()
        var dt = if (lastNs == 0L) 1f / 60f else (now - lastNs) / 1_000_000_000f
        lastNs = now
        if (dt > 0.1f) dt = 0.1f
        if (dt < 0.001f) dt = 0.001f

        val events = NativeBridge.nativeTick(dt, ax, ay, az)
        NativeBridge.nativeBlitFrame(frameBitmap)
        if (dst.width() == frameW && dst.height() == frameH) {
            canvas.drawBitmap(frameBitmap, 0f, 0f, paint)
        } else {
            canvas.drawBitmap(frameBitmap, null, dst, paint)
        }
        if (events != 0) handleEvents(events)

        // OLED protection: after 30 s without touch, dim the panel; first touch only wakes it.
        if (!dimmed && SystemClock.uptimeMillis() - lastInteractionMs > PowerPolicy.GAME_DIM_AFTER_MS) {
            dimmed = true
            lastTickFrameNs = 0L
            setPanelBrightness(0.12f)
        }

        frameCount++
        if (fpsWindowStart == 0L) fpsWindowStart = now
        val elapsed = (now - fpsWindowStart) / 1e9f
        if (elapsed >= 10f) {
            Log.i(TAG, "frames=$frameCount in %.2fs -> %.1f fps".format(elapsed, frameCount / elapsed))
            frameCount = 0
            fpsWindowStart = now
        }
    }

    /** Restart the redraw loop after returning from desktop-pet mode/paused state. */
    fun resumeTicking() {
        if (!isAttachedToWindow || DesktopPetMode.active) return
        startSensors()
        lastNs = 0L
        lastInteractionMs = SystemClock.uptimeMillis()
        fpsWindowStart = 0L
        frameCount = 0
        lastTickFrameNs = 0L
        startFrameLoop()
    }

    private fun handleEvents(events: Int) {
        if (events and 1 != 0) vibrateOneShot(12, 110)            // TICK
        if (events and 2 != 0) vibrateOneShot(18, 140)            // SLING
        if (events and 4 != 0) vibrateOneShot(28, 190)            // SPLAT
        if (events and 8 != 0) {                                  // JOLT_DOUBLE
            vibrateWave(longArrayOf(14, 18, 16), intArrayOf(200, 0, 160))
        }
        if (events and 16 != 0) vibrateOneShot(32, 170)           // SWALLOW
        if (events and 32 != 0) vibrateOneShot(85, 210)           // LONG_PULSE
    }

    private fun vibrateOneShot(ms: Long, amp: Int) {
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, amp.coerceIn(1, 255)))
        } catch (t: Throwable) {
            Log.w(TAG, "vibrate failed", t)
        }
    }

    private fun setPanelBrightness(value: Float) {
        val act = context as? Activity ?: return
        try {
            val lp = act.window.attributes
            lp.screenBrightness = value
            act.window.attributes = lp
        } catch (_: Throwable) {
        }
    }

    private fun vibrateWave(timings: LongArray, amps: IntArray) {
        try {
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
        } catch (t: Throwable) {
            Log.w(TAG, "vibrate failed", t)
        }
    }

    // -------------------------------------------------------------------- touch
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastInteractionMs = SystemClock.uptimeMillis()
                lastTickFrameNs = 0L
                if (dimmed) {
                    dimmed = false
                    lastTickFrameNs = 0L
                    swallowUp = true
                    setPanelBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                    return true
                }
                swallowUp = false
                downX = event.x
                downY = event.y
                downTime = event.eventTime
                longPressFired = false
                maxPointers = 1
                handler.removeCallbacks(longPressRunnable)
                handler.postDelayed(longPressRunnable, 600)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPointers = maxOf(maxPointers, event.pointerCount)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!longPressFired && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    handler.removeCallbacks(longPressRunnable)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                return true
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                val multi = maxPointers
                maxPointers = 1
                if (swallowUp) {
                    swallowUp = false
                    return true
                }
                if (longPressFired) return true
                if (multi >= 2) {
                    // 2 fingers = upstream BtnA impact test; 3 = next theme; 4 = settings.
                    when {
                        multi == 2 -> NativeBridge.nativeTriggerImpactTest()
                        multi == 3 -> NativeBridge.nativeNextTheme()
                        else -> onOpenConsole?.invoke()
                    }
                    tapCount = 0
                    pendingTap = false
                    return true
                }
                val nowUp = event.eventTime
                val lx = event.x * logicalW / width.coerceAtLeast(1)
                val ly = event.y * logicalH / height.coerceAtLeast(1)
                if (pendingTap && nowUp - lastTapUp <= 380) {
                    tapCount++
                    lastTapUp = nowUp
                    lastTapX = lx
                    lastTapY = ly
                } else {
                    tapCount = 1
                    lastTapUp = nowUp
                    lastTapX = lx
                    lastTapY = ly
                    pendingTap = true
                }
                handler.removeCallbacks(dispatchTapRunnable)
                if (tapCount >= 3) {
                    val c = tapCount
                    tapCount = 0
                    pendingTap = false
                    NativeBridge.nativeTapAt(lastTapX, lastTapY, c)
                } else {
                    pendingTap = true
                    handler.postDelayed(dispatchTapRunnable, 380)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
