package com.highmolee.venomsymbiote

import android.content.Context
import android.view.Display
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Single source of truth for frame pacing and power modes.
 *
 * The original port invalidated on every display VSYNC (120 fps on X1V), which
 * kept one CPU core busy almost continuously. Frame intervals are expressed in
 * nanoseconds and compared against Choreographer frame timestamps so the
 * cadence stays aligned to the panel's VSYNC at 60/90/120 Hz.
 *
 * MODE_BALANCED (default): game 60 fps, desktop 60 fps (drops to 30 fps when
 * untouched for 20 s), game screen dims after 30 s idle and drops to 30 fps.
 * The window also asks the panel for 60 Hz instead of 120 Hz in this mode.
 * MODE_SAVER: 30 fps game/desktop, idle desktop 20 fps.
 * MODE_PERFORMANCE: use every VSYNC; desktop idle stays at 60 fps.
 */
object PowerPolicy {
    const val MODE_SAVER = 0
    const val MODE_BALANCED = 1
    const val MODE_PERFORMANCE = 2

    const val DESKTOP_IDLE_AFTER_MS = 20_000L
    const val GAME_DIM_AFTER_MS = 30_000L
    const val GAME_DIMMED_INTERVAL_NS = 33_000_000L   // 30 fps while OLED-dimmed

    private const val PREFS = "venom_settings"
    private const val KEY_MODE = "power_mode"

    @Volatile private var mode = MODE_BALANCED
    @Volatile private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        mode = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_MODE, MODE_BALANCED)
            .coerceIn(MODE_SAVER, MODE_PERFORMANCE)
        initialized = true
    }

    fun current(): Int = mode

    fun label(mode: Int = current()): String = when (mode) {
        MODE_SAVER -> "省电 30"
        MODE_PERFORMANCE -> "性能最高"
        else -> "均衡 60"
    }

    /** @return the new mode. */
    @Synchronized
    fun setMode(context: Context, newMode: Int): Int {
        init(context)
        mode = newMode.coerceIn(MODE_SAVER, MODE_PERFORMANCE)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_MODE, mode).apply()
        return mode
    }

    fun cycle(context: Context): Int {
        init(context)
        val next = when (mode) {
            MODE_SAVER -> MODE_BALANCED
            MODE_BALANCED -> MODE_PERFORMANCE
            else -> MODE_SAVER
        }
        return setMode(context, next)
    }

    /** Choreographer threshold: frameTimeNanos - lastTickFrameNanos >= interval. */
    fun gameIntervalNs(): Long = when (current()) {
        MODE_SAVER -> 33_000_000L       // 30 fps
        MODE_PERFORMANCE -> 8_000_000L  // every VSYNC (120 fps on a 120 Hz panel)
        else -> 15_000_000L             // 60 fps
    }

    fun desktopIntervalNs(): Long = when (current()) {
        MODE_SAVER -> 33_000_000L
        MODE_PERFORMANCE -> 8_000_000L
        else -> 15_000_000L
    }

    fun desktopIdleIntervalNs(): Long = when (current()) {
        MODE_SAVER -> 50_000_000L
        MODE_PERFORMANCE -> 15_000_000L
        else -> 33_000_000L
    }

    /**
     * Preferred panel refresh rate. Keeping the panel at 120 Hz while only
     * drawing 60 frames/s wastes display power for no benefit; on X1V the
     * 1644x3840 mode advertises 60 Hz as an alternative refresh rate.
     */
    fun preferredDisplayHz(): Float = when (current()) {
        MODE_PERFORMANCE -> 120f
        else -> 60f
    }

    /**
     * Pick the display mode at the current physical resolution whose refresh
     * rate is closest to the power-mode target. On X1V this selects mode 3
     * (1644x3840@60) for balanced/saver and mode 4 (1644x3840@120) for
     * performance. Returns 0 when the platform exposes no matching mode.
     */
    fun pickDisplayModeId(modes: Array<Display.Mode>?, screenW: Int, screenH: Int): Int {
        if (modes == null || modes.isEmpty()) return 0
        val shortSide = min(screenW, screenH).toLong()
        val longSide = max(screenW, screenH).toLong()
        val matching = modes.filter {
            min(it.physicalWidth, it.physicalHeight).toLong() == shortSide &&
                max(it.physicalWidth, it.physicalHeight).toLong() == longSide
        }
        val pool: List<Display.Mode> = if (matching.isNotEmpty()) matching else modes.toList()
        val target = preferredDisplayHz().toDouble()
        return pool.minByOrNull { mode -> abs(mode.refreshRate.toDouble() - target) }?.modeId ?: 0
    }
}
