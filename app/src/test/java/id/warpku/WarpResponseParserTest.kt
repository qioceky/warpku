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

    @Test
    fun parseResponsEnrollMasque() {
        val body = """
        {
          "id": "device-123",
          "key_type": "secp256r1",
          "tunnel_type": "masque",
          "config": {
            "client_id": "qrvM",
            "interface": {
              "addresses": {"v4": "172.16.0.2", "v6": "2606:4700:110:abcd::2"}
            },
            "peers": [
              {
                "public_key": "-----BEGIN PUBLIC KEY-----\nMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE\n-----END PUBLIC KEY-----",
                "endpoint": {
                  "host": "",
                  "v4": "162.159.198.1:0",
                  "v6": "[2606:4700:103::1]:0",
                  "ports": []
                }
              }
            ]
          }
        }
        """.trimIndent()
        val hasil = WarpResponseParser.parseEnroll(body)
        assertEquals("162.159.198.1", hasil.endpointV4)
        assertEquals("2606:4700:103::1", hasil.endpointV6)
        assertEquals("172.16.0.2", hasil.addressV4)
        assertEquals("qrvM", hasil.clientIdB64)
        assertEquals(true, hasil.peerPublicKey.contains("BEGIN PUBLIC KEY"))
        assertEquals(emptyList<Int>(), hasil.ports)
    }

    @Test
    fun identitasLamaTanpaFieldMasqueTetapTerbaca() {
        val lama = org.json.JSONObject(
            """{"deviceId":"d","token":"t","addressV4":"172.16.0.2"}"""
        )
        val id = WarpIdentity.fromJson(lama)
        assertEquals("wireguard", id.enrolledType)
        assertEquals(false, id.masqueSiap)
        assertEquals("172.16.0.2", id.addressV4)
    }
}
