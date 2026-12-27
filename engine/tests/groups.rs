use serde_json::{json, Value};
use sprigs_engine::execute;

fn post() -> Value {
    use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
    json!({"op":"send","event":{"version":4,"event_id":B64.encode(rand::random::<[u8;16]>()),"message_id":B64.encode(rand::random::<[u8;16]>()),"action":1,"topic":"main","body":"hello"}})
}
struct Client {
    req: Value,
    key: Value,
    directory: Value,
}
impl Client {
    fn new() -> Self {
        let key = execute(&json!({"op":"key"})).unwrap();
        let root = execute(&json!({"op":"key"})).unwrap();
        let directory=execute(&json!({"op":"authorize","private":root["private"],"listing":{
        "person":root["public"],"revision":1,"devices":[key["public"]],"routes":[],"signature":""
    }})).unwrap();
        Self {
            req: json!({"private":key["private"],"person":root["public"],"direct":false,"group": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"}),
            key,
            directory,
        }
    }
    fn run(&mut self, actions: Value) -> Result<Value, &'static str> {
        let mut call = self.req.clone();
        for (k, v) in actions.as_object().unwrap() {
            call[k] = v.clone()
        }
        let result = execute(&call)?;
        self.req["state"] = result["state"].clone();
        Ok(result)
    }
    fn receive(&mut self, msg: &Value) -> Result<Value, &'static str> {
        self.run(json!({"op":"receive","wire":msg["wire"]}))
    }
    fn add(&mut self, peer: &mut Self) -> Value {
        let offer = peer
            .run(json!({"op":"offer","owner":self.key["public"]}))
            .unwrap();
        let ack = self
            .run(json!({"op":"add","wire":offer["wire"],"accept":peer.key["public"]}))
            .unwrap();
        peer.run(json!({"op":"join","wire":ack["welcome"]}))
            .unwrap();
        ack
    }
}
#[test]
fn offline_owner_out_of_order_replay_rotation_and_removal() {
    let (mut owner, mut petra, mut jo) = (Client::new(), Client::new(), Client::new());
    let roster = json!([owner.directory, petra.directory, jo.directory]);
    for user in [&mut owner, &mut petra, &mut jo] {
        user.req["roster"] = roster.clone()
    }
    owner.run(json!({"op":"create"})).unwrap();
    owner.add(&mut petra);
    let past = petra.run(post()).unwrap();
    let commit = owner.add(&mut jo);
    petra.receive(&commit).unwrap();
    assert!(jo.receive(&past).is_err());
    let send = post();
    let first = petra.run(send.clone()).unwrap();
    let second = petra.run(post()).unwrap();
    assert_eq!(
        jo.receive(&second).unwrap()["author"],
        petra.directory["person"]
    );
    assert_eq!(
        jo.receive(&first).unwrap()["change"]["post"]["body"],
        "hello"
    );
    assert!(jo.receive(&first).is_err());
    assert!(jo
        .run(json!({"op":"remove","device":petra.key["public"]}))
        .is_err());
    let rotate = owner.run(json!({"op":"rotate"})).unwrap();
    petra.receive(&rotate).unwrap();
    jo.receive(&rotate).unwrap();
    let remove = owner
        .run(json!({"op":"remove","device":jo.key["public"]}))
        .unwrap();
    petra.receive(&remove).unwrap();
    let next = petra.run(send).unwrap();
    assert!(jo.receive(&next).is_err());
    owner.receive(&next).unwrap();
}
#[test]
fn reject_tampered_and_stale_device_lists() {
    let a = Client::new();
    let mut req =
        json!({"op":"verify","person":a.directory["person"],"listing":a.directory,"after":0});
    assert!(execute(&req).is_ok());
    req["after"] = json!(1);
    assert!(execute(&req).is_err());
    req["listing"]["revision"] = json!(2);
    assert!(execute(&req).is_err());
}

#[test]
fn two_member_direct_consent_reordered_edits_and_recall() {
    let (mut owner, mut petra, mut jo) = (Client::new(), Client::new(), Client::new());
    let roster = json!([owner.directory, petra.directory, jo.directory]);
    for user in [&mut owner, &mut petra, &mut jo] {
        user.req["roster"] = roster.clone();
        user.req["direct"] = json!(true)
    }
    owner.run(json!({"op":"create"})).unwrap();
    assert!(owner.run(post()).is_err());
    owner.add(&mut petra);
    let unauthorized = jo
        .run(json!({"op":"offer","owner":owner.key["public"]}))
        .unwrap();
    assert!(owner
        .run(json!({"op":"add","wire":unauthorized["wire"],"accept":jo.key["public"]}))
        .is_err());
    let mut text = post();
    let sent = owner.run(text.clone()).unwrap();
    let id = text["event"]["message_id"].clone();
    let recall = json!({"op":"send","event":{"version":4,"action":3,"revision":1,"message_id":id,"event_id":post()["event"]["event_id"]}});
    let recalled = owner.run(recall).unwrap();
    petra.receive(&recalled).unwrap();
    let hidden = petra.receive(&sent).unwrap();
    assert_eq!(hidden["change"]["recalled"], true);
    assert!(hidden["change"]["post"].is_null());
    text = post();
    let original = owner.run(text.clone()).unwrap();
    for revision in [2, 1] {
        let edit=owner.run(json!({"op":"send","event":{"version":4,"action":4,"revision":revision,"message_id":text["event"]["message_id"],"body":format!("edit {revision}"),"event_id":post()["event"]["event_id"]}})).unwrap();
        petra.receive(&edit).unwrap();
    }
    let view = petra.receive(&original).unwrap();
    assert_eq!(view["change"]["post"]["body"], "edit 2");
    assert!(!view["state"].to_string().contains("edit 2"));
}

#[test]
fn companion_revocation_and_relay_replacement_keep_the_original_identity() {
    let key = || execute(&json!({"op":"key"})).unwrap();
    let (root, phone, laptop, old, new) = (key(), key(), key(), key(), key());
    let initial=execute(&json!({"op":"authorize","private":root["private"],"listing":{
        "person":root["public"],"revision":1,"devices":[phone["public"]],"routes":[old["public"]],"signature":""
    }})).unwrap();
    let revise = |current: &Value, op: &str, k: &Value, signer: &Value| {
        execute(&json!({
            "op":"revise","private":signer["private"],"listing":current,
            "change":op,"key":k["public"],"revision":current["revision"]
        }))
    };
    assert!(revise(&initial, "grant", &laptop, &phone).is_err());
    assert!(revise(&initial, "revoke", &phone, &root).is_err());
    let two = revise(&initial, "grant", &laptop, &root).unwrap();
    let both = revise(&two, "route", &new, &root).unwrap();
    let switched = revise(&both, "retire", &old, &root).unwrap();
    let last = revise(&switched, "revoke", &laptop, &root).unwrap();
    assert_eq!(last["devices"], json!([phone["public"]]));
    assert_eq!(last["routes"], json!([new["public"]]));
    let verify = |card: &Value| {
        execute(&json!({"op":"verify","person":root["public"],"listing":card,"after":4}))
    };
    assert!(verify(&last).is_ok());
    assert!(verify(&two).is_err());
    let mut forged = last.clone();
    forged["devices"] = two["devices"].clone();
    assert!(verify(&forged).is_err());
}
