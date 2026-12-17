//! Local addresses, QR payload and mDNS advertisement.

use mdns_sd::{ServiceDaemon, ServiceInfo};
use std::net::{IpAddr, Ipv4Addr};

/// Usable LAN IPv4 addresses, best first.
pub fn local_ips() -> Vec<Ipv4Addr> {
    let mut v: Vec<(u8, Ipv4Addr)> = Vec::new();
    if let Ok(ifs) = if_addrs::get_if_addrs() {
        for i in ifs {
            let name = i.name.to_lowercase();
            if i.is_loopback()
                || name.starts_with("docker")
                || name.starts_with("veth")
                || name.starts_with("br-")
                || name.starts_with("virbr")
                || name.contains("vmware")
                || name.contains("virtualbox")
                || name.contains("wsl")
                || name.contains("hyper-v")
            {
                continue;
            }
            if let IpAddr::V4(ip) = i.ip() {
                if ip.is_link_local() || ip.is_unspecified() {
                    continue;
                }
                let o = ip.octets();
                // Prefer typical home Wi-Fi / hotspot ranges
                let rank = if o[0] == 192 && o[1] == 168 {
                    0
                } else if o[0] == 10 {
                    1
                } else if o[0] == 172 && (16..32).contains(&o[1]) {
                    2
                } else {
                    3
                };
                v.push((rank, ip));
            }
        }
    }
    v.sort();
    v.dedup();
    v.into_iter().map(|(_, ip)| ip).collect()
}

fn pct(s: &str) -> String {
    let mut o = String::new();
    for b in s.bytes() {
        if b.is_ascii_alphanumeric() || b"-_.~".contains(&b) {
            o.push(b as char);
        } else {
            o.push_str(&format!("%{b:02X}"));
        }
    }
    o
}

pub fn qr_payload(ips: &[Ipv4Addr], port: u16, pin: &str, name: &str) -> String {
    let hosts: Vec<String> = ips.iter().map(|i| i.to_string()).collect();
    format!("linklens://connect?h={}&p={}&k={}&n={}", hosts.join(","), port, pin, pct(name))
}

pub fn qr_svg(data: &str) -> String {
    use qrcode::render::svg;
    match qrcode::QrCode::with_error_correction_level(data, qrcode::EcLevel::M) {
        Ok(code) => code
            .render::<svg::Color>()
            .min_dimensions(220, 220)
            .quiet_zone(true)
            .dark_color(svg::Color("#0f172a"))
            .light_color(svg::Color("#ffffff"))
            .build(),
        Err(_) => String::new(),
    }
}

pub struct Advertiser {
    daemon: ServiceDaemon,
    fullname: String,
}

impl Advertiser {
    pub fn start(pc_name: &str, id: &str, port: u16) -> anyhow::Result<Self> {
        let daemon = ServiceDaemon::new()?;
        let host = format!("linklens-{id}.local.");
        let props = [
            ("v", crate::protocol::PROTO_VERSION.to_string()),
            ("id", id.to_string()),
            ("name", pc_name.to_string()),
        ];
        let ips: Vec<IpAddr> = local_ips().into_iter().map(IpAddr::V4).collect();
        let instance: String = pc_name.chars().filter(|c| *c != '.').take(50).collect();
        let info = ServiceInfo::new(
            crate::protocol::SERVICE_TYPE,
            if instance.is_empty() { "LinkLens PC" } else { &instance },
            &host,
            &ips[..],
            port,
            &props[..],
        )?
        .enable_addr_auto();
        let fullname = info.get_fullname().to_string();
        daemon.register(info)?;
        log::info!("mDNS: advertising {fullname} on port {port}");
        Ok(Self { daemon, fullname })
    }
}

impl Drop for Advertiser {
    fn drop(&mut self) {
        let _ = self.daemon.unregister(&self.fullname);
        let _ = self.daemon.shutdown();
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn payload() {
        let p = super::qr_payload(&["192.168.1.5".parse().unwrap()], 47321, "123456", "My PC");
        assert_eq!(p, "linklens://connect?h=192.168.1.5&p=47321&k=123456&n=My%20PC");
        assert!(super::qr_svg(&p).starts_with("<?xml"));
    }
}
