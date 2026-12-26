//! Password-protected backup text, the same format as Backup.java in the app.

use crate::boxes::{self, Boxes, Data};
use crate::config::Config;
use crate::host;
use aes::Aes256;
use base64::{engine::general_purpose::STANDARD, Engine};
use cbc::cipher::{block_padding::Pkcs7, BlockDecryptMut, BlockEncryptMut, KeyIvInit};
use hmac::{Hmac, Mac};
use rand::RngCore;
use serde_json::{json, Map, Value};
use sha2::Sha256;

const HEAD: &str = "WB1:";

fn derive(password: &str, salt: &[u8]) -> [u8; 64] {
    let mut k = [0u8; 64];
    pbkdf2::pbkdf2_hmac::<sha1::Sha1>(password.as_bytes(), salt, 20000, &mut k);
    k
}

fn signer(keys: &[u8], data: &[u8]) -> Hmac<Sha256> {
    let mut m = Hmac::<Sha256>::new_from_slice(&keys[32..]).expect("any key length");
    m.update(data);
    m
}

/// One box under the app's setting names. The app keeps a controller's computers as JSON
/// in "pcs" and a home box's as a "name,mac,ip;" list in "boxpcs".
fn to_app(d: &Data) -> Map<String, Value> {
    let mut m = Map::new();
    let mut put = |k: &str, v: &str| {
        m.insert(k.into(), v.into());
    };
    put("user", crate::crypto::USER);
    put("topic", &d.topic);
    put("key", &d.key);
    put("boxcode", &d.code);
    put("boxsched", &d.sched);
    if d.remote {
        put("mode", "controller");
        let list: Vec<Value> = host::pcs(&d.pcs).into_iter().map(|p| json!({"n": p.0, "m": p.1, "i": p.2})).collect();
        put("pcs", &Value::from(list).to_string());
    } else {
        put("mode", "host");
        put("boxpcs", &d.pcs);
    }
    m
}

fn from_app(v: &Value) -> Data {
    let s = |k: &str| v[k].as_str().unwrap_or("").to_string();
    let remote = s("mode") != "host";
    let pcs = if remote {
        let list: Vec<Value> = serde_json::from_str(&s("pcs")).unwrap_or_default();
        let items: Vec<_> = list
            .iter()
            .map(|p| (p["n"].as_str().unwrap_or("PC").replace([',', ';'], " "),
                      p["m"].as_str().unwrap_or("").to_string(),
                      p["i"].as_str().unwrap_or("").to_string()))
            .collect();
        host::encode(&items)
    } else {
        s("boxpcs")
    };
    Data { topic: s("topic"), key: s("key"), code: s("boxcode"), sched: s("boxsched"), pcs, remote,
           ..Data::default() }
}

pub fn export(c: &Config, password: &str) -> String {
    let mut m = if c.guest {
        let mut m = to_app(&Data { pcs: c.pcs.clone(), remote: true, ..Data::default() });
        m.retain(|k, _| k == "mode" || k == "pcs");
        m.insert("guest".into(), true.into());
        m
    } else {
        // parking the box on screen into a copy of the list
        let mut copy = c.clone();
        let shown = copy.boxes.active.clone();
        let mut list = Vec::new();
        for i in 0..copy.boxes.list.len() {
            let id = copy.boxes.list[i].id.clone();
            boxes::switch_to(&mut copy, &id);
            let e = &copy.boxes.list[i];
            let d = Data { topic: copy.topic.clone(), key: copy.key.clone(), code: copy.code.clone(),
                           pcs: copy.pcs.clone(), sched: copy.sched.clone(), remote: copy.remote, ..Data::default() };
            list.push(json!({"id": e.id, "name": e.name, "home": e.home, "main": e.main, "data": to_app(&d)}));
        }
        boxes::switch_to(&mut copy, &shown);
        let mut m = to_app(&Data { topic: c.topic.clone(), key: c.key.clone(), code: c.code.clone(),
                                   pcs: c.pcs.clone(), sched: c.sched.clone(), remote: c.remote, ..Data::default() });
        if !list.is_empty() {
            m.insert("boxes".into(), Value::from(list).to_string().into());
            m.insert("box_id".into(), shown.into());
        }
        m
    };
    let items: Vec<Value> = std::mem::take(&mut m)
        .into_iter()
        .map(|(k, v)| json!({"k": k, "t": if v.is_boolean() { "b" } else { "s" }, "v": v}))
        .collect();
    let (mut salt, mut iv) = ([0u8; 16], [0u8; 16]);
    rand::thread_rng().fill_bytes(&mut salt);
    rand::thread_rng().fill_bytes(&mut iv);
    let keys = derive(password, &salt);
    let data = cbc::Encryptor::<Aes256>::new_from_slices(&keys[..32], &iv)
        .expect("sizes are fixed")
        .encrypt_padded_vec_mut::<Pkcs7>(Value::from(items).to_string().as_bytes());
    let mut out = [&salt[..], &iv[..], &data[..]].concat();
    let sig = signer(&keys, &out).finalize().into_bytes();
    out.extend_from_slice(&sig);
    format!("{}{}", HEAD, STANDARD.encode(out))
}

fn open(text: &str, password: &str) -> Option<Value> {
    let t: String = text.split_whitespace().collect();
    let raw = STANDARD.decode(t.strip_prefix(HEAD)?).ok()?;
    if raw.len() < 80 {
        return None;
    }
    let (body, sig) = raw.split_at(raw.len() - 32);
    let keys = derive(password, &body[..16]);
    signer(&keys, body).verify_slice(sig).ok()?;
    let plain = cbc::Decryptor::<Aes256>::new_from_slices(&keys[..32], &body[16..32])
        .ok()?
        .decrypt_padded_vec_mut::<Pkcs7>(&body[32..])
        .ok()?;
    let items: Vec<Value> = serde_json::from_slice(&plain).ok()?;
    Some(Value::Object(items.iter().filter_map(|o| Some((o["k"].as_str()?.to_string(), o["v"].clone()))).collect()))
}

/// Replaces the boxes and computers. False (and nothing changes) on a wrong text or password.
pub fn restore(c: &mut Config, text: &str, password: &str) -> bool {
    let Some(v) = open(text, password) else { return false };
    let guest = v["guest"].as_bool().unwrap_or(false);
    let d = from_app(&v);
    if !guest && (d.topic.is_empty() || d.key.is_empty()) {
        return false;
    }
    let mut new = Boxes { active: v["box_id"].as_str().unwrap_or("").to_string(), ..Boxes::default() };
    let raw: Vec<Value> = serde_json::from_str(v["boxes"].as_str().unwrap_or("[]")).unwrap_or_default();
    for e in raw {
        let s = |k: &str| e[k].as_str().unwrap_or("").to_string();
        new.list.push(boxes::Entry { id: s("id"), name: s("name"), home: s("home"),
                                     main: e["main"].as_bool().unwrap_or(false), data: from_app(&e["data"]) });
    }
    // the box in use is the top-level one, its parked copy may be old
    if let Some(e) = new.list.iter_mut().find(|e| e.id == new.active) {
        e.data = d.clone();
    }
    if guest {
        *c = Config { pcs: d.pcs, seen: std::mem::take(&mut c.seen), backup: c.backup.clone(), ..Config::guest() };
        return true;
    }
    (c.topic, c.key, c.code, c.pcs, c.sched, c.remote) = (d.topic, d.key, d.code, d.pcs, d.sched, d.remote);
    (c.pcs_dirty, c.sched_dirty, c.guest, c.boxes) = (false, false, false, new);
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn round_trip() {
        let mut a = Config { topic: "wbt".into(), key: "k".into(), code: "C".into(),
                             pcs: "PC,AA:BB:CC:DD:EE:FF,".into(), remote: true, ..Config::default() };
        boxes::ensure(&mut a);
        let text = export(&a, "secret");
        let mut b = Config::default();
        assert!(!restore(&mut b, &text, "wrong"));
        assert!(restore(&mut b, &text, "secret"));
        assert_eq!((b.topic, b.remote, b.boxes.list.len()), ("wbt".to_string(), true, 1));
        assert_eq!(host::pcs(&b.pcs), host::pcs(&a.pcs));
    }
}
