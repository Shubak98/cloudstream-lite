package com.lagradost.cloudstream3.utils

import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.USER_AGENT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit

data class CloudCastSubtitle(
    val url: String,
    val label: String,
    val lang: String,
    val mimeType: String,
    val headers: Map<String, String> = emptyMap(),
)

class CloudCastClient(context: Context) {
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .build()

    fun getSavedTvBaseUrl(): String? =
        preferences.getString(TV_IP_KEY, null)?.takeIf(String::isNotBlank)

    fun saveTvBaseUrl(baseUrl: String) {
        preferences.edit { putString(TV_IP_KEY, normalizeBaseUrl(baseUrl)) }
    }

    suspend fun discover(): List<String> = withContext(Dispatchers.IO) {
        val addresses = linkedSetOf<String>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = DISCOVERY_TIMEOUT_MS
            val payload = DISCOVERY_MESSAGE.toByteArray(Charsets.UTF_8)
            socket.send(
                DatagramPacket(
                    payload,
                    payload.size,
                    InetAddress.getByName("255.255.255.255"),
                    DISCOVERY_PORT
                )
            )

            val deadline = System.currentTimeMillis() + DISCOVERY_TIMEOUT_MS
            val buffer = ByteArray(512)
            while (true) {
                val remaining = (deadline - System.currentTimeMillis()).toInt()
                if (remaining <= 0) break
                socket.soTimeout = remaining
                try {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    packet.address.hostAddress?.let(addresses::add)
                } catch (_: SocketTimeoutException) {
                    break
                }
            }
        }

        val reachable = mutableListOf<String>()
        addresses.map { normalizeBaseUrl(it) }.forEach { address ->
            if (isReachable(address)) reachable += address
        }
        reachable
    }

    suspend fun isReachable(tvBaseUrl: String): Boolean = withContext(Dispatchers.IO) {
        try {
            httpClient.newCall(
                Request.Builder().url("${normalizeBaseUrl(tvBaseUrl)}/ping").get().build()
            ).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun sendToTv(
        tvBaseUrl: String,
        url: String,
        headers: Map<String, String>,
        title: String,
        subtitles: List<CloudCastSubtitle>,
        positionMs: Long,
    ) = withContext(Dispatchers.IO) {
        val subtitleJson = JSONArray().apply {
            subtitles.forEach { subtitle ->
                put(
                    JSONObject()
                        .put("url", subtitle.url)
                        .put("label", subtitle.label)
                        .put("lang", subtitle.lang)
                        .put("mimeType", subtitle.mimeType)
                        .put("headers", JSONObject(subtitle.headers))
                )
            }
        }
        val payload = JSONObject()
            .put("url", url)
            .put("headers", JSONObject(headers))
            .put("title", title)
            .put("subtitles", subtitleJson)
            .put("positionMs", positionMs)

        postJson("${normalizeBaseUrl(tvBaseUrl)}/play", payload)
    }

    suspend fun sendControl(tvBaseUrl: String, action: String, value: Any? = null) =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().put("action", action).put("value", value ?: JSONObject.NULL)
            postJson("${normalizeBaseUrl(tvBaseUrl)}/control", payload)
        }

    suspend fun getStatus(tvBaseUrl: String): JSONObject = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("${normalizeBaseUrl(tvBaseUrl)}/status").get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("CloudCast status returned HTTP ${response.code}")
            JSONObject(response.body?.string().orEmpty())
        }
    }

    private fun postJson(url: String, payload: JSONObject) {
        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("CloudCast request returned HTTP ${response.code}")
        }
    }

    private fun normalizeBaseUrl(value: String): String {
        val candidate = value.trim().trimEnd('/')
        require(candidate.isNotEmpty()) { "Enter a TV IP address" }
        val uri = URI(if (candidate.contains("://")) candidate else "http://$candidate")
        require(uri.scheme == "http" || uri.scheme == "https") { "TV address must use HTTP or HTTPS" }
        require(uri.host != null && uri.userInfo == null) { "Enter a valid TV IP address" }
        require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") { "Enter only the TV IP address" }
        val host = uri.host.let { if (it.contains(':') && !it.startsWith("[")) "[$it]" else it }
        val port = if (uri.port == -1) DEFAULT_TV_PORT else uri.port
        return "${uri.scheme}://$host:$port"
    }

    private companion object {
        const val TV_IP_KEY = "cloudcast_tv_ip"
        const val DISCOVERY_MESSAGE = "CLOUDCAST_DISCOVER"
        const val DISCOVERY_PORT = 8766
        const val DISCOVERY_TIMEOUT_MS = 1500
        const val DEFAULT_TV_PORT = 8765
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
