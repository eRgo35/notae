//! The Notae core for the browser: the [`prepared`] library the scan reads, and the [`app`]
//! object the wasm bindings (`bindings.rs`, wasm32 only) wrap. Everything else is plain Rust,
//! tested on the host.

#![forbid(unsafe_code)]

pub mod app;
#[cfg(target_arch = "wasm32")]
mod bindings;
pub mod prepared;
