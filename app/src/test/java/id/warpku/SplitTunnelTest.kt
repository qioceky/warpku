package id.warpku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitTunnelTest {

    @Test
    fun bawaanMatiTidakMenerapkanDaftar() {
        val konfig = KonfigSplit(ModeSplit.MATI, setOf("com.contoh.app"))
        assertTrue(SplitTunnel.daftarEfektif(konfig).isEmpty())
        assertFalse(SplitTunnel.pakaiAllowed(konfig))
        assertFalse(SplitTunnel.pakaiDisallowed(konfig))
        assertEquals("Mati — semua lewat VPN", SplitTunnel.ringkasan(konfig))
    }

    @Test
    fun modeKecualikanMemakaiDisallowedBukanAllowed() {
        val konfig = KonfigSplit(ModeSplit.KECUALIKAN, setOf("com.a", "com.b"))
        assertEquals(setOf("com.a", "com.b"), SplitTunnel.daftarEfektif(konfig))
        assertTrue(SplitTunnel.pakaiDisallowed(konfig))
        assertFalse(SplitTunnel.pakaiAllowed(konfig))
        assertEquals("2 aplikasi dikecualikan", SplitTunnel.ringkasan(konfig))
    }

    @Test
    fun modeHanyaMemakaiAllowedBukanDisallowed() {
        val konfig = KonfigSplit(ModeSplit.HANYA, setOf("com.a"))
        assertEquals(setOf("com.a"), SplitTunnel.daftarEfektif(konfig))
        assertTrue(SplitTunnel.pakaiAllowed(konfig))
        assertFalse(SplitTunnel.pakaiDisallowed(konfig))
        assertEquals("1 aplikasi lewat VPN", SplitTunnel.ringkasan(konfig))
    }

    @Test
    fun modeHanyaTanpaPaketJatuhKeMati() {
        val konfig = KonfigSplit(ModeSplit.HANYA, emptySet())
        assertTrue(SplitTunnel.daftarEfektif(konfig).isEmpty())
        assertFalse(SplitTunnel.pakaiAllowed(konfig))
        assertFalse(SplitTunnel.pakaiDisallowed(konfig))
        assertEquals("Mati — belum ada aplikasi dipilih", SplitTunnel.ringkasan(konfig))
    }

    @Test
    fun keduaModeTidakPernahAktifBersamaan() {
        ModeSplit.values().forEach { mode ->
            val konfig = KonfigSplit(mode, setOf("com.a"))
            assertFalse(
                "mode $mode memakai allowed dan disallowed sekaligus",
                SplitTunnel.pakaiAllowed(konfig) && SplitTunnel.pakaiDisallowed(konfig)
            )
        }
    }
}
