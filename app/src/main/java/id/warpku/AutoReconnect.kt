package id.warpku

import android.content.Context

/**
 * Sambung ulang otomatis (v0.3.1).
 *
 * Logika murni agar bisa diuji unit test:
 * - Jeda backoff eksponensial per percobaan ke-N (1-based):
 *   2, 4, 8, 16, lalu 30 detik.
 * - Setelah 10 kali gagal berturut-turut masuk "tahan panjang":
 *   jeda 60 detik, tetap mencoba selama user belum menekan Putuskan
 *   (hemat baterai: tidak lagi mencoba tiap beberapa detik).
 * - Percobaan dihitung sejak terakhir kali berhasil terhubung;
 *   berhasil terhubung mereset hitungan ke nol.
 */
object AutoReconnect {
    const val AMBANG_TAHAN_PANJANG = 10
    const val JEDA_TAHAN_PANJANG_DETIK = 60L
    const val JEDA_MAKS_DETIK = 30L

    /** Jeda sebelum percobaan ke-[percobaanKe] (1-based). */
    fun jedaDetik(percobaanKe: Int): Long {
        if (percobaanKe >= AMBANG_TAHAN_PANJANG) return JEDA_TAHAN_PANJANG_DETIK
        val n = percobaanKe.coerceAtLeast(1)
        return minOf(JEDA_MAKS_DETIK, 2L shl minOf(n - 1, 4))
    }

    /** True bila sudah waktunya tahan panjang (hemat baterai). */
    fun tahanPanjang(percobaanKe: Int): Boolean =
        percobaanKe >= AMBANG_TAHAN_PANJANG

    /** Subjudul Beranda saat menunggu percobaan berikutnya. */
    fun pesanPercobaan(percobaanKe: Int, alasan: String): String {
        val dasar = "Menyambung ulang (percobaan $percobaanKe)"
        return if (alasan.isBlank()) dasar else "$dasar — $alasan"
    }
}

/** Saklar sambung ulang otomatis; ON bawaan, berlaku koneksi berikutnya. */
object AutoReconnectPref {
    private const val PREFS = "warpku_pref"
    private const val KEY = "sambung_ulang_otomatis"

    fun muat(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY, true)

    fun simpan(context: Context, aktif: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY, aktif).apply()
    }
}
