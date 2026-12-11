package id.warpku

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

// ---------------------------------------------------------------------------
// 6. Pilihan DNS (v0.3.2)
// ---------------------------------------------------------------------------

enum class PilihanDns(val label: String, val nilai: String, val keterangan: String) {
    BAWAN(
        "Cloudflare (bawaan)", "bawaan",
        "1.1.1.1, 1.0.0.1 — cepat, tanpa filter."
    ),
    MALWARE(
        "Cloudflare Malware", "malware",
        "1.1.1.2, 1.0.0.2 — blokir domain malware."
    ),
    KUSTOM(
        "Kustom", "kustom",
        "Dua alamat IPv4 sendiri."
    ),
}

data class KonfigDns(
    val pilihan: PilihanDns = PilihanDns.BAWAN,
    val kustom1: String = "",
    val kustom2: String = "",
)

object DnsUtil {
    /** IPv4 valid: empat oktet 0–255. */
    fun ipv4Valid(teks: String): Boolean {
        val bagian = teks.trim().split(".")
        if (bagian.size != 4) return false
        return bagian.all { oktet ->
            oktet.isNotEmpty() && oktet.all { it.isDigit() } &&
                oktet.length <= 3 &&
                runCatching { oktet.toInt() }.getOrNull()?.let { it in 0..255 } == true
        }
    }

    /** DNS IPv4 yang diterapkan ke Builder. Kustom tidak valid -> bawaan. */
    fun dnsV4(konfig: KonfigDns): List<String> = when (konfig.pilihan) {
        PilihanDns.BAWAN -> listOf("1.1.1.1", "1.0.0.1")
        PilihanDns.MALWARE -> listOf("1.1.1.2", "1.0.0.2")
        PilihanDns.KUSTOM -> {
            val daftar = listOf(konfig.kustom1, konfig.kustom2)
                .map { it.trim() }.filter { ipv4Valid(it) }
            if (daftar.isEmpty()) listOf("1.1.1.1", "1.0.0.1") else daftar
        }
    }

    /** DNS IPv6 pendamping (hanya untuk pilihan Cloudflare). */
    fun dnsV6(konfig: KonfigDns): String? = when (konfig.pilihan) {
        PilihanDns.BAWAN -> "2606:4700:4700::1111"
        PilihanDns.MALWARE -> "2606:4700:4700::1112"
        PilihanDns.KUSTOM -> null
    }

    fun ringkasan(konfig: KonfigDns): String = dnsV4(konfig).joinToString(", ")
}

object DnsPref {
    private const val PREFS = "warpku_pref"
    private const val KEY_PILIHAN = "dns_pilihan"
    private const val KEY_K1 = "dns_kustom1"
    private const val KEY_K2 = "dns_kustom2"

    fun muat(context: Context): KonfigDns {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pilihan = PilihanDns.values()
            .firstOrNull { it.nilai == prefs.getString(KEY_PILIHAN, PilihanDns.BAWAN.nilai) }
            ?: PilihanDns.BAWAN
        return KonfigDns(
            pilihan,
            prefs.getString(KEY_K1, "") ?: "",
            prefs.getString(KEY_K2, "") ?: "",
        )
    }

    fun simpan(context: Context, konfig: KonfigDns) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PILIHAN, konfig.pilihan.nilai)
            .putString(KEY_K1, konfig.kustom1)
            .putString(KEY_K2, konfig.kustom2)
            .apply()
    }
}

// ---------------------------------------------------------------------------
// 5. Statistik harian (v0.3.2) — total unduh/unggah per hari, 30 hari terakhir
// ---------------------------------------------------------------------------

object StatistikHarian {
    const val MAKS_HARI = 30
    private const val PREFS = "warpku_pref"
    private const val KEY = "statistik_harian"
    private val formatTanggal = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun hariIni(): String = formatTanggal.format(Date())

    /** Tambah byte ke tanggal tertentu; buang tanggal di luar 30 hari terakhir. */
    fun tambah(
        peta: Map<String, Pair<Long, Long>>,
        tanggal: String,
        rx: Long,
        tx: Long,
    ): Map<String, Pair<Long, Long>> {
        val hasil = peta.toMutableMap()
        val lama = hasil[tanggal] ?: (0L to 0L)
        hasil[tanggal] = (lama.first + rx) to (lama.second + tx)
        // Simpan hanya 30 tanggal terbaru (kunci yyyy-MM-dd terurut leksikal).
        return hasil.keys.sortedDescending().take(MAKS_HARI)
            .associateWith { hasil.getValue(it) }
    }

    fun totalHari(peta: Map<String, Pair<Long, Long>>, tanggal: String): Pair<Long, Long> =
        peta[tanggal] ?: (0L to 0L)

    /** Total 7 hari terakhir termasuk tanggal yang diminta. */
    fun total7Hari(peta: Map<String, Pair<Long, Long>>, tanggal: String): Pair<Long, Long> {
        val hariIni = runCatching { formatTanggal.parse(tanggal)?.time }.getOrNull()
            ?: return totalHari(peta, tanggal)
        var rx = 0L
        var tx = 0L
        for ((kunci, nilai) in peta) {
            val waktu = runCatching { formatTanggal.parse(kunci)?.time }.getOrNull()
                ?: continue
            val selisihHari = (hariIni - waktu) / 86_400_000L
            if (selisihHari in 0..6) {
                rx += nilai.first
                tx += nilai.second
            }
        }
        return rx to tx
    }

    fun muat(context: Context): Map<String, Pair<Long, Long>> {
        val mentah = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "") ?: ""
        if (mentah.isBlank()) return emptyMap()
        val hasil = mutableMapOf<String, Pair<Long, Long>>()
        for (bagian in mentah.split("|")) {
            val kv = bagian.split(":", limit = 2)
            if (kv.size != 2) continue
            val angka = kv[1].split(",")
            if (angka.size != 2) continue
            val rx = angka[0].toLongOrNull() ?: continue
            val tx = angka[1].toLongOrNull() ?: continue
            hasil[kv[0]] = rx to tx
        }
        return hasil
    }

    fun simpan(context: Context, peta: Map<String, Pair<Long, Long>>) {
        val mentah = peta.entries.joinToString("|") {
            "${it.key}:${it.value.first},${it.value.second}"
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, mentah).apply()
    }

    /** Catat delta byte hari ini (dipanggil dari loop polling UI). */
    fun catat(context: Context, rxDelta: Long, txDelta: Long) {
        if (rxDelta <= 0 && txDelta <= 0) return
        simpan(context, tambah(muat(context), hariIni(), rxDelta, txDelta))
    }
}

// ---------------------------------------------------------------------------
// 4. Grafik kecepatan (v0.3.2) — sampel di memori, ~5 menit terakhir
// ---------------------------------------------------------------------------

/** Penampung sampel kecepatan (turun, naik) dalam Mbps; murni agar bisa diuji. */
class SampelKecepatan(private val maks: Int = 300) {
    private val titik = ArrayDeque<Pair<Double, Double>>()

    fun tambah(turunMbps: Double, naikMbps: Double) {
        titik.addLast(turunMbps to naikMbps)
        while (titik.size > maks) titik.removeFirst()
    }

    fun daftar(): List<Pair<Double, Double>> = titik.toList()

    fun maksNilai(): Double =
        titik.maxOfOrNull { maxOf(it.first, it.second) } ?: 0.0
}

// ---------------------------------------------------------------------------
// 7. Cek update otomatis (v0.3.2)
// ---------------------------------------------------------------------------

data class InfoUpdate(val tag: String, val url: String)

object UpdateChecker {
    const val REPO = "qioceky/warpku"
    const val URL_RILIS = "https://github.com/qioceky/warpku/releases/latest"

    /** True bila tag rilis lebih baru dari versi terpasang ("v0.3.2" vs "0.3.1"). */
    fun lebihBaru(terpasang: String, tag: String): Boolean {
        val a = terpasang.trim().removePrefix("v").split(".")
            .map { it.toIntOrNull() ?: 0 }
        val b = tag.trim().removePrefix("v").split(".")
            .map { it.toIntOrNull() ?: 0 }
        val panjang = maxOf(a.size, b.size)
        for (i in 0 until panjang) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (y != x) return y > x
        }
        return false
    }

    /** Ambil rilis terbaru dari GitHub API publik (tanpa token). */
    fun periksa(): InfoUpdate {
        val url = URL("https://api.github.com/repos/$REPO/releases/latest")
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "WarpKu/${BuildConfig.VERSION_NAME}")
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            val tautan = json.optString("html_url").ifBlank { URL_RILIS }
            return InfoUpdate(tag, tautan)
        } finally {
            conn.disconnect()
        }
    }
}

/** Saklar cek update otomatis (bawaan ON) + tag yang diabaikan user. */
object UpdatePref {
    private const val PREFS = "warpku_pref"
    private const val KEY_OTOMATIS = "cek_update_otomatis"
    private const val KEY_ABAIKAN = "abaikan_update_tag"

    fun cekOtomatis(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_OTOMATIS, true)

    fun simpanCekOtomatis(context: Context, aktif: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_OTOMATIS, aktif).apply()
    }

    fun abaikanTag(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ABAIKAN, "") ?: ""

    fun simpanAbaikanTag(context: Context, tag: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ABAIKAN, tag).apply()
    }
}
