//! Data plane WireGuard WarpKu.
//!
//! Satu thread pompa: poll() atas fd TUN (dari VpnService) dan fd UDP
//! (soket yang sudah di-protect() dan di-connect() oleh Kotlin).
//! Enkapsulasi/dekapsulasi memakai boringtun upstream.
//!
//! WARP memakai tiga byte "reserved" (dari client_id) di byte 1..4
//! setiap pesan WireGuard yang dikirim; byte yang sama dinolkan pada
//! pesan masuk sebelum dekapsulasi.

use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread::JoinHandle;

use boringtun::noise::{Tunn, TunnResult};
use boringtun::x25519::{PublicKey, StaticSecret};

const BUF: usize = 65535;
const TICK_MS: i32 = 250;

/// Tulis byte reserved WARP ke byte 1..4 pesan WireGuard keluar.
pub fn patch_reserved(pkt: &mut [u8], reserved: &[u8; 3]) {
    if pkt.len() >= 4 {
        pkt[1] = reserved[0];
        pkt[2] = reserved[1];
        pkt[3] = reserved[2];
    }
}

/// Nolkan byte reserved pada pesan WireGuard masuk.
pub fn strip_reserved(pkt: &mut [u8]) {
    if pkt.len() >= 4 {
        pkt[1] = 0;
        pkt[2] = 0;
        pkt[3] = 0;
    }
}

mod masque;

#[derive(Default)]
pub(crate) struct Stats {
    pub(crate) tx: AtomicU64,
    pub(crate) rx: AtomicU64,
    pub(crate) handshake_age_s: AtomicI64, // -1 = belum pernah handshake
    pub(crate) running: AtomicBool,
}

struct Engine {
    stop: Arc<AtomicBool>,
    stats: Arc<Stats>,
    handle: Option<JoinHandle<()>>,
}

static ENGINE: Mutex<Option<Engine>> = Mutex::new(None);

fn dup_fd(fd: i32) -> Option<i32> {
    let d = unsafe { libc::dup(fd) };
    if d < 0 {
        None
    } else {
        Some(d)
    }
}

pub(crate) fn set_nonblocking(fd: i32) {
    unsafe {
        let flags = libc::fcntl(fd, libc::F_GETFL, 0);
        if flags >= 0 {
            libc::fcntl(fd, libc::F_SETFL, flags | libc::O_NONBLOCK);
        }
    }
}

/// Kirim satu datagram ke soket UDP terhubung; abaikan EAGAIN.
fn send_udp(fd: i32, pkt: &mut [u8], reserved: &[u8; 3]) {
    patch_reserved(pkt, reserved);
    unsafe {
        libc::send(fd, pkt.as_ptr() as *const libc::c_void, pkt.len(), 0);
    }
}

/// Tulis satu paket IP ke TUN; abaikan EAGAIN.
pub(crate) fn write_tun(fd: i32, pkt: &[u8]) {
    unsafe {
        libc::write(fd, pkt.as_ptr() as *const libc::c_void, pkt.len());
    }
}

#[allow(clippy::too_many_arguments)]
fn pump(
    tun_fd: i32,
    udp_fd: i32,
    private_key: [u8; 32],
    peer_public: [u8; 32],
    reserved: [u8; 3],
    stop: Arc<AtomicBool>,
    stats: Arc<Stats>,
) {
    set_nonblocking(tun_fd);
    set_nonblocking(udp_fd);
    let secret = StaticSecret::from(private_key);
    let peer = PublicKey::from(peer_public);
    let mut tunn = Tunn::new(secret, peer, None, Some(25), 0, None);

    let mut in_buf = vec![0u8; BUF];
    let mut out_buf = vec![0u8; BUF];

    // Mulai handshake segera, jangan menunggu paket pertama dari TUN.
    if let TunnResult::WriteToNetwork(pkt) = tunn.format_handshake_initiation(&mut out_buf, true) {
        let mut tmp = pkt.to_vec();
        send_udp(udp_fd, &mut tmp, &reserved);
    }

    stats.running.store(true, Ordering::SeqCst);
    while !stop.load(Ordering::SeqCst) {
        let mut fds = [
            libc::pollfd { fd: tun_fd, events: libc::POLLIN, revents: 0 },
            libc::pollfd { fd: udp_fd, events: libc::POLLIN, revents: 0 },
        ];
        let rc = unsafe { libc::poll(fds.as_mut_ptr(), 2, TICK_MS) };
        if rc > 0 {
            // TUN -> jaringan
            if fds[0].revents & libc::POLLIN != 0 {
                loop {
                    let n = unsafe {
                        libc::read(tun_fd, in_buf.as_mut_ptr() as *mut libc::c_void, BUF)
                    };
                    if n <= 0 {
                        break;
                    }
                    match tunn.encapsulate(&in_buf[..n as usize], &mut out_buf) {
                        TunnResult::WriteToNetwork(pkt) => {
                            let mut tmp = pkt.to_vec();
                            send_udp(udp_fd, &mut tmp, &reserved);
                        }
                        _ => {}
                    }
                }
            }
            // Jaringan -> TUN
            if fds[1].revents & libc::POLLIN != 0 {
                loop {
                    let n = unsafe {
                        libc::recv(udp_fd, in_buf.as_mut_ptr() as *mut libc::c_void, BUF, 0)
                    };
                    if n <= 0 {
                        break;
                    }
                    let mut datagram = in_buf[..n as usize].to_vec();
                    strip_reserved(&mut datagram);
                    let mut result = tunn.decapsulate(None, &datagram, &mut out_buf);
                    loop {
                        match result {
                            TunnResult::WriteToNetwork(pkt) => {
                                let mut tmp = pkt.to_vec();
                                send_udp(udp_fd, &mut tmp, &reserved);
                                // boringtun: ulangi dengan datagram kosong
                                // sampai Done (menguras antrean internal).
                                result = tunn.decapsulate(None, &[], &mut out_buf);
                            }
                            TunnResult::WriteToTunnelV4(pkt, _) => {
                                write_tun(tun_fd, pkt);
                                break;
                            }
                            TunnResult::WriteToTunnelV6(pkt, _) => {
                                write_tun(tun_fd, pkt);
                                break;
                            }
                            _ => break,
                        }
                    }
                }
            }
        }
        // Timer berkala: retransmisi handshake, keepalive, rekey.
        if let TunnResult::WriteToNetwork(pkt) = tunn.update_timers(&mut out_buf) {
            let mut tmp = pkt.to_vec();
            send_udp(udp_fd, &mut tmp, &reserved);
        }
        let (age, tx, rx, _, _) = tunn.stats();
        stats.tx.store(tx as u64, Ordering::Relaxed);
        stats.rx.store(rx as u64, Ordering::Relaxed);
        stats.handshake_age_s.store(
            age.map(|d| d.as_secs() as i64).unwrap_or(-1),
            Ordering::Relaxed,
        );
    }
    stats.running.store(false, Ordering::SeqCst);
    unsafe {
        libc::close(tun_fd);
        libc::close(udp_fd);
    }
}

fn engine_start(
    tun_fd: i32,
    udp_fd: i32,
    private_key: [u8; 32],
    peer_public: [u8; 32],
    reserved: [u8; 3],
) -> bool {
    engine_stop();
    let (Some(tun_dup), Some(udp_dup)) = (dup_fd(tun_fd), dup_fd(udp_fd)) else {
        return false;
    };
    let stop = Arc::new(AtomicBool::new(false));
    let stats = Arc::new(Stats {
        pub(crate) handshake_age_s: AtomicI64::new(-1),
        // running dinyalakan sejak engine dibuat: Kotlin tidak boleh
        // menyimpulkan data plane mati hanya karena thread pompa belum
        // sempat jalan (race yang membatalkan handshake v0.1.0).
        pub(crate) running: AtomicBool::new(true),
        ..Default::default()
    });
    let stop2 = stop.clone();
    let stats2 = stats.clone();
    let handle = std::thread::spawn(move || {
        pump(tun_dup, udp_dup, private_key, peer_public, reserved, stop2, stats2)
    });
    *ENGINE.lock().unwrap() = Some(Engine { stop, stats, handle: Some(handle) });
    true
}

#[allow(clippy::too_many_arguments)]
fn engine_start_masque(
    tun_fd: i32,
    udp_fd: i32,
    ec_scalar: [u8; 32],
    ec_pub_point: Vec<u8>,
    pinned_spki_der: Vec<u8>,
    sni: String,
) -> bool {
    engine_stop();
    let (Some(tun_dup), Some(udp_dup)) = (dup_fd(tun_fd), dup_fd(udp_fd)) else {
        return false;
    };
    let stop = Arc::new(AtomicBool::new(false));
    let stats = Arc::new(Stats {
        handshake_age_s: AtomicI64::new(-1),
        running: AtomicBool::new(true),
        ..Default::default()
    });
    let stop2 = stop.clone();
    let stats2 = stats.clone();
    let handle = std::thread::spawn(move || {
        masque::pump_masque(
            tun_dup,
            udp_dup,
            ec_scalar,
            ec_pub_point,
            pinned_spki_der,
            sni,
            stop2,
            stats2,
        )
    });
    *ENGINE.lock().unwrap() = Some(Engine { stop, stats, handle: Some(handle) });
    true
}

fn engine_stop() {
    let engine = ENGINE.lock().unwrap().take();
    if let Some(mut e) = engine {
        e.stop.store(true, Ordering::SeqCst);
        if let Some(h) = e.handle.take() {
            let _ = h.join();
        }
    }
}

// ---------------------------------------------------------------- JNI

use jni::objects::{JByteArray, JClass};
use jni::sys::{jboolean, jint, jlongArray, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

fn read_key(env: &JNIEnv, arr: &JByteArray) -> Option<[u8; 32]> {
    let bytes = env.convert_byte_array(arr).ok()?;
    bytes.try_into().ok()
}

#[no_mangle]
pub extern "system" fn Java_id_warpku_NativeCore_derivePublicKey(
    env: JNIEnv,
    _class: JClass,
    private_key: JByteArray,
) -> jni::sys::jbyteArray {
    let Some(priv_bytes) = read_key(&env, &private_key) else {
        return std::ptr::null_mut();
    };
    let secret = StaticSecret::from(priv_bytes);
    let public = PublicKey::from(&secret);
    match env.byte_array_from_slice(public.as_bytes()) {
        Ok(arr) => arr.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_id_warpku_NativeCore_start(
    env: JNIEnv,
    _class: JClass,
    tun_fd: jint,
    udp_fd: jint,
    private_key: JByteArray,
    peer_public: JByteArray,
    reserved: JByteArray,
) -> jboolean {
    let (Some(priv_bytes), Some(peer_bytes)) =
        (read_key(&env, &private_key), read_key(&env, &peer_public))
    else {
        return JNI_FALSE;
    };
    let reserved_bytes = env.convert_byte_array(&reserved).unwrap_or_default();
    let mut res = [0u8; 3];
    for (i, b) in reserved_bytes.iter().take(3).enumerate() {
        res[i] = *b;
    }
    if engine_start(tun_fd, udp_fd, priv_bytes, peer_bytes, res) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_id_warpku_NativeCore_startMasque(
    mut env: JNIEnv,
    _class: JClass,
    tun_fd: jint,
    udp_fd: jint,
    ec_scalar: JByteArray,
    ec_pub_point: JByteArray,
    pinned_spki_der: JByteArray,
    sni: jni::objects::JString,
) -> jboolean {
    let Some(scalar) = read_key(&env, &ec_scalar) else {
        return JNI_FALSE;
    };
    let Ok(pub_point) = env.convert_byte_array(&ec_pub_point) else {
        return JNI_FALSE;
    };
    let Ok(pinned) = env.convert_byte_array(&pinned_spki_der) else {
        return JNI_FALSE;
    };
    let sni: String = match env.get_string(&sni) {
        Ok(v) => v.into(),
        Err(_) => return JNI_FALSE,
    };
    if engine_start_masque(tun_fd, udp_fd, scalar, pub_point, pinned, sni) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_id_warpku_NativeCore_stop(_env: JNIEnv, _class: JClass) {
    engine_stop();
}

/// [tx_bytes, rx_bytes, handshake_age_detik (-1 bila belum), running 0/1]
#[no_mangle]
pub extern "system" fn Java_id_warpku_NativeCore_stats(
    env: JNIEnv,
    _class: JClass,
) -> jlongArray {
    let values: [i64; 4] = {
        let guard = ENGINE.lock().unwrap();
        match guard.as_ref() {
            Some(e) => [
                e.stats.tx.load(Ordering::Relaxed) as i64,
                e.stats.rx.load(Ordering::Relaxed) as i64,
                e.stats.handshake_age_s.load(Ordering::Relaxed),
                if e.stats.running.load(Ordering::Relaxed) { 1 } else { 0 },
            ],
            None => [0, 0, -1, 0],
        }
    };
    match env.new_long_array(4) {
        Ok(arr) => {
            let _ = env.set_long_array_region(&arr, 0, &values);
            arr.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reserved_ditulis_dan_dinolkan() {
        let mut pkt = vec![1u8, 0, 0, 0, 9, 9, 9];
        patch_reserved(&mut pkt, &[0xAA, 0xBB, 0xCC]);
        assert_eq!(&pkt[1..4], &[0xAA, 0xBB, 0xCC]);
        assert_eq!(pkt[0], 1);
        assert_eq!(pkt[4], 9);
        strip_reserved(&mut pkt);
        assert_eq!(&pkt[1..4], &[0, 0, 0]);
    }

    #[test]
    fn paket_pendek_tidak_panik() {
        let mut pkt = vec![1u8, 2];
        patch_reserved(&mut pkt, &[1, 2, 3]);
        strip_reserved(&mut pkt);
        assert_eq!(pkt, vec![1, 2]);
    }
}
