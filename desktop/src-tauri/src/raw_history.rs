use super::*;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

const LIMIT: usize = 128_000;
const KEEP: usize = 12;
static SERIAL: AtomicU64 = AtomicU64::new(0);
static FILES: std::sync::Mutex<()> = std::sync::Mutex::new(());

fn folder(root: &Path, sent: bool) -> std::path::PathBuf {
    root.join("raw-history")
        .join(if sent { "requests" } else { "responses" })
}
fn ids(dir: &Path) -> std::io::Result<Vec<String>> {
    if !dir.exists() {
        return Ok(Vec::new());
    }
    let mut ids = Vec::new();
    for entry in fs::read_dir(dir)? {
        let entry = entry?;
        if entry.file_type()?.is_file() {
            let id = entry.file_name().to_string_lossy().into_owned();
            if valid(&id) {
                ids.push(id)
            }
        }
    }
    ids.sort_unstable_by(|a, b| b.cmp(a));
    Ok(ids)
}
fn valid(id: &str) -> bool {
    id.len() == 33
        && id.as_bytes()[16] == b'-'
        && id
            .bytes()
            .enumerate()
            .all(|(i, b)| i == 16 || b.is_ascii_digit())
}

pub(super) struct Capture<'a> {
    root: &'a Path,
    id: String,
    key: String,
    bytes: Vec<u8>,
    truncated: bool,
    status: Option<u16>,
}
impl<'a> Capture<'a> {
    fn new(root: &'a Path, key: String) -> Self {
        let ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap_or_default()
            .as_millis();
        let id = format!("{ms:016}-{:016}", SERIAL.fetch_add(1, Ordering::Relaxed));
        Self {
            root,
            id,
            key,
            bytes: Vec::new(),
            truncated: false,
            status: None,
        }
    }
    pub fn completed_bridge(root: &'a Path, key: &str, bytes: &[u8]) {
        Self::new(root, key.to_owned()).save(false, bytes, bytes.len() > LIMIT);
    }
    pub fn begin(root: &'a Path, request: &reqwest::Request) -> Self {
        let key = request
            .headers()
            .get("authorization")
            .and_then(|h| h.to_str().ok())
            .and_then(|v| v.strip_prefix("Bearer "))
            .unwrap_or("")
            .to_owned();
        let capture = Self::new(root, key);
        if let Some(body) = request.body().and_then(|b| b.as_bytes()) {
            capture.save(true, body, body.len() > LIMIT)
        }
        capture
    }
    pub fn status(&mut self, value: u16) {
        self.status = Some(value)
    }
    pub fn chunk(&mut self, bytes: &[u8]) {
        let n = bytes
            .len()
            .min((LIMIT + self.key.len()).saturating_sub(self.bytes.len()));
        self.bytes.extend_from_slice(&bytes[..n]);
        self.truncated |= self.bytes.len() > LIMIT || n < bytes.len();
    }
    pub fn error_preview_complete(&self) -> bool {
        self.truncated && self.bytes.len() >= LIMIT + self.key.len()
    }
    fn save(&self, sent: bool, bytes: &[u8], truncated: bool) {
        let dir = folder(self.root, sent);
        let size = bytes.len().min(LIMIT + self.key.len());
        let prefix = &bytes[..size];
        let prefix = match std::str::from_utf8(prefix) {
            Err(error) if error.error_len().is_none() => &prefix[..error.valid_up_to()],
            _ => prefix,
        };
        let text = String::from_utf8_lossy(prefix);
        let safe = if self.key.is_empty() {
            text.into_owned()
        } else {
            text.replace(&self.key, "[API KEY HIDDEN]")
        };
        let mut end = safe.len().min(LIMIT);
        while !safe.is_char_boundary(end) {
            end -= 1
        }
        let label = if sent {
            "POST · 请求".to_owned()
        } else {
            self.status
                .map(|code| format!("HTTP {code}"))
                .unwrap_or_else(|| "Hermes · 已完成".into())
        };
        let entry =
            json!({"label":label,"body":&safe[..end],"truncated":truncated||end<safe.len()});
        let Ok(_lock) = FILES.lock() else { return };
        if fs::create_dir_all(&dir).is_err()
            || fs::write(dir.join(&self.id), entry.to_string()).is_err()
        {
            return;
        }
        if let Ok(list) = ids(&dir) {
            for old in list.iter().skip(KEEP) {
                let _ = fs::remove_file(dir.join(old));
            }
        }
    }
}
impl Drop for Capture<'_> {
    fn drop(&mut self) {
        if self.status.is_some() {
            self.save(false, &self.bytes, self.truncated)
        }
    }
}

#[tauri::command]
pub(super) fn raw_history(
    workspace: State<'_, Workspace>,
    sent: bool,
    id: Option<String>,
    clear: bool,
) -> Outcome<Value> {
    let _lock = FILES.lock().map_err(readable_error)?;
    let dir = folder(&workspace.directory, sent);
    if let Some(id) = id {
        if !valid(&id) {
            return Err("记录编号无效".into());
        }
        return serde_json::from_slice(&fs::read(dir.join(id)).map_err(readable_error)?)
            .map_err(readable_error);
    }
    let list = ids(&dir).map_err(readable_error)?;
    if clear {
        workspace.require_writable()?;
        for name in list {
            fs::remove_file(dir.join(name)).map_err(readable_error)?
        }
        Ok(json!([]))
    } else {
        Ok(json!(list))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn raw_limit_distinguishes_exact_fit_and_split_utf8() {
        let root=tempfile::tempdir().unwrap();
        let mut raw=Capture::new(root.path(),String::new());
        raw.status(500);
        raw.chunk(&vec![b'x';LIMIT-1]);
        raw.chunk(&[0xe4]);
        assert!(!raw.error_preview_complete());
        raw.chunk(&[0xb8,0xad]);
        assert!(raw.error_preview_complete());
        let file=folder(root.path(),false).join(&raw.id);
        drop(raw);
        let row:Value=serde_json::from_slice(&fs::read(file).unwrap()).unwrap();
        assert_eq!(row["body"].as_str().unwrap().len(),LIMIT-1);
        assert_eq!(row["truncated"],true);
    }
    #[test]
    fn paired_raws_are_bounded_and_local_to_the_transport() {
        let root = tempfile::tempdir().unwrap();
        let key = "do-not-store-this";
        let request = reqwest::Client::new()
            .post("https://example.invalid/chat/completions")
            .bearer_auth(key)
            .header("x-session-salt", "private-header")
            .json(&json!({"messages":["hello"]}))
            .build()
            .unwrap();
        for _ in 0..13 {
            let mut raw = Capture::begin(root.path(), &request);
            raw.status(429);
            raw.chunk(b"data: ");
            raw.chunk(key.as_bytes());
            raw.chunk(&vec![b'x'; LIMIT]);
        }
        let requests = folder(root.path(), true);
        let responses = folder(root.path(), false);
        let keys = ids(&requests).unwrap();
        assert_eq!(keys.len(), KEEP);
        assert_eq!(keys, ids(&responses).unwrap());
        let sent: Value =
            serde_json::from_slice(&fs::read(requests.join(&keys[0])).unwrap()).unwrap();
        assert_eq!(sent["body"], r#"{"messages":["hello"]}"#);
        let text = fs::read_to_string(responses.join(&keys[0])).unwrap();
        assert!(!text.contains(key));
        assert!(!text.contains("private-header"));
        let received: Value = serde_json::from_str(&text).unwrap();
        assert_eq!(received["label"], "HTTP 429");
        assert_eq!(received["truncated"], true);
        assert!(
            received["body"]
                .as_str()
                .unwrap()
                .starts_with("data: [API KEY HIDDEN]")
        );
    }

    #[test]
    fn transport_keeps_wire_body_for_http_errors_invalid_json_and_streams() {
        use std::{
            io::{BufRead, BufReader, Read, Write},
            net::TcpListener,
        };
        let root = tempfile::tempdir().unwrap();
        let wire = r#"{"messages":[{"role":"user","content":"你好"}],"model":"sample"}"#;
        let events = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"早\"}}]}\n\ndata: [DONE]\n\n";
        for (status, mime, text, stream) in [
            (
                "403 Forbidden",
                "application/json",
                "{\"error\":\"denied\"}",
                false,
            ),
            ("200 OK", "text/html", "<html>gateway offline</html>", false),
            ("200 OK", "text/event-stream", events, true),
        ] {
            let listener = TcpListener::bind("127.0.0.1:0").unwrap();
            let url = format!(
                "http://{}/v1/chat/completions",
                listener.local_addr().unwrap()
            );
            let server = std::thread::spawn(move || {
                let (mut socket, _) = listener.accept().unwrap();
                socket
                    .set_read_timeout(Some(Duration::from_secs(5)))
                    .unwrap();
                let mut input = BufReader::new(&mut socket);
                let mut length = 0;
                loop {
                    let mut line = String::new();
                    assert!(input.read_line(&mut line).unwrap() > 0);
                    if line == "\r\n" {
                        break;
                    }
                    if let Some(n) = line.to_lowercase().strip_prefix("content-length:") {
                        length = n.trim().parse().unwrap()
                    }
                }
                let mut payload = vec![0; length];
                input.read_exact(&mut payload).unwrap();
                assert_eq!(payload, wire.as_bytes());
                write!(socket,"HTTP/1.1 {status}\r\nContent-Type: {mime}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{text}",text.len()).unwrap();
            });
            let result = tauri::async_runtime::block_on(async {
                let client = reqwest::Client::builder().no_proxy().build().unwrap();
                let channel = tauri::ipc::Channel::new(|_| Ok(()));
                api_json_stream(
                    client.post(url).body(wire),
                    stream.then_some(&channel),
                    None,
                    Some(root.path()),
                )
                .await
            });
            server.join().unwrap();
            if stream {
                assert_eq!(result.unwrap()["choices"][0]["message"]["content"], "早")
            } else {
                assert!(result.is_err())
            }
            let responses = folder(root.path(), false);
            let id = &ids(&responses).unwrap()[0];
            let entry = |dir: std::path::PathBuf| {
                serde_json::from_slice::<Value>(&fs::read(dir.join(id)).unwrap()).unwrap()
            };
            assert_eq!(entry(responses)["body"], text);
            assert_eq!(entry(folder(root.path(), true))["body"], wire);
        }
    }
}
