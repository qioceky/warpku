package id.warpku

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.withContext

// Gaya B — Dark Soft (pilihan user 2026-12-11)
private val Latar = Color(0xFF262A38)
private val Kartu = Color(0xFF34394A)
private val KartuGelap = Color(0xFF2C3142)
private val Mint = Color(0xFF6EE7B7)
private val TeksUtama = Color(0xFFF1F5F9)
private val TeksRedup = Color(0xFF94A3B8)
private val TeksDiMint = Color(0xFF12201A)
private val MerahLembut = Color(0xFFFCA5A5)

private enum class Layar(val label: String) {
    BERANDA("Beranda"), RUTE("Rute"), APLIKASI("Aplikasi"), LOG("Log"), ATUR("Atur")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Latar,
                    surface = Kartu,
                    primary = Mint,
                    onBackground = TeksUtama,
                    onSurface = TeksUtama,
                )
            ) {
                WarpKuApp()
            }
        }
    }
}

@Composable
private fun WarpKuApp() {
    val context = LocalContext.current
    var layar by remember { mutableStateOf(Layar.BERANDA) }
    var status by remember { mutableStateOf(VpnState.status) }
    var pesan by remember { mutableStateOf(VpnState.pesan) }
    var endpoint by remember { mutableStateOf(VpnState.endpointAktif) }
    var portAktif by remember { mutableStateOf(VpnState.portAktif) }
    var tx by remember { mutableLongStateOf(0L) }
    var rx by remember { mutableLongStateOf(0L) }
    var kecepatanTurun by remember { mutableStateOf(0.0) }
    var kecepatanNaik by remember { mutableStateOf(0.0) }
    var identitasAda by remember {
        mutableStateOf(WarpIdentityStore.muat(context) != null)
    }
    var sibuk by remember { mutableStateOf(false) }
    var modeTransport by remember { mutableStateOf(TransportPref.muat(context)) }
    var sambungUlang by remember { mutableStateOf(AutoReconnectPref.muat(context)) }
    var konfigSplit by remember { mutableStateOf(SplitTunnelPref.muat(context)) }
    var konfigDns by remember { mutableStateOf(DnsPref.muat(context)) }
    var cekOtomatis by remember { mutableStateOf(UpdatePref.cekOtomatis(context)) }
    var updateInfo by remember { mutableStateOf<InfoUpdate?>(null) }
    var statHariIni by remember { mutableStateOf(0L to 0L) }
    var stat7Hari by remember { mutableStateOf(0L to 0L) }
    val sampel = remember { SampelKecepatan() }
    var sampelDaftar by remember { mutableStateOf(emptyList<Pair<Double, Double>>()) }
    var transportAktif by remember { mutableStateOf(VpnState.transportAktif) }
    var infoAtur by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        var txLalu = VpnState.txBytes
        var rxLalu = VpnState.rxBytes
        while (true) {
            delay(1000)
            status = VpnState.status
            pesan = VpnState.pesan
            endpoint = VpnState.endpointAktif
            portAktif = VpnState.portAktif
            transportAktif = VpnState.transportAktif
            tx = VpnState.txBytes
            rx = VpnState.rxBytes
            kecepatanNaik = ((tx - txLalu).coerceAtLeast(0) * 8) / 1_000_000.0
            kecepatanTurun = ((rx - rxLalu).coerceAtLeast(0) * 8) / 1_000_000.0
            sampel.tambah(kecepatanTurun, kecepatanNaik)
            sampelDaftar = sampel.daftar()
            if (status == StatusTunnel.TERHUBUNG) {
                StatistikHarian.catat(
                    context,
                    (rx - rxLalu).coerceAtLeast(0),
                    (tx - txLalu).coerceAtLeast(0),
                )
            }
            val petaStat = StatistikHarian.muat(context)
            statHariIni = StatistikHarian.totalHari(petaStat, StatistikHarian.hariIni())
            stat7Hari = StatistikHarian.total7Hari(petaStat, StatistikHarian.hariIni())
            txLalu = tx
            rxLalu = rx
        }
    }

    // 7. Cek update otomatis sekali saat dibuka — hanya bila saklar di
    // Atur aktif; saat mati tidak ada pengecekan jaringan untuk update.
    LaunchedEffect("cek-update") {
        if (!UpdatePref.cekOtomatis(context)) return@LaunchedEffect
        val hasil = runCatching {
            withContext(Dispatchers.IO) { UpdateChecker.periksa() }
        }.getOrNull() ?: return@LaunchedEffect
        if (hasil.tag.isNotBlank() &&
            UpdateChecker.lebihBaru(BuildConfig.VERSION_NAME, hasil.tag) &&
            hasil.tag != UpdatePref.abaikanTag(context)
        ) {
            updateInfo = hasil
        }
    }

    fun mulaiTunnel() {
        val intent = Intent(context, WarpVpnService::class.java)
            .setAction(WarpVpnService.ACTION_MULAI)
        context.startForegroundService(intent)
    }

    val izinVpn = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { hasil ->
        if (hasil.resultCode == Activity.RESULT_OK) mulaiTunnel()
        else VpnState.log("Izin VPN ditolak user")
    }

    fun hubungkan() {
        if (sibuk) return
        scope.launch {
            sibuk = true
            try {
                if (WarpIdentityStore.muat(context) == null) {
                    VpnState.log("Mendaftarkan identitas WARP ke Cloudflare")
                    val identity = withContext(Dispatchers.IO) { WarpApi.daftar(context) }
                    WarpIdentityStore.simpan(context, identity)
                    identitasAda = true
                    VpnState.log("Identitas WARP terdaftar")
                }
                val persiapan = VpnService.prepare(context)
                if (persiapan != null) izinVpn.launch(persiapan) else mulaiTunnel()
            } catch (e: Exception) {
                VpnState.status = StatusTunnel.GAGAL
                VpnState.pesan = e.message ?: "Registrasi gagal."
                VpnState.log("Registrasi gagal: ${e.message}")
            } finally {
                sibuk = false
            }
        }
    }

    fun putuskan() {
        context.startService(
            Intent(context, WarpVpnService::class.java)
                .setAction(WarpVpnService.ACTION_HENTIKAN)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Latar)
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("WarpKu", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = TeksUtama)
                Text("WARP tanpa ribet", fontSize = 15.sp, color = TeksRedup)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Kartu)
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    "v${BuildConfig.VERSION_NAME}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    color = TeksUtama,
                )
            }
        }
        Spacer(Modifier.height(20.dp))

        Box(modifier = Modifier.weight(1f)) {
            when (layar) {
                Layar.BERANDA -> LayarBeranda(
                    status = status,
                    pesan = pesan,
                    sibuk = sibuk,
                    kecepatanTurun = kecepatanTurun,
                    kecepatanNaik = kecepatanNaik,
                    endpoint = endpoint,
                    portAktif = portAktif,
                    modeTransport = modeTransport,
                    ringkasanSplit = SplitTunnel.ringkasan(konfigSplit),
                    transportAktif = transportAktif,
                    sampel = sampelDaftar,
                    statHariIni = statHariIni,
                    stat7Hari = stat7Hari,
                    updateInfo = updateInfo,
                    onLihatUpdate = { info ->
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(info.url))
                            )
                        }
                    },
                    onAbaikanUpdate = { info ->
                        UpdatePref.simpanAbaikanTag(context, info.tag)
                        updateInfo = null
                    },
                    onPilihMode = { mode ->
                        modeTransport = mode
                        TransportPref.simpan(context, mode)
                        VpnState.log("Mode transport: ${mode.label} (berlaku koneksi berikutnya)")
                    },
                    onHubungkan = { hubungkan() },
                    onPutuskan = { putuskan() },
                )
                Layar.RUTE -> LayarRute(
                    status,
                    SplitTunnel.ringkasan(konfigSplit),
                    DnsUtil.ringkasan(konfigDns),
                )
                Layar.APLIKASI -> LayarAplikasi(
                    konfig = konfigSplit,
                    terhubung = status != StatusTunnel.TERPUTUS,
                    onUbah = { baru ->
                        konfigSplit = baru
                        SplitTunnelPref.simpan(context, baru)
                        VpnState.log(
                            "Split tunneling: ${SplitTunnel.ringkasan(baru)} " +
                                "(berlaku koneksi berikutnya)"
                        )
                    },
                )
                Layar.LOG -> LayarLog()
                Layar.ATUR -> LayarAtur(
                    identitasAda = identitasAda,
                    info = infoAtur,
                    sibuk = sibuk,
                    konfigDns = konfigDns,
                    onUbahDns = { baru ->
                        konfigDns = baru
                        DnsPref.simpan(context, baru)
                        VpnState.log(
                            "DNS: ${DnsUtil.ringkasan(baru)} (berlaku koneksi berikutnya)"
                        )
                    },
                    cekOtomatis = cekOtomatis,
                    onUbahCekOtomatis = { aktif ->
                        cekOtomatis = aktif
                        UpdatePref.simpanCekOtomatis(context, aktif)
                        VpnState.log(
                            "Cek update otomatis: " + if (aktif) "aktif" else "mati"
                        )
                    },
                    sambungUlang = sambungUlang,
                    onUbahSambungUlang = { aktif ->
                        sambungUlang = aktif
                        AutoReconnectPref.simpan(context, aktif)
                        VpnState.log(
                            "Sambung ulang otomatis: " +
                                if (aktif) "aktif" else "mati" +
                                " (berlaku koneksi berikutnya)"
                        )
                    },
                    onDaftarUlang = {
                        if (!sibuk) scope.launch {
                            sibuk = true
                            try {
                                val identity =
                                    withContext(Dispatchers.IO) { WarpApi.daftar(context) }
                                WarpIdentityStore.simpan(context, identity)
                                identitasAda = true
                                infoAtur = "Identitas baru terdaftar. Putuskan lalu hubungkan lagi untuk memakainya."
                                VpnState.log("Identitas didaftarkan ulang")
                            } catch (e: Exception) {
                                infoAtur = e.message ?: "Registrasi gagal."
                            } finally {
                                sibuk = false
                            }
                        }
                    },
                    onReset = {
                        WarpIdentityStore.hapus(context)
                        identitasAda = false
                        infoAtur = "Identitas dihapus dari perangkat."
                        VpnState.log("Identitas direset")
                    },
                    onCekUpdate = {
                        if (!sibuk) scope.launch {
                            sibuk = true
                            infoAtur = try {
                                withContext(Dispatchers.IO) { cekUpdate() }
                            } catch (e: Exception) {
                                "Cek update gagal: ${e.message}"
                            } finally {
                                sibuk = false
                            }
                        }
                    },
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Kartu)
                .padding(6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            Layar.entries.forEach { item ->
                val aktif = layar == item
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(if (aktif) KartuGelap else Color.Transparent)
                        .clickable { layar = item }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(
                            when (item) {
                                Layar.BERANDA -> R.drawable.ic_home
                                Layar.RUTE -> R.drawable.ic_route
                                Layar.APLIKASI -> R.drawable.ic_apps
                                Layar.LOG -> R.drawable.ic_log
                                Layar.ATUR -> R.drawable.ic_settings
                            }
                        ),
                        contentDescription = item.label,
                        modifier = Modifier.size(22.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(
                            if (aktif) Mint else TeksRedup
                        ),
                    )
                    Text(
                        item.label,
                        fontSize = 12.sp,
                        color = if (aktif) Mint else TeksRedup,
                    )
                }
            }
        }
    }
}

@Composable
private fun KartuDasar(
    modifier: Modifier = Modifier,
    content: ColumnScopeContent,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(Kartu)
            .padding(20.dp),
        content = content,
    )
}

private typealias ColumnScopeContent =
    @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit

@Composable
private fun LayarBeranda(
    status: StatusTunnel,
    pesan: String,
    sibuk: Boolean,
    kecepatanTurun: Double,
    kecepatanNaik: Double,
    endpoint: String,
    portAktif: Int,
    modeTransport: ModeTransport,
    ringkasanSplit: String,
    transportAktif: String,
    sampel: List<Pair<Double, Double>>,
    statHariIni: Pair<Long, Long>,
    stat7Hari: Pair<Long, Long>,
    updateInfo: InfoUpdate?,
    onLihatUpdate: (InfoUpdate) -> Unit,
    onAbaikanUpdate: (InfoUpdate) -> Unit,
    onPilihMode: (ModeTransport) -> Unit,
    onHubungkan: () -> Unit,
    onPutuskan: () -> Unit,
) {
    val terhubung = status == StatusTunnel.TERHUBUNG
    val aktif = status != StatusTunnel.TERPUTUS && status != StatusTunnel.GAGAL
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        // 7. Banner update tersedia (hanya bila cek otomatis/manual menemukannya).
        val infoUpdate = updateInfo
        if (infoUpdate != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(Kartu)
                    .border(2.dp, Mint, RoundedCornerShape(26.dp))
                    .padding(20.dp),
            ) {
                Text(
                    "Update tersedia: ${infoUpdate.tag}",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = TeksUtama,
                )
                Text(
                    "Versi baru WarpKu sudah rilis di GitHub.",
                    fontSize = 13.sp,
                    color = TeksRedup,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TombolLogKecil("Lihat", Modifier.weight(1f)) {
                        onLihatUpdate(infoUpdate)
                    }
                    TombolLogKecil("Abaikan", Modifier.weight(1f)) {
                        onAbaikanUpdate(infoUpdate)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(150.dp)) {
                        drawCircle(
                            color = if (terhubung) Mint else TeksRedup,
                            radius = size.minDimension / 2 - 6.dp.toPx(),
                            style = Stroke(width = 7.dp.toPx()),
                        )
                        drawCircle(
                            color = Color(0xFF26403A),
                            radius = size.minDimension / 2 - 22.dp.toPx(),
                        )
                        val cx = size.width / 2
                        val cy = size.height / 2
                        val s = size.minDimension / 2
                        val perisai = Path().apply {
                            moveTo(cx, cy - s * 0.52f)
                            lineTo(cx + s * 0.42f, cy - s * 0.34f)
                            lineTo(cx + s * 0.42f, cy + s * 0.18f)
                            lineTo(cx, cy + s * 0.56f)
                            lineTo(cx - s * 0.42f, cy + s * 0.18f)
                            lineTo(cx - s * 0.42f, cy - s * 0.34f)
                            close()
                        }
                        drawPath(perisai, color = if (terhubung) Mint else TeksRedup)
                        if (terhubung) {
                            drawLine(
                                TeksDiMint,
                                Offset(cx - s * 0.20f, cy + s * 0.02f),
                                Offset(cx - s * 0.06f, cy + s * 0.18f),
                                strokeWidth = 9.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                TeksDiMint,
                                Offset(cx - s * 0.06f, cy + s * 0.18f),
                                Offset(cx + s * 0.24f, cy - s * 0.20f),
                                strokeWidth = 9.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    if (sibuk) "Mendaftarkan identitas" else status.label,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (status == StatusTunnel.GAGAL) MerahLembut else TeksUtama,
                )
                val sub = when {
                    pesan.isNotBlank() -> pesan
                    aktif && VpnState.portAktif > 0 ->
                        "$transportAktif · ${VpnState.portAktif}" +
                            if (VpnState.terhubungSejakMs > 0)
                                " · ${formatDurasi(System.currentTimeMillis() - VpnState.terhubungSejakMs)}"
                            else ""
                    else -> "${modeTransport.label} · belum terhubung"
                }
                Text(
                    sub,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = TeksRedup,
                )
            }
        }

        Spacer(Modifier.height(20.dp))
        Text("Transport", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TeksUtama)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModeTransport.values().forEach { mode ->
                val dipilih = modeTransport == mode
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Kartu)
                        .border(
                            2.dp,
                            if (dipilih) Mint else Color.Transparent,
                            RoundedCornerShape(22.dp),
                        )
                        .clickable { onPilihMode(mode) }
                        .padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        mode.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (dipilih) TeksUtama else TeksRedup,
                    )
                    Text(
                        when {
                            dipilih && aktif && transportAktif == mode.label -> "aktif"
                            dipilih -> "dipilih"
                            mode == ModeTransport.OTOMATIS -> "WG lalu MASQUE"
                            mode == ModeTransport.MASQUE -> "HTTP/3"
                            else -> "UDP"
                        },
                        fontSize = 11.sp,
                        color = if (dipilih) Mint else TeksRedup,
                    )
                }
            }
        }
        Text(
            "Otomatis: WireGuard dulu, pindah MASQUE bila semua port gagal. " +
                "Pilihan berlaku pada koneksi berikutnya.",
            fontSize = 12.sp,
            color = TeksRedup,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Split tunneling: $ringkasanSplit",
            fontSize = 13.sp,
            color = TeksRedup,
        )

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            KartuDasar(modifier = Modifier.weight(1f)) {
                Text("Unduh", fontSize = 14.sp, color = TeksRedup)
                Text(
                    "${formatMbps(kecepatanTurun)} Mbps",
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TeksUtama,
                )
            }
            KartuDasar(modifier = Modifier.weight(1f)) {
                Text("Unggah", fontSize = 14.sp, color = TeksRedup)
                Text(
                    "${formatMbps(kecepatanNaik)} Mbps",
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TeksUtama,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text("Kecepatan — 5 menit terakhir", fontSize = 14.sp, color = TeksRedup)
            Spacer(Modifier.height(6.dp))
            GrafikKecepatan(sampel)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("— Unduh", fontSize = 12.sp, color = Mint)
                Text("— Unggah", fontSize = 12.sp, color = Color(0xFF93C5FD))
            }
            if (sampel.isEmpty()) {
                Text(
                    "Belum ada data — grafik terisi saat terhubung.",
                    fontSize = 12.sp,
                    color = TeksRedup,
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text("Statistik", fontSize = 14.sp, color = TeksRedup)
            Spacer(Modifier.height(6.dp))
            Text(
                "Hari ini: ↓ ${formatByte(statHariIni.first)} · ↑ ${formatByte(statHariIni.second)}",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = TeksUtama,
            )
            Text(
                "7 hari terakhir: ↓ ${formatByte(stat7Hari.first)} · ↑ ${formatByte(stat7Hari.second)}",
                fontSize = 14.sp,
                color = TeksRedup,
            )
        }

        Spacer(Modifier.height(14.dp))
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text("Endpoint", fontSize = 14.sp, color = TeksRedup)
            val teksEndpoint =
                if (portAktif > 0 && endpoint != "-") "$endpoint:$portAktif" else endpoint
            Text(
                titikPutus(teksEndpoint),
                fontFamily = FontFamily.Monospace,
                fontSize = when {
                    teksEndpoint.length > 40 -> 12.sp
                    teksEndpoint.length > 32 -> 13.sp
                    else -> 15.sp
                },
                color = TeksUtama,
            )
        }

        Spacer(Modifier.height(20.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .background(if (sibuk) Kartu else Mint)
                .clickable(enabled = !sibuk) { if (aktif) onPutuskan() else onHubungkan() }
                .padding(vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                when {
                    sibuk -> "Mohon tunggu"
                    aktif -> "Putuskan"
                    else -> "Hubungkan"
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = if (sibuk) TeksRedup else TeksDiMint,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** 4. Kurva kecepatan (Canvas Compose, tanpa library grafik). */
@Composable
private fun GrafikKecepatan(sampel: List<Pair<Double, Double>>) {
    val maks = (sampel.maxOfOrNull { maxOf(it.first, it.second) } ?: 0.0)
        .coerceAtLeast(1.0)
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(110.dp),
    ) {
        val lebar = size.width
        val tinggi = size.height
        // Garis bantu horizontal.
        for (i in 1..3) {
            val y = tinggi * i / 4f
            drawLine(
                Color(0xFF4A5168),
                Offset(0f, y),
                Offset(lebar, y),
                strokeWidth = 1.dp.toPx(),
            )
        }
        if (sampel.size < 2) return@Canvas
        fun jalur(ambil: (Pair<Double, Double>) -> Double, warna: Color) {
            val path = Path()
            sampel.forEachIndexed { idx, titik ->
                val x = lebar * idx / (sampel.size - 1).toFloat()
                val y = (tinggi - (ambil(titik) / maks * tinggi)).toFloat()
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, warna, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
        jalur({ it.first }, Mint)
        jalur({ it.second }, Color(0xFF93C5FD))
    }
}

@Composable
private fun LayarRute(
    status: StatusTunnel,
    ringkasanSplit: String,
    dnsRingkasan: String,
) {
    val context = LocalContext.current
    val identity = remember(status) { WarpIdentityStore.muat(context) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            BarisRute("Status", status.label)
            BarisRute("Transport aktif", VpnState.transportAktif)
            BarisRute("Mode", TransportPref.muat(context).label)
            BarisRute("Endpoint", VpnState.endpointAktif)
            BarisRute(
                "Port aktif",
                if (VpnState.portAktif > 0) VpnState.portAktif.toString() else "-",
            )
            BarisRute("Port cadangan", (identity?.ports ?: WarpResponseParser.PORT_BAWAAN)
                .joinToString(", "))
            BarisRute("Split tunneling", ringkasanSplit)
            BarisRute("DNS", dnsRingkasan)
            BarisRute("MTU", "1280")
        }
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text("Alamat tunnel", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TeksUtama)
            Spacer(Modifier.height(8.dp))
            BarisRute("IPv4", identity?.addressV4?.ifBlank { "-" } ?: "-")
            BarisRute("IPv6", identity?.addressV6?.ifBlank { "-" } ?: "-")
            BarisRute("Akun", identity?.accountType?.ifBlank { "-" } ?: "-")
            BarisRute(
                "Handshake terakhir",
                when {
                    VpnState.handshakeAgeDetik < 0 -> "belum ada"
                    VpnState.handshakeAgeDetik == 0L -> "baru saja"
                    else -> "${VpnState.handshakeAgeDetik} detik lalu"
                },
            )
            BarisRute("Total unduh", formatByte(VpnState.rxBytes))
            BarisRute("Total unggah", formatByte(VpnState.txBytes))
        }
        Text(
            "Handover Wi-Fi dan data seluler tidak membongkar TUN; hanya " +
                "transport yang menyambung ulang, jadi sesi yang berjalan tidak putus.",
            fontSize = 13.sp,
            color = TeksRedup,
        )
    }
}

@Composable
private fun BarisRute(label: String, nilai: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 14.sp,
            color = TeksRedup,
            modifier = Modifier.width(128.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            titikPutus(nilai),
            fontFamily = FontFamily.Monospace,
            fontSize = when {
                nilai.length > 36 -> 11.sp
                nilai.length > 26 -> 12.sp
                else -> 14.sp
            },
            color = TeksUtama,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Sisipkan zero-width space sesudah titik dan titik dua agar hostname /
 * alamat IPv6 panjang membungkus pada batas segmen, bukan di tengah kata
 * dan port tidak terpisah sendirian di baris bawah.
 */
private fun titikPutus(teks: String): String =
    when {
        teks.length <= 24 -> teks
        // IPv6: putus sesudah titik dua antar segmen.
        teks.count { it == ':' } >= 3 && !teks.contains('.') ->
            teks.replace(":", ":\u200B")
        // Hostname: putus sesudah titik; titik dua port dibiarkan agar
        // port tidak terpisah sendirian dari host.
        else -> teks.replace(".", ".\u200B")
    }


private data class InfoAplikasi(
    val nama: String,
    val paket: String,
    val ikon: ImageBitmap?,
)

/** Layar split tunneling per-app: mode + daftar aplikasi terpasang. */
@Composable
private fun LayarAplikasi(
    konfig: KonfigSplit,
    terhubung: Boolean,
    onUbah: (KonfigSplit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cari by remember { mutableStateOf("") }
    var daftar by remember { mutableStateOf<List<InfoAplikasi>>(emptyList()) }
    var memuat by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        scope.launch {
            val hasil = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                pm.getInstalledApplications(0)
                    .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
                    .filter { it.packageName != context.packageName }
                    .map { info ->
                        val nama = pm.getApplicationLabel(info).toString()
                        val ikon = runCatching {
                            pm.getApplicationIcon(info.packageName).keBitmap()
                        }.getOrNull()
                        InfoAplikasi(nama, info.packageName, ikon)
                    }
                    .sortedBy { it.nama.lowercase() }
            }
            daftar = hasil
            memuat = false
        }
    }

    val tampil = remember(cari, daftar) {
        if (cari.isBlank()) daftar
        else daftar.filter {
            it.nama.contains(cari, ignoreCase = true) ||
                it.paket.contains(cari, ignoreCase = true)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            "Split tunneling",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = TeksUtama,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Atur aplikasi mana yang lewat VPN dan mana yang langsung " +
                "ke internet. Perubahan berlaku pada koneksi berikutnya.",
            fontSize = 13.sp,
            color = TeksRedup,
        )
        if (terhubung) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Sedang terhubung: perubahan berlaku setelah Putuskan " +
                    "lalu Hubungkan lagi.",
                fontSize = 13.sp,
                color = Mint,
            )
        }
        Spacer(Modifier.height(14.dp))
        ModeSplit.values().forEach { mode ->
            val dipilih = konfig.mode == mode
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Kartu)
                    .border(
                        2.dp,
                        if (dipilih) Mint else Color.Transparent,
                        RoundedCornerShape(20.dp),
                    )
                    .clickable { onUbah(konfig.copy(mode = mode)) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        mode.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (dipilih) TeksUtama else TeksRedup,
                    )
                    Text(mode.keterangan, fontSize = 12.sp, color = TeksRedup)
                }
                if (dipilih) {
                    Text("dipilih", fontSize = 12.sp, color = Mint)
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (konfig.mode != ModeSplit.MATI) {
            BasicTextField(
                value = cari,
                onValueChange = { cari = it },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    fontSize = 15.sp,
                    color = TeksUtama,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(Kartu)
                    .padding(horizontal = 18.dp, vertical = 13.dp),
                decorationBox = { inner ->
                    if (cari.isEmpty()) {
                        Text("Cari aplikasi…", fontSize = 15.sp, color = TeksRedup)
                    }
                    inner()
                },
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (memuat) "Memuat aplikasi…"
                else "${tampil.size} aplikasi · " +
                    "${konfig.paket.size} dipilih",
                fontSize = 13.sp,
                color = TeksRedup,
            )
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(tampil, key = { it.paket }) { app ->
                    val dipilih = app.paket in konfig.paket
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Kartu)
                            .clickable {
                                val baru = if (dipilih) konfig.paket - app.paket
                                else konfig.paket + app.paket
                                onUbah(konfig.copy(paket = baru))
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (app.ikon != null) {
                            Image(
                                bitmap = app.ikon,
                                contentDescription = app.nama,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(KartuGelap),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                app.nama,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = TeksUtama,
                            )
                            Text(
                                app.paket,
                                fontSize = 12.sp,
                                color = TeksRedup,
                            )
                        }
                        Checkbox(
                            checked = dipilih,
                            onCheckedChange = { centang ->
                                val baru = if (centang) konfig.paket + app.paket
                                else konfig.paket - app.paket
                                onUbah(konfig.copy(paket = baru))
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun android.graphics.drawable.Drawable.keBitmap(): ImageBitmap {
    if (this is BitmapDrawable && bitmap != null) return bitmap.asImageBitmap()
    val bmp = Bitmap.createBitmap(
        intrinsicWidth.coerceAtLeast(1),
        intrinsicHeight.coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    val kanvas = Canvas(bmp)
    setBounds(0, 0, kanvas.width, kanvas.height)
    draw(kanvas)
    return bmp.asImageBitmap()
}

@Composable
private fun LayarLog() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var baris by remember { mutableStateOf(VpnState.logSnapshot()) }
    var crash by remember { mutableStateOf(CrashLog.muatTerakhir(context)) }
    var infoCrash by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            baris = VpnState.logSnapshot()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text(
                "Crash terakhir",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = TeksUtama,
            )
            Spacer(Modifier.height(6.dp))
            val crashAda = crash
            if (crashAda == null) {
                Text(
                    "Belum ada crash tercatat.",
                    fontSize = 14.sp,
                    color = TeksRedup,
                )
            } else {
                Text(
                    crashAda.waktu,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = TeksRedup,
                )
                Text(
                    crashAda.penyebab,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = MerahLembut,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    crashAda.isi.lineSequence().take(14).joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = TeksRedup,
                    maxLines = 14,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TombolLogKecil("Salin", Modifier.weight(1f)) {
                        clipboard.setText(AnnotatedString(crashAda.isi))
                        infoCrash = "Log crash tersalin."
                    }
                    TombolLogKecil("Bagikan", Modifier.weight(1f)) {
                        val kirim = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Log crash WarpKu")
                            putExtra(Intent.EXTRA_TEXT, crashAda.isi)
                        }
                        context.startActivity(
                            Intent.createChooser(kirim, "Bagikan log crash")
                        )
                    }
                    TombolLogKecil("Hapus", Modifier.weight(1f)) {
                        CrashLog.hapusSemua(context)
                        crash = null
                        infoCrash = "Log crash dihapus."
                    }
                }
            }
            if (infoCrash.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(infoCrash, fontSize = 13.sp, color = Mint)
            }
        }
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text(
                "Log tunnel",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = TeksUtama,
            )
            Spacer(Modifier.height(6.dp))
            if (baris.isEmpty()) {
                Text("Belum ada catatan.", fontSize = 14.sp, color = TeksRedup)
            } else {
                baris.forEach { line ->
                    Text(
                        line,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = TeksUtama,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun TombolLogKecil(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(KartuGelap)
            .border(1.dp, Mint, RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Mint)
    }
}

@Composable
private fun LayarAtur(
    identitasAda: Boolean,
    info: String,
    sibuk: Boolean,
    konfigDns: KonfigDns,
    onUbahDns: (KonfigDns) -> Unit,
    cekOtomatis: Boolean,
    onUbahCekOtomatis: (Boolean) -> Unit,
    sambungUlang: Boolean,
    onUbahSambungUlang: (Boolean) -> Unit,
    onDaftarUlang: () -> Unit,
    onReset: () -> Unit,
    onCekUpdate: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text("Identitas WARP", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TeksUtama)
            Spacer(Modifier.height(6.dp))
            Text(
                if (identitasAda)
                    "Terdaftar dan tersimpan terenkripsi di perangkat (Android Keystore)."
                else
                    "Belum terdaftar. Menekan Hubungkan akan mendaftarkan identitas baru langsung ke Cloudflare.",
                fontSize = 14.sp,
                color = TeksRedup,
            )
            Spacer(Modifier.height(14.dp))
            TombolAtur("Daftar ulang identitas", aktif = !sibuk, onClick = onDaftarUlang)
            Spacer(Modifier.height(10.dp))
            TombolAtur("Reset identitas", aktif = !sibuk && identitasAda, onClick = onReset)
        }
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sambung ulang otomatis", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TeksUtama)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Bila koneksi putus, WarpKu menyambung ulang sendiri " +
                            "(jeda 2–30 detik, 60 detik setelah 10 kali gagal). " +
                            "Perubahan berlaku pada koneksi berikutnya.",
                        fontSize = 14.sp,
                        color = TeksRedup,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = sambungUlang,
                    onCheckedChange = onUbahSambungUlang,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = TeksDiMint,
                        checkedTrackColor = Mint,
                        uncheckedThumbColor = TeksRedup,
                        uncheckedTrackColor = KartuGelap,
                    ),
                )
            }
        }
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text("DNS", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TeksUtama)
            Spacer(Modifier.height(6.dp))
            Text(
                "DNS yang dipakai tunnel. Berlaku pada koneksi berikutnya.",
                fontSize = 14.sp,
                color = TeksRedup,
            )
            Spacer(Modifier.height(12.dp))
            PilihanDns.values().forEach { pilihan ->
                val dipilih = konfigDns.pilihan == pilihan
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(KartuGelap)
                        .border(
                            2.dp,
                            if (dipilih) Mint else Color.Transparent,
                            RoundedCornerShape(18.dp),
                        )
                        .clickable { onUbahDns(konfigDns.copy(pilihan = pilihan)) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            pilihan.label,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (dipilih) TeksUtama else TeksRedup,
                        )
                        Text(pilihan.keterangan, fontSize = 12.sp, color = TeksRedup)
                    }
                    if (dipilih) Text("dipilih", fontSize = 12.sp, color = Mint)
                }
                Spacer(Modifier.height(8.dp))
            }
            if (konfigDns.pilihan == PilihanDns.KUSTOM) {
                Spacer(Modifier.height(4.dp))
                BidangDns("DNS utama", konfigDns.kustom1) { nilai ->
                    onUbahDns(konfigDns.copy(kustom1 = nilai))
                }
                Spacer(Modifier.height(8.dp))
                BidangDns("DNS cadangan", konfigDns.kustom2) { nilai ->
                    onUbahDns(konfigDns.copy(kustom2 = nilai))
                }
                val kustomTidakValid =
                    (konfigDns.kustom1.isNotBlank() && !DnsUtil.ipv4Valid(konfigDns.kustom1)) ||
                        (konfigDns.kustom2.isNotBlank() && !DnsUtil.ipv4Valid(konfigDns.kustom2))
                if (kustomTidakValid) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Alamat tidak valid — yang tidak valid diabaikan, " +
                            "bila keduanya tidak valid dipakai DNS bawaan.",
                        fontSize = 13.sp,
                        color = MerahLembut,
                    )
                }
            }
        }
        KartuDasar(modifier = Modifier.fillMaxWidth()) {
            Text("Pembaruan", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TeksUtama)
            Spacer(Modifier.height(6.dp))
            Text(
                "Versi terpasang ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}).",
                fontSize = 14.sp,
                color = TeksRedup,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Cek update otomatis",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = TeksUtama,
                    )
                    Text(
                        "Cek rilis baru di GitHub saat aplikasi dibuka. " +
                            "Bila mati, tidak ada pengecekan update sama sekali.",
                        fontSize = 13.sp,
                        color = TeksRedup,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = cekOtomatis,
                    onCheckedChange = onUbahCekOtomatis,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = TeksDiMint,
                        checkedTrackColor = Mint,
                        uncheckedThumbColor = TeksRedup,
                        uncheckedTrackColor = KartuGelap,
                    ),
                )
            }
            Spacer(Modifier.height(14.dp))
            TombolAtur("Periksa update", aktif = !sibuk, onClick = onCekUpdate)
        }
        if (info.isNotBlank()) {
            Text(info, fontSize = 14.sp, color = Mint)
        }
        Text(
            "WarpKu tidak memakai akun, telemetry, atau backend sendiri. " +
                "Registrasi dan trafik langsung ke Cloudflare WARP.",
            fontSize = 13.sp,
            color = TeksRedup,
        )
    }
}

@Composable
private fun BidangDns(label: String, nilai: String, onUbah: (String) -> Unit) {
    Column {
        Text(label, fontSize = 13.sp, color = TeksRedup)
        Spacer(Modifier.height(4.dp))
        BasicTextField(
            value = nilai,
            onValueChange = onUbah,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = 15.sp,
                color = TeksUtama,
                fontFamily = FontFamily.Monospace,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(KartuGelap)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            decorationBox = { inner ->
                if (nilai.isEmpty()) {
                    Text("mis. 8.8.8.8", fontSize = 15.sp, color = TeksRedup)
                }
                inner()
            },
        )
    }
}

@Composable
private fun TombolAtur(label: String, aktif: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(KartuGelap)
            .border(1.dp, if (aktif) Mint else TeksRedup, RoundedCornerShape(50))
            .clickable(enabled = aktif) { onClick() }
            .padding(vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = if (aktif) Mint else TeksRedup,
        )
    }
}

private fun formatMbps(nilai: Double): String =
    String.format(java.util.Locale.US, "%.1f", nilai).replace('.', ',')

private fun formatByte(byte: Long): String = when {
    byte < 1024 -> "$byte B"
    byte < 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f KB", byte / 1024.0)
    byte < 1024L * 1024 * 1024 ->
        String.format(java.util.Locale.US, "%.1f MB", byte / (1024.0 * 1024))
    else -> String.format(java.util.Locale.US, "%.2f GB", byte / (1024.0 * 1024 * 1024))
}

private fun formatDurasi(ms: Long): String {
    val detik = ms / 1000
    val jam = detik / 3600
    val menit = (detik % 3600) / 60
    val sisa = detik % 60
    return String.format(java.util.Locale.US, "%02d:%02d:%02d", jam, menit, sisa)
}

private fun cekUpdate(): String {
    val hasil = runCatching { UpdateChecker.periksa() }.getOrElse { e ->
        return "Cek update gagal: ${e.message}"
    }
    return when {
        hasil.tag.isBlank() -> "Belum ada rilis yang bisa dicek."
        UpdateChecker.lebihBaru(BuildConfig.VERSION_NAME, hasil.tag) ->
            "Update tersedia: ${hasil.tag}. Unduh dari halaman rilis GitHub qioceky/warpku."
        else -> "Sudah versi terbaru (${hasil.tag})."
    }
}
