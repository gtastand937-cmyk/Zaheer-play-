package com.moviebox.app

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private val playerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val p = r.data?.getStringExtra("trailerOf")
        if (!p.isNullOrEmpty()) web.evaluateJavascript("window.__trailerOnly(" + JSONObject.quote(p) + ")", null)
        val dub = r.data?.getIntExtra("dub", -1) ?: -1
        if (dub >= 0) web.evaluateJavascript("window.__switchDub($dub," + (r.data?.getLongExtra("pos", 0L) ?: 0L) + ")", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
        }
        web = WebView(this)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        web.webViewClient = WebViewClient()
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "Android")
        web.loadUrl("file:///android_asset/index.html")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
    }

    inner class Bridge {
        // Native HTTP: no CORS, and we can send any header the provider wants.
        @JavascriptInterface
        fun httpGet(id: Int, url: String, headersJson: String) {
            thread {
                var status = 0
                var body = ByteArray(0)
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000
                    c.readTimeout = 20000
                    c.instanceFollowRedirects = true
                    c.setRequestProperty("User-Agent", UA)
                    c.setRequestProperty("Accept", "application/json, text/html")
                    if (url.contains("officialmoviebox.com")) {
                        c.setRequestProperty("Cookie", "token=")
                        c.setRequestProperty("Referer", "https://officialmoviebox.com/")
                    }
                    val h = JSONObject(headersJson)
                    h.keys().forEach { k -> c.setRequestProperty(k, h.getString(k)) }
                    status = c.responseCode
                    val stream = if (status in 200..299) c.inputStream else c.errorStream
                    body = stream?.readBytes() ?: ByteArray(0)
                } catch (e: Exception) {
                    status = 0
                }
                val b64 = Base64.encodeToString(body, Base64.NO_WRAP)
                runOnUiThread { web.evaluateJavascript("window.__nat($id,$status,'$b64')", null) }
            }
        }

        @JavascriptInterface
        fun httpPost(id: Int, url: String, headersJson: String, bodyStr: String) {
            thread {
                var status = 0
                var body = ByteArray(0)
                try {
                    val c = (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 15000
                        readTimeout = 20000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", UA)
                        setRequestProperty("Accept", "application/json, text/html")
                        setRequestProperty("Content-Type", "application/json")
                    }
                    val h = JSONObject(headersJson)
                    h.keys().forEach { k -> c.setRequestProperty(k, h.getString(k)) }
                    c.outputStream.use { os -> os.write(bodyStr.toByteArray(Charsets.UTF_8)) }
                    status = c.responseCode
                    val stream = if (status in 200..299) c.inputStream else c.errorStream
                    body = stream?.readBytes() ?: ByteArray(0)
                } catch (_: Exception) {
                    status = 0
                }
                val b64 = Base64.encodeToString(body, Base64.NO_WRAP)
                runOnUiThread { web.evaluateJavascript("window.__nat($id,$status,'$b64')", null) }
            }
        }

        @JavascriptInterface
        fun playNative(json: String) {
            runOnUiThread {
                playerLauncher.launch(Intent(this@MainActivity, PlayerActivity::class.java).putExtra("data", json))
            }
        }

        @JavascriptInterface
        fun playTrailer(ytId: String, title: String) {
            runOnUiThread {
                val safeId = ytId.replace(Regex("[^A-Za-z0-9_-]"), "")
                if (safeId.isEmpty()) return@runOnUiThread
                val dlg = android.app.Dialog(this@MainActivity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                val root = android.widget.LinearLayout(this@MainActivity).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    setBackgroundColor(android.graphics.Color.BLACK)
                }
                val bar = android.widget.LinearLayout(this@MainActivity).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setBackgroundColor(0xFF100E0A.toInt())
                    setPadding(24, 16, 24, 16)
                }
                val backBtn = android.widget.Button(this@MainActivity).apply {
                    text = "←"
                    setTextColor(0xFFF0D69A.toInt())
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    textSize = 18f
                    setOnClickListener { dlg.dismiss() }
                }
                val titleTv = android.widget.TextView(this@MainActivity).apply {
                    text = title
                    setTextColor(0xFFF7F0DF.toInt())
                    textSize = 15f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                bar.addView(backBtn)
                bar.addView(titleTv)
                val wv = WebView(this@MainActivity).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    webChromeClient = WebChromeClient()
                    webViewClient = WebViewClient()
                    val html = "<!DOCTYPE html><html><body style=\"margin:0;background:#000;overflow:hidden\">" +
                        "<iframe style=\"position:fixed;inset:0;width:100%;height:100%;border:0\" " +
                        "src=\"https://www.youtube.com/embed/$safeId?autoplay=1&playsinline=1&rel=0\" " +
                        "allow=\"autoplay; encrypted-media; fullscreen\" allowfullscreen></iframe></body></html>"
                    loadDataWithBaseURL("https://www.youtube.com/", html, "text/html", "UTF-8", null)
                }
                root.addView(bar, android.widget.LinearLayout.LayoutParams(-1, -2))
                root.addView(wv, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
                dlg.setContentView(root)
                dlg.setOnDismissListener { wv.destroy() }
                dlg.show()
            }
        }

        @JavascriptInterface
        fun getFileSize(id: Int, urlStr: String, base: String) {
            thread {
                var size = -1L
                try {
                    val c = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        connectTimeout = 8000
                        readTimeout = 8000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", UA)
                        setRequestProperty("Referer", "$base/")
                        setRequestProperty("Origin", base)
                    }
                    c.connect()
                    size = c.contentLengthLong
                    c.disconnect()
                    if (size <= 0L) {
                        val c2 = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 8000
                            readTimeout = 8000
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", UA)
                            setRequestProperty("Referer", "$base/")
                            setRequestProperty("Origin", base)
                            setRequestProperty("Range", "bytes=0-0")
                        }
                        c2.connect()
                        val cr = c2.getHeaderField("Content-Range") ?: ""
                        val slash = cr.lastIndexOf('/')
                        if (slash >= 0) {
                            size = cr.substring(slash + 1).trim().toLongOrNull() ?: -1L
                        }
                        if (size <= 0L) size = c2.contentLengthLong
                        c2.disconnect()
                    }
                } catch (_: Exception) {
                    size = -1L
                }
                runOnUiThread { web.evaluateJavascript("window.__fsize($id,$size)", null) }
            }
        }

        @JavascriptInterface
        fun startDownload(
            id: String,
            url: String,
            title: String,
            folderName: String,
            ext: String,
            base: String,
            subUrl: String,
            subLang: String,
            poster: String,
            quality: Int,
            dub: String
        ) {
            dlEnsureLoaded()
            val safeFolder = folderName.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "Movie" }.take(50)
            val safeName = title.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "video" }.take(60)
            val safeExt = ext.lowercase().replace(Regex("[^a-z0-9]"), "").ifEmpty { "mp4" }
            val pubDir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "UHD Stream/$safeFolder")
            val dir = try {
                pubDir.mkdirs()
                val probe = java.io.File(pubDir, ".probe")
                probe.createNewFile()
                probe.delete()
                pubDir
            } catch (_: Exception) {
                java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS), "UHD Stream/$safeFolder").apply { mkdirs() }
            }
            val outFile = java.io.File(dir, "$safeName.$safeExt")

            val task = DlTask(
                id = id,
                url = url,
                title = title,
                folder = safeFolder,
                ext = safeExt,
                base = base,
                subUrl = subUrl,
                subLang = subLang,
                poster = poster,
                quality = quality,
                dub = dub,
                filePath = outFile.absolutePath,
                bytesDone = if (outFile.exists()) outFile.length() else 0L,
                totalBytes = -1L,
                speedBps = 0L,
                status = "queued",
                date = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.US).format(java.util.Date())
            )
            dlPaused.remove(id)
            dlTasks[id] = task
            dlSaveAll()
            dlPumpQueue()
        }

        @JavascriptInterface
        fun pauseDownload(id: String) {
            dlEnsureLoaded()
            dlPaused.add(id)
            dlTasks[id]?.let {
                it.status = "paused"
                it.speedBps = 0L
                dlSaveAll()
                updateDlNotification(it)
                dlPumpQueue()
            }
        }

        @JavascriptInterface
        fun resumeDownload(id: String) {
            dlEnsureLoaded()
            dlPaused.remove(id)
            dlTasks[id]?.let {
                if (it.status != "completed") {
                    it.status = "queued"
                    dlSaveAll()
                    dlPumpQueue()
                }
            }
        }

        @JavascriptInterface
        fun deleteDownload(id: String) {
            dlEnsureLoaded()
            dlPaused.add(id)
            val task = dlTasks.remove(id)
            dlSaveAll()
            if (task != null) {
                cancelDlNotification(task.id)
                syncForegroundService()
                thread {
                    try {
                        if (task.filePath.startsWith("content://")) {
                            contentResolver.delete(android.net.Uri.parse(task.filePath), null, null)
                        } else {
                            val f = java.io.File(task.filePath)
                            val parent = f.parentFile
                            if (f.exists()) f.delete()
                            parent?.listFiles()?.forEach { child ->
                                if (child.name.startsWith(f.nameWithoutExtension)) child.delete()
                            }
                            if (parent != null && (parent.listFiles()?.isEmpty() == true)) parent.delete()
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        @JavascriptInterface
        fun setMaxConcurrentDownloads(n: Int) {
            val clamped = n.coerceIn(1, 5)
            getSharedPreferences("uhd_dls", MODE_PRIVATE).edit().putInt("max_concurrent", clamped).apply()
            dlPumpQueue()
        }

        @JavascriptInterface
        fun getMaxConcurrentDownloads(): Int {
            return getSharedPreferences("uhd_dls", MODE_PRIVATE).getInt("max_concurrent", 1).coerceIn(1, 5)
        }

        @JavascriptInterface
        fun getDownloadsJson(): String {
            dlEnsureLoaded()
            val arr = org.json.JSONArray()
            for (t in dlTasks.values.sortedByDescending { it.createdAt }) {
                arr.put(t.toJson())
            }
            return arr.toString()
        }
    }

    private data class DlTask(
        val id: String,
        val url: String,
        val title: String,
        val folder: String,
        val ext: String,
        val base: String,
        val subUrl: String,
        val subLang: String,
        val poster: String,
        val quality: Int,
        val dub: String,
        var filePath: String,
        var bytesDone: Long,
        var totalBytes: Long,
        var speedBps: Long,
        var status: String,
        val date: String,
        val createdAt: Long = System.currentTimeMillis()
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id); put("url", url); put("title", title); put("folder", folder)
            put("ext", ext); put("base", base); put("subUrl", subUrl); put("subLang", subLang)
            put("poster", poster); put("quality", quality); put("dub", dub); put("filePath", filePath)
            put("bytesDone", bytesDone); put("totalBytes", totalBytes); put("speedBps", speedBps)
            put("status", status); put("date", date); put("createdAt", createdAt)
        }
    }

    private val dlTasks = java.util.concurrent.ConcurrentHashMap<String, DlTask>()
    private val dlPaused = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile private var dlLoaded = false

    private fun dlEnsureLoaded() {
        if (dlLoaded) return
        dlLoaded = true
        try {
            val raw = getSharedPreferences("uhd_dls", MODE_PRIVATE).getString("tasks", "[]") ?: "[]"
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val t = DlTask(
                    id = o.getString("id"),
                    url = o.getString("url"),
                    title = o.getString("title"),
                    folder = o.optString("folder", "Movie"),
                    ext = o.optString("ext", "mp4"),
                    base = o.optString("base", "https://officialmoviebox.com"),
                    subUrl = o.optString("subUrl", ""),
                    subLang = o.optString("subLang", ""),
                    poster = o.optString("poster", ""),
                    quality = o.optInt("quality", 720),
                    dub = o.optString("dub", "Original"),
                    filePath = o.getString("filePath"),
                    bytesDone = o.optLong("bytesDone", 0L),
                    totalBytes = o.optLong("totalBytes", -1L),
                    speedBps = 0L,
                    status = if (o.optString("status") == "completed") "completed" else "paused",
                    date = o.optString("date", ""),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
                dlTasks[t.id] = t
            }
        } catch (_: Exception) {}
    }

    private fun dlSaveAll() {
        try {
            val arr = org.json.JSONArray()
            dlTasks.values.forEach { arr.put(it.toJson()) }
            getSharedPreferences("uhd_dls", MODE_PRIVATE).edit().putString("tasks", arr.toString()).apply()
        } catch (_: Exception) {}
    }

    private fun publishToPublicDownloads(srcFile: java.io.File, folder: String, mime: String): String? {
        try {
            val pubRoot = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).absolutePath
            if (srcFile.absolutePath.startsWith(pubRoot)) return srcFile.absolutePath
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, srcFile.name)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/UHD Stream/$folder")
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return null
                contentResolver.openOutputStream(uri)?.use { out ->
                    srcFile.inputStream().use { inp -> inp.copyTo(out) }
                }
                cv.clear()
                cv.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, cv, null, null)
                srcFile.delete()
                return uri.toString()
            } else {
                val pubDir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "UHD Stream/$folder")
                pubDir.mkdirs()
                val dest = java.io.File(pubDir, srcFile.name)
                srcFile.copyTo(dest, overwrite = true)
                srcFile.delete()
                return dest.absolutePath
            }
        } catch (_: Exception) {
            return null
        }
    }

    private val dlQueueLock = Any()

    private fun dlPumpQueue() {
        synchronized(dlQueueLock) {
            val maxC = getSharedPreferences("uhd_dls", MODE_PRIVATE).getInt("max_concurrent", 1).coerceIn(1, 5)
            var active = dlTasks.values.count { it.status == "downloading" }
            val queued = dlTasks.values.filter { it.status == "queued" }.sortedBy { it.createdAt }
            for (t in queued) {
                if (active >= maxC) break
                t.status = "downloading"
                dlPaused.remove(t.id)
                active++
                dlSaveAll()
                updateDlNotification(t)
                dlRunTask(t)
            }
            syncForegroundService()
        }
    }

    private fun syncForegroundService() {
        try {
            val activeCount = dlTasks.values.count { it.status == "downloading" }
            val queuedCount = dlTasks.values.count { it.status == "queued" }
            val svc = Intent(this, DownloadService::class.java)
            if (activeCount > 0 || queuedCount > 0) {
                val msg = buildString {
                    append("Downloading $activeCount")
                    if (queuedCount > 0) append(" • $queuedCount queued")
                }
                svc.putExtra("text", msg)
                if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
            } else {
                stopService(svc)
            }
        } catch (_: Exception) {}
    }

    private fun fmtNotifBytes(b: Long): String {
        if (b <= 0L) return "0 B"
        return when {
            b >= 1073741824L -> String.format(java.util.Locale.US, "%.2f GB", b / 1073741824.0)
            b >= 1048576L -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
            else -> "${b / 1024L} KB"
        }
    }

    private fun fmtNotifSpeed(bps: Long): String {
        if (bps <= 0L) return ""
        return if (bps >= 1048576L) {
            String.format(java.util.Locale.US, "%.1f MB/s", bps / 1048576.0)
        } else {
            "${bps / 1024L} KB/s"
        }
    }

    private fun updateDlNotification(task: DlTask) {
        try {
            val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            val chId = "uhd_dl"
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                if (nm.getNotificationChannel(chId) == null) {
                    val ch = android.app.NotificationChannel(
                        chId,
                        "Downloads",
                        android.app.NotificationManager.IMPORTANCE_LOW
                    )
                    nm.createNotificationChannel(ch)
                }
            }
            val pct = if (task.totalBytes > 0L) ((task.bytesDone * 100L) / task.totalBytes).toInt().coerceIn(0, 100) else 0
            val doneStr = fmtNotifBytes(task.bytesDone)
            val totalStr = if (task.totalBytes > 0L) fmtNotifBytes(task.totalBytes) else "?"
            val spStr = fmtNotifSpeed(task.speedBps)

            val infoText = when (task.status) {
                "completed" -> "Completed • Download/UHD Stream/${task.folder}"
                "paused" -> "Paused ($pct%) • $doneStr / $totalStr"
                "error" -> "Download failed"
                else -> buildString {
                    append(if (task.totalBytes > 0L) "$pct% • " else "")
                    append("$doneStr / $totalStr")
                    if (spStr.isNotEmpty()) append(" • $spStr")
                }
            }

            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            val pi = if (launchIntent != null) {
                android.app.PendingIntent.getActivity(
                    this, 0, launchIntent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
                )
            } else null

            val b = androidx.core.app.NotificationCompat.Builder(this, chId)
                .setSmallIcon(
                    when (task.status) {
                        "completed" -> android.R.drawable.stat_sys_download_done
                        else -> android.R.drawable.stat_sys_download
                    }
                )
                .setContentTitle(task.title)
                .setContentText(infoText)
                .setOnlyAlertOnce(true)
                .setOngoing(task.status == "downloading")
                .setAutoCancel(task.status == "completed" || task.status == "error")
            if (pi != null) b.setContentIntent(pi)
            if (task.status == "downloading" || task.status == "paused") {
                b.setProgress(100, pct, task.status == "downloading" && task.totalBytes <= 0L)
            } else {
                b.setProgress(0, 0, false)
            }
            nm.notify(task.id.hashCode(), b.build())
        } catch (_: Exception) {}
    }

    private fun cancelDlNotification(id: String) {
        try {
            val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.cancel(id.hashCode())
        } catch (_: Exception) {}
    }

    private fun dlRunTask(task: DlTask) {
        thread {
            try {
                val outFile = java.io.File(task.filePath)
                outFile.parentFile?.mkdirs()
                var existing = if (outFile.exists()) outFile.length() else 0L

                val c = (URL(task.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 25000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Referer", "${task.base}/")
                    setRequestProperty("Origin", task.base)
                    if (existing > 0L) setRequestProperty("Range", "bytes=$existing-")
                }
                val code = c.responseCode
                if (code == 416) {
                    task.status = "completed"
                    task.speedBps = 0L
                    dlSaveAll()
                    return@thread
                }
                val append = (code == 206 && existing > 0L)
                if (!append) {
                    existing = 0L
                }
                val contentLen = c.contentLengthLong
                task.totalBytes = if (contentLen > 0L) (existing + contentLen) else task.totalBytes
                task.bytesDone = existing
                updateDlNotification(task)

                val buf = ByteArray(64 * 1024)
                var lastTick = System.currentTimeMillis()
                var bytesSinceTick = 0L

                java.io.FileOutputStream(outFile, append).use { fos ->
                    c.inputStream.use { inp ->
                        while (true) {
                            if (dlPaused.contains(task.id)) {
                                task.status = "paused"
                                task.speedBps = 0L
                                dlSaveAll()
                                updateDlNotification(task)
                                dlPumpQueue()
                                return@thread
                            }
                            val n = inp.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                            task.bytesDone += n
                            bytesSinceTick += n
                            val now = System.currentTimeMillis()
                            val dt = now - lastTick
                            if (dt >= 700) {
                                task.speedBps = (bytesSinceTick * 1000L) / dt.coerceAtLeast(1L)
                                bytesSinceTick = 0L
                                lastTick = now
                                dlSaveAll()
                                updateDlNotification(task)
                            }
                        }
                    }
                }

                task.speedBps = 0L
                task.status = "completed"
                if (task.totalBytes <= 0L) task.totalBytes = task.bytesDone
                dlSaveAll()
                updateDlNotification(task)
                dlPumpQueue()

                val vidMime = when (task.ext) {
                    "mkv" -> "video/x-matroska"
                    "ts" -> "video/mp2t"
                    else -> "video/mp4"
                }
                val pubPath = publishToPublicDownloads(outFile, task.folder, vidMime)
                if (pubPath != null) {
                    task.filePath = pubPath
                    dlSaveAll()
                }

                if (task.subUrl.isNotEmpty()) {
                    try {
                        val subExt = if (task.subUrl.contains(".vtt")) "vtt" else "srt"
                        val subFile = java.io.File(outFile.parentFile, "${outFile.nameWithoutExtension} (${task.subLang}).$subExt")
                        val sc = (URL(task.subUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000
                            readTimeout = 15000
                            setRequestProperty("User-Agent", UA)
                            setRequestProperty("Referer", "${task.base}/")
                        }
                        sc.inputStream.use { sin -> subFile.outputStream().use { sout -> sin.copyTo(sout) } }
                        publishToPublicDownloads(subFile, task.folder, if (subExt == "vtt") "text/vtt" else "application/x-subrip")
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {
                if (!dlPaused.contains(task.id)) {
                    task.status = "error"
                    task.speedBps = 0L
                    dlSaveAll()
                    updateDlNotification(task)
                    syncForegroundService()
                }
            }
        }
    }
}

class DownloadService : android.app.Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val chId = "uhd_dl"
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (nm.getNotificationChannel(chId) == null) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(chId, "Downloads", android.app.NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val text = intent?.getStringExtra("text") ?: "Downloading in background…"
        val notif = androidx.core.app.NotificationCompat.Builder(this, chId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("UHD Stream")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            startForeground(1001, notif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1001, notif)
        }
        return START_STICKY
    }
}