package com.highmolee.venomsymbiote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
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
    }

    private lateinit var urlEdit: EditText
    private lateinit var keyEdit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var enabledBox: CheckBox
    private lateinit var statusView: TextView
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

        addButton("保存设置") {
            prefs.edit()
                .putBoolean("llm_enabled", enabledBox.isChecked)
                .putString("llm_url", urlEdit.text.toString().trim())
                .putString("llm_key", keyEdit.text.toString().trim())
                .putString("llm_model", modelEdit.text.toString().trim().ifEmpty { DEFAULT_MODEL })
                .apply()
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
        }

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
                "最新独白: $notes"
        } catch (t: Throwable) {
            statusView.text = "状态读取失败: ${t.message}"
        }
    }
}
