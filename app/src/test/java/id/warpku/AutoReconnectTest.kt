package id.warpku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoReconnectTest {

    @Test
    fun jedaTumbuhEksponensialLaluMentok30Detik() {
        assertEquals(2L, AutoReconnect.jedaDetik(1))
        assertEquals(4L, AutoReconnect.jedaDetik(2))
        assertEquals(8L, AutoReconnect.jedaDetik(3))
        assertEquals(16L, AutoReconnect.jedaDetik(4))
        assertEquals(30L, AutoReconnect.jedaDetik(5))
        assertEquals(30L, AutoReconnect.jedaDetik(9))
    }

    @Test
    fun sepuluhKaliGagalMasukTahanPanjang60Detik() {
        assertFalse(AutoReconnect.tahanPanjang(9))
        assertTrue(AutoReconnect.tahanPanjang(10))
        assertTrue(AutoReconnect.tahanPanjang(25))
        assertEquals(60L, AutoReconnect.jedaDetik(10))
        assertEquals(60L, AutoReconnect.jedaDetik(25))
    }

    @Test
    fun pesanPercobaanMemuatNomorDanAlasan() {
        assertEquals(
            "Menyambung ulang (percobaan 3) — data plane berhenti",
            AutoReconnect.pesanPercobaan(3, "data plane berhenti")
        )
        assertEquals(
            "Menyambung ulang (percobaan 1)",
            AutoReconnect.pesanPercobaan(1, "")
        )
    }
}
