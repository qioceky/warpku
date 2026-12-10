//! Transport MASQUE (HTTP/3 CONNECT-IP) WarpKu.
//!
//! Fakta protokol (sumber publik non-Lintas, dicatat di SPEC.md):
//! - QUIC ke endpoint enrollment port 443, SNI
//!   consumer-masque.cloudflareclient.com, ALPN h3, datagram aktif.
//! - Autentikasi TLS memakai sertifikat klien self-signed yang dibuat
//!   baru tiap koneksi dari kunci EC P-256 hasil enrollment; server
//!   memverifikasi kunci publiknya terhadap yang didaftarkan via API.
//! - Sertifikat server dipin ke kunci publik endpoint dari respons
//!   enrollment (peers[0].public_key), bukan CA publik.
//! - Permintaan CONNECT dengan :protocol "cf-connect-ip",
//!   :authority "cloudflareaccess.com", :path "/". Server tidak
//!   mengiklankan rute/alamat (non-RFC 9484); paket IP langsung
//!   dikirim sebagai HTTP datagram dengan Context ID 0 (RFC 9484/9297).

use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use boring::asn1::Asn1Time;
use boring::bn::BigNum;
use boring::ec::{EcGroup, EcKey, EcPoint};
use boring::hash::MessageDigest;
use boring::nid::Nid;
use boring::pkey::PKey;
use boring::ssl::{SslAlert, SslContextBuilder, SslMethod, SslVerifyError, SslVerifyMode};
use boring::x509::{X509Builder, X509NameBuilder};

use crate::Stats;

const BUF: usize = 65535;
const MAX_UDP: usize = 1350;

/// Encode varint QUIC (RFC 9000) untuk Context ID datagram.
pub fn encode_varint(mut v: u64, out: &mut Vec<u8>) {
    if v < 64 {
        out.push(v as u8);
    } else if v < 16384 {
        v |= 0x4000;
        out.extend_from_slice(&(v as u16).to_be_bytes());
    } else if v < 1_073_741_824 {
        v |= 0x8000_0000;
        out.extend_from_slice(&(v as u32).to_be_bytes());
    } else {
        v |= 0xc000_0000_0000_0000;
        out.extend_from_slice(&v.to_be_bytes());
    }
}

/// Decode varint QUIC; mengembalikan (nilai, byte terpakai).
pub fn decode_varint(buf: &[u8]) -> Option<(u64, usize)> {
    let first = *buf.first()?;
    let len = 1usize << (first >> 6);
    if buf.len() < len {
        return None;
    }
    let mut v = (first & 0x3f) as u64;
    for &b in &buf[1..len] {
        v = (v << 8) | b as u64;
    }
    Some((v, len))
}

/// Bungkus paket IP menjadi payload datagram CONNECT-IP (Context ID 0).
pub fn wrap_datagram(packet: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(packet.len() + 1);
    encode_varint(0, &mut out);
    out.extend_from_slice(packet);
    out
}

/// Lepas Context ID dari payload datagram; hanya Context ID 0 (paket IP)
/// yang diterima, sisanya dibuang.
pub fn unwrap_datagram(payload: &[u8]) -> Option<&[u8]> {
    let (context_id, used) = decode_varint(payload)?;
    if context_id != 0 {
        return None;
    }
    let packet = &payload[used..];
    if packet.is_empty() {
        return None;
    }
    Some(packet)
}

fn ec_key(scalar: &[u8; 32], pub_point: &[u8]) -> Option<PKey<boring::pkey::Private>> {
    let group = EcGroup::from_curve_name(Nid::X9_62_PRIME256V1).ok()?;
    let mut ctx = boring::bn::BigNumContext::new().ok()?;
    let point = EcPoint::from_bytes(&group, pub_point, &mut ctx).ok()?;
    let priv_bn = BigNum::from_slice(scalar).ok()?;
    let ec = EcKey::from_private_components(&group, &priv_bn, &point).ok()?;
    ec.check_key().ok()?;
    PKey::from_ec_key(ec).ok()
}

/// Sertifikat klien self-signed baru (serial 0, berlaku 24 jam),
/// mengikuti perilaku klien resmi yang terdokumentasi publik.
fn self_signed_cert(pkey: &PKey<boring::pkey::Private>) -> Option<boring::x509::X509> {
    let mut builder = X509Builder::new().ok()?;
    builder.set_version(2).ok()?;
    let serial = boring::asn1::Asn1Integer::from_bn(&BigNum::from_u32(0).ok()?).ok()?;
    builder.set_serial_number(&serial).ok()?;
    let not_before = Asn1Time::days_from_now(0).ok()?;
    let not_after = Asn1Time::days_from_now(1).ok()?;
    builder.set_not_before(&not_before).ok()?;
    builder.set_not_after(&not_after).ok()?;
    let mut name = X509NameBuilder::new().ok()?;
    name.append_entry_by_nid(Nid::COMMONNAME, "WarpKu").ok()?;
    let name = name.build();
    builder.set_subject_name(&name).ok()?;
    builder.set_issuer_name(&name).ok()?;
    builder.set_pubkey(pkey).ok()?;
    builder.sign(pkey, MessageDigest::sha256()).ok()?;
    Some(builder.build())
}

fn sock_addr(fd: i32, peer: bool) -> Option<SocketAddr> {
    unsafe {
        let mut storage: libc::sockaddr_storage = std::mem::zeroed();
        let mut len = std::mem::size_of::<libc::sockaddr_storage>() as libc::socklen_t;
        let rc = if peer {
            libc::getpeername(fd, &mut storage as *mut _ as *mut libc::sockaddr, &mut len)
        } else {
            libc::getsockname(fd, &mut storage as *mut _ as *mut libc::sockaddr, &mut len)
        };
        if rc != 0 {
            return None;
        }
        match storage.ss_family as i32 {
            libc::AF_INET => {
                let sin = &*(&storage as *const _ as *const libc::sockaddr_in);
                let ip = Ipv4Addr::from(u32::from_be(sin.sin_addr.s_addr));
                Some(SocketAddr::new(IpAddr::V4(ip), u16::from_be(sin.sin_port)))
            }
            libc::AF_INET6 => {
                let sin6 = &*(&storage as *const _ as *const libc::sockaddr_in6);
                let ip = Ipv6Addr::from(sin6.sin6_addr.s6_addr);
                Some(SocketAddr::new(IpAddr::V6(ip), u16::from_be(sin6.sin6_port)))
            }
            _ => None,
        }
    }
}

fn random_bytes(out: &mut [u8]) {
    if let Ok(mut f) = std::fs::File::open("/dev/urandom") {
        use std::io::Read;
        let _ = f.read_exact(out);
    }
}

#[allow(clippy::too_many_arguments)]
pub fn pump_masque(
    tun_fd: i32,
    udp_fd: i32,
    ec_scalar: [u8; 32],
    ec_pub_point: Vec<u8>,
    pinned_spki_der: Vec<u8>,
    sni: String,
    stop: Arc<AtomicBool>,
    stats: Arc<Stats>,
) {
    let hasil = pump_inner(
        tun_fd,
        udp_fd,
        &ec_scalar,
        &ec_pub_point,
        pinned_spki_der,
        &sni,
        &stop,
        &stats,
    );
    let _ = hasil;
    stats.running.store(false, Ordering::SeqCst);
    stats.handshake_age_s.store(-1, Ordering::Relaxed);
    unsafe {
        libc::close(tun_fd);
        libc::close(udp_fd);
    }
}

#[allow(clippy::too_many_arguments)]
fn pump_inner(
    tun_fd: i32,
    udp_fd: i32,
    ec_scalar: &[u8; 32],
    ec_pub_point: &[u8],
    pinned_spki_der: Vec<u8>,
    sni: &str,
    stop: &Arc<AtomicBool>,
    stats: &Arc<Stats>,
) -> Option<()> {
    crate::set_nonblocking(tun_fd);
    crate::set_nonblocking(udp_fd);

    let pkey = ec_key(ec_scalar, ec_pub_point)?;
    let cert = self_signed_cert(&pkey)?;

    let mut ssl_builder = SslContextBuilder::new(SslMethod::tls()).ok()?;
    ssl_builder.set_certificate(&cert).ok()?;
    ssl_builder.set_private_key(&pkey).ok()?;
    ssl_builder.check_private_key().ok()?;
    // Pinning: kunci publik sertifikat server harus persis kunci
    // endpoint dari respons enrollment.
    ssl_builder.set_custom_verify_callback(SslVerifyMode::PEER, move |ssl| {
        let peer = ssl
            .peer_certificate()
            .ok_or(SslVerifyError::Invalid(SslAlert::CERTIFICATE_REQUIRED))?;
        let spki = peer
            .public_key()
            .and_then(|k| k.public_key_to_der())
            .map_err(|_| SslVerifyError::Invalid(SslAlert::BAD_CERTIFICATE))?;
        if spki == pinned_spki_der {
            Ok(())
        } else {
            Err(SslVerifyError::Invalid(SslAlert::BAD_CERTIFICATE))
        }
    });

    let mut config =
        quiche::Config::with_boring_ssl_ctx_builder(quiche::PROTOCOL_VERSION, ssl_builder)
            .ok()?;
    config.verify_peer(true);
    config
        .set_application_protos(quiche::h3::APPLICATION_PROTOCOL)
        .ok()?;
    config.set_max_idle_timeout(30_000);
    config.set_max_recv_udp_payload_size(MAX_UDP);
    config.set_max_send_udp_payload_size(MAX_UDP);
    config.set_initial_max_data(10_000_000);
    config.set_initial_max_stream_data_bidi_local(1_000_000);
    config.set_initial_max_stream_data_bidi_remote(1_000_000);
    config.set_initial_max_stream_data_uni(1_000_000);
    config.set_initial_max_streams_bidi(10);
    config.set_initial_max_streams_uni(10);
    config.set_disable_active_migration(true);
    config.enable_dgram(true, 1024, 1024);

    let local = sock_addr(udp_fd, false)?;
    let peer = sock_addr(udp_fd, true)?;

    // Connection ID 20 byte: backend sesekali menutup koneksi dengan
    // PROTOCOL_VIOLATION bila CID klien lebih pendek (terdokumentasi
    // pada implementasi publik usque).
    let mut scid_bytes = [0u8; 20];
    random_bytes(&mut scid_bytes);
    let scid = quiche::ConnectionId::from_ref(&scid_bytes);
    let mut conn = quiche::connect(Some(sni), &scid, local, peer, &mut config).ok()?;

    let h3_config = quiche::h3::Config::new().ok()?;
    let mut h3: Option<quiche::h3::Connection> = None;
    let mut connect_stream: Option<u64> = None;
    let mut terhubung_sejak: Option<Instant> = None;
    let mut ping_terakhir = Instant::now();

    let mut in_buf = vec![0u8; BUF];
    let mut out_buf = vec![0u8; MAX_UDP];

    while !stop.load(Ordering::SeqCst) {
        // Kirim semua paket QUIC yang antre.
        loop {
            match conn.send(&mut out_buf) {
                Ok((write, _info)) => {
                    let rc = unsafe {
                        libc::send(
                            udp_fd,
                            out_buf.as_ptr() as *const libc::c_void,
                            write,
                            0,
                        )
                    };
                    if rc < 0 {
                        break;
                    }
                }
                Err(quiche::Error::Done) => break,
                Err(_) => break,
            }
        }

        if conn.is_closed() {
            break;
        }

        // Buat koneksi HTTP/3 + permintaan CONNECT-IP setelah QUIC jadi.
        if conn.is_established() && h3.is_none() {
            h3 = quiche::h3::Connection::with_transport(&mut conn, &h3_config).ok();
            if let Some(h3_conn) = h3.as_mut() {
                let req = vec![
                    quiche::h3::Header::new(b":method", b"CONNECT"),
                    quiche::h3::Header::new(b":protocol", b"cf-connect-ip"),
                    quiche::h3::Header::new(b":scheme", b"https"),
                    quiche::h3::Header::new(b":authority", b"cloudflareaccess.com"),
                    quiche::h3::Header::new(b":path", b"/"),
                    quiche::h3::Header::new(b"user-agent", b""),
                ];
                connect_stream = h3_conn.send_request(&mut conn, &req, false).ok();
                if connect_stream.is_none() {
                    break;
                }
            }
        }

        // Proses event HTTP/3.
        if let Some(h3_conn) = h3.as_mut() {
            loop {
                match h3_conn.poll(&mut conn) {
                    Ok((stream_id, quiche::h3::Event::Headers { list, .. })) => {
                        use quiche::h3::NameValue;
                        let status_ok = list.iter().any(|h| {
                            h.name() == b":status" && h.value() == b"200"
                        });
                        if Some(stream_id) == connect_stream && status_ok {
                            if terhubung_sejak.is_none() {
                                terhubung_sejak = Some(Instant::now());
                            }
                        } else if Some(stream_id) == connect_stream {
                            // CONNECT ditolak server.
                            return Some(());
                        }
                    }
                    Ok((stream_id, quiche::h3::Event::Data)) => {
                        // Capsule kontrol dibaca dan diabaikan: server
                        // WARP tidak mengiklankan rute/alamat.
                        while h3_conn
                            .recv_body(&mut conn, stream_id, &mut in_buf)
                            .is_ok()
                        {}
                    }
                    Ok((_flow, quiche::h3::Event::Datagram)) => {
                        loop {
                            match h3_conn.recv_dgram(&mut conn, &mut in_buf) {
                                Ok((len, _flow_id, flow_id_len)) => {
                                    if len > flow_id_len {
                                        if let Some(packet) =
                                            unwrap_datagram(&in_buf[flow_id_len..len])
                                        {
                                            let packet = packet.to_vec();
                                            crate::write_tun(tun_fd, &packet);
                                            stats.rx.fetch_add(
                                                packet.len() as u64,
                                                Ordering::Relaxed,
                                            );
                                        }
                                    }
                                }
                                Err(_) => break,
                            }
                        }
                    }
                    Ok((stream_id, quiche::h3::Event::Finished)) => {
                        if Some(stream_id) == connect_stream {
                            return Some(());
                        }
                    }
                    Ok((stream_id, quiche::h3::Event::Reset(_))) => {
                        if Some(stream_id) == connect_stream {
                            return Some(());
                        }
                    }
                    Ok((_, quiche::h3::Event::GoAway)) => return Some(()),
                    Err(quiche::h3::Error::Done) => break,
                    Err(_) => break,
                }
            }
        }

        // Umur koneksi untuk UI (pengganti umur handshake WireGuard).
        stats.handshake_age_s.store(
            terhubung_sejak
                .map(|t| t.elapsed().as_secs() as i64)
                .unwrap_or(-1),
            Ordering::Relaxed,
        );

        // Keepalive: PING berkala agar idle-timeout tidak memutus.
        if terhubung_sejak.is_some() && ping_terakhir.elapsed() > Duration::from_secs(15) {
            let _ = conn.send_ack_eliciting();
            ping_terakhir = Instant::now();
        }

        let timeout_ms = conn
            .timeout()
            .map(|d| d.as_millis().min(100) as i32)
            .unwrap_or(100);
        let mut fds = [
            libc::pollfd {
                fd: tun_fd,
                events: libc::POLLIN,
                revents: 0,
            },
            libc::pollfd {
                fd: udp_fd,
                events: libc::POLLIN,
                revents: 0,
            },
        ];
        let rc = unsafe { libc::poll(fds.as_mut_ptr(), 2, timeout_ms.max(1)) };
        if rc == 0 {
            conn.on_timeout();
            continue;
        }
        if rc < 0 {
            continue;
        }

        // Jaringan -> QUIC.
        if fds[1].revents & libc::POLLIN != 0 {
            loop {
                let n = unsafe {
                    libc::recv(udp_fd, in_buf.as_mut_ptr() as *mut libc::c_void, BUF, 0)
                };
                if n <= 0 {
                    break;
                }
                let recv_info = quiche::RecvInfo {
                    to: local,
                    from: peer,
                };
                let _ = conn.recv(&mut in_buf[..n as usize], recv_info);
            }
        }

        // TUN -> datagram CONNECT-IP (hanya setelah CONNECT 200).
        if fds[0].revents & libc::POLLIN != 0 {
            loop {
                let n = unsafe {
                    libc::read(tun_fd, in_buf.as_mut_ptr() as *mut libc::c_void, BUF)
                };
                if n <= 0 {
                    break;
                }
                if terhubung_sejak.is_none() {
                    continue;
                }
                if let (Some(h3_conn), Some(stream_id)) = (h3.as_mut(), connect_stream) {
                    let payload = wrap_datagram(&in_buf[..n as usize]);
                    // flow_id = quarter stream id.
                    if h3_conn.send_dgram(&mut conn, stream_id / 4, &payload).is_ok() {
                        stats.tx.fetch_add(n as u64, Ordering::Relaxed);
                    }
                }
            }
        }
    }

    let _ = conn.close(true, 0, b"bye");
    Some(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn varint_bolak_balik() {
        for v in [0u64, 1, 63, 64, 16383, 16384, 1_000_000, u32::MAX as u64] {
            let mut buf = Vec::new();
            encode_varint(v, &mut buf);
            let (decoded, used) = decode_varint(&buf).unwrap();
            assert_eq!(decoded, v);
            assert_eq!(used, buf.len());
        }
    }

    #[test]
    fn datagram_bungkus_lepas() {
        let packet = [0x45u8, 0, 0, 20, 1, 2, 3, 4];
        let wrapped = wrap_datagram(&packet);
        assert_eq!(wrapped[0], 0);
        assert_eq!(unwrap_datagram(&wrapped), Some(&packet[..]));
    }

    #[test]
    fn datagram_context_lain_dibuang() {
        let mut payload = Vec::new();
        encode_varint(2, &mut payload);
        payload.extend_from_slice(&[0x45, 0, 0, 20]);
        assert_eq!(unwrap_datagram(&payload), None);
        assert_eq!(unwrap_datagram(&[]), None);
        assert_eq!(unwrap_datagram(&[0]), None);
    }
}
