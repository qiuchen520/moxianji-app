package com.moxianji.app

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.webkit.JavascriptInterface
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MoxianjiBridge(private val act: MainActivity) {

    private val ctx: Context get() = act
    private val ui = Handler(Looper.getMainLooper())
    private val io = Executors.newCachedThreadPool()

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var lux: Float = -1f

    init {
        try {
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val sensor = sm.getDefaultSensor(Sensor.TYPE_LIGHT)
            if (sensor != null) {
                sm.registerListener(object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) { lux = e.values[0] }
                    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
                }, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            }
        } catch (e: Exception) {}
    }

    private fun showToast(msg: String) = ui.post {
        try { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() } catch (e: Exception) {}
    }

    private fun js(code: String) = ui.post {
        try { act.webView.evaluateJavascript(code, null) } catch (e: Exception) {}
    }

    /* ---------- 基础 ---------- */

    @JavascriptInterface
    fun getDeviceId(): String = try {
        Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) ?: ""
    } catch (e: Exception) { "" }

    @JavascriptInterface
    fun getVersionName(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun getPlatform(): String = "android"

    @JavascriptInterface
    fun toast(msg: String) { showToast(msg) }

    @JavascriptInterface
    fun vibrate(ms: Int) {
        try {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(ms.toLong().coerceIn(1, 2000),
                VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (e: Exception) {}
    }

    @JavascriptInterface
    fun selectIcon(idx: Int) {
        // 图标切换依赖多套 mipmap，当前版本保持统一图标
        showToast("图标已固定，暂不支持切换")
    }

    /* ---------- 光线 ---------- */

    @JavascriptInterface
    fun getLightLux(): Double = lux.toDouble()

    /* ---------- 通知 ---------- */

    private fun channel(): String {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val id = "moxianji_msg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(id) == null) {
                val ch = NotificationChannel(id, "墨线机消息", NotificationManager.IMPORTANCE_HIGH)
                ch.enableVibration(true)
                nm.createNotificationChannel(ch)
            }
        }
        return id
    }

    private fun buildNotify(title: String, body: String, tag: String) =
        NotificationCompat.Builder(ctx, channel())
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)

    @JavascriptInterface
    fun notify(title: String, body: String, tag: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(tag.hashCode(), buildNotify(title, body, tag).build())
        } catch (e: Exception) {}
    }

    @JavascriptInterface
    fun notifyWithIcon(title: String, body: String, tag: String, iconB64: String) {
        try {
            val b = buildNotify(title, body, tag)
            if (iconB64.isNotEmpty()) {
                val bytes = Base64.decode(iconB64, Base64.DEFAULT)
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) b.setLargeIcon(bmp)
            }
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(tag.hashCode(), b.build())
        } catch (e: Exception) { notify(title, body, tag) }
    }

    @JavascriptInterface
    fun getNotifyPermissionState(): String {
        return try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.areNotificationsEnabled()) "granted" else "denied"
        } catch (e: Exception) { "denied" }
    }

    @JavascriptInterface
    fun requestNotifyPermission() {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                act.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3001)
            }
        } catch (e: Exception) {}
    }

    @JavascriptInterface
    fun openNotifySettings() {
        try {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            i.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (e: Exception) {
            try {
                ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {}
        }
    }

    /* ---------- 保活 ---------- */

    @JavascriptInterface
    fun startKeepAliveService() {
        try {
            val i = Intent(ctx, KeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i)
            else ctx.startService(i)
        } catch (e: Exception) {}
    }

    @JavascriptInterface
    fun stopKeepAliveService() {
        try { ctx.stopService(Intent(ctx, KeepAliveService::class.java)) } catch (e: Exception) {}
    }

    /* ---------- 语音 ---------- */

    @JavascriptInterface
    fun isSpeechAvailable(): String = "true"

    @JavascriptInterface
    fun startSpeech(lang: String) {
        ui.post {
            try {
                if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(ctx)
                recognizer?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(p: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(e: Int) {
                        js("window.__moxianjiSpeechError&&window.__moxianjiSpeechError($e)")
                    }
                    override fun onResults(r: Bundle?) {
                        val list = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val txt = list?.firstOrNull() ?: ""
                        js("window.__moxianjiSpeechResult&&window.__moxianjiSpeechResult(${JSONObject.quote(txt)},true)")
                    }
                    override fun onPartialResults(r: Bundle?) {
                        val list = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val txt = list?.firstOrNull() ?: ""
                        if (txt.isNotEmpty())
                            js("window.__moxianjiSpeechResult&&window.__moxianjiSpeechResult(${JSONObject.quote(txt)},false)")
                    }
                    override fun onEvent(t: Int, b: Bundle?) {}
                })
                val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (lang.isBlank()) "zh-CN" else lang)
                i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                recognizer?.startListening(i)
            } catch (e: Exception) {
                js("window.__moxianjiSpeechError&&window.__moxianjiSpeechError(-1)")
            }
        }
    }

    @JavascriptInterface
    fun stopSpeech() {
        ui.post { try { recognizer?.stopListening() } catch (e: Exception) {} }
    }

    @JavascriptInterface
    fun cancelSpeech() {
        ui.post { try { recognizer?.cancel() } catch (e: Exception) {} }
    }

    /* ---------- 原生网络 ---------- */

    @JavascriptInterface
    fun httpRequestAsync(id: String, url: String, method: String, headersJson: String, bodyB64: String, timeoutMs: Int) {
        io.execute {
            var status = 0
            var contentType = ""
            var b64 = ""
            var err = ""
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = if (method.isBlank()) "GET" else method.uppercase(Locale.ROOT)
                conn.connectTimeout = timeoutMs.coerceIn(3000, 120000)
                conn.readTimeout = timeoutMs.coerceIn(3000, 120000)
                conn.instanceFollowRedirects = true
                try {
                    val h = JSONObject(if (headersJson.isBlank()) "{}" else headersJson)
                    for (k in h.keys()) conn.setRequestProperty(k, h.optString(k))
                } catch (e: Exception) {}
                if (bodyB64.isNotEmpty()) {
                    conn.doOutput = true
                    val bytes = Base64.decode(bodyB64, Base64.DEFAULT)
                    conn.outputStream.use { it.write(bytes) }
                }
                status = conn.responseCode
                contentType = conn.contentType ?: ""
                val stream = if (status in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val bytes = stream?.readBytes() ?: ByteArray(0)
                b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                conn.disconnect()
            } catch (e: Exception) {
                err = e.message ?: "error"
            }
            val safeErr = JSONObject.quote(err)
            val safeCt = JSONObject.quote(contentType)
            js("window.__墨线机_HTTP&&window.__墨线机_HTTP.onResult(${JSONObject.quote(id)},$status,$safeCt,'$b64',$safeErr)")
        }
    }

    /* ---------- 文件 ---------- */

    @JavascriptInterface
    fun saveFile(filename: String, mime: String, b64: String) {
        io.execute {
            try {
                val bytes = Base64.decode(b64, Base64.DEFAULT)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = android.content.ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime.ifBlank { "application/octet-stream" })
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        showToast("已保存到 下载/$filename")
                        return@execute
                    }
                }
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                FileOutputStream(File(dir, filename)).use { it.write(bytes) }
                showToast("已保存到 下载/$filename")
            } catch (e: Exception) {
                showToast("保存失败：" + (e.message ?: ""))
            }
        }
    }

    /* ---------- 安装 APK ---------- */

    @JavascriptInterface
    fun installApk(url: String) {
        try {
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(url))
            req.setMimeType("application/vnd.android.package-archive")
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            req.setTitle("墨线机更新包")
            req.setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, "moxianji-update.apk")
            dm.enqueue(req)
            showToast("开始下载更新包，完成后会提示安装")
        } catch (e: Exception) {
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) { showToast("下载失败") }
        }
    }

    /* ---------- 打开外部链接 ---------- */

    @JavascriptInterface
    fun openUrl(url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (e: Exception) {
            showToast("打不开链接，请手动复制")
        }
    }

    /* ---------- 无障碍 ---------- */

    private val agent: AgentAccessibilityService? get() = AgentAccessibilityService.instance

    @JavascriptInterface
    fun agentAccessibilitySupported(): String = "true"

    @JavascriptInterface
    fun agentServiceEnabled(): String = if (agent != null) "true" else "false"

    @JavascriptInterface
    fun agentOpenSettings() {
        try {
            act.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {}
    }

    @JavascriptInterface
    fun agentTap(x: Float, y: Float): String = agent?.tap(x, y) ?: "no_service"

    @JavascriptInterface
    fun agentSwipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Int): String =
        agent?.swipe(x1, y1, x2, y2, duration) ?: "no_service"

    @JavascriptInterface
    fun agentInput(text: String): String = agent?.inputText(text) ?: "no_service"

    @JavascriptInterface
    fun agentInputAt(text: String, x: Float, y: Float): String =
        agent?.inputAt(text, x, y) ?: "no_service"

    @JavascriptInterface
    fun agentBack(): String = agent?.globalBack() ?: "no_service"

    @JavascriptInterface
    fun agentHome(): String = agent?.globalHome() ?: "no_service"

    @JavascriptInterface
    fun agentLaunch(pkg: String): String = agent?.launch(pkg) ?: "no_service"

    @JavascriptInterface
    fun agentCurrentApp(): String = agent?.currentApp() ?: ""

    @JavascriptInterface
    fun agentWindowPackages(): String = agent?.windowPackages() ?: "[]"

    @JavascriptInterface
    fun agentFindPackage(name: String): String = agent?.findPackage(name) ?: ""

    @JavascriptInterface
    fun agentAppLabel(pkg: String): String = agent?.appLabel(pkg) ?: ""

    @JavascriptInterface
    fun agentDumpTree(): String = agent?.dumpTree() ?: "no_service"

    @JavascriptInterface
    fun agentCapture() {
        agent?.capture { b64 ->
            js("window.__agentOnCapture&&window.__agentOnCapture(${JSONObject.quote(b64)})")
        } ?: js("window.__agentOnCapture&&window.__agentOnCapture('')")
    }

    @JavascriptInterface
    fun agentOverlay() { showToast("悬浮提示已内置") }

    @JavascriptInterface
    fun agentOverlayHide() {}
}
