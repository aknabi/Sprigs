use crate::{b64, decode, field, identity::Directory, Result};
use openmls::prelude::*;
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto as Provider;
use openmls_traits::OpenMlsProvider;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use tls_codec::{Deserialize as TlsRead, Serialize as TlsWrite};

const SUITE: Ciphersuite = Ciphersuite::MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519;

#[derive(Serialize, Deserialize)]
struct Session {
    owner: String,
    device: String,
    group: String,
    direct: bool,
    history: crate::event::History,
    known: BTreeMap<String, Directory>,
    store: BTreeMap<String, String>,
}

fn verified(req: &Value, known: &mut BTreeMap<String, Directory>) -> Result<()> {
    for value in req["roster"].as_array().ok_or("supply pinned identities")? {
        let item: Directory = serde_json::from_value(value.clone()).map_err(|_| "bad directory")?;
        item.verify()?;
        if let Some(old) = known.get(&item.person) {
            if old.revision > item.revision
                || (old.revision == item.revision && old.signature != item.signature)
            {
                return Err("directory rollback");
            }
        }
        known.insert(item.person.clone(), item);
    }
    Ok(())
}
fn check_member(session: &Session, credential: &Credential, public: &[u8]) -> Result<String> {
    let person = b64(credential.serialized_content());
    if !session
        .known
        .get(&person)
        .is_some_and(|d| d.permits(&b64(public)))
    {
        return Err("unapproved device");
    }
    Ok(person)
}
fn wire(msg: &MlsMessageOut) -> Result<String> {
    msg.tls_serialize_detached().map(b64).map_err(|_| "encode")
}
fn packet(req: &Value) -> Result<MlsMessageIn> {
    let data = decode(field(req, "wire")?)?;
    if data.len() > 65536 {
        return Err("oversized packet");
    }
    MlsMessageIn::tls_deserialize_exact(data).map_err(|_| "invalid MLS packet")
}
fn tolerance() -> SenderRatchetConfiguration {
    SenderRatchetConfiguration::new(64, 2048)
}
pub fn step(req: &Value) -> Result<Value> {
    let op = field(req, "op")?;
    let provider = Provider::default();
    let secret: [u8; 32] = decode(field(req, "private")?)?
        .try_into()
        .map_err(|_| "device key")?;
    let public = ed25519_dalek::SigningKey::from_bytes(&secret)
        .verifying_key()
        .to_bytes();
    let device = b64(public);
    let signer = SignatureKeyPair::from_raw(
        SUITE.signature_algorithm(),
        secret.to_vec(),
        public.to_vec(),
    );
    let mut session = if op == "create" || op == "offer" {
        if !req["state"].is_null() {
            return Err("session already exists");
        }
        Session {
            owner: if op == "create" {
                device.clone()
            } else {
                field(req, "owner")?.into()
            },
            device: device.clone(),
            group: field(req, "group")?.into(),
            direct: req["direct"].as_bool().ok_or("kind")?,
            history: Default::default(),
            known: BTreeMap::new(),
            store: BTreeMap::new(),
        }
    } else {
        serde_json::from_value(req["state"].clone()).map_err(|_| "missing state")?
    };
    if session.device != device {
        return Err("wrong device");
    }
    verified(req, &mut session.known)?;
    let gid = decode(&session.group)?;
    if gid.len() != 32 {
        return Err("group id");
    }
    let group_id = GroupId::from_slice(&gid);
    let me = field(req, "person")?;
    let credential = CredentialWithKey {
        credential: BasicCredential::new(decode(me)?).into(),
        signature_key: public.to_vec().into(),
    };
    check_member(&session, &credential.credential, &public)?;
    {
        let mut values = provider.storage().values.write().map_err(|_| "storage")?;
        for (k, v) in &session.store {
            values.insert(decode(k)?, decode(v)?);
        }
    }
    let mut reply = json!({});
    let config = MlsGroupCreateConfig::builder()
        .ciphersuite(SUITE)
        .sender_ratchet_configuration(tolerance())
        .use_ratchet_tree_extension(true)
        .build();
    let mut group = match op {
        "create" => Some(
            MlsGroup::new_with_group_id(&provider, &signer, &config, group_id, credential)
                .map_err(|_| "create")?,
        ),
        "offer" => {
            let bundle = KeyPackage::builder()
                .build(SUITE, &provider, &signer, credential)
                .map_err(|_| "key package")?;
            reply["wire"] = json!(b64(bundle
                .key_package()
                .tls_serialize_detached()
                .map_err(|_| "encode")?));
            None
        }
        "join" => {
            let MlsMessageBodyIn::Welcome(welcome) = packet(req)?.extract() else {
                return Err("welcome required");
            };
            let config = MlsGroupJoinConfig::builder()
                .sender_ratchet_configuration(tolerance())
                .use_ratchet_tree_extension(true)
                .build();
            let join = StagedWelcome::new_from_welcome(&provider, &config, welcome, None)
                .map_err(|_| "invalid welcome")?;
            if b64(join
                .welcome_sender()
                .map_err(|_| "welcome sender")?
                .signature_key()
                .as_slice())
                != session.owner
                || join.group_context().group_id() != &group_id
            {
                return Err("unexpected invitation");
            }
            Some(join.into_group(&provider).map_err(|_| "join")?)
        }
        _ => Some(
            MlsGroup::load(provider.storage(), &group_id)
                .map_err(|_| "load")?
                .ok_or("unknown group")?,
        ),
    };
    if let Some(g) = group.as_mut() {
        if g.credential().map_err(|_| "inactive")?.serialized_content() != decode(me)? {
            return Err("wrong person");
        }
        match op {
            "join" | "create" => {}
            "add" | "remove" | "rotate" => {
                if device != session.owner {
                    return Err("only owner can commit");
                }
                let commit = match op {
                    "add" => {
                        let kp = KeyPackageIn::tls_deserialize_exact(decode(field(req, "wire")?)?)
                            .map_err(|_| "package")?
                            .validate(provider.crypto(), ProtocolVersion::Mls10)
                            .map_err(|_| "invalid package")?;
                        let key = kp.leaf_node().signature_key().as_slice();
                        if b64(key) != field(req, "accept")? {
                            return Err("unexpected device");
                        }
                        check_member(&session, kp.leaf_node().credential(), key)?;
                        let (commit, welcome, _) = g
                            .add_members(&provider, &signer, &[kp])
                            .map_err(|_| "add")?;
                        reply["welcome"] = json!(wire(&welcome)?);
                        commit
                    }
                    "remove" => {
                        let target = field(req, "device")?;
                        let index = g
                            .members()
                            .find(|m| b64(&m.signature_key) == target)
                            .ok_or("unknown device")?
                            .index;
                        g.remove_members(&provider, &signer, &[index])
                            .map_err(|_| "remove")?
                            .0
                    }
                    _ => g
                        .self_update(&provider, &signer, LeafNodeParameters::default())
                        .map_err(|_| "update")?
                        .into_commit(),
                };
                g.merge_pending_commit(&provider).map_err(|_| "merge")?;
                reply["wire"] = json!(wire(&commit)?);
            }
            "send" => {
                if g.members().count() < 2 {
                    return Err("no recipient");
                }
                let event: crate::event::Event =
                    serde_json::from_value(req["event"].clone()).map_err(|_| "invalid event")?;
                let data = event.encode_event()?;
                reply["change"] = session.history.apply(me, event)?;
                if data.is_empty() || data.len() > 16000 {
                    return Err("event size");
                }
                let message = g
                    .create_message(&provider, &signer, &data)
                    .map_err(|_| "send")?;
                reply["wire"] = json!(wire(&message)?);
            }
            "receive" => {
                let message = packet(req)?
                    .try_into_protocol_message()
                    .map_err(|_| "message")?;
                let processed = g
                    .process_message(&provider, message)
                    .map_err(|_| "rejected packet")?;
                let Sender::Member(index) = processed.sender() else {
                    return Err("external sender");
                };
                let member = g.members().find(|m| m.index == *index).ok_or("sender")?;
                let author = check_member(&session, &member.credential, &member.signature_key)?;
                match processed.into_content() {
                    ProcessedMessageContent::ApplicationMessage(message) => {
                        let event = crate::event::Event::unpack(&message.into_bytes())?;
                        reply["change"] = session.history.apply(&author, event)?;
                        reply["author"] = json!(author);
                        reply["device"] = json!(b64(member.signature_key));
                    }
                    ProcessedMessageContent::StagedCommitMessage(c)
                        if b64(member.signature_key) == session.owner =>
                    {
                        g.merge_staged_commit(&provider, *c).map_err(|_| "merge")?;
                    }
                    _ => return Err("unauthorized control"),
                }
            }
            _ => return Err("unknown command"),
        }
        let mut members = vec![];
        for member in g.members() {
            check_member(&session, &member.credential, &member.signature_key)?;
            members.push(b64(member.signature_key));
        }
        if members.len() > if session.direct { 2 } else { 21 }
            || !members.contains(&session.owner)
            || !members.contains(&device)
        {
            return Err("membership");
        }
        reply["members"] = json!(members);
        reply["epoch"] = json!(g.epoch().as_u64());
    }
    session.store = provider
        .storage()
        .values
        .read()
        .map_err(|_| "storage")?
        .iter()
        .map(|(k, v)| (b64(k), b64(v)))
        .collect();
    reply["state"] = json!(session);
    Ok(reply)
}
