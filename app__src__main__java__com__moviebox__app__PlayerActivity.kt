package com.moviebox.app

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class PlayerActivity : AppCompatActivity() {
    private data class DubVer(
        val lang: String,
        val subjectId: String,
        val detailPath: String,
        val fallbackSubjectId: String,
        val fallbackDetailPath: String,
        val provider: String = "web"
    )

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var sources: List<Triple<String, String, Int>> // url, type, quality
    private var subs: List<Triple<String, String, String>> = emptyList()
    private var base = "https://officialmoviebox.com"
    private var title = ""
    private var baseTitle = ""
    private var isMovie = false
    private var detailPath = ""
    private var seasonNum = 0
    private var episodeNum = 0
    private var episodesList: List<Pair<Int, Int>> = emptyList()
    private var trailerChecked = false
    private var dubs: List<String> = emptyList()
    private var dubVers: List<DubVer> = emptyList()
    private var dubIdx = 0
    private var switchingDub = false
    private var startPos = 0L
    private var si = 0 // source index
    private var vi = 0 // header variant index
    private lateinit var order: List<Int> // preferred playback order of sources
    private var oi = 0
    private var busyRetries = 0
    private lateinit var info: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var nextEpBtn: Button
    private lateinit var aspectBtn: Button
    private val lines = ArrayList<String>()

    // 0 = Fit, 1 = Zoom (fills the screen, crops edges), 2 = Stretch
    private var aspect = 1
    private val aspectNames = arrayOf("Fit", "Fill", "Stretch")
    private val aspectModes = intArrayOf(
        AspectRatioFrameLayout.RESIZE_MODE_FIT,
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        AspectRatioFrameLayout.RESIZE_MODE_FILL
    )

    // ===== Player Settings =====
    // 0 = Auto, 1 = Hardware, 2 = Software
    private var decoderMode = 0
    private var hdrEnabled = true
    private var dolbyEnabled = true

    private fun savePlayerPrefs() {
        getSharedPreferences("player_prefs", MODE_PRIVATE).edit()
            .putInt("decoder_mode", decoderMode)
            .putBoolean("hdr_enabled", hdrEnabled)
            .putBoolean("dolby_enabled", dolbyEnabled)
            .apply()
    }

    private fun variantHeaders(v: Int): Map<String, String> = when (v) {
        0 -> mapOf("Referer" to "$base/", "Origin" to base)
        1 -> mapOf("Referer" to "$base/")
        2 -> mapOf("Referer" to "https://www.febbox.com/", "Origin" to "https://www.febbox.com")
        else -> emptyMap()
    }

    private fun say(s: String) {
        lines.add(s)
        while (lines.size > 6) lines.removeAt(0)
        info.text = lines.joinToString("\n")
        info.visibility = View.VISIBLE
    }

    private fun barBtn(text: String, onClick: (Button) -> Unit) = Button(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.TRANSPARENT)
        textSize = 12f
        minWidth = 0
        minimumWidth = 0
        setOnClickListener { onClick(this) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val prefs = getSharedPreferences("player_prefs", MODE_PRIVATE)
        decoderMode = prefs.getInt("decoder_mode", 0)
        hdrEnabled = prefs.getBoolean("hdr_enabled", true)
        dolbyEnabled = prefs.getBoolean("dolby_enabled", true)

        val d = JSONObject(intent.getStringExtra("data") ?: "{}")
        base = d.optString("base", base)
        title = d.optString("title", "")
        baseTitle = d.optString("baseTitle", title)
        isMovie = d.optBoolean("movie", false)
        detailPath = d.optString("path", "")
        seasonNum = d.optInt("se", 0)
        episodeNum = d.optInt("ep", 0)
        val ela = d.optJSONArray("epList")
        if (ela != null) {
            episodesList = (0 until ela.length()).mapNotNull { idx ->
                val o = ela.optJSONObject(idx) ?: return@mapNotNull null
                val s = o.optInt("se", 0)
                val e = o.optInt("ep", 0)
                if (s > 0 && e > 0) Pair(s, e) else null
            }
        }
        dubIdx = d.optInt("dub", 0)
        startPos = d.optLong("startPos", 0L)
        val da = d.optJSONArray("dubs")
        if (da != null) dubs = (0 until da.length()).map { da.optString(it, "Original") }
        val dva = d.optJSONArray("dubVers")
        if (dva != null) {
            dubVers = (0 until dva.length()).map { idx ->
                val o = dva.getJSONObject(idx)
                DubVer(
                    lang = o.optString("lang", "Original"),
                    subjectId = o.optString("subjectId", ""),
                    detailPath = o.optString("detailPath", detailPath),
                    fallbackSubjectId = o.optString("fallbackSubjectId", ""),
                    fallbackDetailPath = o.optString("fallbackDetailPath", ""),
                    provider = o.optString("provider", "web")
                )
            }
        }
        val sa = d.getJSONArray("sources")
        sources = (0 until sa.length()).map {
            val o = sa.getJSONObject(it)
            Triple(o.getString("url"), o.optString("type", "mp4"), o.optInt("q", 0))
        }
        rebuildOrder()
        oi = 0
        si = order[0]
        val ua = d.optJSONArray("subs")
        if (ua != null) subs = (0 until ua.length()).map {
            val o = ua.getJSONObject(it)
            Triple(o.getString("url"), o.optString("lang", "und"), o.optString("label", "Subtitle"))
        }

        playerView = PlayerView(this).apply {
            resizeMode = aspectModes[aspect]
            setShowSubtitleButton(false)
        }
        playerView.subtitleView?.let { sv ->
            (sv.parent as? android.view.ViewGroup)?.removeView(sv)
            val insertIdx = (0 until playerView.childCount).firstOrNull {
                playerView.getChildAt(it) is AspectRatioFrameLayout
            }?.plus(1) ?: 1
            playerView.addView(
                sv,
                insertIdx.coerceAtMost(playerView.childCount),
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            sv.setBottomPaddingFraction(0.09f)
        }
        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0xAA000000.toInt())
            textSize = 11f
            setPadding(16, 8, 16, 8)
        }

        // Top bar
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x66000000)
            setPadding(48, 8, 48, 8)
        }
        topBar.addView(barBtn("←") { finish() })
        titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        topBar.addView(titleView)
        nextEpBtn = barBtn("Next Ep") { nextEpisode() }
        updateNextEpBtn()
        topBar.addView(nextEpBtn)
        if (dubs.size > 1) topBar.addView(barBtn("Dub") { dubDialog() })
        topBar.addView(barBtn("Audio") { trackDialog("Audio", C.TRACK_TYPE_AUDIO) })
        topBar.addView(barBtn("Subtitles") { trackDialog("Subtitles", C.TRACK_TYPE_TEXT) })
        topBar.addView(barBtn("Quality") { qualityDialog() })
        topBar.addView(barBtn("Settings") { settingsDialog() })
        aspectBtn = barBtn(aspectNames[aspect]) {
            aspect = (aspect + 1) % aspectModes.size
            playerView.resizeMode = aspectModes[aspect]
            it.text = aspectNames[aspect]
        }
        topBar.addView(aspectBtn)
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            topBar.visibility = v
        })

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.addView(info, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.START))
        setContentView(root)

        load(startPos)
    }

    private fun rebuildOrder() {
        // When HDR is off we strongly prefer ≤1080p
        val rank = { q: Int ->
            when {
                !hdrEnabled && q > 1080 -> 3          // push 4K to the end when HDR off
                q in 720..1080 -> 0
                q in 1..719 -> 1
                q == 0 -> 2
                else -> if (hdrEnabled) 2 else 3
            }
        }
        order = sources.indices.sortedWith(compareBy<Int>(
            { rank(sources[it].third) },
            { if (sources[it].third in 1..1080) -sources[it].third else sources[it].third }
        ))
    }

    private fun settingsDialog() {
        val decoderLabels = arrayOf("Auto", "Hardware", "Software")
        val items = arrayOf(
            "Decoder: ${decoderLabels[decoderMode]}",
            "HDR: ${if (hdrEnabled) "On" else "Off"}",
            "Dolby: ${if (dolbyEnabled) "On" else "Off"}"
        )
        AlertDialog.Builder(this)
            .setTitle("Player Settings")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> decoderModeDialog()
                    1 -> {
                        hdrEnabled = !hdrEnabled
                        savePlayerPrefs()
                        rebuildOrder()
                        Toast.makeText(this, "HDR ${if (hdrEnabled) "On" else "Off"}", Toast.LENGTH_SHORT).show()
                        load(player?.currentPosition ?: 0L)
                    }
                    2 -> {
                        dolbyEnabled = !dolbyEnabled
                        savePlayerPrefs()
                        Toast.makeText(this, "Dolby ${if (dolbyEnabled) "On" else "Off"}", Toast.LENGTH_SHORT).show()
                        // Dolby mainly affects audio track preference; reload to apply
                        load(player?.currentPosition ?: 0L)
                    }
                }
            }
            .show()
    }

    private fun decoderModeDialog() {
        val labels = arrayOf("Auto", "Hardware", "Software")
        val checked = labels.mapIndexed { i, l -> l + if (i == decoderMode) "   ✓" else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Decoder")
            .setItems(checked) { _, which ->
                if (which != decoderMode) {
                    decoderMode = which
                    savePlayerPrefs()
                    Toast.makeText(this, "Decoder: ${labels[which]}", Toast.LENGTH_SHORT).show()
                    load(player?.currentPosition ?: 0L)
                }
            }
            .show()
    }

    private fun trackDialog(name: String, type: Int) {
        val p = player ?: return
        val has = p.currentTracks.groups.any { it.type == type && it.length > 0 }
        if (!has) {
            Toast.makeText(this, "No $name tracks in this stream", Toast.LENGTH_SHORT).show()
            return
        }
        TrackSelectionDialogBuilder(this, name, p, type)
            .setShowDisableOption(type == C.TRACK_TYPE_TEXT)
            .setAllowAdaptiveSelections(false)
            .build()
            .show()
    }

    private fun offerExternal() {
        AlertDialog.Builder(this)
            .setTitle("Can't play this format")
            .setMessage("The built-in player doesn't support this video. Open it in another player app (VLC, MX Player...)?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Open") { _, _ ->
                val i = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Uri.parse(sources[si].first), "video/*")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                i.putExtra("headers", arrayOf("Referer", "$base/", "Origin", base, "User-Agent", UA))
                i.putExtra("title", title)
                val chooser = Intent.createChooser(i, "Open with").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(
                        Intent.EXTRA_EXCLUDE_COMPONENTS,
                        arrayOf(
                            ComponentName(this@PlayerActivity, PlayerActivity::class.java),
                            ComponentName(this@PlayerActivity, MainActivity::class.java)
                        )
                    )
                }
                try {
                    startActivity(chooser)
                    finish()
                } catch (e: Exception) {
                    Toast.makeText(this, "No other player app found", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun httpGetJson(urlStr: String, referer: String): JSONObject? {
        return try {
            val c = URL(urlStr).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", "application/json, text/html")
            c.setRequestProperty("Cookie", "token=")
            c.setRequestProperty("Referer", referer)
            c.setRequestProperty("x-client-info", """{"timezone":"Asia/Colombo"}""")
            c.setRequestProperty("x-source", "")
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val txt = stream?.bufferedReader()?.readText() ?: ""
            if (code in 200..299 && txt.isNotEmpty()) JSONObject(txt) else null
        } catch (_: Exception) {
            null
        }
    }

    private fun parseQual(resStr: String): Int {
        val allowed = setOf(360, 480, 720, 1080, 2160)
        return resStr.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in allowed }
            .maxOrNull() ?: 0
    }

    private fun parseType(format: String, url: String): String {
        val f = format.uppercase()
        val u = url.substringBefore("?").lowercase()
        return when {
            f == "HLS" || f == "M3U8" || u.endsWith(".m3u8") -> "m3u8"
            f == "DASH" || f == "MPD" || u.endsWith(".mpd") -> "mpd"
            f == "SS" || u.endsWith(".ism") || u.contains(".ism/") -> "ism"
            else -> "mp4"
        }
    }

    private fun requestPlayForDub(subjectId: String, dp: String, withEp: Boolean, provider: String = "web"): List<Triple<Triple<String, String, Int>, String, String>> {
        if (provider == "mobile") {
            if (subjectId.isEmpty()) return emptyList()
            val seVal = if (seasonNum > 0) seasonNum else 1
            val epVal = if (episodeNum > 0) episodeNum else 1
            val inner = "/wefeed-mobile-bff/subject-api/resource?subjectId=${Uri.encode(subjectId)}&page=1&perPage=30&all=0&startPosition=$epVal&endPosition=$epVal&pagerMode=0&resolution=1080&se=$seVal&epFrom=$epVal"
            val j = httpGetJson("https://worker.zendax.me/api/moviebox?url=${Uri.encode(inner)}", "$base/") ?: return emptyList()
            val arr = j.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
            val out = ArrayList<Triple<Triple<String, String, Int>, String, String>>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val u = item.optString("resourceLink", "")
                if (u.isEmpty()) continue
                val t = parseType(item.optString("format", ""), u)
                val q = item.optInt("resolution", 0).let { if (it > 0) it else parseQual(item.optString("resolutions", "")) }
                out.add(Triple(Triple(u, t, q), "", ""))
            }
            return out.sortedWith(compareByDescending<Triple<Triple<String, String, Int>, String, String>> { it.first.third }.thenBy { it.first.second == "mpd" })
        }
        if (subjectId.isEmpty() || dp.isEmpty()) return emptyList()
        val qs = StringBuilder("subjectId=${Uri.encode(subjectId)}&detailPath=${Uri.encode(dp)}")
        if (withEp && seasonNum > 0) {
            qs.append("&se=$seasonNum&ep=${episodeNum.coerceAtLeast(1)}")
        }
        val ref = "$base/movies/$dp?id=${Uri.encode(subjectId)}&type=${Uri.encode("/movie/detail")}&detailSe=${if (seasonNum > 0) seasonNum else ""}&detailEp=${if (seasonNum > 0) episodeNum.coerceAtLeast(1) else ""}&lang=en"
        val j = httpGetJson("$base/wefeed-h5api-bff/subject/play?$qs", ref) ?: return emptyList()
        if (j.optInt("code", -1) != 0) return emptyList()
        val data = j.optJSONObject("data") ?: return emptyList()
        if (!data.optBoolean("hasResource", true)) return emptyList()

        val rawItems = ArrayList<JSONObject>()
        for (key in arrayOf("streams", "hls", "dash")) {
            val arr = data.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("url").isNotEmpty() && !obj.optBoolean("vipLocked", false)) {
                    rawItems.add(obj)
                }
            }
        }
        return rawItems.map { obj ->
            val u = obj.getString("url")
            val fmt = obj.optString("format", "")
            val t = parseType(fmt, u)
            val q = parseQual(obj.optString("resolutions", ""))
            val id = obj.optString("id", "")
            Triple(Triple(u, t, q), fmt, id)
        }.sortedWith(compareByDescending<Triple<Triple<String, String, Int>, String, String>> { it.first.third }
            .thenBy { it.first.second == "mpd" })
    }

    private fun switchDubInPlace(which: Int) {
        if (switchingDub) return
        val ver = dubVers.getOrNull(which)
        if (ver == null || ver.subjectId.isEmpty() || ver.provider == "castle" || ver.provider == "showbox") {
            // Fallback to legacy return if dubVers weren't provided
            setResult(RESULT_OK, Intent()
                .putExtra("dub", which)
                .putExtra("pos", player?.currentPosition ?: 0L))
            finish()
            return
        }

        switchingDub = true
        val at = player?.currentPosition ?: 0L
        player?.pause()
        say("Loading ${dubs.getOrElse(which) { ver.lang }}…")

        thread {
            var found = requestPlayForDub(ver.subjectId, ver.detailPath, true, ver.provider)
            var usedSubjectId = ver.subjectId
            var usedDetailPath = ver.detailPath

            if (found.isEmpty() && ver.fallbackSubjectId.isNotEmpty()) {
                val fbDp = ver.fallbackDetailPath.ifEmpty { ver.detailPath }
                found = requestPlayForDub(ver.fallbackSubjectId, fbDp, true, ver.provider)
                usedSubjectId = ver.fallbackSubjectId
                usedDetailPath = fbDp
            }
            if (found.isEmpty()) {
                found = requestPlayForDub(ver.subjectId, ver.detailPath, false, ver.provider)
                usedSubjectId = ver.subjectId
                usedDetailPath = ver.detailPath
            }

            val newSubs = if (found.isNotEmpty() && found[0].second.isNotEmpty() && found[0].third.isNotEmpty()) {
                val capUrl = "$base/wefeed-h5api-bff/subject/caption?format=${Uri.encode(found[0].second)}&id=${Uri.encode(found[0].third)}&subjectId=${Uri.encode(usedSubjectId)}&detailPath=${Uri.encode(usedDetailPath)}"
                val cj = httpGetJson(capUrl, "$base/")
                val arr = cj?.optJSONObject("data")?.optJSONArray("captions")
                if (arr != null) {
                    (0 until minOf(arr.length(), 25)).mapNotNull { idx ->
                        val c = arr.optJSONObject(idx) ?: return@mapNotNull null
                        val cu = c.optString("url", "")
                        if (cu.isEmpty()) null else Triple(
                            cu,
                            c.optString("lan", "und"),
                            c.optString("lanName", c.optString("lan", "Subtitle"))
                        )
                    }
                } else emptyList()
            } else emptyList()

            runOnUiThread {
                switchingDub = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (found.isEmpty()) {
                    info.visibility = View.GONE
                    Toast.makeText(this, "Couldn't load ${ver.lang} stream", Toast.LENGTH_SHORT).show()
                    player?.play()
                    return@runOnUiThread
                }
                dubIdx = which
                detailPath = usedDetailPath
                sources = found.map { it.first }
                if (newSubs.isNotEmpty()) subs = newSubs
                rebuildOrder()
                oi = 0
                si = order[0]
                vi = 0
                busyRetries = 0
                Toast.makeText(this, "Dub: ${ver.lang}", Toast.LENGTH_SHORT).show()
                load(at)
            }
        }
    }

    private fun hasNextEpisode(): Boolean {
        if (isMovie || episodesList.isEmpty()) return false
        val idx = episodesList.indexOfFirst { it.first == seasonNum && it.second == episodeNum }
        return idx >= 0 && idx < episodesList.size - 1
    }

    private fun updateNextEpBtn() {
        nextEpBtn.visibility = if (hasNextEpisode()) View.VISIBLE else View.GONE
    }

    private fun nextEpisode() {
        if (switchingDub) return
        val idx = episodesList.indexOfFirst { it.first == seasonNum && it.second == episodeNum }
        if (idx < 0 || idx >= episodesList.size - 1) return
        val (nextSe, nextEp) = episodesList[idx + 1]
        val ver = dubVers.getOrNull(dubIdx) ?: dubVers.firstOrNull()
        val subjId = ver?.subjectId ?: ""
        val dp = ver?.detailPath?.ifEmpty { detailPath } ?: detailPath
        if (subjId.isEmpty() || dp.isEmpty()) {
            Toast.makeText(this, "Episode info unavailable", Toast.LENGTH_SHORT).show()
            return
        }

        switchingDub = true
        player?.pause()
        say("Loading S$nextSe E$nextEp…")

        thread {
            val prevSe = seasonNum
            val prevEp = episodeNum
            seasonNum = nextSe
            episodeNum = nextEp

            var found = requestPlayForDub(subjId, dp, true, ver?.provider ?: "web")
            var usedSubjectId = subjId
            var usedDetailPath = dp

            if (found.isEmpty() && ver != null && ver.fallbackSubjectId.isNotEmpty()) {
                val fbDp = ver.fallbackDetailPath.ifEmpty { dp }
                found = requestPlayForDub(ver.fallbackSubjectId, fbDp, true, ver.provider)
                usedSubjectId = ver.fallbackSubjectId
                usedDetailPath = fbDp
            }

            val newSubs = if (found.isNotEmpty() && found[0].second.isNotEmpty() && found[0].third.isNotEmpty()) {
                val capUrl = "$base/wefeed-h5api-bff/subject/caption?format=${Uri.encode(found[0].second)}&id=${Uri.encode(found[0].third)}&subjectId=${Uri.encode(usedSubjectId)}&detailPath=${Uri.encode(usedDetailPath)}"
                val cj = httpGetJson(capUrl, "$base/")
                val arr = cj?.optJSONObject("data")?.optJSONArray("captions")
                if (arr != null) {
                    (0 until minOf(arr.length(), 25)).mapNotNull { cIdx ->
                        val c = arr.optJSONObject(cIdx) ?: return@mapNotNull null
                        val cu = c.optString("url", "")
                        if (cu.isEmpty()) null else Triple(
                            cu,
                            c.optString("lan", "und"),
                            c.optString("lanName", c.optString("lan", "Subtitle"))
                        )
                    }
                } else emptyList()
            } else emptyList()

            runOnUiThread {
                switchingDub = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (found.isEmpty()) {
                    seasonNum = prevSe
                    episodeNum = prevEp
                    info.visibility = View.GONE
                    Toast.makeText(this, "Couldn't load S$nextSe E$nextEp", Toast.LENGTH_SHORT).show()
                    player?.play()
                    return@runOnUiThread
                }
                detailPath = usedDetailPath
                title = "$baseTitle · S$nextSe E$nextEp"
                titleView.text = title
                updateNextEpBtn()
                sources = found.map { it.first }
                subs = newSubs
                rebuildOrder()
                oi = 0
                si = order[0]
                vi = 0
                busyRetries = 0
                load(0L)
            }
        }
    }

    private fun dubDialog() {
        val labels = dubs.mapIndexed { i, l -> l + if (i == dubIdx) "   ✓" else "" }
        AlertDialog.Builder(this)
            .setTitle("Dub / language version")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which != dubIdx) {
                    switchDubInPlace(which)
                }
            }
            .show()
    }

    private fun qualityDialog() {
        val labels = sources.mapIndexed { i, s ->
            (if (s.third > 0) "${s.third}p " else "") + s.second.uppercase() + if (i == si) "   ✓" else ""
        }.toMutableList()
        val videoTracks = player?.currentTracks?.groups
            ?.filter { it.type == C.TRACK_TYPE_VIDEO }?.sumOf { it.length } ?: 0
        if (videoTracks > 1) labels.add("Adaptive video tracks…")
        AlertDialog.Builder(this)
            .setTitle("Quality")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < sources.size) {
                    if (which != si) {
                        si = which
                        oi = order.indexOf(which).coerceAtLeast(0)
                        vi = 0
                        busyRetries = 0
                        load(player?.currentPosition ?: 0L)
                    }
                } else trackDialog("Video", C.TRACK_TYPE_VIDEO)
            }
            .show()
    }

    private fun nextQuality(at: Long, msg: String) {
        busyRetries = 0
        if (oi < order.size - 1) {
            oi++; si = order[oi]; vi = 0
            say(msg)
            load(at)
        } else {
            say("Couldn't play this title.")
            offerExternal()
        }
    }

    private fun buildRenderersFactory(): DefaultRenderersFactory {
        val factory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        when (decoderMode) {
            1 -> { // Hardware preferred
                factory.setMediaCodecSelector(MediaCodecSelector.DEFAULT)
            }
            2 -> { // Force Software
                factory.setMediaCodecSelector { mimeType, requiresSecure, requiresTunneling ->
                    val all = MediaCodecUtil.getDecoderInfos(mimeType, requiresSecure, requiresTunneling)
                    all.filter { it.softwareOnly || !it.hardwareAccelerated }
                        .sortedByDescending { it.softwareOnly }
                        .ifEmpty { all }
                }
            }
            else -> { // Auto
                factory.setMediaCodecSelector(MediaCodecSelector.DEFAULT)
            }
        }
        return factory
    }

    private fun load(pos: Long) {
        player?.release()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
            .setDefaultRequestProperties(variantHeaders(vi))

        val extractors = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)
        val renderers = buildRenderersFactory()

        val p = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http), extractors))
            .build()
        player = p
        playerView.player = p

        val (url, type, q) = sources[si]

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val httpCode = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0
                val ec = error.errorCode
                val decoderIssue = ec == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                        ec == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                        ec == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                        ec == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                        ec == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                val at = p.currentPosition
                playerView.post {
                    when {
                        // Rate limit
                        httpCode == 429 && busyRetries < 3 -> {
                            busyRetries++
                            say("Server is busy, retrying…")
                            playerView.postDelayed({ load(at) }, 3000L * busyRetries)
                        }
                        // Decoder failed → if we are on Hardware/Auto, try Software once
                        decoderIssue && decoderMode != 2 -> {
                            decoderMode = 2
                            say("Hardware decoder failed → switching to Software")
                            load(at)
                        }
                        // Still failing or 429 → next quality
                        decoderIssue || httpCode == 429 ->
                            nextQuality(at, "This quality isn't supported. Trying a lower one…")
                        (httpCode == 401 || httpCode == 403) && vi < 3 -> {
                            vi++; load(at)
                        }
                        else -> nextQuality(at, "Couldn't load this stream. Trying another…")
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && isMovie && !trailerChecked) {
                    trailerChecked = true
                    val dur = p.duration
                    if (dur != C.TIME_UNSET && dur > 0L && dur < 600_000L) {
                        Toast.makeText(this@PlayerActivity, "Only a trailer is available for this title", Toast.LENGTH_LONG).show()
                        setResult(RESULT_OK, Intent().putExtra("trailerOf", detailPath))
                        finish()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) info.visibility = View.GONE
            }
        })

        val b = MediaItem.Builder().setUri(url)
        when (type) {
            "m3u8" -> b.setMimeType(MimeTypes.APPLICATION_M3U8)
            "mpd" -> b.setMimeType(MimeTypes.APPLICATION_MPD)
            "ism" -> b.setMimeType(MimeTypes.APPLICATION_SS)
        }
        b.setSubtitleConfigurations(subs.map { (u, lang, label) ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(u))
                .setMimeType(if (u.contains(".vtt")) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
                .setLanguage(lang).setLabel(label)
                .setSelectionFlags(if (lang.startsWith("en")) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        })
        p.setMediaItem(b.build(), pos)
        p.prepare()
        p.playWhenReady = true
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }
}