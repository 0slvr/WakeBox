use base64::{engine::general_purpose::STANDARD, Engine};
use cbc::cipher::{block_padding::Pkcs7, BlockEncryptMut, KeyIvInit};
use hmac::{Hmac, Mac};
use rand::RngCore;
use sha2::{Digest, Sha256};

const ALPHA: &[u8] = b"ABCDEFGHJKMNPQRSTUVWXYZ23456789";
pub const USER: &str = "wakebox";
pub const INVITE_USER: &str = "wakebox-invite";

pub fn hex(b: &[u8]) -> String {
    b.iter().map(|x| format!("{:02x}", x)).collect()
}

fn stretch(prefix: &str, user: &str, pass: &str) -> Vec<u8> {
    let u = user.trim().to_lowercase();
    let salt = format!("{}:{}", prefix, u);
    let mut h = Sha256::digest(format!("{}:{}:{}", prefix, u, pass).as_bytes()).to_vec();
    for _ in 0..20000 {
        let mut d = Sha256::new();
        d.update(&h);
        d.update(salt.as_bytes());
        h = d.finalize().to_vec();
    }
    h
}

pub fn key_for(user: &str, pass: &str) -> String {
    hex(&stretch("wakebox-key-v1", user, pass))
}

pub fn topic_for(user: &str, pass: &str) -> String {
    format!("wb{}", hex(&stretch("wakebox-v1", user, pass)[..20]))
}

pub fn hmac_hex(key: &str, data: &str) -> String {
    let mut m = Hmac::<Sha256>::new_from_slice(key.as_bytes()).expect("any key length");
    m.update(data.as_bytes());
    hex(&m.finalize().into_bytes())
}

/// Server clock minus this computer's clock, in seconds.
static CLOCK_OFFSET: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(0);

pub fn set_clock_offset(secs: i64) {
    CLOCK_OFFSET.store(secs, std::sync::atomic::Ordering::Relaxed);
}

pub fn sign(key: &str, body: &str) -> String {
    let now = chrono::Utc::now().timestamp() + CLOCK_OFFSET.load(std::sync::atomic::Ordering::Relaxed);
    let payload = format!("{}|{}", body, now);
    let sig = hmac_hex(key, &payload);
    format!("{}|{}", payload, sig)
}

#[derive(PartialEq, Debug)]
pub enum Check {
    Ok,
    Unsigned,
    BadSig,
    BadTime,
}

/// Signature and time only; the caller remembers signatures to stop replays.
pub fn verify(key: &str, msg: &str, server_time: i64) -> Check {
    let Some((payload, sig)) = msg.rsplit_once('|') else { return Check::Unsigned };
    let Some((_, ts)) = payload.rsplit_once('|') else { return Check::Unsigned };
    let Ok(ts) = ts.parse::<i64>() else { return Check::Unsigned };
    if sig.len() != 64 {
        return Check::Unsigned;
    }
    let expect = hmac_hex(key, payload);
    let diff = expect.bytes().zip(sig.bytes()).fold(0u8, |a, (x, y)| a | (x ^ y));
    if diff != 0 {
        return Check::BadSig;
    }
    let now = if server_time > 0 { server_time } else { chrono::Utc::now().timestamp() };
    if now.abs_diff(ts) > 120 {
        return Check::BadTime;
    }
    Check::Ok
}

/// Same format as Crypto.sealEmail in the app: base64(iv + AES-CBC + HMAC).
pub fn seal(name: &str, pw: &str, text: &str) -> String {
    let pw_hex = hex(&Sha256::digest(pw.as_bytes()));
    let salt = format!("wakebox-un-v1:{}", name.trim().to_lowercase());
    let mut k = [0u8; 64];
    pbkdf2::pbkdf2_hmac::<sha1::Sha1>(pw_hex.as_bytes(), salt.as_bytes(), 150000, &mut k);
    let mut iv = [0u8; 16];
    rand::thread_rng().fill_bytes(&mut iv);
    let ct = cbc::Encryptor::<aes::Aes256>::new_from_slices(&k[..32], &iv)
        .expect("key and iv sizes")
        .encrypt_padded_vec_mut::<Pkcs7>(text.as_bytes());
    let mut body = iv.to_vec();
    body.extend(ct);
    let mut m = Hmac::<Sha256>::new_from_slice(&k[32..]).expect("any key length");
    m.update(&body);
    let tag = m.finalize().into_bytes();
    body.extend_from_slice(&tag);
    STANDARD.encode(body)
}

/// Reverse of `seal`; None for a wrong password.
pub fn open(name: &str, pw: &str, blob: &str) -> Option<String> {
    use cbc::cipher::BlockDecryptMut;
    let all = STANDARD.decode(blob).ok()?;
    if all.len() < 64 {
        return None;
    }
    let pw_hex = hex(&Sha256::digest(pw.as_bytes()));
    let salt = format!("wakebox-un-v1:{}", name.trim().to_lowercase());
    let mut k = [0u8; 64];
    pbkdf2::pbkdf2_hmac::<sha1::Sha1>(pw_hex.as_bytes(), salt.as_bytes(), 150000, &mut k);
    let (body, tag) = all.split_at(all.len() - 32);
    let mut m = Hmac::<Sha256>::new_from_slice(&k[32..]).expect("any key length");
    m.update(body);
    m.verify_slice(tag).ok()?;
    let text = cbc::Decryptor::<aes::Aes256>::new_from_slices(&k[..32], &body[..16])
        .ok()?
        .decrypt_padded_vec_mut::<Pkcs7>(&body[16..])
        .ok()?;
    String::from_utf8(text).ok()
}

pub fn new_code() -> String {
    let mut r = rand::rngs::OsRng;
    (0..12)
        .map(|_| ALPHA[rand::Rng::gen_range(&mut r, 0..ALPHA.len())] as char)
        .collect()
}

pub fn dashed(c: &str) -> String {
    if c.len() == 12 {
        format!("{}-{}-{}", &c[..4], &c[4..8], &c[8..])
    } else {
        c.to_string()
    }
}

pub fn clean_code(s: &str) -> Option<String> {
    let c: String = s.to_uppercase().chars().filter(|c| c.is_ascii_alphanumeric()).collect();
    (c.len() == 12 && c.bytes().all(|b| ALPHA.contains(&b))).then_some(c)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opens_what_it_seals() {
        let s = seal("ali", "secret123", "a@b.com");
        assert_eq!(open("ali", "secret123", &s).as_deref(), Some("a@b.com"));
        assert_eq!(open("ali", "wrong", &s), None);
    }

    #[test]
    fn matches_the_android_app() {
        assert_eq!(key_for("WakeBox", "ABCDEFGHJKMN"), "cf3a85c89badd1219d0f4f97e13e36e5d273ddc707e199bd73572b383c799b8f");
        assert_eq!(topic_for("wakebox", "ABCDEFGHJKMN"), "wb3bc5f1499591f5c3a83391c75536f17dcf97509e");
        assert_eq!(verify("k", "PING|a|1000|bd8a4f82ab8efb7c700c8458573ddb322c6c7db8b53d86f167967ba0d0c07ec5", 1000), Check::Ok);
        assert_eq!(verify("k", "PING|a|1000|bd8a4f82ab8efb7c700c8458573ddb322c6c7db8b53d86f167967ba0d0c07ec5", 2000), Check::BadTime);
    }
}
