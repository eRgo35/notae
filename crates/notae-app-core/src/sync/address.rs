/// Hosts that may use plain `http://`: local development and the Android emulator's host alias.
const PLAIN_HTTP_HOSTS: [&str; 3] = ["localhost", "127.0.0.1", "10.0.2.2"];

/// Checks a typed sync server address and returns its normalised origin (no trailing `/`).
///
/// `https://host[:port]` is accepted, and `http://` only for [`PLAIN_HTTP_HOSTS`]. Userinfo, a
/// path, a query, a fragment and an empty host are refused.
pub fn check_address(text: &str) -> Option<String> {
    let text = text.trim().to_ascii_lowercase();
    let text = text.strip_suffix('/').unwrap_or(&text);
    let (plain, rest) = match text.strip_prefix("https://") {
        Some(rest) => (false, rest),
        None => (true, text.strip_prefix("http://")?),
    };
    let (host, port) = match rest.split_once(':') {
        Some((host, port)) => (host, Some(port)),
        None => (rest, None),
    };
    if !valid_host(host) {
        return None;
    }
    if let Some(port) = port
        && (!port.bytes().all(|b| b.is_ascii_digit()) || port.parse::<u16>().ok()? == 0)
    {
        return None;
    }
    if plain && !PLAIN_HTTP_HOSTS.contains(&host) {
        return None;
    }
    Some(text.to_string())
}

/// Dot-separated labels of `[a-z0-9-]`, none empty and none starting or ending with `-`.
fn valid_host(host: &str) -> bool {
    !host.is_empty()
        && host.split('.').all(|label| {
            !label.is_empty()
                && !label.starts_with('-')
                && !label.ends_with('-')
                && label
                    .bytes()
                    .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
        })
}
