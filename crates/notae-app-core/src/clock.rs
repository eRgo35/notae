//! The wall clock in unix time, for the UI and the stores' change times.

#![forbid(unsafe_code)]

/// The current time in Unix seconds; 0 if the clock is before 1970.
#[must_use]
#[allow(
    clippy::disallowed_methods,
    reason = "web_time: std on native, JS clock on wasm32"
)]
pub fn unix_now() -> u64 {
    web_time::SystemTime::now()
        .duration_since(web_time::UNIX_EPOCH)
        .map_or(0, |elapsed| elapsed.as_secs())
}

/// The current time in unix milliseconds, the time stores keep for sync; 0 if the clock is
/// before 1970.
#[must_use]
#[allow(
    clippy::disallowed_methods,
    reason = "web_time: std on native, JS clock on wasm32"
)]
pub fn unix_now_ms() -> i64 {
    web_time::SystemTime::now()
        .duration_since(web_time::UNIX_EPOCH)
        .map_or(0, |elapsed| {
            i64::try_from(elapsed.as_millis()).unwrap_or(i64::MAX)
        })
}
