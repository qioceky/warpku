# WarpKu

Client Cloudflare WARP untuk Android, ditulis clean-room dari konsep
transport ganda WireGuard/MASQUE. Tahap 1: WireGuard saja; MASQUE menyusul
di tahap 2.

- UI Bahasa Indonesia, gaya Dark Soft
- Registrasi identitas WARP langsung ke Cloudflare, tanpa akun dan tanpa
  backend sendiri
- Identitas tersimpan terenkripsi Android Keystore
- Data plane Rust (boringtun) + Android VpnService
- Handover Wi-Fi/data tanpa membongkar TUN, retry port
  2408/500/1701/4500, status "Menahan rute" dengan backoff
- Android 10+ (API 29), arm64-v8a

## Unduh

APK sideload dari
[GitHub Releases](https://github.com/qioceky/warpku/releases/latest).

## Build

Build rilis hanya lewat GitHub Actions (Rust + cargo-ndk + NDK, lalu
Gradle). Lihat `.github/workflows/build.yml`.

WarpKu adalah project independen, tidak berafiliasi dengan Cloudflare.
