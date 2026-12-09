//! The Notae core for the browser: the [`prepared`] library the scan reads, and the [`app`]
//! object the wasm bindings wrap. Everything here is plain Rust, tested on the host.

#![forbid(unsafe_code)]

pub mod app;
pub mod prepared;
