package io.github.samfox84.slimfin

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** One film, series, season or episode, as the lists need it. */
data class Item(
    val id: String,
    val name: String,
    val type: String,
    val year: Int?,
    val imageTag: String?,
    val seriesId: String?,
    val seriesName: String?,
    val seriesImageTag: String?,
    val season: Int?,
    val episode: Int?,
    val positionTicks: Long,
    val runTicks: Long,
    val played: Boolean,
) {
    val progress: Float get() = if (runTicks > 0) (positionTicks.toFloat() / runTicks).coerceIn(0f, 1f) else 0f
    val isSeries get() = type == "Series"

    companion object {
        fun from(o: JSONObject): Item {
            val ud = o.optJSONObject("UserData")
            return Item(
                id = o.getString("Id"),
                name = o.optString("Name", "?"),
                type = o.optString("Type"),
                year = o.optInt("ProductionYear", 0).takeIf { it > 0 },
                imageTag = o.optJSONObject("ImageTags")?.optString("Primary")?.takeIf { it.isNotEmpty() },
                seriesId = o.optString("SeriesId").takeIf { it.isNotEmpty() },
                seriesName = o.optString("SeriesName").takeIf { it.isNotEmpty() },
                seriesImageTag = o.optString("SeriesPrimaryImageTag").takeIf { it.isNotEmpty() },
                season = o.optInt("ParentIndexNumber", -1).takeIf { it >= 0 },
                episode = o.optInt("IndexNumber", -1).takeIf { it >= 0 },
                positionTicks = ud?.optLong("PlaybackPositionTicks", 0) ?: 0,
                runTicks = o.optLong("RunTimeTicks", 0),
                played = ud?.optBoolean("Played", false) ?: false,
            )
        }
    }
}

/** The Jellyfin server: login, lists, images, playback reports. */
object Jf {
    private lateinit var prefs: SharedPreferences
    var server = ""; private set
    var token = ""; private set
    var userId = ""; private set
    lateinit var deviceId: String; private set

    val signedIn get() = token.isNotEmpty() && userId.isNotEmpty()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("jf", Context.MODE_PRIVATE)
        server = prefs.getString("server", "") ?: ""
        token = prefs.getString("token", "") ?: ""
        userId = prefs.getString("user", "") ?: ""
        deviceId = prefs.getString("device", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device", it).apply()
        }
    }

    fun signOut() {
        token = ""; userId = ""
        prefs.edit().remove("token").remove("user").apply()
    }

    private fun save(server: String, auth: JSONObject) {
        this.server = server
        token = auth.getString("AccessToken")
        userId = auth.getJSONObject("User").getString("Id")
        prefs.edit().putString("server", server).putString("token", token).putString("user", userId).apply()
    }

    fun normalise(address: String): String {
        var s = address.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        if (Regex("^https?://[^/:]+$").matches(s)) s += ":8096"
        return s
    }

    private fun authHeader(withToken: Boolean = true): String {
        val base = "MediaBrowser Client=\"SlimFin\", Device=\"Fire TV\", DeviceId=\"$deviceId\", " +
            "Version=\"${BuildConfig.VERSION_NAME}\""
        return if (withToken && token.isNotEmpty()) "$base, Token=\"$token\"" else base
    }

    /** The login header, for the player's requests too. */
    fun playerAuth() = authHeader(true)

    /** One request; the body as text. Throws IOException with the server's code. */
    fun request(method: String, url: String, body: String? = null, withToken: Boolean = true): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 10_000
        c.readTimeout = 30_000
        c.setRequestProperty("Authorization", authHeader(withToken))
        if (withToken && token.isNotEmpty()) c.setRequestProperty("X-Emby-Token", token)
        c.setRequestProperty("Accept", "application/json")
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun get(path: String) = JSONObject(request("GET", server + path))
    private fun items(path: String): List<Item> {
        val o = get(path)
        val a: JSONArray = o.optJSONArray("Items") ?: JSONArray()
        return (0 until a.length()).map { Item.from(a.getJSONObject(it)) }
    }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun login(address: String, user: String, password: String) {
        val s = normalise(address)
        val body = JSONObject().put("Username", user).put("Pw", password).toString()
        val auth = JSONObject(request("POST", "$s/Users/AuthenticateByName", body, withToken = false))
        save(s, auth)
    }

    /** Quick Connect: the code to type in the Jellyfin app or web page, and its secret. */
    fun quickConnectStart(address: String): Pair<String, String> {
        val s = normalise(address)
        val text = try {
            request("POST", "$s/QuickConnect/Initiate", "", withToken = false)
        } catch (e: IOException) {
            request("GET", "$s/QuickConnect/Initiate", withToken = false)
        }
        val o = JSONObject(text)
        return o.getString("Code") to o.getString("Secret")
    }

    /** True once the code was approved, signed in. */
    fun quickConnectPoll(address: String, secret: String): Boolean {
        val s = normalise(address)
        val o = JSONObject(request("GET", "$s/QuickConnect/Connect?secret=${enc(secret)}", withToken = false))
        if (!o.optBoolean("Authenticated", false)) return false
        val body = JSONObject().put("Secret", secret).toString()
        save(s, JSONObject(request("POST", "$s/Users/AuthenticateWithQuickConnect", body, withToken = false)))
        return true
    }

    private const val LIST = "&Fields=ProductionYear&ImageTypeLimit=1&EnableImageTypes=Primary&EnableTotalRecordCount=false"

    fun films() = items("/Users/$userId/Items?IncludeItemTypes=Movie&Recursive=true&SortBy=SortName&SortOrder=Ascending$LIST")
    fun shows() = items("/Users/$userId/Items?IncludeItemTypes=Series&Recursive=true&SortBy=SortName&SortOrder=Ascending$LIST")
    fun resume() = items("/Users/$userId/Items/Resume?Limit=30&MediaTypes=Video$LIST")
    fun nextUp() = items("/Shows/NextUp?userId=$userId&Limit=30$LIST")
    fun seasons(seriesId: String) = items("/Shows/$seriesId/Seasons?userId=$userId")
    fun episodes(seriesId: String, seasonId: String) =
        items("/Shows/$seriesId/Episodes?userId=$userId&seasonId=$seasonId")

    /** The whole item, with its media sources and streams. */
    fun detail(id: String): JSONObject = get("/Users/$userId/Items/$id")

    fun image(id: String, tag: String?, maxHeight: Int): String? =
        tag?.let { "$server/Items/$id/Images/Primary?maxHeight=$maxHeight&quality=70&tag=$it" }

    fun report(path: String, body: JSONObject) {
        try { request("POST", server + path, body.toString()) } catch (_: Exception) {}
    }

    fun stopEncoding(playSessionId: String) {
        try {
            request("DELETE", "$server/Videos/ActiveEncodings?deviceId=${enc(deviceId)}&playSessionId=${enc(playSessionId)}")
        } catch (_: Exception) {}
    }
}
