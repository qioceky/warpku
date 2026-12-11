# WarpKu — SPEC

Clean-room client WARP untuk Android, terinspirasi konsep Lintas
(hafizhlf/lintas-vpn, GPL-3.0) — TIDAK memakai kode Lintas.
Keputusan user 2026-12-11: "Gas clean-room bertahap — WireGuard dulu,
MASQUE tahap 2".

- Nama: WarpKu (usulan, belum dikunci user)
- Package: `id.warpku`
- Repo: publik `qioceky/warpku`
- Build: GitHub Actions saja (Rust + cargo-ndk + NDK di CI), arm64-v8a dulu
- Android 10+ (API 29), UI Bahasa Indonesia, tanpa akun/telemetry/backend
- Identitas WARP terenkripsi Android Keystore
- Keystore rilis: dibuat saat tahap 1 mulai, pin dicatat di MEMORY.md

## Tahap 1 — WireGuard
- Registrasi identitas WARP langsung ke Cloudflare (API consumer)
- Data plane Rust: boringtun (WireGuard) via JNI, TUN dari VpnService
- Handover Wi-Fi <-> data tanpa membongkar TUN (TCP session tidak mati)
- Retry handshake port UDP 2408/500/1701/4500 + host cadangan
- Reconnect gagal: tunnel ditahan, trafik di-pause, retry backoff
- DNS endpoint & API WARP lewat jaringan asli (underlying network)
- Layar: Beranda (status, transport, trafik), Rute, Log, Atur
- Cek update GitHub Releases

## Tahap 2 — MASQUE
- Transport MASQUE (HTTP/3 CONNECT-IP) via quiche, identitas sama
- Fallback otomatis WireGuard diblokir -> MASQUE
- Keepalive + pemulihan idle-timeout

## Tahap 3 — Pelengkap
- Split tunneling per-app
- Aktivasi WARP+ (license key tidak disimpan plaintext)
- Log diagnostik lokal opsional

## Di luar scope
- Kill switch bawaan (itu Always-on VPN + "Blokir koneksi tanpa VPN"
  di setelan sistem; aplikasi cukup memberi panduan)
- Play Store

## Status
- 2026-12-11: user memilih gaya **B — Dark Soft** (#262A38/#34394A,
  aksen mint #6EE7B7).
- **v0.1.0 RILIS 2026-12-11** sesudah persetujuan eksplisit user melewati
  execution-risk check khusus item ini. CI run 48616084373 conclusion
  success (3 run gagal sebelumnya: cargo ndk manifest-path, anotasi
  Composable ganda, parse endpoint IPv6 — semua diperbaiki). APK
  18.530.345 byte, SHA-256 46a49441...a5188 cocok digest aset rilis,
  signer apksigner 768BCFB4...0D453 cocok pin keystore
  (~/workspace/warpku-signing/warpku.keystore, password hanya di secret
  repo), badging id.warpku code 1 / 0.1.0 / minSdk 29, libwarpku_core.so
  + libboringtun.so arm64-v8a ikut. Rilis:
  https://github.com/qioceky/warpku/releases/tag/v0.1.0
  Koneksi WARP asli BELUM teruji lapangan — menunggu uji user.

## Uji lapangan v0.1.0 (2026-12-11, screenshot user)
- Registrasi identitas OK, TUN terpasang, tapi handshake semua port
  "tidak dijawab" di detik yang sama saat dimulai.
- Akar masalah teridentifikasi dari kode: race status `running` data
  plane — Kotlin memeriksa stats sebelum thread Rust sempat menyalakan
  flag running, lalu menyimpulkan data plane mati dan membatalkan
  handshake seketika. Bukan bukti port diblokir jaringan.
- Bug tampilan: header menabrak status bar; kartu Endpoint tetap "-"
  selama menyambung.
- Daftar revisi A+B+C disampaikan, menunggu Gas user untuk v0.1.1.
- **v0.1.1 RILIS 2026-12-11** atas "Gas terapkan A+B+C": race handshake
  diperbaiki (running sejak engine dibuat + masa tenggang Kotlin 2 dtk),
  header statusBarsPadding, endpoint+port tampil di Beranda. CI
  48622594499 success, APK 18.531.781 byte SHA-256 a33609ab...696f,
  signer cocok pin, code 2. Menunggu uji ulang handshake user.
- **Uji lapangan v0.1.1 TERBUKTI 2026-12-11** (screenshot user):
  handshake port 2408 langsung terhubung di detik yang sama, trafik
  mengalir (total unduh 594,2 KB / unggah 111,9 KB saat screenshot),
  header bersih dari status bar, endpoint+port tampil. Tahap 1 selesai.
  Belum diuji: handover Wi-Fi<->data, port cadangan, Menahan rute.

## Tahap 2 MASQUE — fakta protokol & sumber (2026-12-11)
Clean-room: implementasi sendiri; fakta protokol dari sumber publik
non-Lintas berikut:
- usque (Diniboy1123/usque) README + RESEARCH.md + api/cloudflare.go +
  internal/consts.go: enrollment = PATCH /v0a…/reg/{device_id} dengan
  Bearer token identitas, body {key: base64 SPKI EC P-256,
  key_type: "secp256r1", tunnel_type: "masque"}; respons config.peers[0]
  berisi endpoint v4/v6 (port 0), public_key PEM endpoint untuk
  pinning, dan alamat interface. SNI consumer-masque.cloudflareclient.com,
  URI CONNECT https://cloudflareaccess.com, :protocol cf-connect-ip.
  Sertifikat klien self-signed dibuat baru tiap koneksi (serial 0,
  berlaku 24 jam). Server tidak mengiklankan rute/alamat CONNECT-IP;
  paket IP langsung dikirim sebagai HTTP datagram.
- connect-ip-go (fork Diniboy1123): payload datagram = Context ID
  varint (0 untuk paket IP) + paket IP mentah (RFC 9484/9297).
- RFC 9484 (CONNECT-IP), RFC 9297 (HTTP Datagrams/capsule),
  dokumentasi quiche (h3 send_dgram/recv_dgram, with_boring_ssl_ctx_builder).
Keputusan desain WarpKu:
- Server menyimpan satu mode tunnel aktif per device, jadi berpindah
  transport = enrollment ulang kunci transport itu pada identitas yang
  sama (PATCH), tercatat di Log; kegagalan enrollment tidak mematikan
  transport lain.
- Mode Otomatis (bawaan): WireGuard semua port dulu, lalu MASQUE;
  putaran penuh gagal -> Menahan rute + backoff, TUN tetap.
- Pinning SPKI endpoint dari respons enrollment; sertifikat klien
  self-signed per koneksi dari kunci EC tersimpan terenkripsi.
- **v0.2.0 RILIS 2026-12-11** (tahap 2 MASQUE): enrollment EC P-256 pada
  identitas sama, transport quiche HTTP/3 CONNECT-IP, mode
  Otomatis/WireGuard/MASQUE. CI 48629116757 + 48630828795 success (run gagal
  sebelumnya: API datagram quiche 0.30, PriorityUpdate, literal Stats,
  escape regex Kotlin, resolusi plugin sesaat). APK 20.307.357 byte
  SHA-256 7ac16d41...4601 (aset final sesudah commit SPEC) cocok digest aset, signer cocok pin, code 3,
  libquiche.so + libc++_shared.so ikut. Koneksi MASQUE asli BELUM
  teruji lapangan — menunggu uji user (mode MASQUE lalu Hubungkan).
- **Uji lapangan MASQUE v0.2.0 TERBUKTI 2026-12-11** (screenshot user):
  enrollment mode MASQUE OK, CONNECT-IP ke 162.159.198.2:443 terhubung
  2 detik, trafik mengalir (unduh 885,0 KB / unggah 149,9 KB). Tahap 2
  selesai. Catatan tampilan: hostname endpoint panjang membungkus jelek
  di Beranda (":44/3") dan Rute (label menempel nilai).
- User meminta log crash (2026-12-11): daftar revisi v0.2.1 disampaikan,
  menunggu Gas.
- **v0.2.1 RILIS 2026-12-11** atas "Gas terapkan A+B": (A) log crash
  persisten — penangkap global di WarpKuApplication, file di
  filesDir/crash maks 5 terakhir (waktu, versi, perangkat, Android,
  thread, stack trace, 50 baris log tunnel; tanpa data sensitif),
  handler lama tetap dipanggil; layar Log bagian "Crash terakhir"
  Salin/Bagikan/Hapus. Crash native Rust tidak tertangkap. (B) endpoint
  panjang membungkus pada batas segmen (zero-width space sesudah titik /
  titik dua IPv6), label Rute lebar tetap 128dp, nilai rata kanan font
  adaptif. CI 48635254072 success (satu run gagal: referensi
  android.os.Process), APK 20.328.249 byte SHA-256 fc29d129...6d96
  cocok digest aset, signer cocok pin, code 4.
  https://github.com/qioceky/warpku/releases/tag/v0.2.1
- **Crash pertama tertangkap log v0.2.1 (2026-12-11, kiriman user)**:
  InterruptedException di pantauKoneksi Thread.sleep — hentikanSemua()
  meng-interrupt thread transport saat Putuskan, sleep tidak dijaga,
  exception lolos jadi crash. Daftar revisi v0.2.2 disampaikan.
- **v0.2.2 RILIS 2026-12-11** atas "Gas terapkan A+B" (CI 48638851942
  success, APK 20.328.069 byte SHA-256 ca384c17...5787, signer cocok
  pin, code 5): tidurAman di semua sleep transport + penangkap crash
  mengabaikan interrupt transport. Menunggu uji ulang user
  hubungkan-putuskan tanpa crash baru.
- **v0.3.0 RILIS 2026-12-11** atas "Gas split tunneling per-app" (CI
  48694673497 success sesudah 2 gagal resolusi plugin Gradle transien
  + rerun; APK 20.366.733 byte SHA-256 5259494d...9100, signer cocok
  pin, code 6): tab baru "Aplikasi" — mode Mati (bawaan) / Kecualikan
  / Hanya yang dipilih, daftar aplikasi non-sistem + ikon + cari,
  tersimpan lokal, diterapkan di VpnService.Builder (satu mode per
  koneksi, WarpKu sendiri selalu di luar tunnel), perubahan berlaku
  koneksi berikutnya, ringkasan di Beranda/Rute. Unit test mode +
  validasi campuran. Belum teruji lapangan.
- **v0.3.1 RILIS 2026-12-11** atas "Gas auto-reconnect pintar" (CI
  48696970898 success, APK 20.375.669 byte SHA-256 5793cfb7...b16e,
  signer cocok pin, code 7): sambung ulang otomatis — TUN ditahan saat
  putus, retry mengikuti mode transport, backoff 2/4/8/16/30 detik,
  tahan panjang 60 detik setelah 10 kali gagal berturut-turut, status
  "Menyambung ulang (percobaan N) — alasan" di Beranda/Log, jaringan
  kembali mempercepat percobaan, saklar Atur ON bawaan (OFF = putus
  jadi Terputus; perubahan jaringan tetap sambung ulang langsung),
  Putuskan menghentikan semua percobaan bersih via tidurAman. Unit
  test AutoReconnectTest (jeda, ambang tahan panjang, pesan).
  Belum teruji lapangan.
