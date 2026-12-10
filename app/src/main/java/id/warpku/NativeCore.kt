package id.warpku

/** Jembatan JNI ke data plane Rust (boringtun). */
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

    external fun stop()

    /** [tx_bytes, rx_bytes, umur_handshake_detik (-1 bila belum), running 0/1] */
    external fun stats(): LongArray?
}
