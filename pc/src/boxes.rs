//! Several home boxes and homes (Boxes.java in the app).
//! The box in use stays in the normal `Config` fields, the others are parked in `Config::boxes`.
//! The online account follows the main box only.

use crate::config::Config;
use serde_json::{json, Value};

/// What belongs to one box. Account, backup server and used signatures belong to this computer.
#[derive(Clone, Default, PartialEq, Debug)]
pub struct Data {
    pub topic: String,
    pub key: String,
    pub code: String,
    pub pcs: String,
    pub sched: String,
    pub remote: bool,
    pub pcs_dirty: bool,
    pub sched_dirty: bool,
}

#[derive(Clone, Default)]
pub struct Entry {
    pub id: String,
    pub name: String,
    pub home: String,
    pub main: bool,
    /// Out of date for the box in use.
    pub data: Data,
}

#[derive(Clone, Default)]
pub struct Boxes {
    pub active: String,
    pub list: Vec<Entry>,
}

fn capture(c: &Config) -> Data {
    Data { topic: c.topic.clone(), key: c.key.clone(), code: c.code.clone(), pcs: c.pcs.clone(), sched: c.sched.clone(),
           remote: c.remote, pcs_dirty: c.pcs_dirty, sched_dirty: c.sched_dirty }
}

fn apply(c: &mut Config, d: Data) {
    (c.topic, c.key, c.code, c.pcs, c.sched) = (d.topic, d.key, d.code, d.pcs, d.sched);
    (c.remote, c.pcs_dirty, c.sched_dirty) = (d.remote, d.pcs_dirty, d.sched_dirty);
}

fn clean(s: &str) -> String {
    s.chars().filter(|x| !"|;,".contains(*x) && !x.is_control()).take(24).collect::<String>().trim().to_string()
}

fn position(c: &Config, id: &str) -> Option<usize> {
    c.boxes.list.iter().position(|e| e.id == id)
}

/// Is the box in use the one the account follows?
pub fn active_is_main(c: &Config) -> bool {
    c.boxes.list.is_empty() || c.boxes.list.iter().any(|e| e.id == c.boxes.active && e.main)
}

fn main_entry(c: &Config) -> Option<usize> {
    c.boxes.list.iter().position(|e| e.main)
}

/// The box this computer serves and the account follows: the main one, whichever box is on screen.
pub fn served(c: &Config) -> Data {
    match main_entry(c).filter(|_| !active_is_main(c)) {
        Some(i) => c.boxes.list[i].data.clone(),
        None => capture(c),
    }
}

pub fn edit_served(c: &mut Config, f: impl FnOnce(&mut Data)) {
    match main_entry(c).filter(|_| !active_is_main(c)) {
        Some(i) => f(&mut c.boxes.list[i].data),
        None => {
            let mut d = capture(c);
            f(&mut d);
            apply(c, d);
        }
    }
}

/// Runs `f` with the main box in the normal fields, then goes back to the box on screen.
pub fn on_main<T>(c: &mut Config, f: impl FnOnce(&mut Config) -> T) -> T {
    let shown = c.boxes.active.clone();
    if let Some(i) = main_entry(c).filter(|_| !active_is_main(c)) {
        let id = c.boxes.list[i].id.clone();
        switch_to(c, &id);
    }
    let out = f(c);
    switch_to(c, &shown);
    out
}

/// The first time, the box already linked becomes entry number one.
pub fn ensure(c: &mut Config) {
    if c.boxes.list.is_empty() && !c.topic.is_empty() {
        let id = crate::crypto::new_code();
        c.boxes.active = id.clone();
        c.boxes.list.push(Entry { id, main: true, data: capture(c), ..Entry::default() });
    }
}

fn park(c: &mut Config) {
    let data = capture(c);
    if let Some(i) = position(c, &c.boxes.active) {
        c.boxes.list[i].data = data;
    }
}

/// Adds another box to control and switches to it. A box already here is only switched to.
pub fn add(c: &mut Config, code: String) -> String {
    ensure(c);
    park(c);
    if let Some(id) = c.boxes.list.iter().find(|e| e.data.code == code).map(|e| e.id.clone()) {
        switch_to(c, &id);
        return id;
    }
    let id = crate::crypto::new_code();
    apply(c, Data { remote: true, ..Data::default() });
    c.link(code);
    c.boxes.list.push(Entry { id: id.clone(), data: capture(c), ..Entry::default() });
    c.boxes.active = id.clone();
    id
}

pub fn switch_to(c: &mut Config, id: &str) {
    if id == c.boxes.active {
        return;
    }
    let Some(i) = position(c, id) else { return };
    park(c);
    let data = c.boxes.list[i].data.clone();
    apply(c, data);
    c.boxes.active = id.to_string();
}

pub fn rename(c: &mut Config, id: &str, name: &str, home: &str) {
    if let Some(i) = position(c, id) {
        (c.boxes.list[i].name, c.boxes.list[i].home) = (clean(name), clean(home));
    }
}

/// The main box stays: it is the one the account follows and this computer may be serving.
pub fn remove(c: &mut Config, id: &str) {
    let Some(i) = position(c, id) else { return };
    if c.boxes.list[i].main {
        return;
    }
    if id == c.boxes.active {
        if let Some(main) = c.boxes.list.iter().find(|e| e.main).map(|e| e.id.clone()) {
            switch_to(c, &main);
        }
    }
    c.boxes.list.remove(i);
}

pub fn move_by(c: &mut Config, id: &str, step: isize) {
    let Some(i) = position(c, id) else { return };
    if let Some(to) = i.checked_add_signed(step).filter(|to| *to < c.boxes.list.len()) {
        c.boxes.list.swap(i, to);
    }
}

pub fn to_json(b: &Boxes) -> Value {
    let list: Vec<Value> = b.list.iter().map(|e| {
        let d = &e.data;
        json!({"id": e.id, "name": e.name, "home": e.home, "main": e.main, "topic": d.topic, "key": d.key,
               "code": d.code, "pcs": d.pcs, "sched": d.sched, "remote": d.remote,
               "pcs_dirty": d.pcs_dirty, "sched_dirty": d.sched_dirty})
    }).collect();
    json!({"active": b.active, "list": list})
}

pub fn from_json(v: &Value) -> Boxes {
    let entry = |v: &Value| {
        let s = |k: &str| v[k].as_str().unwrap_or("").to_string();
        let f = |k: &str| v[k].as_bool().unwrap_or(false);
        Entry { id: s("id"), name: s("name"), home: s("home"), main: f("main"),
                data: Data { topic: s("topic"), key: s("key"), code: s("code"), pcs: s("pcs"), sched: s("sched"),
                             remote: f("remote"), pcs_dirty: f("pcs_dirty"), sched_dirty: f("sched_dirty") } }
    };
    Boxes { active: v["active"].as_str().unwrap_or("").to_string(),
            list: v["list"].as_array().map(|a| a.iter().map(entry).collect()).unwrap_or_default() }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn switches_and_keeps_each_box() {
        let mut c = Config::default();
        c.link("ABCDEFGHJKMN".into());
        c.pcs = "first".into();
        let second = add(&mut c, "NMKJHGFEDCBA".into());
        assert!(c.remote && c.pcs.is_empty() && !active_is_main(&c));
        c.pcs = "second".into();
        let main = c.boxes.list[0].id.clone();
        switch_to(&mut c, &main);
        assert_eq!((c.pcs.as_str(), c.code.as_str(), c.remote), ("first", "ABCDEFGHJKMN", false));
        let mut saved = from_json(&to_json(&c.boxes));
        assert_eq!(saved.list.len(), 2);
        c.boxes = std::mem::take(&mut saved);
        switch_to(&mut c, &second);
        assert_eq!(c.pcs, "second");
        assert_eq!(served(&c).pcs, "first");
        edit_served(&mut c, |d| d.sched = "s".into());
        on_main(&mut c, |c| assert_eq!((c.pcs.as_str(), c.sched.as_str()), ("first", "s")));
        assert_eq!(c.pcs, "second");
        remove(&mut c, &main);
        assert_eq!(c.boxes.list.len(), 2);
        remove(&mut c, &second);
        assert_eq!((c.boxes.list.len(), c.pcs.as_str()), (1, "first"));
    }
}
