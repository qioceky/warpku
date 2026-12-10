package id.warpku

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Identitas WARP hasil registrasi. Kunci privat dan token adalah rahasia:
 * tidak pernah ditulis ke log, dan di penyimpanan selalu terenkripsi.
 */
data class WarpIdentity(
    val deviceId: String,
    val token: String,
    val privateKeyB64: String,
    val publicKeyB64: String,
    val clientIdB64: String,
    val addressV4: String,
    val addressV6: String,
    val peerPublicKeyB64: String,
    val endpointHost: String,
    val endpointV4: String,
    val endpointV6: String,
    val ports: List<Int>,
    val accountType: String,
    // Material MASQUE (tahap 2). Kosong pada identitas lama v0.1.x;
    // diisi saat enrollment pertama tanpa daftar ulang.
    val masqueScalarB64: String = "",
    val masquePubPointB64: String = "",
    val masqueEndpointV4: String = "",
    val masqueEndpointV6: String = "",
    val masqueEndpointPubKeyPem: String = "",
    val masqueAddressV4: String = "",
    val masqueAddressV6: String = "",
    /** Mode tunnel terakhir yang didaftarkan ke server: wireguard/masque. */
    val enrolledType: String = "wireguard",
) {
    val masqueSiap: Boolean
        get() = masqueScalarB64.isNotBlank() && masqueEndpointPubKeyPem.isNotBlank()

    fun masqueScalarBytes(): ByteArray = Base64.decode(masqueScalarB64, Base64.DEFAULT)
    fun masquePubPointBytes(): ByteArray = Base64.decode(masquePubPointB64, Base64.DEFAULT)

    /** Kunci publik endpoint MASQUE sebagai DER SPKI untuk pinning. */
    fun masquePinnedSpkiDer(): ByteArray {
        val b64 = masqueEndpointPubKeyPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace("""\s""".toRegex(), "")
        return runCatching { Base64.decode(b64, Base64.DEFAULT) }
            .getOrDefault(ByteArray(0))
    }
    fun privateKeyBytes(): ByteArray = Base64.decode(privateKeyB64, Base64.DEFAULT)
    fun peerPublicKeyBytes(): ByteArray = Base64.decode(peerPublicKeyB64, Base64.DEFAULT)

    /** Tiga byte reserved WireGuard dari client_id. */
    fun reservedBytes(): ByteArray {
        val raw = runCatching { Base64.decode(clientIdB64, Base64.DEFAULT) }
            .getOrDefault(ByteArray(0))
        return ByteArray(3) { i -> if (i < raw.size) raw[i] else 0 }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("token", token)
        put("privateKeyB64", privateKeyB64)
        put("publicKeyB64", publicKeyB64)
        put("clientIdB64", clientIdB64)
        put("addressV4", addressV4)
        put("addressV6", addressV6)
        put("peerPublicKeyB64", peerPublicKeyB64)
        put("endpointHost", endpointHost)
        put("endpointV4", endpointV4)
        put("endpointV6", endpointV6)
        put("ports", JSONArray(ports))
        put("accountType", accountType)
        put("masqueScalarB64", masqueScalarB64)
        put("masquePubPointB64", masquePubPointB64)
        put("masqueEndpointV4", masqueEndpointV4)
        put("masqueEndpointV6", masqueEndpointV6)
        put("masqueEndpointPubKeyPem", masqueEndpointPubKeyPem)
        put("masqueAddressV4", masqueAddressV4)
        put("masqueAddressV6", masqueAddressV6)
        put("enrolledType", enrolledType)
    }

    companion object {
        fun fromJson(o: JSONObject): WarpIdentity {
            val portsArr = o.optJSONArray("ports") ?: JSONArray()
            return WarpIdentity(
                deviceId = o.optString("deviceId"),
                token = o.optString("token"),
                privateKeyB64 = o.optString("privateKeyB64"),
                publicKeyB64 = o.optString("publicKeyB64"),
                clientIdB64 = o.optString("clientIdB64"),
                addressV4 = o.optString("addressV4"),
                addressV6 = o.optString("addressV6"),
                peerPublicKeyB64 = o.optString("peerPublicKeyB64"),
                endpointHost = o.optString("endpointHost"),
                endpointV4 = o.optString("endpointV4"),
                endpointV6 = o.optString("endpointV6"),
                ports = List(portsArr.length()) { portsArr.optInt(it) }.filter { it > 0 },
                accountType = o.optString("accountType"),
                masqueScalarB64 = o.optString("masqueScalarB64"),
                masquePubPointB64 = o.optString("masquePubPointB64"),
                masqueEndpointV4 = o.optString("masqueEndpointV4"),
                masqueEndpointV6 = o.optString("masqueEndpointV6"),
                masqueEndpointPubKeyPem = o.optString("masqueEndpointPubKeyPem"),
                masqueAddressV4 = o.optString("masqueAddressV4"),
                masqueAddressV6 = o.optString("masqueAddressV6"),
                enrolledType = o.optString("enrolledType").ifBlank { "wireguard" },
            )
        }
    }
}

/** Parser respons registrasi API WARP (murni, bisa diuji unit). */
object WarpResponseParser {
    val PORT_BAWAAN = listOf(2408, 500, 1701, 4500)

    fun parseRegistrasi(
        body: String,
        privateKeyB64: String,
        publicKeyB64: String,
    ): WarpIdentity {
        val root = JSONObject(body)
        val config = root.optJSONObject("config")
            ?: throw IllegalArgumentException("Respons registrasi tanpa config")
        val addresses = config.optJSONObject("interface")
            ?.optJSONObject("addresses")
            ?: throw IllegalArgumentException("Respons registrasi tanpa alamat interface")
        val peers = config.optJSONArray("peers")
        val peer = if (peers != null && peers.length() > 0) peers.optJSONObject(0) else null
            ?: throw IllegalArgumentException("Respons registrasi tanpa peer")
        val endpoint = peer.optJSONObject("endpoint") ?: JSONObject()
        val hostRaw = endpoint.optString("host")
        val host = hostRaw.substringBefore(":").ifBlank { "engage.cloudflareclient.com" }
        val portsArr = endpoint.optJSONArray("ports")
        val ports = if (portsArr != null && portsArr.length() > 0) {
            List(portsArr.length()) { portsArr.optInt(it) }.filter { it > 0 }
        } else {
            PORT_BAWAAN
        }
        val account = root.optJSONObject("account")
        return WarpIdentity(
            deviceId = root.optString("id"),
            token = root.optString("token"),
            privateKeyB64 = privateKeyB64,
            publicKeyB64 = publicKeyB64,
            clientIdB64 = config.optString("client_id"),
            addressV4 = addresses.optString("v4"),
            addressV6 = addresses.optString("v6"),
            peerPublicKeyB64 = peer.optString("public_key"),
            endpointHost = host,
            endpointV4 = endpoint.optString("v4").substringBefore(":"),
            endpointV6 = endpoint.optString("v6").removePrefix("[")
                .substringBefore("]:"),
            ports = ports.ifEmpty { PORT_BAWAAN },
            accountType = account?.optString("account_type") ?: "",
        )
    }

    /** Hasil enrollment MASQUE/WireGuard dari respons PATCH /reg/{id}. */
    data class HasilEnroll(
        val endpointV4: String,
        val endpointV6: String,
        val endpointHost: String,
        val peerPublicKey: String,
        val ports: List<Int>,
        val addressV4: String,
        val addressV6: String,
        val clientIdB64: String,
    )

    fun parseEnroll(body: String): HasilEnroll {
        val root = JSONObject(body)
        val config = root.optJSONObject("config")
            ?: throw IllegalArgumentException("Respons enrollment tanpa config")
        val addresses = config.optJSONObject("interface")
            ?.optJSONObject("addresses") ?: JSONObject()
        val peers = config.optJSONArray("peers")
        val peer = if (peers != null && peers.length() > 0) peers.optJSONObject(0) else null
            ?: throw IllegalArgumentException("Respons enrollment tanpa peer")
        val endpoint = peer.optJSONObject("endpoint") ?: JSONObject()
        val portsArr = endpoint.optJSONArray("ports")
        return HasilEnroll(
            endpointV4 = endpoint.optString("v4").substringBefore(":"),
            endpointV6 = endpoint.optString("v6").removePrefix("[")
                .substringBefore("]:"),
            endpointHost = endpoint.optString("host").substringBefore(":"),
            peerPublicKey = peer.optString("public_key"),
            ports = if (portsArr != null && portsArr.length() > 0) {
                List(portsArr.length()) { portsArr.optInt(it) }.filter { it > 0 }
            } else {
                emptyList()
            },
            addressV4 = addresses.optString("v4"),
            addressV6 = addresses.optString("v6"),
            clientIdB64 = config.optString("client_id"),
        )
    }
}

/** Penyimpanan identitas terenkripsi AES-GCM dengan kunci Android Keystore. */
object WarpIdentityStore {
    private const val PREFS = "warpku_identitas"
    private const val KEY_IV = "iv"
    private const val KEY_DATA = "data"
    private const val ALIAS = "warpku_identity_key"

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun simpan(context: Context, identity: WarpIdentity) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(identity.toJson().toString().toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .putString(KEY_DATA, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .apply()
    }

    fun muat(context: Context): WarpIdentity? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ivB64 = prefs.getString(KEY_IV, null) ?: return null
        val dataB64 = prefs.getString(KEY_DATA, null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)),
            )
            val plain = cipher.doFinal(Base64.decode(dataB64, Base64.NO_WRAP))
            WarpIdentity.fromJson(JSONObject(String(plain, Charsets.UTF_8)))
        }.getOrNull()
    }

    fun hapus(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
