package id.warpku

import android.content.Context

/**
 * Split tunneling per-app (Android VpnService.Builder).
 *
 * Dua mode, tidak pernah dicampur dalam satu koneksi — Android
 * menolak addAllowedApplication dan addDisallowedApplication dipakai
 * bersamaan pada satu Builder:
 * - KECUALIKAN: semua lewat VPN kecuali paket yang dipilih
 *   (addDisallowedApplication per paket).
 * - HANYA: hanya paket yang dipilih lewat VPN, sisanya langsung
 *   (addAllowedApplication per paket).
 * MATI (bawaan): semua lewat VPN, perilaku sama seperti sebelum
 * fitur ini ada. Mode HANYA tanpa paket terpilih juga jatuh ke MATI
 * agar tunnel tidak jadi tanpa aplikasi sama sekali.
 *
 * WarpKu sendiri selalu di luar tunnel: pada mode KECUALIKAN/MATI
 * lewat addDisallowedApplication, pada mode HANYA karena paketnya
 * tidak masuk daftar allowed — jadi API WARP dan cek update tetap
 * lewat jaringan asli.
 */
enum class ModeSplit(val label: String, val nilai: String, val keterangan: String) {
    MATI(
        "Mati", "mati",
        "Semua aplikasi lewat VPN."
    ),
    KECUALIKAN(
        "Kecualikan", "kecualikan",
        "Semua lewat VPN, kecuali aplikasi yang dipilih."
    ),
    HANYA(
        "Hanya yang dipilih", "hanya",
        "Hanya aplikasi yang dipilih lewat VPN, sisanya langsung."
    ),
}

data class KonfigSplit(val mode: ModeSplit, val paket: Set<String> = emptySet())

object SplitTunnel {
    /** Daftar paket yang benar-benar diterapkan ke Builder. */
    fun daftarEfektif(konfig: KonfigSplit): Set<String> =
        if (konfig.mode == ModeSplit.MATI || konfig.paket.isEmpty()) emptySet()
        else konfig.paket

    /** True bila koneksi memakai daftar allowed (mode HANYA). */
    fun pakaiAllowed(konfig: KonfigSplit): Boolean =
        konfig.mode == ModeSplit.HANYA && konfig.paket.isNotEmpty()

    /** True bila koneksi memakai daftar disallowed (mode KECUALIKAN). */
    fun pakaiDisallowed(konfig: KonfigSplit): Boolean =
        konfig.mode == ModeSplit.KECUALIKAN && konfig.paket.isNotEmpty()

    fun ringkasan(konfig: KonfigSplit): String = when {
        konfig.mode == ModeSplit.MATI -> "Mati — semua lewat VPN"
        konfig.paket.isEmpty() -> "Mati — belum ada aplikasi dipilih"
        konfig.mode == ModeSplit.KECUALIKAN ->
            "${konfig.paket.size} aplikasi dikecualikan"
        else -> "${konfig.paket.size} aplikasi lewat VPN"
    }
}

/** Pilihan split tunneling tersimpan lokal; berlaku koneksi berikutnya. */
object SplitTunnelPref {
    private const val PREFS = "warpku_pref"
    private const val KEY_MODE = "mode_split"
    private const val KEY_PAKET = "paket_split"

    fun muat(context: Context): KonfigSplit {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = ModeSplit.values()
            .firstOrNull { it.nilai == prefs.getString(KEY_MODE, ModeSplit.MATI.nilai) }
            ?: ModeSplit.MATI
        val paket = prefs.getStringSet(KEY_PAKET, emptySet())?.toSet() ?: emptySet()
        return KonfigSplit(mode, paket)
    }

    fun simpan(context: Context, konfig: KonfigSplit) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, konfig.mode.nilai)
            .putStringSet(KEY_PAKET, konfig.paket)
            .apply()
    }
}
