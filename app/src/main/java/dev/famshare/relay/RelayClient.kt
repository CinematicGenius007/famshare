package dev.famshare.relay

import dev.famshare.BuildConfig
import dev.famshare.core.requestText
import dev.famshare.core.sha256Hex
import dev.famshare.crypto.Keys
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import org.json.JSONObject

/** Debug builds may also use a relay on the computer running the emulator. */
fun isRelayUrl(url: String) =
    url.startsWith("https://") || (BuildConfig.DEBUG && url.startsWith("http://10.0.2.2:"))

class RelayException(val status: Int, message: String) : IOException(message) {
    val notAMember get() = status == 401 && message == "not signed by a member"
}

/** Blocking calls to the Worker. Pass [deviceId] to sign the request. */
class RelayClient(private val baseUrl: String, private val keys: Keys, private val deviceId: String? = null) {
    fun get(path: String) = call("GET", path, null)
    fun post(path: String, body: JSONObject = JSONObject()) = call("POST", path, body)
    fun put(path: String, body: JSONObject) = call("PUT", path, body)
    fun delete(path: String) = call("DELETE", path, null)

    private fun call(method: String, path: String, body: JSONObject?): JSONObject {
        if (!isRelayUrl(baseUrl)) throw IOException("The relay address must start with https://")
        val bytes = body?.toString()?.toByteArray() ?: ByteArray(0)
        val connection = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.instanceFollowRedirects = false
            if (deviceId != null) {
                val time = System.currentTimeMillis().toString()
                val nonce = UUID.randomUUID().toString()
                connection.setRequestProperty("x-device", deviceId)
                connection.setRequestProperty("x-time", time)
                connection.setRequestProperty("x-nonce", nonce)
                connection.setRequestProperty(
                    "x-signature",
                    keys.sign(requestText(method, path, time, nonce, sha256Hex(bytes))),
                )
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("content-type", "application/json")
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (status !in 200..299) throw RelayException(status, json?.optString("error") ?: "relay error $status")
            return json ?: throw IOException("That address is not a famshare relay")
        } finally {
            connection.disconnect()
        }
    }
}
