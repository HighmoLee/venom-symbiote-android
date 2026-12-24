package com.highmolee.venomsymbiote

import android.Manifest
import android.app.Activity
import android.content.res.ColorStateList
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.StateSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast

/**
 * In-game translucent debug console -- an Android take on the ESP-Mosaico
 * web console: CRT-green terminal sections (VITAL SIGNS / BEHAVIOUR / HUNT /
 * LLM / DEBUG) in a draggable frosted panel, collapsible to a slim edge tab.
 *
 * It is an ordinary child of the game's FrameLayout (no SYSTEM_ALERT_WINDOW).
 * Touches outside the open panel pass through to the game.
 */
class ConsoleOverlay(
    private val activity: Activity,
    private val gameView: GameView,
) : FrameLayout(activity) {

    companion object {
        private const val PREFS = "venom_settings"
        private const val DEFAULT_URL = "https://open.bigmodel.cn/api/paas/v4/chat/completions"
        private const val DEFAULT_MODEL = "GLM-4.7-Flash"
        private const val URL_DEEPSEEK = "https://api.deepseek.com/chat/completions"
        private const val MODEL_DEEPSEEK = "deepseek-chat"
        private const val MODEL_DEEPSEEK_REASONER = "deepseek-reasoner"
        private const val PROVIDER_ZHIPU = "zhipu"
        private const val PROVIDER_DEEPSEEK = "deepseek"
        private const val PROVIDER_CUSTOM = "custom"

        private val C_INK = Color.rgb(5, 7, 10)
        private val C_VENOM = Color.rgb(141, 255, 42)
        private val C_ACID = Color.rgb(198, 255, 74)
        private val C_VENOM_DIM = Color.rgb(122, 178, 84)
        private val C_BONE = Color.rgb(216, 230, 200)
        private val C_BLOOD = Color.rgb(255, 45, 85)

        private val THEME_NAMES = arrayOf("设计蓝", "纯黑", "暗灰", "霓虹紫")
        private val EMOTIONS = arrayOf("calm", "curious", "alert", "anxious", "agitated", "exhausted", "trusting")
        private val DESIRES = arrayOf("explore", "observe", "cling", "hide", "rest", "interact", "communicate", "recover")
        private val BEHAVIORS = arrayOf("idle", "observe", "peek", "crawl", "approach", "playful", "probe_hunt", "hiding", "startled", "warning", "sleep")
    }

    private val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val density = resources.displayMetrics.density
    private val screenW = resources.displayMetrics.widthPixels
    private val screenH = resources.displayMetrics.heightPixels
    private val isLandscape = screenW > screenH
    private val panelW = if (isLandscape) minOf(screenW, dp(550f)) else (screenW * 0.90f).toInt()
    private val panelH = if (isLandscape) (screenH * 0.90f).toInt() else (screenH * 0.70f).toInt()

    private val handler = Handler(Looper.getMainLooper())
    private var refreshPosted = false
    private val refreshTick = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 700)
        }
    }

    private val panel: LinearLayout
    private val edgeTab: TextView
    private val scrim: View
    private val content: LinearLayout

    private lateinit var chipState: TextView
    private lateinit var chipAudio: TextView
    private lateinit var chipLlm: TextView
    private lateinit var chipTheme: TextView
    private lateinit var statusView: TextView
    private lateinit var micButton: Button
    private lateinit var powerButton: Button

    private lateinit var urlEdit: EditText
    private lateinit var keyEdit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var enabledBox: CheckBox
    private lateinit var providerNote: TextView
    private val providerButtons = HashMap<String, Button>()
    private var selectedProvider = PROVIDER_ZHIPU

    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()
    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private fun roundBg(fill: Int, stroke: Int = 0, strokeW: Float = 1f, radius: Float = 10f): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
            if (stroke != 0) setStroke(dp(strokeW).coerceAtLeast(1), stroke)
        }
    }

    private fun buttonBg(neon: Boolean, pressed: Boolean): Drawable {
        val r = dp(9).toFloat()
        return if (neon) {
            if (pressed) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = r
                    setColor(Color.argb(220, 141, 255, 42))
                    setStroke(dp(1), Color.argb(255, 198, 255, 74))
                }
            } else {
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.argb(48, 141, 255, 42), Color.argb(14, 141, 255, 42))).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = r
                    setStroke(dp(1), Color.argb(96, 141, 255, 42))
                }
            }
        } else {
            if (pressed) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = r
                    setColor(Color.argb(220, 216, 230, 200))
                    setStroke(dp(1), C_BONE)
                }
            } else {
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.argb(20, 216, 230, 200), Color.argb(6, 216, 230, 200))).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = r
                    setStroke(dp(1), Color.argb(56, 216, 230, 200))
                }
            }
        }
    }

    private fun buttonBgList(neon: Boolean): StateListDrawable {
        val s = StateListDrawable()
        s.addState(intArrayOf(android.R.attr.state_pressed), buttonBg(neon, true))
        s.addState(StateSet.WILD_CARD, buttonBg(neon, false))
        return s
    }

    private fun buttonTextColors(neon: Boolean): ColorStateList {
        val pressed = Color.rgb(4, 18, 10)
        val normal = if (neon) C_ACID else C_BONE
        return ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
            intArrayOf(pressed, normal)
        )
    }

    private fun makeButton(label: String, neon: Boolean = true, textSp: Float = 11.5f,
                           action: () -> Unit): Button {
        return Button(activity).apply {
            text = label
            isAllCaps = false
            textSize = textSp
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(buttonTextColors(neon))
            background = buttonBgList(neon)
            stateListAnimator = null
            minimumWidth = 0
            minimumHeight = 0
            minWidth = 0
            minHeight = 0
            setPadding(dp(3), dp(8), dp(3), dp(8))
            setOnClickListener { action() }
        }
    }

    private fun makeChip(): TextView {
        return TextView(activity).apply {
            textSize = 10.5f
            setTextColor(C_VENOM)
            gravity = Gravity.CENTER
            maxLines = 1
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            background = roundBg(Color.argb(14, 141, 255, 42), Color.argb(82, 141, 255, 42), 1f, 999f)
        }
    }

    private fun label(text: String, sizeSp: Float = 10.5f, color: Int = C_VENOM_DIM): TextView {
        return TextView(activity).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            letterSpacing = 0.08f
            setPadding(0, dp(5), 0, dp(3))
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
    }

    private fun fire(action: () -> Unit, toastMsg: String? = null) {
        try {
            action()
            if (toastMsg != null) toast(toastMsg)
            refreshStatus()
        } catch (t: Throwable) {
            toast("失败：${t.message}")
        }
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = false

        panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            // More see-through than before: panel 69% opaque + sections ~9%
            // => ~72% total, so the symbiote behind remains visible.
            background = roundBg(Color.argb(176, 5, 10, 7), Color.argb(118, 141, 255, 42), 1.5f, 15f)
            elevation = dp(18).toFloat()
            clipChildren = true
            setPadding(0, 0, 0, dp(4))
        }

        // ---------------------------------------------------------------- header
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(10), dp(8), dp(6))
            isClickable = true
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(activity).apply {
            text = "S Y M B I O T E"
            textSize = 20f
            setTextColor(C_VENOM)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
            setShadowLayer(14f, 0f, 0f, Color.argb(170, 141, 255, 42))
            includeFontPadding = false
        }
        val subtitle = TextView(activity).apply {
            text = "共生体 · 毒液宠物 · 本机调试台"
            textSize = 10f
            setTextColor(C_VENOM_DIM)
            letterSpacing = 0.10f
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(title)
        titleCol.addView(subtitle)
        header.addView(titleCol)
        val collapseBtn = makeButton("收起 ▸", neon = false, textSp = 11f) { collapse() }
        header.addView(collapseBtn, LinearLayout.LayoutParams(dp(70), ViewGroup.LayoutParams.WRAP_CONTENT))

        // drag the whole panel by its header
        val drag = object : View.OnTouchListener {
            private var startX = 0f
            private var startY = 0f
            private var startLeft = 0
            private var startTop = 0
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                val lp = panel.layoutParams as FrameLayout.LayoutParams
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = e.rawX; startY = e.rawY
                        startLeft = lp.leftMargin; startTop = lp.topMargin
                        v.isPressed = true
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val nx = (startLeft + (e.rawX - startX)).toInt().coerceIn(0, (screenW - lp.width).coerceAtLeast(0))
                        val ny = (startTop + (e.rawY - startY)).toInt().coerceIn(0, (screenH - lp.height).coerceAtLeast(0))
                        lp.leftMargin = nx
                        lp.topMargin = ny
                        panel.layoutParams = lp
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        return true
                    }
                }
                return false
            }
        }
        header.setOnTouchListener(drag)
        panel.addView(header, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(2), dp(9), dp(8))
        }
        scroll.addView(content)
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ------------------------------------------------------------- edge tab
        edgeTab = TextView(activity).apply {
            text = "●\n调\n试\n台"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(C_VENOM)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(10f, 0f, 0f, Color.argb(180, 141, 255, 42))
            setLineSpacing(0f, 0.95f)
            setPadding(dp(6), dp(12), dp(6), dp(12))
            background = roundBg(Color.argb(210, 6, 14, 7), Color.argb(130, 141, 255, 42), 1f, 10f)
            setOnClickListener { show() }
        }

        // Full-screen transparent catcher behind the panel: while the console
        // is open, a tap outside the panel collapses it to the edge tab. It is
        // GONE when collapsed, so game touches pass through normally.
        scrim = View(activity).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { collapse() }
            visibility = View.GONE
        }
        addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        addView(edgeTab, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(2) })
        addView(panel, FrameLayout.LayoutParams(panelW, panelH, Gravity.TOP or Gravity.START).apply {
            leftMargin = (screenW - panelW) / 2
            topMargin = if (isLandscape) (screenH - panelH) / 2 else (screenH - panelH) * 4 / 10
        })

        buildContent()
        refreshStatus()

        // starts collapsed: only the slim edge tab is visible
        panel.visibility = View.GONE
        edgeTab.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- content
    private fun buildContent() {
        // ============================== VITAL SIGNS ==============================
        addSection("VITAL SIGNS / 生命体征") { sec ->
            chipState = makeChip(); chipAudio = makeChip(); chipLlm = makeChip(); chipTheme = makeChip()
            sec.addView(chipRow(chipState, chipAudio))
            sec.addView(chipRow(chipLlm, chipTheme))
            statusView = TextView(activity).apply {
                textSize = 12f
                setTextColor(C_BONE)
                setLineSpacing(dp(3).toFloat(), 1f)
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                setPadding(0, dp(7), 0, 0)
            }
            sec.addView(statusView)
        }

        // ============================== BEHAVIOUR ================================
        addSection("BEHAVIOUR / 行为注入") { sec ->
            val items = listOf(
                "潜行 CRAWL" to { NativeBridge.nativeDemo("crawl") },
                "蠕动 CREEP" to { NativeBridge.nativeDemo("creep") },
                "荡摆 SWING" to { NativeBridge.nativeDemo("swing") },
                "玩球 BALL" to { NativeBridge.nativeDemo("ball_play") },
                "窥视 PEEK" to { NativeBridge.nativeDemo("peek") },
                "休眠 SLEEP" to { NativeBridge.nativeDemo("sleep") },
                "弹跳 BOUNCE" to { NativeBridge.nativeDemo("bounce") },
                "翻滚 ROLL" to { NativeBridge.nativeDemo("roll") },
                "倒挂 BAT" to { NativeBridge.nativeDemo("bat_hang") },
                "捕尘 DUST" to { NativeBridge.nativeDemo("catch_dust") },
                "激怒 IRRITATE" to { NativeBridge.nativeDemo("irritate") },
                "触碰应激 STIM" to { NativeBridge.nativeStimContact() },
            )
            addGrid(sec, items, cols = 3)

            sec.addView(label("喂一条心声", 11f))
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val echoEdit = EditText(activity).apply {
                hint = "例：玻璃外的光在动"
                textSize = 12.5f
                setTextColor(C_BONE)
                setHintTextColor(Color.argb(150, 122, 178, 84))
                background = roundBg(Color.argb(190, 0, 0, 0), Color.argb(96, 141, 255, 42), 1f, 8f)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT
            }
            row.addView(echoEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
            row.addView(makeButton("注入", neon = true, textSp = 12f) {
                val t = echoEdit.text.toString().trim()
                if (t.isEmpty()) toast("先写一句心声")
                else { NativeBridge.nativeFeedEcho(t); echoEdit.setText(""); toast("注入心声：$t") }
            }, LinearLayout.LayoutParams(dp(68), ViewGroup.LayoutParams.WRAP_CONTENT))
            sec.addView(row)
        }

        // ================================ HUNT ====================================
        addSection("HUNT / 捕食") { sec ->
            addGrid(sec, listOf(
                "投放虫子" to { NativeBridge.nativeSpawnBug(); toast("已投放小虫") },
                "长舌 TONGUE" to { NativeBridge.nativeHunt(0); toast("长舌捕食") },
                "触手 TENTACLE" to { NativeBridge.nativeHunt(1); toast("触手捕食") },
                "粘液 MUCUS" to { NativeBridge.nativeHunt(2); toast("粘液捕食") },
            ), cols = 3, neon = false)
        }

        // ============================ SYMBOL / 符号 ===============================
        addSection("SYMBOL / 符号喷射（原版 13 种）") { sec ->
            sec.addView(label("与上游 FluidSymbolSystem::trigger 的全部类型一一对应；原版串口 symbol <type> 可用的这里都有。", 10f))
            addGrid(sec, SymbolCatalog.ALL.map { spec ->
                spec.label to {
                    NativeBridge.nativeEmitSymbol(spec.type)
                    toast("喷出 ${spec.label}（${spec.type}）· 原版触发：${spec.note}")
                }
            }, cols = 3, neon = true)
        }

        // ================================= LLM ====================================
        addSection("LLM / 母星共鸣") { sec ->
            buildLlmSection(sec)
        }

        // ================================ DEBUG ===================================
        addSection("DEBUG / 调试") { sec ->
            addGrid(sec, listOf(
                "切换 HUD·修复" to { NativeBridge.nativeToggleHudRepair(); toast("HUD → ${NativeBridge.nativeHudMode()} · 屏幕已修复") },
                "换主题 →" to { NativeBridge.nativeNextTheme(); toast("主题：${THEME_NAMES.getOrElse(NativeBridge.nativeTheme()) { "?" }}") },
                "撞击测试" to { NativeBridge.nativeTriggerImpactTest(); toast("已触发撞击物理") },
                "问模型一次" to { NativeBridge.nativeLlmRequestNow(); toast("已请求母星共鸣") },
                "桌宠形态 →" to { (activity as? MainActivity)?.requestDesktopPetMode() },
            ), cols = 3, neon = false)
            powerButton = makeButton("性能：…", neon = false, textSp = 11.5f) {
                PowerPolicy.cycle(activity)
                (activity as? MainActivity)?.applyPowerPolicyToWindow()
                refreshStatus()
                Toast.makeText(activity, "性能模式：${PowerPolicy.label()}（游戏/桌宠帧率已更新）", Toast.LENGTH_SHORT).show()
            }
            sec.addView(powerButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })
            micButton = makeButton("麦克风：…", neon = false, textSp = 11.5f) { toggleMic() }
            sec.addView(micButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            })

            sec.addView(label("主题快捷切换（会保存）", 10.5f))
            val themeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in THEME_NAMES.indices) {
                val b = makeButton(THEME_NAMES[i], neon = false, textSp = 11f) { applyTheme(i) }
                themeRow.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = if (i == 0) 0 else dp(3)
                })
            }
            sec.addView(themeRow)
        }

        val footer = TextView(activity).apply {
            text = "拖标题栏移动 · 右上「收起」贴边隐藏 · 四指轻点屏幕 / 通知栏「调试台」再次打开\n文本输入需要点一下输入框；修改完 LLM 后点「保存设置」。"
            textSize = 10f
            setTextColor(Color.argb(180, 122, 178, 84))
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }
        content.addView(footer)
    }

    private fun chipRow(a: TextView, b: TextView): LinearLayout {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(a, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(3) })
        row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) }
        return row
    }

    private fun addSection(title: String, block: (LinearLayout) -> Unit) {
        val sec = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = roundBg(Color.argb(22, 0, 0, 0), Color.argb(68, 141, 255, 42), 1f, 12f)
        }
        val h = TextView(activity).apply {
            text = title
            textSize = 11f
            setTextColor(C_VENOM_DIM)
            letterSpacing = 0.16f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(0, 0, 0, dp(6))
        }
        sec.addView(h)
        block(sec)
        content.addView(sec, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })
    }

    private fun addGrid(sec: LinearLayout, items: List<Pair<String, () -> Unit>>, cols: Int = 3, neon: Boolean = true) {
        var i = 0
        while (i < items.size) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                val idx = i + c
                if (idx < items.size) {
                    val (text, action) = items[idx]
                    val b = makeButton(text, neon = neon, textSp = if (text.length > 10) 10.5f else 11.5f) { action() }
                    row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        leftMargin = if (c == 0) 0 else dp(3)
                        rightMargin = if (c == cols - 1) 0 else dp(3)
                    })
                } else {
                    row.addView(Space(activity), LinearLayout.LayoutParams(0, 1, 1f))
                }
            }
            sec.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3); bottomMargin = dp(3)
            })
            i += cols
        }
    }

    private fun makeEdit(value: String, hintText: String, password: Boolean = false, uri: Boolean = false): EditText {
        return EditText(activity).apply {
            setText(value)
            hint = hintText
            textSize = 13f
            setTextColor(C_BONE)
            setHintTextColor(Color.argb(140, 122, 178, 84))
            background = roundBg(Color.argb(200, 0, 0, 0), Color.argb(92, 141, 255, 42), 1f, 8f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or
                (if (uri) InputType.TYPE_TEXT_VARIATION_URI else 0) or
                (if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
    }

    private fun buildLlmSection(sec: LinearLayout) {
        val savedUrl = prefs.getString("llm_url", DEFAULT_URL) ?: DEFAULT_URL
        enabledBox = CheckBox(activity).apply {
            text = "启用母星共鸣（低频后台请求）"
            textSize = 12f
            setTextColor(C_BONE)
            isChecked = prefs.getBoolean("llm_enabled", true)
            buttonTintList = ColorStateList.valueOf(C_VENOM)
        }
        sec.addView(enabledBox)

        sec.addView(label("API 地址（OpenAI 兼容 chat/completions）"))
        urlEdit = makeEdit(savedUrl, DEFAULT_URL, uri = true)
        sec.addView(urlEdit)

        sec.addView(label("API Key"))
        keyEdit = makeEdit(prefs.getString("llm_key", "") ?: "", "sk-...", password = true)
        sec.addView(keyEdit)

        sec.addView(label("模型名"))
        modelEdit = makeEdit(prefs.getString("llm_model", DEFAULT_MODEL) ?: DEFAULT_MODEL, DEFAULT_MODEL)
        sec.addView(modelEdit)

        sec.addView(label("服务预设（点一下自动填接口和模型）"))
        val presetRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val presetLabels = linkedMapOf(
            PROVIDER_ZHIPU to "智谱 GLM",
            PROVIDER_DEEPSEEK to "DeepSeek",
            PROVIDER_CUSTOM to "自定义"
        )
        for ((key, text) in presetLabels) {
            val b = makeButton(text, neon = false, textSp = 11.5f) { selectProvider(key, fillFields = true) }
            presetRow.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = if (key == PROVIDER_ZHIPU) 0 else dp(3)
            })
            providerButtons[key] = b
        }
        sec.addView(presetRow)

        providerNote = TextView(activity).apply {
            textSize = 10.5f
            setTextColor(Color.argb(210, 160, 190, 165))
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(4), 0, dp(3))
        }
        sec.addView(providerNote)

        sec.addView(label("DeepSeek 模型快捷选择"))
        val dsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        dsRow.addView(makeButton("deepseek-chat 推荐", neon = false, textSp = 11f) {
            selectProvider(PROVIDER_DEEPSEEK, fillFields = true)
            modelEdit.setText(MODEL_DEEPSEEK)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        dsRow.addView(makeButton("deepseek-reasoner 推理", neon = false, textSp = 11f) {
            selectProvider(PROVIDER_DEEPSEEK, fillFields = true)
            modelEdit.setText(MODEL_DEEPSEEK_REASONER)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(3) })
        sec.addView(dsRow)

        val actionRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        actionRow.addView(makeButton("保存设置", neon = true, textSp = 12f) {
            prefs.edit()
                .putBoolean("llm_enabled", enabledBox.isChecked)
                .putString("llm_url", urlEdit.text.toString().trim())
                .putString("llm_key", keyEdit.text.toString().trim())
                .putString("llm_model", modelEdit.text.toString().trim().ifEmpty { DEFAULT_MODEL })
                .putString("llm_provider", selectedProvider)
                .apply()
            toast("已保存")
            refreshStatus()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(3) })
        actionRow.addView(makeButton("申请 DeepSeek Key ↗", neon = false, textSp = 11f) {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://platform.deepseek.com/api_keys")))
            } catch (t: Throwable) {
                toast("无法打开浏览器")
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(3) })
        sec.addView(actionRow)

        val savedProvider = prefs.getString("llm_provider", null) ?: when {
            savedUrl.contains("deepseek", ignoreCase = true) -> PROVIDER_DEEPSEEK
            savedUrl == DEFAULT_URL -> PROVIDER_ZHIPU
            else -> PROVIDER_CUSTOM
        }
        selectProvider(savedProvider, fillFields = false)
    }

    private fun selectProvider(key: String, fillFields: Boolean) {
        when (key) {
            PROVIDER_DEEPSEEK -> {
                if (fillFields) {
                    urlEdit.setText(URL_DEEPSEEK)
                    modelEdit.setText(MODEL_DEEPSEEK)
                }
                providerNote.text = "DeepSeek 官方接口：$URL_DEEPSEEK\n对话推荐 deepseek-chat；推理可用 deepseek-reasoner。需要一个 DeepSeek 开放平台的 API Key（sk-…）。"
            }
            PROVIDER_ZHIPU -> {
                if (fillFields) {
                    urlEdit.setText(DEFAULT_URL)
                    modelEdit.setText(DEFAULT_MODEL)
                }
                providerNote.text = "智谱 GLM（上游默认）：$DEFAULT_URL\n默认模型 $DEFAULT_MODEL。需要智谱开放平台的 API Key。"
            }
            else -> {
                providerNote.text = "自定义：手动填写任意 OpenAI 兼容的 chat/completions 接口和模型名。"
            }
        }
        selectedProvider = if (key == PROVIDER_ZHIPU || key == PROVIDER_DEEPSEEK) key else PROVIDER_CUSTOM
        for ((k, b) in providerButtons) {
            val base = when (k) {
                PROVIDER_ZHIPU -> "智谱 GLM"
                PROVIDER_DEEPSEEK -> "DeepSeek"
                else -> "自定义"
            }
            val active = k == selectedProvider
            b.text = if (active) "✓ $base" else base
            b.setTextColor(if (active) Color.rgb(120, 240, 255) else C_BONE)
            b.alpha = if (active) 1f else 0.78f
        }
    }

    // ---------------------------------------------------------------- actions
    private fun applyTheme(theme: Int) {
        NativeBridge.nativeSetTheme(theme)
        prefs.edit().putInt("theme", theme).apply()
        toast("主题：${THEME_NAMES.getOrElse(theme) { "?" }}")
        refreshStatus()
    }

    private fun toggleMic() {
        if (AudioReader.isRunning) {
            AudioReader.stop()
            toast("麦克风已关闭")
            refreshStatus()
            return
        }
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("未授予麦克风权限")
            return
        }
        AudioReader.start()
        toast("麦克风已开启")
        handler.postDelayed({ refreshStatus() }, 250)
    }

    private fun isNetworkOnline(): Boolean {
        return try {
            val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Throwable) {
            false
        }
    }

    private fun refreshStatus() {
        try {
            val fps = NativeBridge.nativeFpsMilli() / 1000f
            val db = NativeBridge.nativeAudioMilli() / 1000f
            val state = NativeBridge.nativeStateName()
            val theme = NativeBridge.nativeTheme().coerceIn(0, THEME_NAMES.size - 1)
            val notes = NativeBridge.nativeLlmNotes()
            val llm = LlmWorker.lastStatus
            val net = isNetworkOnline()
            chipState.text = "$state · ${fps.toInt()}fps"
            chipAudio.text = "AUDIO ${"%.1f".format(db)} dB"
            val llmShort = when {
                llm.startsWith("成功") -> "LLM 成功"
                llm.contains("失败") || llm.contains("HTTP") -> "LLM 失败"
                llm.contains("未配置") -> "LLM 未配置"
                llm.contains("已关闭") -> "LLM 关闭"
                llm.contains("已发起") -> "LLM 请求中"
                else -> "LLM 待命"
            }
            chipLlm.text = "$llmShort · ${if (net) "NET ON" else "NET OFF"}"
            chipLlm.setTextColor(if (llmShort == "LLM 失败" || !net) C_BLOOD else C_VENOM)
            chipTheme.text = "THEME ${THEME_NAMES[theme]}"

            val emo = EMOTIONS.getOrElse(NativeBridge.nativeStudentEmotion()) { "?" }
            val des = DESIRES.getOrElse(NativeBridge.nativeStudentDesire()) { "?" }
            val beh = BEHAVIORS.getOrElse(NativeBridge.nativeStudentBehavior()) { "?" }
            val sleeping = if (NativeBridge.nativeSleeping() != 0) "是" else "否"
            val energy = NativeBridge.nativeEnergy()
            val model = prefs.getString("llm_model", DEFAULT_MODEL) ?: DEFAULT_MODEL
            statusView.text = buildString {
                append("能量 ${"%.2f".format(energy)}  ·  睡眠 $sleeping  ·  网络 ${if (net) "在线" else "离线"}\n")
                append("小模型  $emo / $des · $beh\n")
                append("模型  $model\n")
                append("LLM  $llm\n")
                append("心声  ${notes.ifEmpty { "—" }}")
            }
            if (this::micButton.isInitialized) {
                micButton.text = "麦克风：${if (AudioReader.isRunning) "开（点击关闭）" else "关（点击开启）"}"
            }
            if (this::powerButton.isInitialized) {
                powerButton.text = "性能：${PowerPolicy.label()}（点击切换 省电→均衡→性能）"
            }
        } catch (t: Throwable) {
            if (this::statusView.isInitialized) statusView.text = "状态读取失败：${t.message}"
        }
    }

    // --------------------------------------------------------------- lifecycle
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!refreshPosted) {
            refreshPosted = true
            handler.post(refreshTick)
        }
    }

    override fun onDetachedFromWindow() {
        refreshPosted = false
        handler.removeCallbacks(refreshTick)
        super.onDetachedFromWindow()
    }

    fun show() {
        scrim.visibility = View.VISIBLE
        panel.visibility = View.VISIBLE
        edgeTab.visibility = View.GONE
        panel.bringToFront()
        refreshStatus()
    }

    fun collapse() {
        scrim.visibility = View.GONE
        panel.visibility = View.GONE
        edgeTab.visibility = View.VISIBLE
        edgeTab.bringToFront()
    }

    fun toggle() {
        if (panel.visibility == View.VISIBLE) collapse() else show()
    }

    fun isExpanded(): Boolean = panel.visibility == View.VISIBLE

    /** @return true if the back press was consumed (console was open → collapse). */
    fun handleBack(): Boolean {
        if (panel.visibility == View.VISIBLE) {
            collapse()
            return true
        }
        return false
    }

    fun dispose() {
        refreshPosted = false
        handler.removeCallbacksAndMessages(null)
    }
}
