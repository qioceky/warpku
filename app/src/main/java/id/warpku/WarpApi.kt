package id.warpku

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Registrasi identitas WARP langsung ke Cloudflare memakai API consumer
 * yang sama dengan aplikasi resmi (format terdokumentasi komunitas wgcf).
 * Tidak ada backend WarpKu di tengah.
 */
object WarpApi {
    private const val API_BASE = "https://api.cloudflareclient.com"
    private const val API_VERSION = "v0a5641"
    private const val CLIENT_VERSION = "a-6.38.9-5641"
    private const val USER_AGENT = "1.1.1.1/6.38.9-5641 (Android 16.0.0)"

    /** Jaringan asli (bukan VPN) untuk panggilan API dan resolusi endpoint. */
    fun jaringanAsli(context: Context): Network? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val kandidat = cm.allNetworks.filter { network ->
            val caps = cm.getNetworkCapabilities(network)
            caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
        return kandidat.firstOrNull { network ->
            cm.getNetworkCapabilities(network)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        } ?: kandidat.firstOrNull()
    }

    private fun acakAlfanumerik(panjang: Int): String {
        val huruf = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val random = SecureRandom()
        return buildString { repeat(panjang) { append(huruf[random.nextInt(huruf.length)]) } }
    }

    private fun tosTimestamp(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }

    /**
     * Daftar identitas baru. Mengembalikan identitas lengkap; pemanggil
     * yang menyimpannya. Melempar IOException dengan pesan yang aman
     * ditampilkan (tanpa rahasia).
     */
    fun daftar(context: Context): WarpIdentity {
        val privateKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        // Clamp X25519 standar WireGuard.
        privateKey[0] = (privateKey[0].toInt() and 248).toByte()
        privateKey[31] = ((privateKey[31].toInt() and 127) or 64).toByte()
        val publicKey = NativeCore.derivePublicKey(privateKey)
            ?: throw IOException("Gagal membuat kunci X25519")
        val privateB64 = Base64.encodeToString(privateKey, Base64.NO_WRAP)
        val publicB64 = Base64.encodeToString(publicKey, Base64.NO_WRAP)

        val body = JSONObject().apply {
            put("fcm_token", "")
            put("install_id", acakAlfanumerik(22))
            put("key", publicB64)
            put("locale", "en_US")
            put("model", Build.MODEL ?: "Android")
            put("tos", tosTimestamp())
            put("serial_number", acakAlfanumerik(16))
            put("os_version", Build.VERSION.RELEASE ?: "")
            put("key_type", "curve25519")
            put("tunnel_type", "wireguard")
        }

        val url = URL("$API_BASE/$API_VERSION/reg")
        val network = jaringanAsli(context)
        val conn = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("CF-Client-Version", CLIENT_VERSION)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IOException(
                    when (code) {
                        429 -> "Registrasi ditolak Cloudflare (429, terlalu sering / jaringan dibatasi). Coba lagi nanti."
                        else -> "Registrasi gagal (HTTP $code)."
                    }
                )
            }
            return WarpResponseParser.parseRegistrasi(text, privateB64, publicB64)
        } finally {
            conn.disconnect()
        }
    }
}
