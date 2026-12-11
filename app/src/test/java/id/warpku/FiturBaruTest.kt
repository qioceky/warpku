package id.warpku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiturBaruTest {

    @Test
    fun dnsBawaanDanMalware() {
        assertEquals(
            listOf("1.1.1.1", "1.0.0.1"),
            DnsUtil.dnsV4(KonfigDns(PilihanDns.BAWAN))
        )
        assertEquals(
            listOf("1.1.1.2", "1.0.0.2"),
            DnsUtil.dnsV4(KonfigDns(PilihanDns.MALWARE))
        )
        assertEquals("2606:4700:4700::1112", DnsUtil.dnsV6(KonfigDns(PilihanDns.MALWARE)))
    }

    @Test
    fun dnsKustomValidDanTidakValid() {
        assertTrue(DnsUtil.ipv4Valid("8.8.8.8"))
        assertFalse(DnsUtil.ipv4Valid("999.1.1.1"))
        assertFalse(DnsUtil.ipv4Valid("1.1.1"))
        assertFalse(DnsUtil.ipv4Valid("bukan-ip"))
        assertEquals(
            listOf("8.8.8.8", "8.8.4.4"),
            DnsUtil.dnsV4(KonfigDns(PilihanDns.KUSTOM, "8.8.8.8", "8.8.4.4"))
        )
        // Kustom tidak valid -> jatuh ke bawaan, jangan sampai tunnel tanpa DNS.
        assertEquals(
            listOf("1.1.1.1", "1.0.0.1"),
            DnsUtil.dnsV4(KonfigDns(PilihanDns.KUSTOM, "salah", ""))
        )
        assertEquals(null, DnsUtil.dnsV6(KonfigDns(PilihanDns.KUSTOM, "8.8.8.8", "")))
    }

    @Test
    fun statistikAgregasiDanBatas30Hari() {
        var peta = emptyMap<String, Pair<Long, Long>>()
        peta = StatistikHarian.tambah(peta, "2026-12-11", 100, 50)
        peta = StatistikHarian.tambah(peta, "2026-12-11", 25, 25)
        assertEquals(125L to 75L, StatistikHarian.totalHari(peta, "2026-12-11"))
        // 40 hari berbeda -> hanya 30 terbaru yang disimpan.
        for (i in 1..40) {
            val tanggal = "2026-11-%02d".format(i.coerceAtMost(30))
            peta = StatistikHarian.tambah(peta, tanggal, 1, 1)
        }
        assertTrue(peta.size <= StatistikHarian.MAKS_HARI)
    }

    @Test
    fun statistik7Hari() {
        val peta = mapOf(
            "2026-12-05" to (100L to 10L), // 6 hari sebelum 11 Des: masuk
            "2026-12-04" to (999L to 999L), // 7 hari sebelum: keluar
            "2026-12-11" to (50L to 5L),
        )
        assertEquals(150L to 15L, StatistikHarian.total7Hari(peta, "2026-12-11"))
    }

    @Test
    fun sampelKecepatanDibatasi() {
        val sampel = SampelKecepatan(maks = 5)
        repeat(8) { sampel.tambah(1.0, 0.5) }
        assertEquals(5, sampel.daftar().size)
        assertEquals(1.0, sampel.maksNilai(), 0.001)
    }

    @Test
    fun bandingVersiUpdate() {
        assertTrue(UpdateChecker.lebihBaru("0.3.1", "v0.3.2"))
        assertTrue(UpdateChecker.lebihBaru("0.3.1", "0.4.0"))
        assertFalse(UpdateChecker.lebihBaru("0.3.2", "v0.3.2"))
        assertFalse(UpdateChecker.lebihBaru("0.3.2", "v0.3.1"))
        assertFalse(UpdateChecker.lebihBaru("0.3.2", ""))
    }
}
