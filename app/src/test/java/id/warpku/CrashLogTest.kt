package id.warpku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLogTest {

    @Test
    fun formatMemuatStackTraceDanLogTerakhir() {
        val isi = CrashLog.format(
            waktu = "2026-12-11 02:58:00",
            versiAplikasi = "0.2.1 (4)",
            perangkat = "Infinix HOT 60 Pro",
            versiAndroid = "Android 15 (API 35)",
            namaThread = "warpku-transport",
            throwable = IllegalStateException("contoh gagal"),
            logTerakhir = listOf("[02:57:59] Terhubung (MASQUE, port 443)"),
        )
        assertTrue(isi.contains("Waktu: 2026-12-11 02:58:00"))
        assertTrue(isi.contains("Penyebab: java.lang.IllegalStateException: contoh gagal"))
        assertTrue(isi.contains("Versi aplikasi: 0.2.1 (4)"))
        assertTrue(isi.contains("Thread: warpku-transport"))
        assertTrue(isi.contains("at id.warpku.CrashLogTest"))
        assertTrue(isi.contains("[02:57:59] Terhubung (MASQUE, port 443)"))
    }

    @Test
    fun formatTidakMemuatDataSensitif() {
        // Formatter hanya menerima field yang aman; tidak ada jalur masuk
        // untuk identitas, token, kunci, atau alamat tunnel.
        val isi = CrashLog.format(
            waktu = "2026-12-11 02:58:00",
            versiAplikasi = "0.2.1 (4)",
            perangkat = "Infinix HOT 60 Pro",
            versiAndroid = "Android 15 (API 35)",
            namaThread = "main",
            throwable = RuntimeException("uji"),
            logTerakhir = emptyList(),
        )
        assertFalse(isi.contains("token", ignoreCase = true))
        assertFalse(isi.contains("private", ignoreCase = true))
        assertFalse(isi.contains("172.16.0.2"))
        assertTrue(isi.contains("(kosong)"))
    }

    @Test
    fun logTerakhirDibatasiLimaPuluhBaris() {
        val banyak = (1..80).map { "baris-$it" }
        val isi = CrashLog.format(
            waktu = "2026-12-11 02:58:00",
            versiAplikasi = "0.2.1 (4)",
            perangkat = "Infinix HOT 60 Pro",
            versiAndroid = "Android 15 (API 35)",
            namaThread = "main",
            throwable = RuntimeException("uji"),
            logTerakhir = banyak,
        )
        assertFalse(isi.contains("baris-30\n"))
        assertTrue(isi.contains("baris-31"))
        assertTrue(isi.contains("baris-80"))
        assertEquals(50, isi.lineSequence().count { it.startsWith("baris-") })
    }

    @Test
    fun interruptTransportTidakDicatatSebagaiCrash() {
        assertFalse(CrashLog.bolehDicatat("warpku-transport", InterruptedException()))
        assertTrue(CrashLog.bolehDicatat("main", InterruptedException()))
        assertTrue(CrashLog.bolehDicatat("warpku-transport", RuntimeException("uji")))
    }
}
