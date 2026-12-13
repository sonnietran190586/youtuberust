package com.youtuberust.android

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Polls YouTube's innerTube notification_menu endpoint using WebView cookies + SAPISIDHASH
 * and surfaces unseen YouTube notifications in the Android notification bar.
 */
object YouTubeNotificationPoller {
    private const val PREFS = "yr_yt_notifications"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_API_CTX = "api_ctx_json"
    private const val KEY_SEEN_IDS = "seen_ids_json"
    private const val CHANNEL_ID = "youtube_feed_notifications"

    data class NotiItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val targetUrl: String,
        val avatarUrl: String,
        val videoThumbUrl: String,
        val isRead: Boolean
    )

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun saveApiContext(context: Context, json: String) {
        if (json.isBlank()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_API_CTX, json)
            .apply()
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                AppLang.t(context, "Thông báo YouTube", "YouTube notifications"),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = AppLang.t(
                    context,
                    "Video mới và phản hồi từ tài khoản YouTube của bạn",
                    "New videos and replies from your YouTube account"
                )
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun checkNow(context: Context, forceLatest: Boolean = false): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!forceLatest && !prefs.getBoolean(KEY_ENABLED, false)) {
            return "disabled"
        }
        val cookie = runCatching {
            CookieManager.getInstance().getCookie("https://m.youtube.com")
        }.getOrNull().orEmpty()
        if (cookie.isBlank()) return "no_cookies"

        val sapisid = extractCookie(cookie, "SAPISID")
            ?: extractCookie(cookie, "__Secure-3PAPISID")
            ?: extractCookie(cookie, "__Secure-1PAPISID")
        if (sapisid.isNullOrBlank()) return "not_logged_in"

        val ctxJson = runCatching {
            JSONObject(prefs.getString(KEY_API_CTX, "{}") ?: "{}")
        }.getOrElse { JSONObject() }
        val apiKey = ctxJson.optString("apiKey").ifBlank { "" }
        if (apiKey.isBlank()) return "missing_api_key"
        if (!Regex("^[A-Za-z0-9_-]{20,80}$").matches(apiKey)) return "invalid_api_key"

        val clientName = "WEB"
        val clientVersion = "2.20250101.00.00"
        val hl = Locale.getDefault().language.ifBlank { "vi" }
        val gl = Locale.getDefault().country.ifBlank { "VN" }
        val visitorData = ctxJson.optString("visitorData")
        val sessionIndex = ctxJson.optString("sessionIndex").ifBlank { "0" }
        val delegatedSessionId = ctxJson.optString("delegatedSessionId")

        val origin = "https://m.youtube.com"
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val authHeader = buildSapisidHash(ts, sapisid, origin)

        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", clientName)
                    put("clientVersion", clientVersion)
                    put("hl", hl)
                    put("gl", gl)
                    if (visitorData.isNotBlank()) put("visitorData", visitorData)
                })
                if (delegatedSessionId.isNotBlank()) {
                    put("user", JSONObject().apply {
                        put("onBehalfOfUser", delegatedSessionId)
                    })
                }
            })
            put("notificationsMenuRequestType", "NOTIFICATIONS_MENU_REQUEST_TYPE_INBOX")
        }

        val url = URL("https://m.youtube.com/youtubei/v1/notification/get_notification_menu?key=$apiKey")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12000
            readTimeout = 12000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Origin", origin)
            setRequestProperty("Referer", "$origin/")
            setRequestProperty("Cookie", cookie)
            setRequestProperty("Authorization", authHeader)
            setRequestProperty("X-Goog-AuthUser", sessionIndex)
            setRequestProperty("X-Origin", origin)
        }

        val responseText = try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload.toString())
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return "http_$code"
            }
            val stream = conn.inputStream ?: return "empty_stream"
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }

        if (responseText.isBlank()) return "empty_response"
        val root = runCatching { JSONObject(responseText) }.getOrNull() ?: return "invalid_json"
        val items = mutableListOf<NotiItem>()
        collectNotificationRenderers(root, items)
        if (items.isEmpty()) return "no_items"

        val seenArr = runCatching {
            JSONArray(prefs.getString(KEY_SEEN_IDS, "[]") ?: "[]")
        }.getOrElse { JSONArray() }
        val seenSet = LinkedHashSet<String>()
        for (i in 0 until seenArr.length()) {
            val id = seenArr.optString(i)
            if (id.isNotBlank()) seenSet.add(id)
        }

        val toPost = if (forceLatest) {
            listOf(items.first())
        } else {
            items.filter { !it.isRead && it.id !in seenSet }.take(3)
        }

        var avatarHits = 0
        var thumbHits = 0

        if (toPost.isNotEmpty()) {
            ensureChannel(context)
            val canPost = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!canPost) return "permission_denied"

            val nm = NotificationManagerCompat.from(context)
            toPost.forEachIndexed { idx, item ->
                val intent = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = android.net.Uri.parse(item.targetUrl)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pi = PendingIntent.getActivity(
                    context,
                    4100 + (item.id.hashCode() and 0x0FFF) + idx,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val avatarBmp = downloadBitmap(item.avatarUrl, 192, circleCrop = true)
                val videoBmp = downloadBitmap(item.videoThumbUrl, 720, circleCrop = false)
                if (avatarBmp != null) avatarHits++
                if (videoBmp != null) thumbHits++

                val summary = item.subtitle.ifBlank { "YouTube" }
                val sepIdx = item.title.indexOf(": ")
                val (displayTitle, displayBody) = if (sepIdx in 3..64 && sepIdx + 2 < item.title.length) {
                    item.title.substring(0, sepIdx).trim() to item.title.substring(sepIdx + 2).trim()
                } else {
                    item.title to summary
                }
                val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setColor(0xFFF25C22.toInt())
                    .setContentTitle(displayTitle)
                    .setContentText(displayBody)
                    .setGroup("com.youtuberust.android.YOUTUBE_NOTIFICATIONS")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .addAction(0, AppLang.t(context, "Mở video", "Open video"), pi)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                if (item.subtitle.isNotBlank()) {
                    builder.setSubText(item.subtitle)
                }

                val large = avatarBmp ?: videoBmp
                if (large != null) {
                    builder.setLargeIcon(large)
                }
                if (avatarBmp != null) {
                    val channelKey = displayTitle.lowercase(Locale.ROOT)
                        .replace(Regex("[^a-z0-9]+"), "_")
                        .trim('_')
                        .take(28)
                        .ifBlank { (item.id.hashCode() and 0x7FFF).toString() }
                    val shortcutId = "yr_ch_$channelKey"
                    val avatarIcon = IconCompat.createWithBitmap(avatarBmp)
                    val senderPerson = Person.Builder()
                        .setName(displayTitle)
                        .setKey(shortcutId)
                        .setIcon(avatarIcon)
                        .build()

                    val shortcutIntent = Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse(item.targetUrl)
                    }
                    val shortcut = ShortcutInfoCompat.Builder(context, shortcutId)
                        .setLongLived(true)
                        .setPerson(senderPerson)
                        .setShortLabel(displayTitle.take(40))
                        .setIcon(avatarIcon)
                        .setIntent(shortcutIntent)
                        .build()
                    runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, shortcut) }

                    val nowMs = System.currentTimeMillis()
                    val messagingStyle = NotificationCompat.MessagingStyle(senderPerson)
                        .setGroupConversation(false)
                        .addMessage(displayBody, nowMs, senderPerson)

                    val videoUri = if (videoBmp != null) {
                        saveBitmapToCacheUri(context, item.id, videoBmp)
                    } else {
                        null
                    }
                    if (videoUri != null) {
                        messagingStyle.addMessage(
                            NotificationCompat.MessagingStyle.Message(
                                displayBody,
                                nowMs + 1L,
                                senderPerson
                            ).setData("image/jpeg", videoUri)
                        )
                    }
                    if (videoBmp != null) {
                        builder.setLargeIcon(videoBmp)
                    }
                    builder
                        .setShortcutId(shortcutId)
                        .setStyle(messagingStyle)
                } else if (videoBmp != null) {
                    builder.setStyle(
                        NotificationCompat.BigPictureStyle()
                            .bigPicture(videoBmp)
                            .bigLargeIcon(null as Bitmap?)
                            .setBigContentTitle(displayTitle)
                            .setSummaryText(displayBody)
                    )
                } else {
                    builder.setStyle(
                        NotificationCompat.BigTextStyle()
                            .bigText(displayBody)
                            .setBigContentTitle(displayTitle)
                            .setSummaryText(summary)
                    )
                }

                nm.notify(40000 + (item.id.hashCode() and 0x7FFF), builder.build())
            }
        }

        items.forEach { seenSet.add(it.id) }
        val trimmed = seenSet.toList().takeLast(60)
        prefs.edit().putString(KEY_SEEN_IDS, JSONArray(trimmed).toString()).apply()
        return "posted_${toPost.size}_av${avatarHits}_th${thumbHits}_total_${items.size}"
    }

    private fun extractCookie(cookieHeader: String, name: String): String? {
        val parts = cookieHeader.split(";")
        for (part in parts) {
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0 && trimmed.substring(0, eq).trim() == name) {
                return trimmed.substring(eq + 1).trim()
            }
        }
        return null
    }

    private fun buildSapisidHash(ts: String, sapisid: String, origin: String): String {
        val raw = "$ts $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$hex"
    }

    private fun collectNotificationRenderers(node: Any?, out: MutableList<NotiItem>) {
        when (node) {
            is JSONObject -> {
                val renderer = node.optJSONObject("notificationRenderer")
                if (renderer != null) {
                    val id = renderer.optString("notificationId").ifBlank {
                        renderer.optString("trackingParams")
                    }
                    val shortMessage = extractRunsText(renderer.optJSONObject("shortMessage"))
                    val sentTime = extractRunsText(renderer.optJSONObject("sentTimeText"))
                    val urlPath = extractNavigationUrl(renderer.optJSONObject("navigationEndpoint"))
                    val avatarUrl = extractBestThumbnailUrl(renderer.optJSONObject("thumbnail"))
                    var videoThumbUrl = extractBestThumbnailUrl(renderer.optJSONObject("videoThumbnail"))
                    if (shortMessage.isNotBlank()) {
                        val finalId = if (id.isNotBlank()) id else shortMessage.hashCode().toString()
                        val fullUrl = when {
                            urlPath.startsWith("http") -> urlPath
                            urlPath.startsWith("/") -> "https://m.youtube.com$urlPath"
                            else -> "https://m.youtube.com/feed/notifications"
                        }
                        if (videoThumbUrl.isBlank()) {
                            val vid = runCatching { android.net.Uri.parse(fullUrl).getQueryParameter("v") }.getOrNull()
                            if (!vid.isNullOrBlank()) {
                                videoThumbUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                            }
                        }
                        out.add(
                            NotiItem(
                                id = finalId,
                                title = shortMessage,
                                subtitle = sentTime,
                                targetUrl = fullUrl,
                                avatarUrl = avatarUrl,
                                videoThumbUrl = videoThumbUrl,
                                isRead = renderer.optBoolean("read", false)
                            )
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    collectNotificationRenderers(node.opt(k), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectNotificationRenderers(node.opt(i), out)
                }
            }
        }
    }

    private fun extractRunsText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().trim()
    }

    private fun extractBestThumbnailUrl(obj: JSONObject?): String {
        val arr = obj?.optJSONArray("thumbnails") ?: return ""
        var bestUrl = ""
        var bestWidth = -1
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val u = item.optString("url")
            val w = item.optInt("width", i)
            if (u.isNotBlank() && w >= bestWidth) {
                bestWidth = w
                bestUrl = u
            }
        }
        return when {
            bestUrl.startsWith("//") -> "https:$bestUrl"
            else -> bestUrl
        }
    }

    private fun isTrustedImageUrl(urlStr: String): Boolean {
        if (!urlStr.startsWith("https://")) return false
        val host = runCatching { Uri.parse(urlStr).host?.lowercase() }.getOrNull() ?: return false
        return host == "i.ytimg.com" ||
            host.endsWith(".ytimg.com") ||
            host == "ggpht.com" ||
            host.endsWith(".ggpht.com") ||
            host == "googleusercontent.com" ||
            host.endsWith(".googleusercontent.com")
    }

    private fun downloadBitmap(urlStr: String, maxDim: Int, circleCrop: Boolean): Bitmap? {
        if (!isTrustedImageUrl(urlStr)) return null
        val maxBytes = 2 * 1024 * 1024
        return runCatching {
            var curUrl = urlStr
            var activeConn: HttpURLConnection? = null
            for (hop in 0..3) {
                if (!isTrustedImageUrl(curUrl)) return null
                val c = (URL(curUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = false
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location").orEmpty()
                    c.disconnect()
                    if (loc.isBlank()) return null
                    curUrl = URL(URL(curUrl), loc).toString()
                    continue
                }
                activeConn = c
                break
            }
            val conn = activeConn ?: return null
            val bytes = try {
                if (conn.responseCode !in 200..299) return null
                if (conn.contentLengthLong > maxBytes) return null
                conn.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    val out = ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) return null
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scaled = if (decoded.width > maxDim || decoded.height > maxDim) {
                val ratio = min(maxDim.toFloat() / decoded.width, maxDim.toFloat() / decoded.height)
                val tw = (decoded.width * ratio).roundToInt().coerceAtLeast(1)
                val th = (decoded.height * ratio).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, tw, th, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
            if (!circleCrop) return scaled
            val size = min(scaled.width, scaled.height).coerceAtLeast(1)
            val left = (scaled.width - size) / 2
            val top = (scaled.height - size) / 2
            val square = Bitmap.createBitmap(scaled, left, top, size, size)
            if (square !== scaled) scaled.recycle()
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            val r = size / 2f
            canvas.drawCircle(r, r, r, paint)
            square.recycle()
            out
        }.getOrNull()
    }

    private fun saveBitmapToCacheUri(context: Context, key: String, bmp: Bitmap): Uri? {
        return runCatching {
            val dir = File(context.cacheDir, "noti_thumbs")
            if (!dir.exists()) dir.mkdirs()
            val files = dir.listFiles()
            if (files != null && files.size > 15) {
                files.sortedBy { it.lastModified() }
                    .take(files.size - 15)
                    .forEach { it.delete() }
            }
            val safeKey = (key.hashCode() and 0x7FFFFFFF).toString(16)
            val outFile = File(dir, "th_${safeKey}.jpg")
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            runCatching {
                context.grantUriPermission(
                    "com.android.systemui",
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            uri
        }.getOrNull()
    }

    private fun extractNavigationUrl(endpoint: JSONObject?): String {
        if (endpoint == null) return ""
        val commandUrl = endpoint.optJSONObject("commandMetadata")
            ?.optJSONObject("webCommandMetadata")
            ?.optString("url")
            .orEmpty()
        if (commandUrl.isNotBlank()) return commandUrl
        val videoId = endpoint.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
        if (videoId.isNotBlank()) return "https://m.youtube.com/watch?v=$videoId"
        return ""
    }
}
