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
        private const val HANDSHAKE_TIMEOUT_MS = 8_000L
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
        val builder = Builder()
            .setSession("WarpKu")
            .setMtu(1280)
            .addDnsServer("1.1.1.1")
            .addDnsServer("1.0.0.1")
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
                builder.addDnsServer("2606:4700:4700::1111")
            }
        }
        // Aplikasi sendiri tidak ikut tunnel: API WARP dan cek update
        // selalu lewat jaringan asli.
        runCatching { builder.addDisallowedApplication(packageName) }
        tun = builder.establish()
        if (tun != null) VpnState.log("TUN terpasang (MTU 1280)")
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

    private fun loopTransport(identity: WarpIdentity) {
        val ports = identity.ports.ifEmpty { WarpResponseParser.PORT_BAWAAN }
        var percobaan = 0
        var pernahTerhubung = false
        while (berjalan) {
            val port = ports[percobaan % ports.size]
            VpnState.status = when {
                percobaan >= ports.size -> StatusTunnel.MENAHAN_RUTE
                pernahTerhubung -> StatusTunnel.MENYAMBUNG_ULANG
                else -> StatusTunnel.MENYAMBUNG
            }
            val alamat = resolusiEndpoint(identity)
            if (alamat == null) {
                VpnState.log("Resolusi ${identity.endpointHost} gagal, coba lagi")
                if (!tidurBackoff(percobaan)) break
                percobaan++
                continue
            }
            VpnState.endpointAktif = identity.endpointHost
            VpnState.portAktif = port
            val pfd = buatSoketUdp(alamat, port)
            val tunFd = tun?.fd
            if (pfd == null || tunFd == null) {
                VpnState.log("Gagal membuat soket UDP ke port $port")
                tutupSoketUdp()
                if (!tidurBackoff(percobaan)) break
                percobaan++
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
                VpnState.log("Data plane gagal dimulai")
                tutupSoketUdp()
                if (!tidurBackoff(percobaan)) break
                percobaan++
                continue
            }
            if (tungguHandshake()) {
                pernahTerhubung = true
                percobaan = 0
                VpnState.status = StatusTunnel.TERHUBUNG
                VpnState.pesan = ""
                VpnState.terhubungSejakMs = System.currentTimeMillis()
                VpnState.log("Terhubung (WireGuard, port $port)")
                pantauKoneksi()
                if (!berjalan) break
                VpnState.log("Koneksi terputus, menyambung ulang tanpa membongkar TUN")
            } else {
                if (!berjalan) break
                VpnState.log("Handshake port $port tidak dijawab")
                percobaan++
            }
            runCatching { NativeCore.stop() }
            tutupSoketUdp()
            jaringanBerubah = false
            if (berjalan && percobaan > 0) {
                if (!tidurBackoff(percobaan - 1)) break
            }
        }
        runCatching { NativeCore.stop() }
        tutupSoketUdp()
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
            Thread.sleep(200)
        }
        return false
    }

    /** Selama terhubung: perbarui statistik, deteksi handshake basi / handover. */
    private fun pantauKoneksi() {
        while (berjalan && !jaringanBerubah) {
            val stats = NativeCore.stats()
            if (stats == null || stats.size < 4 || stats[3] == 0L) {
                VpnState.log("Data plane berhenti")
                return
            }
            perbaruiStatistik(stats)
            if (stats[2] > HANDSHAKE_BASI_DETIK) {
                VpnState.log("Handshake basi (${stats[2]} detik), menyambung ulang")
                return
            }
            Thread.sleep(1000)
        }
    }

    private fun perbaruiStatistik(stats: LongArray) {
        VpnState.txBytes = stats[0]
        VpnState.rxBytes = stats[1]
        VpnState.handshakeAgeDetik = stats[2]
    }

    private fun tidurBackoff(percobaan: Int): Boolean {
        val detik = minOf(30L, 2L shl minOf(percobaan, 4))
        var sisa = detik * 1000
        while (sisa > 0 && berjalan && !jaringanBerubah) {
            Thread.sleep(minOf(250L, sisa))
            sisa -= 250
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
        val notif: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("WarpKu")
            .setContentText("Tunnel WARP aktif")
            .setSmallIcon(R.drawable.ic_stat_warpku)
            .setContentIntent(bukaApp)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }
}
