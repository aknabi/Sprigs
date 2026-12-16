//! Stateless boundary. Commit the returned checkpoint and outbox atomically before delivery.
mod event;
mod identity;
mod mls;
use base64::{engine::general_purpose::URL_SAFE_NO_PAD as BASE, Engine};
use serde_json::{json, Value};
type Result<T> = std::result::Result<T, &'static str>;
fn b64(data: impl AsRef<[u8]>) -> String {
    BASE.encode(data)
}
fn decode(data: &str) -> Result<Vec<u8>> {
    BASE.decode(data).map_err(|_| "invalid base64")
}
fn field<'a>(req: &'a Value, k: &str) -> Result<&'a str> {
    req[k].as_str().ok_or("missing string")
}

pub fn execute(req: &Value) -> Result<Value> {
    match field(req, "op")? {
        "encode" => Ok(json!({"data":event::encode_json(&req["event"])?})),
        "key" => Ok(identity::keys()),
        "authorize" => identity::sign(req),
        "revise" => identity::revise(req),
        "verify" => identity::accept(req),
        _ => mls::step(req),
    }
}

#[cfg_attr(target_arch = "wasm32", wasm_bindgen::prelude::wasm_bindgen)]
pub fn transition(input: &str) -> String {
    match serde_json::from_str(input)
        .map_err(|_| "invalid input")
        .and_then(|v| execute(&v))
    {
        Ok(value) => value.to_string(),
        Err(error) => json!({"error":error}).to_string(),
    }
}

#[cfg(not(target_arch = "wasm32"))]
mod native {
    use std::ffi::{c_char, CStr, CString};
    /// Input must be a non-null NUL-terminated UTF-8 string owned by the caller.
    #[no_mangle]
    pub unsafe extern "C" fn sprigs_transition(input: *const c_char) -> *mut c_char {
        if input.is_null() {
            return std::ptr::null_mut();
        }
        std::panic::catch_unwind(|| {
            let s = CStr::from_ptr(input).to_str().ok()?;
            Some(CString::new(super::transition(s)).ok()?.into_raw())
        })
        .ok()
        .flatten()
        .unwrap_or(std::ptr::null_mut())
    }
    /// Release a pointer returned by sprigs_transition exactly once.
    #[no_mangle]
    pub unsafe extern "C" fn sprigs_free(ptr: *mut c_char) {
        if !ptr.is_null() {
            drop(CString::from_raw(ptr))
        }
    }
}
