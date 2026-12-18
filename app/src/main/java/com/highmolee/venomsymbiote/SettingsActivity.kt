package com.highmolee.venomsymbiote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Settings + debug actions. All UI is built in code so there are no XML layout ids. */
class SettingsActivity : Activity() {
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
        private const val KEY_URL = "https://platform.deepseek.com/api_keys"
    }

    private lateinit var urlEdit: EditText
    private lateinit var keyEdit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var enabledBox: CheckBox
    private lateinit var statusView: TextView
    private lateinit var providerNote: TextView
    private val providerButtons = HashMap<String, Button>()
    private var selectedProvider = PROVIDER_ZHIPU
    private val handler = Handler(Looper.getMainLooper())
    private val statusTick = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 800)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LlmWorker.init(applicationContext)
        NativeBridge.nativeInit(filesDir.absolutePath)

        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(24))
            setBackgroundColor(Color.rgb(10, 12, 22))
        }

        fun addText(text: String, sizeSp: Float = 14f, color: Int = Color.WHITE) {
            root.addView(TextView(this).apply {
                this.text = text
                textSize = sizeSp
                setTextColor(color)
                setPadding(0, dp(6), 0, dp(4))
            })
        }

        fun addButton(label: String, action: () -> Unit) {
            root.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { action() }
            })
        }

        addText("毒液共生体 · 设置", 22f, Color.rgb(160, 230, 255))
        addText("母星共鸣（LLM）", 18f, Color.rgb(160, 230, 255))
        addText("仅在手机联网、地址与 Key 均有效时才会发起请求；未配置或失败时自动使用本地独白。", 12f, Color.LTGRAY)

        enabledBox = CheckBox(this).apply {
            text = "启用母星共鸣（低频后台请求）"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("llm_enabled", true)
        }
        root.addView(enabledBox)

        addText("API 地址（OpenAI 兼容 chat/completions）", 12f, Color.LTGRAY)
        urlEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(prefs.getString("llm_url", DEFAULT_URL))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            hint = DEFAULT_URL
        }
        root.addView(urlEdit)

        addText("API Key", 12f, Color.LTGRAY)
        keyEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("llm_key", ""))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            hint = "sk-..."
        }
        root.addView(keyEdit)

        addText("模型名", 12f, Color.LTGRAY)
        modelEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            setText(prefs.getString("llm_model", DEFAULT_MODEL))
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            hint = DEFAULT_MODEL
        }
        root.addView(modelEdit)

        // Quick presets: one tap fills both the endpoint and a sensible model name.
        addText("服务预设（点一下自动填接口和模型）", 13f, Color.rgb(190, 220, 240))
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presetLabels = linkedMapOf(
            PROVIDER_ZHIPU to "智谱 GLM",
            PROVIDER_DEEPSEEK to "DeepSeek",
            PROVIDER_CUSTOM to "自定义"
        )
        for ((key, label) in presetLabels) {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 14f
                setOnClickListener { selectProvider(key, fillFields = true) }
            }
            presetRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            providerButtons[key] = b
        }
        root.addView(presetRow)

        providerNote = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(175, 205, 225))
            setPadding(0, dp(4), 0, dp(4))
        }
        root.addView(providerNote)

        addText("DeepSeek 模型快捷选择", 12f, Color.LTGRAY)
        val deepseekRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val dsChat = Button(this).apply {
            text = "deepseek-chat（推荐）"
            isAllCaps = false
            textSize = 13f
            setOnClickListener {
                selectProvider(PROVIDER_DEEPSEEK, fillFields = true)
                modelEdit.setText(MODEL_DEEPSEEK)
            }
        }
        val dsReasoner = Button(this).apply {
            text = "deepseek-reasoner（推理）"
            isAllCaps = false
            textSize = 13f
            setOnClickListener {
                selectProvider(PROVIDER_DEEPSEEK, fillFields = true)
                modelEdit.setText(MODEL_DEEPSEEK_REASONER)
            }
        }
        deepseekRow.addView(dsChat, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        deepseekRow.addView(dsReasoner, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(deepseekRow)
        addButton("打开 DeepSeek 开放平台 → 申请 API Key") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KEY_URL)))
            } catch (t: Throwable) {
                Toast.makeText(this, "无法打开浏览器：$KEY_URL", Toast.LENGTH_LONG).show()
            }
        }

        addButton("保存设置") {
            prefs.edit()
                .putBoolean("llm_enabled", enabledBox.isChecked)
                .putString("llm_url", urlEdit.text.toString().trim())
                .putString("llm_key", keyEdit.text.toString().trim())
                .putString("llm_model", modelEdit.text.toString().trim().ifEmpty { DEFAULT_MODEL })
                .putString("llm_provider", selectedProvider)
                .apply()
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
        }

        val savedUrl = prefs.getString("llm_url", DEFAULT_URL) ?: DEFAULT_URL
        val savedProvider = prefs.getString("llm_provider", null) ?: when {
            savedUrl.contains("deepseek", ignoreCase = true) -> PROVIDER_DEEPSEEK
            savedUrl == DEFAULT_URL -> PROVIDER_ZHIPU
            else -> PROVIDER_CUSTOM
        }
        selectProvider(savedProvider, fillFields = false)

        addText("状态", 18f, Color.rgb(160, 230, 255))
        statusView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
        }
        root.addView(statusView)

        addText("手势 / 动作测试", 18f, Color.rgb(160, 230, 255))
        addText("主界面：轻点=互动（1/2/3 连击）；长按 ≈0.6s=切换 HUD 并修复屏幕；双指轻点=撞击测试；三指轻点=换主题；四指轻点=回到本设置页。", 12f, Color.LTGRAY)
        addButton("切换 HUD / 修复屏幕") { NativeBridge.nativeToggleHudRepair() }
        addButton("触发撞击测试（BtnA）") { NativeBridge.nativeTriggerImpactTest() }
        addButton("切换背景主题") { NativeBridge.nativeNextTheme() }
        addButton("生成一只小虫") { NativeBridge.nativeSpawnBug() }
        addButton("演示：crawl（爬行）") { NativeBridge.nativeDemo("crawl") }
        addButton("演示：swing（悬挂）") { NativeBridge.nativeDemo("swing") }
        addButton("演示：roll（翻滚）") { NativeBridge.nativeDemo("roll") }
        addButton("演示：sleep（睡眠）") { NativeBridge.nativeDemo("sleep") }
        addButton("回到共生体") {
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            })
            finish()
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun selectProvider(key: String, fillFields: Boolean) {
        when (key) {
            PROVIDER_DEEPSEEK -> {
                if (fillFields) {
                    urlEdit.setText(URL_DEEPSEEK)
                    modelEdit.setText(MODEL_DEEPSEEK)
                }
                providerNote.text = "DeepSeek 官方接口：$URL_DEEPSEEK\n" +
                    "对话推荐 deepseek-chat；推理可用 deepseek-reasoner。需要一个 DeepSeek 开放平台的 API Key（sk-…）。"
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
                selectedProvider = PROVIDER_CUSTOM
            }
        }
        if (key == PROVIDER_DEEPSEEK || key == PROVIDER_ZHIPU) selectedProvider = key
        for ((k, b) in providerButtons) {
            val base = when (k) {
                PROVIDER_ZHIPU -> "智谱 GLM"
                PROVIDER_DEEPSEEK -> "DeepSeek"
                else -> "自定义"
            }
            val active = k == selectedProvider
            b.text = if (active) "✓ $base" else base
            b.setTextColor(if (active) Color.rgb(120, 240, 255) else Color.WHITE)
            b.alpha = if (active) 1f else 0.75f
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(statusTick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(statusTick)
    }

    private fun refreshStatus() {
        try {
            val db = NativeBridge.nativeAudioMilli() / 1000f
            val fps = NativeBridge.nativeFpsMilli() / 1000f
            val sleep = if (NativeBridge.nativeSleeping() != 0) "是" else "否"
            val notes = NativeBridge.nativeLlmNotes()
            statusView.text = "状态: ${NativeBridge.nativeStateName()} | 睡眠: $sleep\n" +
                "能量: %.2f | FPS: %.1f | 麦克风: %.1f dB\n".format(NativeBridge.nativeEnergy(), fps, db) +
                "最新独白: $notes\n" +
                "LLM: ${LlmWorker.lastStatus}"
        } catch (t: Throwable) {
            statusView.text = "状态读取失败: ${t.message}"
        }
    }
}
