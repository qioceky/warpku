package id.warpku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WarpResponseParserTest {

    private val fixture = """
        {
          "id": "device-123",
          "token": "token-rahasia",
          "account": {"account_type": "free", "license": "lisensi"},
          "config": {
            "client_id": "qrvM",
            "interface": {
              "addresses": {"v4": "172.16.0.2", "v6": "2606:4700:110:abcd::2"}
            },
            "peers": [
              {
                "public_key": "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
                "endpoint": {
                  "host": "engage.cloudflareclient.com:2408",
                  "v4": "162.159.192.1:2408",
                  "v6": "[2606:4700:d0::a29f:c001]:2408",
                  "ports": [2408, 500, 1701, 4500]
                }
              }
            ]
          }
        }
    """.trimIndent()

    @Test
    fun parseResponsRegistrasiLengkap() {
        val id = WarpResponseParser.parseRegistrasi(fixture, "priv", "pub")
        assertEquals("device-123", id.deviceId)
        assertEquals("token-rahasia", id.token)
        assertEquals("priv", id.privateKeyB64)
        assertEquals("pub", id.publicKeyB64)
        assertEquals("qrvM", id.clientIdB64)
        assertEquals("172.16.0.2", id.addressV4)
        assertEquals("2606:4700:110:abcd::2", id.addressV6)
        assertEquals("engage.cloudflareclient.com", id.endpointHost)
        assertEquals("162.159.192.1", id.endpointV4)
        assertEquals("2606:4700:d0::a29f:c001", id.endpointV6)
        assertEquals(listOf(2408, 500, 1701, 4500), id.ports)
        assertEquals("free", id.accountType)
    }

    @Test
    fun portKosongMemakaiBawaan() {
        val tanpaPort = fixture.replace("\"ports\": [2408, 500, 1701, 4500]", "\"ports\": []")
        val id = WarpResponseParser.parseRegistrasi(tanpaPort, "priv", "pub")
        assertEquals(WarpResponseParser.PORT_BAWAAN, id.ports)
    }

    @Test
    fun responsTanpaConfigDitolak() {
        assertThrows(IllegalArgumentException::class.java) {
            WarpResponseParser.parseRegistrasi("""{"id":"x"}""", "priv", "pub")
        }
    }
}
