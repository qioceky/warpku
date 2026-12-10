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
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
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

    private fun pad32(bytes: ByteArray): ByteArray {
        val out = ByteArray(32)
        val src = if (bytes.size > 32) bytes.copyOfRange(bytes.size - 32, bytes.size) else bytes
        System.arraycopy(src, 0, out, 32 - src.size, src.size)
        return out
    }

    /**
     * Pastikan identitas terdaftar dalam mode transport yang diminta.
     * Enrollment MASQUE dan WireGuard memakai identitas/device yang sama;
     * server menyimpan satu mode aktif, jadi berpindah transport berarti
     * mendaftarkan ulang kunci transport itu (PATCH /reg/{id}).
     * Mengembalikan identitas terbaru (pemanggil menyimpannya).
     */
    fun pastikanEnroll(context: Context, identity: WarpIdentity, masque: Boolean): WarpIdentity {
        val target = if (masque) "masque" else "wireguard"
        if (identity.enrolledType == target && (!masque || identity.masqueSiap)) {
            return identity
        }
        var id = identity
        val body = JSONObject()
        if (masque) {
            if (!id.masqueSiap || id.masqueScalarB64.isBlank()) {
                val gen = KeyPairGenerator.getInstance("EC")
                gen.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
                val pair = gen.generateKeyPair()
                val priv = pair.private as ECPrivateKey
                val pub = pair.public as ECPublicKey
                val scalar = pad32(priv.s.toByteArray())
                val point = byteArrayOf(0x04) +
                    pad32(pub.w.affineX.toByteArray()) +
                    pad32(pub.w.affineY.toByteArray())
                id = id.copy(
                    masqueScalarB64 = Base64.encodeToString(scalar, Base64.NO_WRAP),
                    masquePubPointB64 = Base64.encodeToString(point, Base64.NO_WRAP),
                )
                body.put("key", Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP))
            } else {
                // Kunci lama dipakai lagi: bangun SPKI dari titik publik.
                body.put("key", Base64.encodeToString(spkiDariTitik(id.masquePubPointBytes()), Base64.NO_WRAP))
            }
            body.put("key_type", "secp256r1")
            body.put("tunnel_type", "masque")
        } else {
            body.put("key", id.publicKeyB64)
            body.put("key_type", "curve25519")
            body.put("tunnel_type", "wireguard")
        }

        val url = URL("$API_BASE/$API_VERSION/reg/${id.deviceId}")
        val network = jaringanAsli(context)
        val conn = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        try {
            conn.requestMethod = "PATCH"
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.setRequestProperty("User-Agent", USER_AGENT)
            conn.setRequestProperty("CF-Client-Version", CLIENT_VERSION)
            conn.setRequestProperty("Authorization", "Bearer ${id.token}")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw IOException("Enrollment $target gagal (HTTP $code).")
            }
            val hasil = WarpResponseParser.parseEnroll(text)
            return if (masque) {
                id.copy(
                    enrolledType = "masque",
                    masqueEndpointV4 = hasil.endpointV4.ifBlank { id.masqueEndpointV4 },
                    masqueEndpointV6 = hasil.endpointV6.ifBlank { id.masqueEndpointV6 },
                    masqueEndpointPubKeyPem = hasil.peerPublicKey,
                    masqueAddressV4 = hasil.addressV4.ifBlank { id.addressV4 },
                    masqueAddressV6 = hasil.addressV6.ifBlank { id.addressV6 },
                    clientIdB64 = hasil.clientIdB64.ifBlank { id.clientIdB64 },
                )
            } else {
                id.copy(
                    enrolledType = "wireguard",
                    endpointHost = hasil.endpointHost.ifBlank { id.endpointHost },
                    endpointV4 = hasil.endpointV4.ifBlank { id.endpointV4 },
                    endpointV6 = hasil.endpointV6.ifBlank { id.endpointV6 },
                    peerPublicKeyB64 = hasil.peerPublicKey.ifBlank { id.peerPublicKeyB64 },
                    ports = hasil.ports.ifEmpty { id.ports },
                    addressV4 = hasil.addressV4.ifBlank { id.addressV4 },
                    addressV6 = hasil.addressV6.ifBlank { id.addressV6 },
                    clientIdB64 = hasil.clientIdB64.ifBlank { id.clientIdB64 },
                )
            }
        } finally {
            conn.disconnect()
        }
    }

    /** SPKI DER P-256 dari titik publik tak-terkompresi (prefix tetap). */
    private fun spkiDariTitik(point: ByteArray): ByteArray {
        val prefix = byteArrayOf(
            0x30, 0x59, 0x30, 0x13, 0x06, 0x07, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(),
            0x3D, 0x02, 0x01, 0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(),
            0x3D, 0x03, 0x01, 0x07, 0x03, 0x42, 0x00,
        )
        return prefix + point
    }
}
