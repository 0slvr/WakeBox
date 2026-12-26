use serde_json::{json, Value};
use std::io::Write;
use std::path::PathBuf;

pub const RTDB: &str = "https://wakebox-b55dd-default-rtdb.europe-west1.firebasedatabase.app";
pub const NTFY: &str = "https://ntfy.sh";

#[derive(Clone, Default)]
pub struct Config {
    pub topic: String,
    pub key: String,
    /// Permanent box code; empty when signed in with username and password.
    pub code: String,
    pub pcs: String,
    pub sched: String,
    /// Signatures already used: (signature, unix seconds).
    pub seen: Vec<(String, i64)>,
    /// The online account: empty when not signed in.
    pub uid: String,
    pub refresh: String,
    pub email: String,
    /// The computers as the account last had them.
    pub acct_pcs: String,
    /// true: this computer controls another home box instead of being one.
    pub remote: bool,
    /// Changed here while controlling, and the box has not confirmed it yet.
    pub pcs_dirty: bool,
    pub sched_dirty: bool,
    /// Own backup server; empty means ntfy.sh.
    pub backup: String,
    /// The other boxes and homes.
    pub boxes: crate::boxes::Boxes,
    /// No account and no home box: only wakes computers on this network.
    pub guest: bool,
}

pub fn path() -> PathBuf {
    let base = std::env::var_os("APPDATA")
        .or_else(|| std::env::var_os("XDG_CONFIG_HOME"))
        .map(PathBuf::from)
        .unwrap_or_else(|| PathBuf::from(std::env::var_os("HOME").unwrap_or_default()).join(".config"));
    base.join("WakeBox").join("box.json")
}

impl Config {
    pub fn load() -> Option<Config> {
        let v: Value = serde_json::from_str(&std::fs::read_to_string(path()).ok()?).ok()?;
        let s = |k: &str| v[k].as_str().unwrap_or("").to_string();
        let seen = v["seen"]
            .as_array()
            .map(|a| a.iter().filter_map(|x| Some((x[0].as_str()?.to_string(), x[1].as_i64()?))).collect())
            .unwrap_or_default();
        let c = Config { topic: s("topic"), key: s("key"), code: s("code"), pcs: s("pcs"), sched: s("sched"), seen,
            uid: s("uid"), refresh: s("refresh"), email: s("email"), acct_pcs: s("acct_pcs"),
            remote: v["remote"].as_bool().unwrap_or(false),
            pcs_dirty: v["pcs_dirty"].as_bool().unwrap_or(false), sched_dirty: v["sched_dirty"].as_bool().unwrap_or(false), backup: s("backup"),
            boxes: crate::boxes::from_json(&v["boxes"]),
            guest: v["guest"].as_bool().unwrap_or(false) };
        (!c.topic.is_empty() && !c.key.is_empty()).then_some(c)
    }

    /// Settings without a box. `topic` and `key` only mark them as set up, nothing is sent with them.
    pub fn guest() -> Config {
        Config { topic: "guest".into(), key: "guest".into(), guest: true, ..Config::default() }
    }

    /// The server used when the main one fails.
    pub fn backup_server(&self) -> &'static str {
        // each address is kept once for the life of the program, so threads can hold on to it
        static KNOWN: std::sync::Mutex<Vec<&'static str>> = std::sync::Mutex::new(Vec::new());
        if self.backup.is_empty() {
            return NTFY;
        }
        let mut known = KNOWN.lock().unwrap();
        if let Some(s) = known.iter().find(|s| **s == self.backup) {
            return *s;
        }
        let s: &'static str = Box::leak(self.backup.clone().into_boxed_str());
        known.push(s);
        s
    }

    /// A server address as it should be stored (https only, no trailing slash), as in the phone app.
    pub fn clean_server(s: &str) -> Option<String> {
        let s = s.trim().trim_end_matches('/');
        (s.starts_with("https://") && s.len() > 8 && !s.contains(' ') && s != RTDB).then(|| s.to_string())
    }

    /// Makes this the box that `code` talks to.
    pub fn link(&mut self, code: String) {
        self.topic = crate::crypto::topic_for(crate::crypto::USER, &code);
        self.key = crate::crypto::key_for(crate::crypto::USER, &code);
        self.code = code;
        self.guest = false;
        // changes meant for the previous box must not reach this one
        self.pcs_dirty = false;
        self.sched_dirty = false;
    }

    pub fn save(&self) -> std::io::Result<()> {
        let p = path();
        std::fs::create_dir_all(p.parent().expect("has a folder"))?;
        let v = json!({"topic": self.topic, "key": self.key, "code": self.code,
                       "pcs": self.pcs, "sched": self.sched, "seen": self.seen,
                       "uid": self.uid, "refresh": self.refresh, "email": self.email, "acct_pcs": self.acct_pcs,
                       "remote": self.remote,
                       "pcs_dirty": self.pcs_dirty, "sched_dirty": self.sched_dirty, "backup": self.backup,
                       "boxes": crate::boxes::to_json(&self.boxes), "guest": self.guest});
        // written beside the old file then swapped in, so a power cut leaves one of them whole
        let tmp = p.with_extension("tmp");
        let mut o = std::fs::OpenOptions::new();
        o.write(true).create(true).truncate(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            o.mode(0o600);
        }
        let mut f = o.open(&tmp)?;
        f.write_all(v.to_string().as_bytes())?;
        f.sync_all()?;
        drop(f);
        std::fs::rename(&tmp, &p)
    }
}
