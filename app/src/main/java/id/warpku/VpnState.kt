package id.warpku

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StatusTunnel(val label: String) {
    TERPUTUS("Terputus"),
    MENYAMBUNG("Menyambung"),
    TERHUBUNG("Terhubung"),
    MENYAMBUNG_ULANG("Menyambung ulang"),
    MENAHAN_RUTE("Menahan rute"),
    GAGAL("Gagal"),
}

/**
 * Keadaan tunnel bersama antara VpnService dan UI (satu proses).
 * UI membaca berkala; tidak ada rahasia yang masuk ke log.
 */
enum class ModeTransport(val label: String, val nilai: String) {
    OTOMATIS("Otomatis", "otomatis"),
    WIREGUARD("WireGuard", "wireguard"),
    MASQUE("MASQUE", "masque"),
}

/** Pilihan transport tersimpan; berlaku pada koneksi berikutnya. */
object TransportPref {
    private const val PREFS = "warpku_pref"
    private const val KEY = "mode_transport"

    fun muat(context: Context): ModeTransport {
        val nilai = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, ModeTransport.OTOMATIS.nilai)
        return ModeTransport.values().firstOrNull { it.nilai == nilai }
            ?: ModeTransport.OTOMATIS
    }

    fun simpan(context: Context, mode: ModeTransport) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, mode.nilai).apply()
    }
}

object VpnState {
    @Volatile var status: StatusTunnel = StatusTunnel.TERPUTUS
    @Volatile var pesan: String = ""
    @Volatile var endpointAktif: String = "-"
    @Volatile var transportAktif: String = "WireGuard"
    @Volatile var portAktif: Int = 0
    @Volatile var txBytes: Long = 0
    @Volatile var rxBytes: Long = 0
    @Volatile var handshakeAgeDetik: Long = -1
    @Volatile var terhubungSejakMs: Long = 0
    /** Percobaan sambung ulang ke-N sejak terakhir terhubung (0 = belum ada). */
    @Volatile var percobaanUlang: Int = 0
    /** Alasan putusnya koneksi terakhir, untuk subjudul Beranda/Log. */
    @Volatile var alasanPutus: String = ""

    private val logLines = ArrayDeque<String>()
    private val jam = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun log(pesan: String) {
        synchronized(logLines) {
            logLines.addLast("[${jam.format(Date())}] $pesan")
            while (logLines.size > 200) logLines.removeFirst()
        }
    }

    fun logSnapshot(): List<String> = synchronized(logLines) { logLines.toList() }

    fun resetStatistik() {
        txBytes = 0
        rxBytes = 0
        handshakeAgeDetik = -1
        terhubungSejakMs = 0
        percobaanUlang = 0
        alasanPutus = ""
    }
}
