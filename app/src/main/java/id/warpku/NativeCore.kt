package id.warpku

/** Jembatan JNI ke data plane Rust (boringtun + quiche). */
object NativeCore {
    init {
        System.loadLibrary("warpku_core")
    }

    /** Turunkan kunci publik X25519 dari kunci privat 32 byte. */
    external fun derivePublicKey(privateKey: ByteArray): ByteArray?

    /**
     * Mulai pompa TUN<->UDP. Kedua fd di-dup di sisi Rust; pemanggil tetap
     * pemilik fd aslinya. Soket UDP harus sudah di-protect() dan
     * di-connect() ke endpoint sebelum dipanggil.
     */
    external fun start(
        tunFd: Int,
        udpFd: Int,
        privateKey: ByteArray,
        peerPublicKey: ByteArray,
        reserved: ByteArray,
    ): Boolean

    /**
     * Mulai transport MASQUE (QUIC/HTTP3 CONNECT-IP). Soket UDP harus
     * sudah di-protect() dan di-connect() ke endpoint:443.
     */
    external fun startMasque(
        tunFd: Int,
        udpFd: Int,
        ecScalar: ByteArray,
        ecPubPoint: ByteArray,
        pinnedSpkiDer: ByteArray,
        sni: String,
    ): Boolean

    external fun stop()

    /** [tx_bytes, rx_bytes, umur_handshake_detik (-1 bila belum), running 0/1] */
    external fun stats(): LongArray?
}
