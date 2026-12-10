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
