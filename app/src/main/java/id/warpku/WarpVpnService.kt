package id.warpku

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.concurrent.thread

/**
 * VpnService WarpKu.
 *
 * Prinsip "jangan sampai putus":
 * - TUN dibangun sekali; handover Wi-Fi <-> data tidak membongkar TUN,
 *   hanya transport (soket UDP + handshake) yang dimulai ulang, sehingga
 *   sesi TCP yang berjalan tidak ikut mati.
 * - Handshake gagal: coba port berikutnya (2408/500/1701/4500).
 * - Gagal beruntun satu putaran penuh: status "Menahan rute", TUN tetap
 *   terpasang (trafik di-pause, tidak bocor), retry dengan backoff.
 * - Resolusi endpoint selalu lewat jaringan asli, jadi tunnel yang mati
 *   tidak bisa memblokir pemulihannya sendiri.
 */
class WarpVpnService : VpnService() {

    companion object {
        const val ACTION_MULAI = "id.warpku.MULAI"
        const val ACTION_HENTIKAN = "id.warpku.HENTIKAN"
        private const val CHANNEL_ID = "warpku_tunnel"
        private const val NOTIF_ID = 1
        private const val HANDSHAKE_TIMEOUT_MS = 10_000L
        private const val HANDSHAKE_BASI_DETIK = 180L
    }

    @Volatile private var berjalan = false
    @Volatile private var jaringanBerubah = false
    private var tun: ParcelFileDescriptor? = null
    private var udpSocket: DatagramSocket? = null
    private var udpPfd: ParcelFileDescriptor? = null
    private var pekerja: Thread? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var jaringanAktif: Network? = null
    private var tunAlamatV4: String = ""
    private var tunAlamatV6: String = ""

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HENTIKAN -> {
                hentikanSemua()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> mulai()
        }
        return START_STICKY
    }

    override fun onRevoke() {
        VpnState.log("Izin VPN dicabut sistem")
        hentikanSemua()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        hentikanSemua()
        super.onDestroy()
    }

    private fun mulai() {
        if (berjalan) return
        val identity = WarpIdentityStore.muat(this)
        if (identity == null) {
            VpnState.status = StatusTunnel.GAGAL
            VpnState.pesan = "Identitas WARP belum ada. Daftar dulu di Atur."
            VpnState.log("Gagal mulai: identitas belum ada")
            stopSelf()
            return
        }
        mulaiForeground()
        if (!bangunTun(identity)) {
            VpnState.status = StatusTunnel.GAGAL
            VpnState.pesan = "Gagal membangun antarmuka TUN."
            VpnState.log("Gagal membangun TUN")
            stopSelf()
            return
        }
        berjalan = true
        VpnState.resetStatistik()
        VpnState.status = StatusTunnel.MENYAMBUNG
        VpnState.pesan = ""
        daftarkanCallbackJaringan()
        pekerja = thread(name = "warpku-transport") { loopTransport(identity) }
    }

    private fun bangunTun(identity: WarpIdentity): Boolean {
        if (tun != null) return true
        val konfigDns = DnsPref.muat(this)
        val builder = Builder()
            .setSession("WarpKu")
            .setMtu(1280)
        for (dns in DnsUtil.dnsV4(konfigDns)) builder.addDnsServer(dns)
        val v4 = identity.addressV4.substringBefore("/")
        if (v4.isNotBlank()) {
            builder.addAddress(v4, 32)
            builder.addRoute("0.0.0.0", 0)
        }
        val v6 = identity.addressV6.substringBefore("/")
        if (v6.isNotBlank()) {
            runCatching {
                builder.addAddress(v6, 128)
                builder.addRoute("::", 0)
                DnsUtil.dnsV6(konfigDns)?.let { builder.addDnsServer(it) }
            }
        }
        // Split tunneling per-app (lihat SplitTunnel.kt): satu mode saja
        // per koneksi — Android menolak allowed dan disallowed dicampur.
        // WarpKu sendiri selalu di luar tunnel: pada mode KECUALIKAN/MATI
        // lewat addDisallowedApplication, pada mode HANYA karena paketnya
        // tidak masuk daftar allowed — jadi API WARP dan cek update
        // tetap lewat jaringan asli.
        val split = SplitTunnelPref.muat(this)
        if (SplitTunnel.pakaiAllowed(split)) {
            var diterapkan = 0
            for (paket in SplitTunnel.daftarEfektif(split)) {
                if (runCatching { builder.addAllowedApplication(paket) }.isSuccess) {
                    diterapkan++
                }
            }
            VpnState.log(
                "Split tunneling: $diterapkan aplikasi lewat VPN, sisanya langsung"
            )
        } else {
            runCatching { builder.addDisallowedApplication(packageName) }
            if (SplitTunnel.pakaiDisallowed(split)) {
                var diterapkan = 0
                for (paket in SplitTunnel.daftarEfektif(split)) {
                    if (runCatching { builder.addDisallowedApplication(paket) }.isSuccess) {
                        diterapkan++
                    }
                }
                VpnState.log("Split tunneling: $diterapkan aplikasi dikecualikan dari VPN")
            }
        }
        tun = builder.establish()
        if (tun != null) {
            VpnState.log("DNS tunnel: ${DnsUtil.ringkasan(konfigDns)}")
            tunAlamatV4 = v4
            tunAlamatV6 = v6
            VpnState.log("TUN terpasang (MTU 1280)")
        }
        return tun != null
    }

    private fun daftarkanCallbackJaringan() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        jaringanAktif = WarpApi.jaringanAsli(this)
        setUnderlyingNetworks(jaringanAktif?.let { arrayOf(it) })
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (network != jaringanAktif) {
                    jaringanAktif = network
                    setUnderlyingNetworks(arrayOf(network))
                    if (berjalan) {
                        VpnState.log("Jaringan asli berubah, menyambung ulang transport")
                        jaringanBerubah = true
                    }
                }
            }

            override fun onLost(network: Network) {
                if (network == jaringanAktif) {
                    jaringanAktif = WarpApi.jaringanAsli(this@WarpVpnService)
                    setUnderlyingNetworks(jaringanAktif?.let { arrayOf(it) })
                    if (berjalan) jaringanBerubah = true
                }
            }
        }
        callback = cb
        runCatching { cm.registerNetworkCallback(request, cb) }
    }

    /** Resolusi endpoint lewat jaringan asli; utamakan IPv4. */
    private fun resolusiEndpoint(identity: WarpIdentity): InetAddress? {
        val network = jaringanAktif ?: WarpApi.jaringanAsli(this)
        val hasil = runCatching {
            if (network != null) network.getAllByName(identity.endpointHost).toList()
            else InetAddress.getAllByName(identity.endpointHost).toList()
        }.getOrDefault(emptyList())
        hasil.firstOrNull { it is Inet4Address }?.let { return it }
        hasil.firstOrNull { it is Inet6Address }?.let { return it }
        // Cadangan: alamat endpoint dari respons registrasi.
        if (identity.endpointV4.isNotBlank()) {
            runCatching { InetAddress.getByName(identity.endpointV4) }.getOrNull()
                ?.let { return it }
        }
        if (identity.endpointV6.isNotBlank()) {
            runCatching { InetAddress.getByName(identity.endpointV6) }.getOrNull()
                ?.let { return it }
        }
        return null
    }

    /** Buat soket UDP ter-protect dan terhubung ke endpoint. */
    private fun buatSoketUdp(alamat: InetAddress, port: Int): ParcelFileDescriptor? {
        val socket = runCatching { DatagramSocket() }.getOrNull() ?: return null
        // Wajib: tanpa protect, paket UDP ikut masuk tunnel sendiri.
        if (!protect(socket)) {
            socket.close()
            return null
        }
        val terhubung = runCatching {
            socket.connect(InetSocketAddress(alamat, port))
            true
        }.getOrDefault(false)
        if (!terhubung) {
            socket.close()
            return null
        }
        val pfd = runCatching { ParcelFileDescriptor.fromDatagramSocket(socket) }.getOrNull()
        if (pfd == null) {
            socket.close()
            return null
        }
        udpSocket = socket
        udpPfd = pfd
        return pfd
    }

    private fun tutupSoketUdp() {
        udpPfd?.let { runCatching { it.close() } }
        udpPfd = null
        udpSocket?.let { runCatching { it.close() } }
        udpSocket = null
    }

    private enum class HasilCoba { TERHUBUNG_LALU_PUTUS, GAGAL, BERHENTI }

    private fun loopTransport(identityAwal: WarpIdentity) {
        var identity = identityAwal
        val mode = TransportPref.muat(this)
        val autoUlang = AutoReconnectPref.muat(this)
        val urutan = when (mode) {
            ModeTransport.WIREGUARD -> listOf(false)
            ModeTransport.MASQUE -> listOf(true)
            ModeTransport.OTOMATIS -> listOf(false, true)
        }
        // Gagal berturut-turut sejak terakhir terhubung: putaran gagal
        // maupun putus sesudah terhubung sama-sama menaikkan hitungan,
        // supaya backoff tumbuh (2, 4, 8, 16, 30 detik) dan setelah 10
        // kali masuk tahan panjang 60 detik. Berhasil terhubung mereset.
        var gagalBeruntun = 0
        var pernahTerhubung = false
        while (berjalan) {
            var adaYangTerhubung = false
            for (masque in urutan) {
                if (!berjalan) break
                VpnState.status = when {
                    gagalBeruntun >= AutoReconnect.AMBANG_TAHAN_PANJANG ->
                        StatusTunnel.MENAHAN_RUTE
                    gagalBeruntun > 0 && pernahTerhubung ->
                        StatusTunnel.MENYAMBUNG_ULANG
                    gagalBeruntun > 0 -> StatusTunnel.MENAHAN_RUTE
                    else -> StatusTunnel.MENYAMBUNG
                }
                if (gagalBeruntun > 0) {
                    VpnState.percobaanUlang = gagalBeruntun
                    VpnState.pesan = AutoReconnect.pesanPercobaan(
                        gagalBeruntun, VpnState.alasanPutus
                    )
                }
                // Enrollment mode transport ke server (identitas sama).
                val sebelum = identity
                identity = runCatching {
                    WarpApi.pastikanEnroll(this, identity, masque)
                }.onFailure { e ->
                    VpnState.log(
                        "Enrollment ${if (masque) "MASQUE" else "WireGuard"} gagal: ${e.message}"
                    )
                }.getOrDefault(identity)
                if (identity != sebelum) {
                    WarpIdentityStore.simpan(this, identity)
                    VpnState.log(
                        "Terdaftar mode ${if (masque) "MASQUE" else "WireGuard"} di Cloudflare"
                    )
                }
                if (identity.enrolledType != if (masque) "masque" else "wireguard") {
                    continue
                }
                val hasil = if (masque) {
                    cobaMasque(identity)
                } else {
                    cobaWireGuardSemuaPort(identity)
                }
                when (hasil) {
                    HasilCoba.TERHUBUNG_LALU_PUTUS -> {
                        adaYangTerhubung = true
                        pernahTerhubung = true
                        gagalBeruntun++
                        VpnState.percobaanUlang = gagalBeruntun
                    }
                    HasilCoba.BERHENTI -> return
                    HasilCoba.GAGAL -> Unit
                }
                runCatching { NativeCore.stop() }
                tutupSoketUdp()
                if (adaYangTerhubung) break
                if (!berjalan) break
                if (jaringanBerubah) break
            }
            // Jaringan berubah saat percobaan berjalan: sambung ulang
            // langsung, jangan tunggu backoff penuh.
            val jaringanBaruSajaBerubah = jaringanBerubah
            jaringanBerubah = false
            if (!berjalan) break
            if (jaringanBaruSajaBerubah) {
                // Perubahan jaringan bukan "putus": sambung ulang
                // langsung meski saklar mati, tanpa tunggu backoff.
                VpnState.log("Jaringan berubah, menyambung ulang langsung")
            } else if (!autoUlang) {
                // Saklar mati: perilaku lama — putus berarti Terputus,
                // user menekan Hubungkan lagi bila mau.
                val alasan = if (adaYangTerhubung) {
                    "Koneksi putus (${VpnState.alasanPutus}). " +
                        "Sambung ulang otomatis mati di Atur."
                } else {
                    "Semua transport gagal. " +
                        "Sambung ulang otomatis mati di Atur."
                }
                berhentiKeTerputus(alasan)
                return
            } else {
                if (!adaYangTerhubung) {
                    gagalBeruntun++
                    VpnState.percobaanUlang = gagalBeruntun
                }
                val tahanPanjang =
                    AutoReconnect.tahanPanjang(gagalBeruntun)
                VpnState.status = if (tahanPanjang) {
                    StatusTunnel.MENAHAN_RUTE
                } else if (pernahTerhubung) {
                    StatusTunnel.MENYAMBUNG_ULANG
                } else {
                    StatusTunnel.MENAHAN_RUTE
                }
                VpnState.pesan = AutoReconnect.pesanPercobaan(
                    gagalBeruntun, VpnState.alasanPutus
                )
                if (tahanPanjang) {
                    VpnState.log(
                        "Menahan rute — $gagalBeruntun kali gagal " +
                            "berturut-turut, mencoba lagi dalam " +
                            "${AutoReconnect.JEDA_TAHAN_PANJANG_DETIK} detik"
                    )
                } else {
                    VpnState.log("Semua transport gagal, menahan rute dan mencoba lagi")
                }
                if (!tidurBackoff(gagalBeruntun)) break
            }
        }
        runCatching { NativeCore.stop() }
        tutupSoketUdp()
    }

    /** Berhenti ke Terputus (saklar sambung ulang mati): TUN ditutup bersih. */
    private fun berhentiKeTerputus(alasan: String) {
        hentikanSemua()
        VpnState.pesan = alasan
        VpnState.log(alasan)
        stopSelf()
    }

    private fun cobaWireGuardSemuaPort(identity: WarpIdentity): HasilCoba {
        val ports = identity.ports.ifEmpty { WarpResponseParser.PORT_BAWAAN }
        for (port in ports) {
            if (!berjalan) return HasilCoba.BERHENTI
            if (jaringanBerubah) return HasilCoba.GAGAL
            val alamat = resolusiEndpoint(identity)
            if (alamat == null) {
                VpnState.log("Resolusi ${identity.endpointHost} gagal")
                return HasilCoba.GAGAL
            }
            VpnState.transportAktif = "WireGuard"
            VpnState.endpointAktif = identity.endpointHost
            VpnState.portAktif = port
            val pfd = buatSoketUdp(alamat, port)
            val tunFd = tun?.fd
            if (pfd == null || tunFd == null) {
                VpnState.log("Gagal membuat soket UDP ke port $port")
                tutupSoketUdp()
                continue
            }
            VpnState.log("Handshake WireGuard ke ${identity.endpointHost}:$port")
            val mulai = NativeCore.start(
                tunFd = tunFd,
                udpFd = pfd.fd,
                privateKey = identity.privateKeyBytes(),
                peerPublicKey = identity.peerPublicKeyBytes(),
                reserved = identity.reservedBytes(),
            )
            if (!mulai) {
                VpnState.log("Data plane WireGuard gagal dimulai")
                tutupSoketUdp()
                continue
            }
            if (tungguHandshake()) {
                VpnState.status = StatusTunnel.TERHUBUNG
                VpnState.pesan = ""
                VpnState.percobaanUlang = 0
                VpnState.alasanPutus = ""
                VpnState.terhubungSejakMs = System.currentTimeMillis()
                VpnState.log("Terhubung (WireGuard, port $port)")
                val alasan = pantauKoneksi(masque = false)
                if (!berjalan) return HasilCoba.BERHENTI
                if (alasan != null) VpnState.alasanPutus = alasan
                VpnState.log(
                    "Koneksi terputus" +
                        (alasan?.let { " ($it)" } ?: "") +
                        ", menyambung ulang tanpa membongkar TUN"
                )
                return HasilCoba.TERHUBUNG_LALU_PUTUS
            }
            if (!berjalan) return HasilCoba.BERHENTI
            VpnState.log("Handshake port $port tidak dijawab")
            runCatching { NativeCore.stop() }
            tutupSoketUdp()
        }
        return HasilCoba.GAGAL
    }

    private fun cobaMasque(identity: WarpIdentity): HasilCoba {
        if (!identity.masqueSiap) {
            VpnState.log("Material MASQUE belum ada, enrollment belum berhasil")
            return HasilCoba.GAGAL
        }
        // Alamat tunnel MASQUE bisa berbeda dari WireGuard; bila beda
        // dari TUN yang terpasang, TUN dibangun ulang sekali di sini.
        val alamatV4 = identity.masqueAddressV4.ifBlank { identity.addressV4 }
        val alamatV6 = identity.masqueAddressV6.ifBlank { identity.addressV6 }
        if (alamatV4.substringBefore("/") != tunAlamatV4 ||
            alamatV6.substringBefore("/") != tunAlamatV6
        ) {
            VpnState.log("Alamat tunnel MASQUE berbeda, membangun ulang TUN")
            tun?.let { runCatching { it.close() } }
            tun = null
            if (!bangunTun(identity.copy(addressV4 = alamatV4, addressV6 = alamatV6))) {
                VpnState.log("Gagal membangun ulang TUN untuk MASQUE")
                return HasilCoba.GAGAL
            }
        }
        val endpointIp = identity.masqueEndpointV4.ifBlank { "162.159.198.1" }
        val alamat = runCatching { InetAddress.getByName(endpointIp) }.getOrNull()
            ?: return HasilCoba.GAGAL
        VpnState.transportAktif = "MASQUE"
        VpnState.endpointAktif = "consumer-masque.cloudflareclient.com"
        VpnState.portAktif = 443
        val pfd = buatSoketUdp(alamat, 443)
        val tunFd = tun?.fd
        if (pfd == null || tunFd == null) {
            VpnState.log("Gagal membuat soket UDP MASQUE")
            tutupSoketUdp()
            return HasilCoba.GAGAL
        }
        VpnState.log("Menyambung MASQUE (HTTP/3 CONNECT-IP) ke $endpointIp:443")
        val mulai = NativeCore.startMasque(
            tunFd = tunFd,
            udpFd = pfd.fd,
            ecScalar = identity.masqueScalarBytes(),
            ecPubPoint = identity.masquePubPointBytes(),
            pinnedSpkiDer = identity.masquePinnedSpkiDer(),
            sni = "consumer-masque.cloudflareclient.com",
        )
        if (!mulai) {
            VpnState.log("Data plane MASQUE gagal dimulai")
            tutupSoketUdp()
            return HasilCoba.GAGAL
        }
        if (tungguHandshake()) {
            VpnState.status = StatusTunnel.TERHUBUNG
            VpnState.pesan = ""
            VpnState.percobaanUlang = 0
            VpnState.alasanPutus = ""
            VpnState.terhubungSejakMs = System.currentTimeMillis()
            VpnState.log("Terhubung (MASQUE, port 443)")
            val alasan = pantauKoneksi(masque = true)
            if (!berjalan) return HasilCoba.BERHENTI
            if (alasan != null) VpnState.alasanPutus = alasan
            VpnState.log(
                "Koneksi MASQUE terputus" +
                    (alasan?.let { " ($it)" } ?: "") +
                    ", menyambung ulang tanpa membongkar TUN"
            )
            return HasilCoba.TERHUBUNG_LALU_PUTUS
        }
        if (!berjalan) return HasilCoba.BERHENTI
        VpnState.log("MASQUE tidak terhubung (handshake/CONNECT tidak dijawab)")
        return HasilCoba.GAGAL
    }

    /** Tunggu handshake pertama; false bila timeout / dihentikan / jaringan berubah. */
    private fun tungguHandshake(): Boolean {
        val mulaiMs = System.currentTimeMillis()
        val batas = mulaiMs + HANDSHAKE_TIMEOUT_MS
        while (berjalan && !jaringanBerubah && System.currentTimeMillis() < batas) {
            val stats = NativeCore.stats()
            if (stats != null && stats.size >= 4) {
                perbaruiStatistik(stats)
                if (stats[2] >= 0) return true
                if (stats[3] == 0L && System.currentTimeMillis() - mulaiMs > 2_000) return false
            }
            if (!tidurAman(200)) return false
        }
        return false
    }

    /**
     * Selama terhubung: perbarui statistik, deteksi putus / handover.
     * Mengembalikan alasan putusnya, atau null bila dihentikan bersih
     * (Putuskan) — alasan ini ditampilkan sebagai
     * "Menyambung ulang (percobaan N) — <alasan>".
     */
    private fun pantauKoneksi(masque: Boolean): String? {
        while (berjalan && !jaringanBerubah) {
            val stats = NativeCore.stats()
            if (stats == null || stats.size < 4 || stats[3] == 0L) {
                VpnState.log("Data plane berhenti")
                return "data plane berhenti"
            }
            perbaruiStatistik(stats)
            // Umur handshake WireGuard basi = peer hilang. Untuk MASQUE
            // angka ini umur koneksi, bukan tanda basi.
            if (!masque && stats[2] > HANDSHAKE_BASI_DETIK) {
                VpnState.log("Handshake basi (${stats[2]} detik), menyambung ulang")
                return "handshake basi (${stats[2]} detik)"
            }
            if (!tidurAman(1000)) return null
        }
        if (!berjalan) return null
        return "jaringan berubah"
    }

    /**
     * Tidur yang memperlakukan interrupt sebagai sinyal berhenti normal.
     * hentikanSemua() meng-interrupt thread transport saat Putuskan;
     * tanpa penjagaan ini InterruptedException lolos jadi crash
     * (terbukti di log crash v0.2.1). false = berhenti sekarang.
     */
    private fun tidurAman(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (e: InterruptedException) {
        false
    }

    private fun perbaruiStatistik(stats: LongArray) {
        VpnState.txBytes = stats[0]
        VpnState.rxBytes = stats[1]
        VpnState.handshakeAgeDetik = stats[2]
    }

    /**
     * Tunggu jeda backoff sebelum percobaan ke-[percobaanKe] (1-based).
     * Jeda mengikuti AutoReconnect (2, 4, 8, 16, 30 detik; 60 detik
     * setelah 10 kali gagal). Bila jaringan kembali saat menunggu,
     * langsung lanjut — jangan tunggu sisa backoff.
     */
    private fun tidurBackoff(percobaanKe: Int): Boolean {
        val detik = AutoReconnect.jedaDetik(percobaanKe)
        var sisa = detik * 1000
        while (sisa > 0 && berjalan && !jaringanBerubah) {
            if (!tidurAman(minOf(250L, sisa))) break
            sisa -= 250
        }
        if (jaringanBerubah && berjalan) {
            VpnState.log("Jaringan kembali, mempercepat percobaan berikutnya")
        }
        jaringanBerubah = false
        return berjalan
    }

    private fun hentikanSemua() {
        if (!berjalan && tun == null) return
        berjalan = false
        jaringanBerubah = false
        runCatching { NativeCore.stop() }
        tutupSoketUdp()
        callback?.let { cb ->
            runCatching {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
            }
        }
        callback = null
        pekerja?.interrupt()
        pekerja = null
        tun?.let { runCatching { it.close() } }
        tun = null
        VpnState.status = StatusTunnel.TERPUTUS
        VpnState.pesan = ""
        VpnState.resetStatistik()
        VpnState.log("Tunnel dihentikan")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun mulaiForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Tunnel WarpKu",
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        val bukaApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        // Aksi Putuskan: PendingIntent ke service yang sama (ACTION_HENTIKAN),
        // jalur berhenti yang sama seperti tombol Putuskan di Beranda.
        val putuskan = PendingIntent.getService(
            this,
            1,
            Intent(this, WarpVpnService::class.java)
                .setAction(ACTION_HENTIKAN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("WarpKu")
            .setContentText("Tunnel WARP aktif")
            .setSmallIcon(R.drawable.ic_stat_warpku)
            .setContentIntent(bukaApp)
            .addAction(
                Notification.Action.Builder(null, "Putuskan", putuskan).build()
            )
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }
}
