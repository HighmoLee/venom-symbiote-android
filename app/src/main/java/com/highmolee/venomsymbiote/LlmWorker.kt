package com.highmolee.venomsymbiote

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Performs the asynchronous "Mother Planet" HTTPS request on Kotlin side. */
object LlmWorker {
    private const val TAG = "VenomLlm"
    private const val PREFS = "venom_settings"
    private const val DEFAULT_URL = "https://open.bigmodel.cn/api/paas/v4/chat/completions"
    private const val DEFAULT_MODEL = "GLM-4.7-Flash"

    @Volatile private var appContext: Context? = null
    @Volatile var lastStatus: String = "尚未发起请求"
        private set
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "venom-llm").apply { isDaemon = true }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun enqueue(payload: String): Boolean {
        val ctx = appContext ?: return false
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("llm_enabled", true)) {
            lastStatus = "已关闭"
            return false
        }
        val url = prefs.getString("llm_url", DEFAULT_URL)?.trim().orEmpty()
        val key = prefs.getString("llm_key", "")?.trim().orEmpty()
        val model = prefs.getString("llm_model", DEFAULT_MODEL)?.trim().orEmpty().ifEmpty { DEFAULT_MODEL }
        if (url.isEmpty() || key.isEmpty()) {
            lastStatus = "未配置 API 地址或 API Key"
            return false // native falls back to local heuristics
        }
        try {
            lastStatus = "已发起请求…"
            executor.execute { post(url, key, model, payload) }
            return true
        } catch (t: Throwable) {
            Log.w(TAG, "enqueue failed", t)
            lastStatus = "排程失败：${t.message}"
            return false
        }
    }

    private fun post(url: String, key: String, model: String, payload: String) {
        var reply: String? = null
        try {
            val body = JSONObject(payload).apply { put("model", model) }.toString()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12_000
                readTimeout = 25_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $key")
            }
            try {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
                val code = conn.responseCode
                if (code in 200..299) {
                    val text = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val content = JSONObject(text)
                        .optJSONArray("choices")?.optJSONObject(0)
                        ?.optJSONObject("message")?.optString("content").orEmpty()
                    reply = content.takeIf { it.isNotBlank() }
                    Log.i(TAG, "LLM HTTP $code, content length ${content.length}")
                    lastStatus = if (reply != null) "成功：${reply.length} 字" else "HTTP $code 返回空内容"
                } else {
                    val err = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    Log.w(TAG, "LLM HTTP $code ${err.take(200)}")
                    lastStatus = "HTTP $code：${err.take(80)}"
                }
            } finally {
                conn.disconnect()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "LLM request failed: ${t.message}")
            lastStatus = "失败：${t.message ?: t.javaClass.simpleName}"
        }
        try {
            NativeBridge.nativeSetLlmReply(reply)
        } catch (t: Throwable) {
            Log.w(TAG, "deliver reply failed", t)
        }
    }
}
