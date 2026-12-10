package id.warpku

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
object VpnState {
    @Volatile var status: StatusTunnel = StatusTunnel.TERPUTUS
    @Volatile var pesan: String = ""
    @Volatile var endpointAktif: String = "-"
    @Volatile var portAktif: Int = 0
    @Volatile var txBytes: Long = 0
    @Volatile var rxBytes: Long = 0
    @Volatile var handshakeAgeDetik: Long = -1
    @Volatile var terhubungSejakMs: Long = 0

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
    }
}
