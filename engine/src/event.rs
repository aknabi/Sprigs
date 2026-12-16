//! Strict subset of proto3. See protocol/events.proto. The enclosing MLS
//! PrivateMessage authenticates the bytes and the author, not JSON supplied by a peer.
use crate::{b64, decode, Result};
use prost::Message;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Clone, Copy, Debug, PartialEq, Eq, prost::Enumeration)]
#[repr(i32)]
enum Action {
    Unspecified = 0,
    Post = 1,
    Move = 2,
    Recall = 3,
    Edit = 4,
}

#[derive(Clone, PartialEq, Message, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct Event {
    #[prost(uint32, tag = "1")]
    pub version: u32,
    #[prost(string, tag = "2")]
    pub event_id: String,
    #[prost(string, tag = "3")]
    pub message_id: String,
    #[prost(enumeration = "Action", tag = "4")]
    pub action: i32,
    #[prost(uint64, tag = "5")]
    pub revision: u64,
    #[prost(string, tag = "6")]
    pub topic: String,
    #[prost(string, tag = "7")]
    pub title: String,
    #[prost(string, tag = "8")]
    pub body: String,
    #[prost(string, tag = "9")]
    pub reply_to: String,
    #[prost(string, tag = "10")]
    pub attachment: String,
}
impl Event {
    fn valid(&self) -> Result<()> {
        let topic = if self.topic == "main" {
            self.title.is_empty()
        } else {
            !self.title.trim().is_empty()
                && self.title.trim() == self.title
                && self.title.encode_utf16().count() <= 64
                && !matches!(self.title.to_lowercase().as_str(), "main" | "allgemein")
                && decode(&self.topic)?.len() == 16
        };
        if self.version != 4
            || decode(&self.event_id)?.len() != 16
            || decode(&self.message_id)?.len() != 16
            || self.revision > 9_007_199_254_740_991
            || self.body.len() > 12000
            || self.attachment.len() > 3072
            || (!self.reply_to.is_empty() && decode(&self.reply_to)?.len() != 16)
        {
            return Err("invalid event");
        }
        let valid = match self.action() {
            Action::Post => topic && self.revision == 0 && !self.body.trim().is_empty(),
            Action::Move => topic && self.revision > 0 && self.body.is_empty(),
            Action::Recall => {
                self.revision > 0
                    && self.body.is_empty()
                    && self.topic.is_empty()
                    && self.title.is_empty()
            }
            Action::Edit => {
                self.revision > 0
                    && !self.body.trim().is_empty()
                    && self.topic.is_empty()
                    && self.title.is_empty()
            }
            Action::Unspecified => false,
        };
        if !valid
            || self.action() != Action::Post
                && (!self.reply_to.is_empty() || !self.attachment.is_empty())
        {
            return Err("invalid action");
        }
        Ok(())
    }
    pub fn encode_event(&self) -> Result<Vec<u8>> {
        self.valid()?;
        Ok(self.encode_to_vec())
    }
    pub fn unpack(data: &[u8]) -> Result<Self> {
        let e = Self::decode(data).map_err(|_| "invalid protobuf")?;
        e.valid()?;
        Ok(e)
    }
}

#[derive(Default, Serialize, Deserialize)]
pub struct History(BTreeMap<String, Entry>);

// After delivery keep only revision metadata. The host owns the only body,
// attachment key and title in its encrypted history.
#[derive(Default, Serialize, Deserialize)]
struct Entry {
    seen: bool,
    recalled: bool,
    moved: Option<(u64, String)>,
    edited: Option<(u64, String)>,
    early_move: Option<Event>,
    early_edit: Option<Event>,
}

impl History {
    pub fn apply(&mut self, author: &str, mut e: Event) -> Result<serde_json::Value> {
        let id = format!("{}/{}", author, e.message_id);
        if !self.0.contains_key(&id)
            && matches!(e.action(), Action::Move | Action::Edit)
            && self
                .0
                .values()
                .filter(|v| !v.seen && !v.recalled)
                .take(256)
                .count()
                >= 256
        {
            return Err("deferred change limit");
        }
        let line = self.0.entry(id.clone()).or_default();
        let mut visible = None;
        let mut created = false;
        if !line.recalled {
            match e.action() {
                Action::Recall => {
                    *line = Entry {
                        recalled: true,
                        ..Entry::default()
                    }
                }
                Action::Post if !line.seen => {
                    line.seen = true;
                    created = true;
                    if let Some(early) = line.early_move.take() {
                        e.topic = early.topic;
                        e.title = early.title
                    }
                    if let Some(early) = line.early_edit.take() {
                        e.body = early.body
                    }
                    visible = Some(e)
                }
                Action::Move | Action::Edit => {
                    let (stamp, early) = if e.action() == Action::Move {
                        (&mut line.moved, &mut line.early_move)
                    } else {
                        (&mut line.edited, &mut line.early_edit)
                    };
                    let new = (e.revision, e.event_id.clone());
                    if stamp.as_ref().is_none_or(|old| &new > old) {
                        *stamp = Some(new);
                        if line.seen {
                            visible = Some(e)
                        } else {
                            *early = Some(e)
                        }
                    }
                }
                _ => {}
            }
        }
        Ok(serde_json::json!({"key":id,"new":created,"post":visible,"recalled":line.recalled}))
    }
}
pub fn encode_json(value: &serde_json::Value) -> Result<String> {
    let event: Event = serde_json::from_value(value.clone()).map_err(|_| "invalid event")?;
    Ok(b64(event.encode_event()?))
}
