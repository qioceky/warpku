# WarpKu — SPEC

Clean-room client WARP untuk Android, terinspirasi konsep Lintas
(hafizhlf/lintas-vpn, GPL-3.0) — TIDAK memakai kode Lintas.
Keputusan user 2026-12-11: "Gas clean-room bertahap — WireGuard dulu,
MASQUE tahap 2".

- Nama: WarpKu (usulan, belum dikunci user)
- Package: `id.warpku`
- Repo: publik `qioceky/warpku` (belum dibuat)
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
  aksen mint #6EE7B7). Tahap 1 sedang dibangun menuju rilis v0.1.0.
