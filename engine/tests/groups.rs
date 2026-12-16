use serde_json::{json, Value};
use sprigs_engine::execute;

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
    let (mut owner, mut hans, mut jo) = (Client::new(), Client::new(), Client::new());
    let roster = json!([owner.directory, hans.directory, jo.directory]);
    for user in [&mut owner, &mut hans, &mut jo] {
        user.req["roster"] = roster.clone()
    }
    owner.run(json!({"op":"create"})).unwrap();
    owner.add(&mut hans);
    let past = hans.run(json!({"op":"send","data":"cGFzdA"})).unwrap();
    let commit = owner.add(&mut jo);
    hans.receive(&commit).unwrap();
    assert!(jo.receive(&past).is_err());
    let send = json!({"op":"send","data":"aGVsbG8"});
    let first = hans.run(send.clone()).unwrap();
    let second = hans.run(send.clone()).unwrap();
    assert_eq!(
        jo.receive(&second).unwrap()["author"],
        hans.directory["person"]
    );
    assert_eq!(jo.receive(&first).unwrap()["data"], send["data"]);
    assert!(jo.receive(&first).is_err());
    assert!(jo
        .run(json!({"op":"remove","device":hans.key["public"]}))
        .is_err());
    let rotate = owner.run(json!({"op":"rotate"})).unwrap();
    hans.receive(&rotate).unwrap();
    jo.receive(&rotate).unwrap();
    let remove = owner
        .run(json!({"op":"remove","device":jo.key["public"]}))
        .unwrap();
    hans.receive(&remove).unwrap();
    let next = hans.run(send).unwrap();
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
