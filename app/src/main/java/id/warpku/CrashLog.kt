package id.warpku

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Application WarpKu: memasang penangkap crash sedini mungkin. */
class WarpKuApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.pasang(this)
    }
}

/** Ringkasan crash terakhir untuk ditampilkan di layar Log. */
data class CrashTerakhir(
    val waktu: String,
    val penyebab: String,
    val isi: String,
)

/**
 * Log crash persisten sisi Kotlin/Java.
 *
 * Setiap crash tak tertangkap ditulis ke penyimpanan privat aplikasi
 * (filesDir/crash), maksimal 5 file terakhir, lalu handler bawaan tetap
 * dipanggil sehingga aplikasi mati seperti biasa. Isi log hanya waktu,
 * versi aplikasi, model perangkat, versi Android, nama thread, stack
 * trace, dan 50 baris log tunnel terakhir — tanpa identitas, token,
 * kunci, atau alamat tunnel. Crash native Rust tidak tertangkap di sini.
 */
object CrashLog {
    private const val FOLDER = "crash"
    private const val MAKS_FILE = 5
    private const val MAKS_BARIS_LOG = 50

    @Volatile
    private var terpasang = false

    fun pasang(context: Context) {
        if (terpasang) return
        terpasang = true
        val filesDir = context.filesDir
        val versi = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        val perangkat = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val android = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val handlerLama = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // Berhenti yang disengaja bukan crash: interrupt thread
            // transport saat Putuskan tidak dicatat dan tidak membunuh
            // proses (pertahanan kedua sesudah tidurAman di service).
            if (!bolehDicatat(thread.name, throwable)) return@setDefaultUncaughtExceptionHandler
            runCatching {
                val sekarang = Date()
                val isi = format(
                    waktu = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(sekarang),
                    versiAplikasi = versi,
                    perangkat = perangkat,
                    versiAndroid = android,
                    namaThread = thread.name,
                    throwable = throwable,
                    logTerakhir = VpnState.logSnapshot(),
                )
                tulis(filesDir, sekarang.time, isi)
            }
            // Aplikasi tetap mati seperti biasa; crash tidak ditelan.
            if (handlerLama != null) {
                handlerLama.uncaughtException(thread, throwable)
            } else {
                Process.killProcess(Process.myPid())
            }
        }
    }

    /** Interrupt penghentian thread transport bukan crash sungguhan. */
    fun bolehDicatat(namaThread: String, throwable: Throwable): Boolean =
        !(throwable is InterruptedException && namaThread == "warpku-transport")

    /** Formatter murni agar bisa diuji unit test. */
    fun format(
        waktu: String,
        versiAplikasi: String,
        perangkat: String,
        versiAndroid: String,
        namaThread: String,
        throwable: Throwable,
        logTerakhir: List<String>,
    ): String {
        val stack = StringWriter().also { sw ->
            PrintWriter(sw).use { throwable.printStackTrace(it) }
        }.toString().trimEnd()
        val penyebab = throwable.javaClass.name +
            (throwable.message?.let { ": $it" } ?: "")
        return buildString {
            appendLine("Log crash WarpKu")
            appendLine("Waktu: $waktu")
            appendLine("Penyebab: $penyebab")
            appendLine("Versi aplikasi: $versiAplikasi")
            appendLine("Perangkat: $perangkat")
            appendLine("Sistem: $versiAndroid")
            appendLine("Thread: $namaThread")
            appendLine()
            appendLine("Stack trace:")
            appendLine(stack)
            appendLine()
            appendLine("Log tunnel terakhir (maks $MAKS_BARIS_LOG baris):")
            val baris = logTerakhir.takeLast(MAKS_BARIS_LOG)
            if (baris.isEmpty()) appendLine("(kosong)")
            else baris.forEach { appendLine(it) }
        }.trimEnd() + "\n"
    }

    private fun folder(filesDir: File): File = File(filesDir, FOLDER)

    private fun tulis(filesDir: File, epochMs: Long, isi: String) {
        val dir = folder(filesDir)
        if (!dir.exists()) dir.mkdirs()
        File(dir, "crash-$epochMs.txt").writeText(isi)
        // Simpan hanya beberapa crash terakhir.
        dir.listFiles { f -> f.name.startsWith("crash-") }
            ?.sortedByDescending { it.name }
            ?.drop(MAKS_FILE)
            ?.forEach { runCatching { it.delete() } }
    }

    fun muatTerakhir(context: Context): CrashTerakhir? {
        val file = folder(context.filesDir)
            .listFiles { f -> f.name.startsWith("crash-") }
            ?.maxByOrNull { it.name }
            ?: return null
        val isi = runCatching { file.readText() }.getOrNull() ?: return null
        fun nilaiBaris(awalan: String): String =
            isi.lineSequence()
                .firstOrNull { it.startsWith(awalan) }
                ?.removePrefix(awalan)?.trim()
                .orEmpty()
        return CrashTerakhir(
            waktu = nilaiBaris("Waktu:").ifBlank { "-" },
            penyebab = nilaiBaris("Penyebab:").ifBlank { "-" },
            isi = isi,
        )
    }

    fun hapusSemua(context: Context) {
        folder(context.filesDir)
            .listFiles { f -> f.name.startsWith("crash-") }
            ?.forEach { runCatching { it.delete() } }
    }
}
