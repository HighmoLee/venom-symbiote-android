package com.highmolee.venomsymbiote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.Choreographer
import kotlin.math.hypot

/**
 * Plan A desktop pet: a full-screen transparent SYSTEM_ALERT_WINDOW draw layer
 * (never touchable, so every touch outside the pet goes to home/other apps)
 * plus a tiny transparent touch window that follows the skeleton body's
 * bounding box. Only taps that hit the actual silhouette count as taps.
 *
 * The native engine keeps running while MainActivity is in the background;
 * this object owns the tick loop, sensors and both overlay windows. The
 * foreground VenomService keeps the process alive and updates its notification.
 */
object DesktopPetMode {
    private const val TAG = "VenomDesktop"

    @Volatile
    var active: Boolean = false
        private set

    private var runner: Runner? = null

    fun enter(context: Context): Boolean {
        synchronized(this) {
            if (active) return true
            if (!Settings.canDrawOverlays(context)) {
                Log.w(TAG, "enter denied: no SYSTEM_ALERT_WINDOW")
                return false
            }
            val app = context.applicationContext
            val r = Runner(app)
            active = true
            val ok = try {
                r.start()
            } catch (t: Throwable) {
                Log.e(TAG, "start overlay failed", t)
                false
            }
            if (!ok) {
                active = false
                try { r.stop() } catch (_: Throwable) {}
                return false
            }
            runner = r
            VenomService.instance?.refreshNotification()
            Log.i(TAG, "desktop pet mode entered")
            return true
        }
    }

    fun exit(context: Context) {
        synchronized(this) {
            if (!active && runner == null) return
            active = false
            val r = runner
            runner = null
            try { r?.stop() } catch (t: Throwable) { Log.w(TAG, "stop overlay", t) }
            VenomService.instance?.refreshNotification()
            Log.i(TAG, "desktop pet mode exited")
        }
    }

    private class Runner(private val context: Context) {
        private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        private val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        private val handler = Handler(Looper.getMainLooper())
        private val choreographer = Choreographer.getInstance()

        private var drawView: DesktopDrawView? = null
        private var touchView: DesktopTouchView? = null
        private var drawLp: WindowManager.LayoutParams? = null
        private var touchLp: WindowManager.LayoutParams? = null
        private var frameBitmap: Bitmap? = null

        private var screenW = 0
        private var screenH = 0
        private var landscape = false
        private var displayRotation = Surface.ROTATION_0
        private var running = false
        private var lastNs = 0L
        private var lastInteractionMs = 0L
        private val bbox = IntArray(4)
        private var touchWindowVisible = false
        private val touchBaseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        @Volatile private var ax = 0f
        @Volatile private var ay = 1f
        @Volatile private var az = 0f

        private val vibrator: Vibrator? by lazy {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                }
            } catch (_: Throwable) { null }
        }

        private var lastTickFrameNs = 0L
        /**
         * VSYNC-aligned desktop loop. Handler postDelayed jittered against the
         * panel's refresh rate (60Hz panels halved the cadence to ~35 fps when
         * a 13ms timer missed every other vsync). Choreographer gives one
         * stable ~16.7ms tick on 60Hz and every 2nd frame on 120Hz.
         */
        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                val idle = SystemClock.uptimeMillis() - lastInteractionMs >= PowerPolicy.DESKTOP_IDLE_AFTER_MS
                val targetNs = if (idle) PowerPolicy.desktopIdleIntervalNs()
                else PowerPolicy.desktopIntervalNs()
                if (lastTickFrameNs == 0L || frameTimeNanos - lastTickFrameNs >= targetNs) {
                    lastTickFrameNs = frameTimeNanos
                    tick()
                }
                if (running) choreographer.postFrameCallback(this)
            }
        }

        private val sensorListener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
                val v = event.values
                val rx = v[0] / 9.80665f
                val ry = v[1] / 9.80665f
                val rz = v[2] / 9.80665f
                when (displayRotation) {
                    Surface.ROTATION_90 -> { ax = -ry; ay = rx; az = rz }
                    Surface.ROTATION_180 -> { ax = -rx; ay = -ry; az = rz }
                    Surface.ROTATION_270 -> { ax = ry; ay = -rx; az = rz }
                    else -> { ax = rx; ay = ry; az = rz }
                }
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        private fun currentRotation(): Int {
            return try {
                displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
            } catch (_: Throwable) { Surface.ROTATION_0 }
        }

        private fun makeDrawParams(w: Int, h: Int): WindowManager.LayoutParams {
            val lp = WindowManager.LayoutParams(
                w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = 0
            lp.y = 0
            lp.alpha = 1.0f
            lp.preferredRefreshRate = PowerPolicy.preferredDisplayHz()
            val modeId = PowerPolicy.pickDisplayModeId(
                displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes, w, h)
            if (modeId != 0) lp.preferredDisplayModeId = modeId
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            lp.setTitle("VenomDesktopDraw")
            return lp
        }

        private fun makeTouchParams(): WindowManager.LayoutParams {
            val lp = WindowManager.LayoutParams(
                1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                touchBaseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = 0
            lp.y = 0
            lp.alpha = 1.0f
            lp.preferredRefreshRate = PowerPolicy.preferredDisplayHz()
            val modeId = PowerPolicy.pickDisplayModeId(
                displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes, screenW, screenH)
            if (modeId != 0) lp.preferredDisplayModeId = modeId
            lp.setTitle("VenomDesktopTouch")
            return lp
        }

        fun start(): Boolean {
            PowerPolicy.init(context.applicationContext)
            val dm = context.resources.displayMetrics
            screenW = dm.widthPixels
            screenH = dm.heightPixels
            landscape = screenW > screenH
            displayRotation = currentRotation()
            NativeBridge.nativeSetViewport(screenW, screenH)
            val fw = NativeBridge.nativeFrameWidth()
            val fh = NativeBridge.nativeFrameHeight()
            if (fw <= 0 || fh <= 0) return false
            val step = NativeBridge.nativeArgbStep().coerceIn(1, 3)
            val bitmap = Bitmap.createBitmap(
                (fw / step).coerceAtLeast(1), (fh / step).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            frameBitmap = bitmap
            val dv = DesktopDrawView(context, bitmap)
            val dlp = makeDrawParams(screenW, screenH)
            wm.addView(dv, dlp)
            drawView = dv
            drawLp = dlp
            val tv = DesktopTouchView(context, handler,
                { rawX, rawY -> hitTestScreen(rawX, rawY) },
                { lastInteractionMs = SystemClock.uptimeMillis() })
            val tlp = makeTouchParams()
            try {
                wm.addView(tv, tlp)
            } catch (t: Throwable) {
                try { wm.removeView(dv) } catch (_: Throwable) {}
                drawView = null
                throw t
            }
            touchView = tv
            touchLp = tlp
            if (Build.VERSION.SDK_INT >= 35) {
                try {
                    dv.setRequestedFrameRate(PowerPolicy.preferredDisplayHz())
                    tv.setRequestedFrameRate(PowerPolicy.preferredDisplayHz())
                } catch (_: Throwable) {}
            }
            val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (acc != null) sm.registerListener(sensorListener, acc, SensorManager.SENSOR_DELAY_GAME)
            running = true
            lastNs = 0L
            lastTickFrameNs = 0L
            lastInteractionMs = SystemClock.uptimeMillis()
            choreographer.postFrameCallback(frameCallback)
            return true
        }

        fun stop() {
            running = false
            handler.removeCallbacksAndMessages(null)
            try { choreographer.removeFrameCallback(frameCallback) } catch (_: Throwable) {}
            try { sm.unregisterListener(sensorListener) } catch (_: Throwable) {}
            try { touchView?.let { wm.removeView(it) } } catch (_: Throwable) {}
            try { drawView?.let { wm.removeView(it) } } catch (_: Throwable) {}
            touchView = null
            drawView = null
            drawLp = null
            touchLp = null
            frameBitmap = null
            touchWindowVisible = false
        }

        private fun tick() {
            try {
                val dm = context.resources.displayMetrics
                val sw = dm.widthPixels
                val sh = dm.heightPixels
                if (sw != screenW || sh != screenH) {
                    screenW = sw
                    screenH = sh
                    landscape = sw > sh
                    NativeBridge.nativeSetViewport(sw, sh)
                    drawLp?.let { lp ->
                        lp.width = sw
                        lp.height = sh
                        drawView?.let { wm.updateViewLayout(it, lp) }
                    }
                }
                displayRotation = currentRotation()
                val fw = NativeBridge.nativeFrameWidth()
                val fh = NativeBridge.nativeFrameHeight()
                val step = NativeBridge.nativeArgbStep().coerceIn(1, 3)
                val bw = (fw / step).coerceAtLeast(1)
                val bh = (fh / step).coerceAtLeast(1)
                var bmp = frameBitmap
                if (bmp == null || bmp.width != bw || bmp.height != bh) {
                    val old = bmp
                    bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                    frameBitmap = bmp
                    drawView?.setFrameBitmap(bmp)
                    old?.recycle()
                }
                val now = System.nanoTime()
                var dt = if (lastNs == 0L) 1f / 60f else (now - lastNs) / 1_000_000_000f
                lastNs = now
                if (dt > 0.1f) dt = 0.1f
                if (dt < 0.001f) dt = 0.001f
                val events = NativeBridge.nativeTick(dt, ax, ay, az)
                if (events != 0) handleEvents(events)
                if (NativeBridge.nativeBlitFrameArgb(bmp)) drawView?.invalidate()
                updateTouchWindow()
            } catch (t: Throwable) {
                Log.w(TAG, "desktop tick failed", t)
            }
        }

        private fun updateTouchWindow() {
            val tv = touchView ?: return
            val lp = touchLp ?: return
            val ok = NativeBridge.nativeTouchBBox(bbox)
            if (!ok) {
                if (touchWindowVisible) {
                    lp.x = 0; lp.y = 0; lp.width = 1; lp.height = 1
                    lp.flags = touchBaseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    try { wm.updateViewLayout(tv, lp) } catch (_: Throwable) {}
                    touchWindowVisible = false
                }
                return
            }
            // Native bbox is in framebuffer pixels (fixed 1644x3840, or swapped
            // in landscape). If the display runs at another resolution the
            // draw layer scales the bitmap, so the touch window must scale too.
            val fw = NativeBridge.nativeFrameWidth().coerceAtLeast(1)
            val fh = NativeBridge.nativeFrameHeight().coerceAtLeast(1)
            val sx = screenW.toFloat() / fw.toFloat()
            val sy = screenH.toFloat() / fh.toFloat()
            val l = (bbox[0] * sx).toInt().coerceIn(0, (screenW - 1).coerceAtLeast(0))
            val t = (bbox[1] * sy).toInt().coerceIn(0, (screenH - 1).coerceAtLeast(0))
            val r = kotlin.math.ceil(bbox[2] * sx).toInt().coerceIn(l + 1, screenW)
            val b = kotlin.math.ceil(bbox[3] * sy).toInt().coerceIn(t + 1, screenH)
            val w = (r - l).coerceAtLeast(1)
            val h = (b - t).coerceAtLeast(1)
            if (!touchWindowVisible || lp.x != l || lp.y != t || lp.width != w || lp.height != h) {
                lp.x = l; lp.y = t; lp.width = w; lp.height = h
                lp.flags = touchBaseFlags
                try { wm.updateViewLayout(tv, lp) } catch (_: Throwable) {}
                touchWindowVisible = true
            }
        }

        /** Screen px -> framebuffer px for the native silhouette hit-test. */
        private fun hitTestScreen(rawX: Float, rawY: Float): Boolean {
            val fw = NativeBridge.nativeFrameWidth().coerceAtLeast(1)
            val fh = NativeBridge.nativeFrameHeight().coerceAtLeast(1)
            val fx = (rawX * fw.toFloat() / screenW.coerceAtLeast(1).toFloat()).toInt()
            val fy = (rawY * fh.toFloat() / screenH.coerceAtLeast(1).toFloat()).toInt()
            val hit = NativeBridge.nativeHitTest(fx, fy)
            Log.d(TAG, "hit raw=(${rawX.toInt()},${rawY.toInt()}) -> frame=($fx,$fy) " +
                "frame=${fw}x${fh} screen=${screenW}x${screenH} hit=$hit")
            return hit
        }

        private fun handleEvents(events: Int) {
            val v = vibrator ?: return
            try {
                when {
                    events and 32 != 0 -> v.vibrate(VibrationEffect.createOneShot(85, 210))
                    events and 16 != 0 -> v.vibrate(VibrationEffect.createOneShot(32, 170))
                    events and 8 != 0 -> v.vibrate(VibrationEffect.createWaveform(longArrayOf(14, 18, 16), intArrayOf(200, 0, 160), -1))
                    events and 4 != 0 -> v.vibrate(VibrationEffect.createOneShot(28, 190))
                    events and 2 != 0 -> v.vibrate(VibrationEffect.createOneShot(18, 140))
                    events and 1 != 0 -> v.vibrate(VibrationEffect.createOneShot(12, 110))
                }
            } catch (_: Throwable) {}
        }
    }

    /** Full-screen, non-touchable transparent bitmap layer. */
    private class DesktopDrawView(context: Context, bitmap: Bitmap) : View(context) {
        private var bmp: Bitmap? = bitmap
        private val paint = Paint().apply {
            isAntiAlias = false
            isFilterBitmap = false
            isDither = false
        }
        private val dst = Rect()

        fun setFrameBitmap(b: Bitmap) { bmp = b; invalidate() }

        override fun onDraw(canvas: Canvas) {
            val b = bmp ?: return
            if (width == b.width && height == b.height) {
                canvas.drawBitmap(b, 0f, 0f, paint)
            } else {
                dst.set(0, 0, width, height)
                canvas.drawBitmap(b, null, dst, paint)
            }
        }
    }

    /**
     * Tiny transparent window that follows the skeleton bounding box. Touches
     * outside this window go directly to the home screen/other apps. Inside
     * the window only taps whose screen coordinate is inside the actual
     * silhouette are counted (single/double/triple -> native tap handler).
     */
    private class DesktopTouchView(
        context: Context,
        private val handler: Handler,
        private val hitTest: (Float, Float) -> Boolean,
        private val onInteraction: () -> Unit,
    ) : View(context) {
        private var tapCount = 0
        private var lastTapUp = 0L
        private var lastX = 0f
        private var lastY = 0f
        private var pending = false
        private var downHit = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var downTime = 0L
        private var movedTooFar = false
        private val touchSlop = 24f * context.resources.displayMetrics.density

        private val dispatchTap = Runnable {
            if (pending && tapCount > 0) {
                pending = false
                val c = tapCount
                tapCount = 0
                Log.i(TAG, "tap x$c at ($lastX,$lastY)")
                NativeBridge.nativeTapAt(lastX, lastY, c)
            }
        }

        init {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            onInteraction()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downHit = hitTest(event.rawX, event.rawY)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downTime = SystemClock.uptimeMillis()
                    movedTooFar = false
                    Log.d(TAG, "touch down raw=(${event.rawX.toInt()},${event.rawY.toInt()}) hit=$downHit")
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    downHit = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount > 1 ||
                        hypot(event.rawX - downRawX, event.rawY - downRawY) > touchSlop) {
                        movedTooFar = true
                        downHit = false
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val now = SystemClock.uptimeMillis()
                    if (downHit && !movedTooFar && event.pointerCount == 1 &&
                        now - downTime <= 600 &&
                        hitTest(event.rawX, event.rawY)) {
                        val x = event.rawX
                        val y = event.rawY
                        if (pending && now - lastTapUp <= 380) {
                            tapCount++
                        } else {
                            tapCount = 1
                        }
                        lastTapUp = now
                        lastX = x
                        lastY = y
                        pending = true
                        handler.removeCallbacks(dispatchTap)
                        if (tapCount >= 3) {
                            val c = tapCount
                            tapCount = 0
                            pending = false
                            Log.i(TAG, "tap x$c at ($x,$y)")
                            NativeBridge.nativeTapAt(x, y, c)
                        } else {
                            handler.postDelayed(dispatchTap, 380)
                        }
                    }
                    downHit = false
                    return true
                }
                MotionEvent.ACTION_CANCEL -> { downHit = false; return true }
            }
            return true
        }
    }
}
