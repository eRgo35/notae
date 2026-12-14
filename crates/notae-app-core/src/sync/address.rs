/// Hosts that may use plain `http://`: local development and the Android emulator's host alias.
const PLAIN_HTTP_HOSTS: [&str; 3] = ["localhost", "127.0.0.1", "10.0.2.2"];

/// Checks a typed sync server address and returns its normalised origin (no trailing `/`).
///
/// `https://host[:port]` is accepted, and `http://` only for [`PLAIN_HTTP_HOSTS`]. Userinfo, a
/// path, a query, a fragment and an empty host are refused.
pub fn check_address(text: &str) -> Option<String> {
    let text = text.trim();
    let text = text.strip_suffix('/').unwrap_or(text);
    let (plain, rest) = match text.strip_prefix("https://") {
        Some(rest) => (false, rest),
        None => (true, text.strip_prefix("http://")?),
    };
    if rest.is_empty()
        || rest.contains(['/', '?', '#', '@', '\\'])
        || rest.chars().any(char::is_whitespace)
    {
        return None;
    }
    let (host, port) = match rest.split_once(':') {
        Some((host, port)) => (host, Some(port)),
        None => (rest, None),
    };
    if host.is_empty() || host.contains(':') {
        return None;
    }
    if let Some(port) = port
        && (port.is_empty() || port.len() > 5 || !port.bytes().all(|b| b.is_ascii_digit()))
    {
        return None;
    }
    if plain && !PLAIN_HTTP_HOSTS.contains(&host) {
        return None;
    }
    Some(text.to_string())
}
