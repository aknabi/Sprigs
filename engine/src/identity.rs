//! A contact pins a person key, not an operator's account or mutable name.
use crate::{b64, decode, field, Result};
use ed25519_dalek::{Signature, Signer, SigningKey, VerifyingKey};
use rand::rngs::OsRng;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

#[derive(Serialize, Deserialize, Clone)]
#[serde(deny_unknown_fields)]
pub struct Directory {
    pub person: String,
    pub revision: u64,
    pub devices: Vec<String>,
    pub routes: Vec<String>,
    pub signature: String,
}
impl Directory {
    fn unsigned(&self) -> Result<Vec<u8>> {
        let mut bytes = b"Sprigs/identity/4\0".to_vec();
        bytes.extend(self.revision.to_be_bytes());
        bytes.extend(decode(&self.person)?);
        if self.revision == 0
            || self.revision > 9_007_199_254_740_991
            || self.devices.is_empty()
            || self.devices.len() > 12
            || self.routes.len() > 8
        {
            return Err("invalid listing");
        }
        for (fields, devices) in [(&self.devices, true), (&self.routes, false)] {
            if fields.windows(2).any(|p| p[0] >= p[1]) {
                return Err("unordered listing");
            }
            bytes.push(fields.len() as u8);
            for s in fields {
                let v = decode(s)?;
                // Routes identify approved relay keys. Never interpret these as URLs.
                if v.len() != 32 || (devices && verifying(s)?.is_weak()) {
                    return Err("invalid key");
                }
                bytes.extend(v)
            }
        }
        Ok(bytes)
    }
    pub fn verify(&self) -> Result<()> {
        let sig = Signature::from_slice(&decode(&self.signature)?).map_err(|_| "signature")?;
        verifying(&self.person)?
            .verify_strict(&self.unsigned()?, &sig)
            .map_err(|_| "invalid directory")
    }
    pub fn permits(&self, device: &str) -> bool {
        self.devices.iter().any(|d| d == device)
    }
}
fn verifying(text: &str) -> Result<VerifyingKey> {
    VerifyingKey::from_bytes(&decode(text)?.try_into().map_err(|_| "key length")?)
        .map_err(|_| "invalid key")
}
pub fn keys() -> Value {
    let k = SigningKey::generate(&mut OsRng);
    json!({"private":b64(k.to_bytes()),"public":b64(k.verifying_key().to_bytes())})
}
pub fn sign(req: &Value) -> Result<Value> {
    let k = SigningKey::from_bytes(
        &decode(field(req, "private")?)?
            .try_into()
            .map_err(|_| "private key")?,
    );
    let mut listing: Directory =
        serde_json::from_value(req["listing"].clone()).map_err(|_| "listing")?;
    if b64(k.verifying_key().to_bytes()) != listing.person {
        return Err("wrong identity");
    }
    listing.devices.sort();
    listing.routes.sort();
    listing.signature = b64(k.sign(&listing.unsigned()?).to_bytes());
    Ok(json!(listing))
}
pub fn accept(req: &Value) -> Result<Value> {
    let entry: Directory = serde_json::from_value(req["listing"].clone()).map_err(|_| "listing")?;
    entry.verify()?;
    if entry.person != field(req, "person")?
        || entry.revision <= req["after"].as_u64().ok_or("missing revision")?
    {
        return Err("wrong identity or stale revision");
    }
    Ok(json!(entry))
}

// Start from the authenticated current revision. The caller must persist the
// result before publishing it. Removing a grant also requires MLS removal in
// each affected group. A listing is never an invitation or a Welcome.
pub fn revise(req: &Value) -> Result<Value> {
    let mut listing: Directory =
        serde_json::from_value(req["listing"].clone()).map_err(|_| "listing")?;
    listing.verify()?;
    if req["revision"].as_u64() != Some(listing.revision) {
        return Err("wrong base revision");
    }
    let key = field(req, "key")?.to_owned();
    let (keys, grant) = match field(req, "change")? {
        "grant" => (&mut listing.devices, true),
        "revoke" => (&mut listing.devices, false),
        "route" => (&mut listing.routes, true),
        "retire" => (&mut listing.routes, false),
        _ => return Err("unknown change"),
    };
    if keys.contains(&key) == grant {
        return Err("unchanged listing");
    }
    if grant {
        keys.push(key);
    } else {
        keys.retain(|v| v != &key);
    }
    listing.revision += 1;
    sign(&json!({"private":req["private"], "listing":listing}))
}
