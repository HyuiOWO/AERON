//! Per-site permission decisions (v0.7.2 PR4): camera / microphone /
//! location grants keyed by origin, default ASK. The store is a plain
//! setting string owned by Kotlin (`site_permissions`): entries joined
//! by ';', each `origin|resource|decision`. These pure functions parse,
//! look up, and rewrite it — Kotlin only renders the prompt and calls
//! grant/deny on the WebView's PermissionRequest.

/// Resources the prompt can ask about. Anything else is never stored and
/// always resolves to `"ask"` (fail-safe: the user sees the prompt).
const RESOURCES: [&str; 3] = ["camera", "microphone", "location"];

const ALLOW: &str = "allow";
const DENY: &str = "deny";
const ASK: &str = "ask";

fn known_resource(resource: &str) -> bool {
    RESOURCES.contains(&resource)
}

/// Canonical origin for permission keys: `scheme://host[:port]` with
/// scheme/host lowercased and the scheme-default port dropped (80/http,
/// 443/https, 80/ws, 443/wss). Returns "" when the input has no scheme
/// or no host — callers treat "" as "never storable, always ask".
pub fn origin_of(url: &str) -> String {
    let t = url.trim();
    let Some((scheme_raw, rest)) = t.split_once("://") else {
        return String::new();
    };
    let scheme = scheme_raw.to_lowercase();
    if scheme.is_empty() {
        return String::new();
    }
    // Authority runs up to the first '/', '?' or '#'.
    let authority = rest
        .split(['/', '?', '#'])
        .next()
        .unwrap_or(rest);
    // Drop any userinfo.
    let authority = authority.rsplit('@').next().unwrap_or(authority);
    let (host, port) = if let Some(end) = authority.strip_prefix('[').and_then(|a| a.find(']')) {
        // IPv6 literal: keep brackets with the host, port after ']'.
        let inside = &authority[1..=end];
        let after = &authority[end + 2..];
        let port = after.strip_prefix(':').unwrap_or("");
        (format!("[{inside}]"), port.to_string())
    } else {
        match authority.rsplit_once(':') {
            Some((h, p)) if p.chars().all(|c| c.is_ascii_digit()) && !p.is_empty() => {
                (h.to_string(), p.to_string())
            }
            _ => (authority.to_string(), String::new()),
        }
    };
    if host.is_empty() {
        return String::new();
    }
    let host = host.to_lowercase();
    let default_port = match scheme.as_str() {
        "http" | "ws" => Some(80u16),
        "https" | "wss" => Some(443u16),
        _ => None,
    };
    let keep_port = match port.parse::<u16>() {
        Ok(p) => Some(p) != default_port,
        Err(_) => false,
    };
    if keep_port {
        format!("{scheme}://{host}:{port}")
    } else {
        format!("{scheme}://{host}")
    }
}

/// Effective decision for (origin, resource) in the serialized store:
/// `"allow"`, `"deny"`, or `"ask"` (the default when nothing is stored,
/// the origin is empty, or the resource is unknown).
pub fn permission_decision(serialized: &str, origin: &str, resource: &str) -> String {
    if origin.is_empty() || !known_resource(resource) {
        return ASK.to_string();
    }
    for entry in serialized.split(';') {
        let mut parts = entry.split('|');
        let (Some(o), Some(r), Some(d)) = (parts.next(), parts.next(), parts.next()) else {
            continue;
        };
        if o == origin && r == resource && (d == ALLOW || d == DENY) {
            return d.to_string();
        }
    }
    ASK.to_string()
}

/// Rewrite the store with `decision` for (origin, resource): replaces the
/// existing entry or appends a new one. `"ask"` removes the entry (back
/// to prompting). Unknown resources/decisions and empty origins return
/// the serialized store unchanged.
pub fn permission_with_decision(
    serialized: &str,
    origin: &str,
    resource: &str,
    decision: &str,
) -> String {
    if origin.is_empty() || !known_resource(resource) {
        return serialized.to_string();
    }
    if decision != ALLOW && decision != DENY && decision != ASK {
        return serialized.to_string();
    }
    let target = format!("{origin}|{resource}");
    let mut kept: Vec<String> = Vec::new();
    for entry in serialized.split(';') {
        if entry.is_empty() {
            continue;
        }
        let mut parts = entry.split('|');
        let (Some(o), Some(r)) = (parts.next(), parts.next()) else {
            continue;
        };
        if format!("{o}|{r}") != target {
            kept.push(entry.to_string());
        }
    }
    if decision != ASK {
        kept.push(format!("{target}|{decision}"));
    }
    kept.join(";")
}
