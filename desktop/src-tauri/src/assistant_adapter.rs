use super::*;
use serde::{Deserialize, Serialize};

fn default_host() -> String {
    "127.0.0.1".into()
}

#[derive(Clone, Default, Serialize, Deserialize)]
struct Adapter {
    #[serde(default = "default_host")]
    host: String,
    port: u16,
    model: String,
    token: String,
    enabled: bool,
}

fn effective_host(host: &str) -> &str {
    let trimmed = host.trim();
    if trimmed.is_empty() {
        "127.0.0.1"
    } else {
        trimmed
    }
}

fn valid_lan_host(raw: &str) -> Outcome<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.eq_ignore_ascii_case("localhost") || trimmed == "127.0.0.1" {
        return Ok("127.0.0.1".into());
    }
    let ip: std::net::Ipv4Addr = trimmed
        .parse()
        .map_err(|_| "请输入 127.0.0.1 或局域网 IPv4 地址（如 192.168.x.x）")?;
    let octets = ip.octets();
    let is_private = ip.is_loopback()
        || octets[0] == 10
        || (octets[0] == 172 && (16..=31).contains(&octets[1]))
        || (octets[0] == 192 && octets[1] == 168)
        || (octets[0] == 169 && octets[1] == 254);
    if !is_private {
        return Err("高级 Wi-Fi 助手仅允许本机或同一局域网私有 IP 地址".into());
    }
    Ok(ip.to_string())
}

fn load_from_dir(dir: &Path, kind: &str) -> Outcome<Adapter> {
    let (port, _) = spec(kind)?;
    let path = dir.join(format!("assistant-{kind}.enc"));
    match File::open(path) {
        Ok(f) => {
            let mut cfg: Adapter = serde_json::from_slice(&protect_secret(&read_bounded(f, 32768)?, false)?)
                .map_err(readable_error)?;
            if cfg.host.trim().is_empty() {
                cfg.host = default_host();
            }
            Ok(cfg)
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Adapter {
            host: default_host(),
            port,
            ..Default::default()
        }),
        Err(e) => Err(readable_error(e)),
    }
}

fn spec(kind: &str) -> Outcome<(u16, &'static str)> {
    match kind {
        "hermes" => Ok((8642, "hermes")),
        "openclaw" => Ok((18789, "openclaw")),
        _ => Err("未知的助手后端".into()),
    }
}
fn load(ws: &Workspace, kind: &str) -> Outcome<Adapter> {
    load_from_dir(&ws.directory, kind)
}
fn save(ws: &Workspace, kind: &str, value: &Adapter) -> Outcome<()> {
    let _guard = ws.write_lock.lock().map_err(readable_error)?;
    ws.require_writable()?;
    write_atomic(
        &ws.directory.join(format!("assistant-{kind}.enc")),
        &protect_secret(&serde_json::to_vec(value).map_err(readable_error)?, true)?,
    )
}
fn install_hint(kind: &str) -> bool {
    let executable = ["exe", "cmd", "bat"].iter().any(|ext| {
        std::env::var_os("PATH").is_some_and(|paths| {
            std::env::split_paths(&paths)
                .any(|d| d.is_absolute() && d.join(format!("{kind}.{ext}")).is_file())
        })
    });
    executable
        || if kind == "hermes" {
            std::env::var_os("LOCALAPPDATA").is_some_and(|p| {
                PathBuf::from(p)
                    .join("KivotosHermesLab/phone-link/host-link.py")
                    .is_file()
            })
        } else {
            std::env::var_os("APPDATA").is_some_and(|p| {
                PathBuf::from(p)
                    .join("npm/node_modules/openclaw/package.json")
                    .is_file()
            })
        }
}
fn find_exe(name: &str) -> Option<PathBuf> {
    std::env::split_paths(&std::env::var_os("PATH")?)
        .filter(|p| p.is_absolute())
        .map(|p| p.join(name))
        .find(|p| p.is_file())
}
static CHILDREN: std::sync::LazyLock<Mutex<HashMap<String, crate::managed_child::ManagedChild>>> =
    std::sync::LazyLock::new(Default::default);
pub(crate) fn stop_gateways() -> Outcome<()> {
    CHILDREN.lock().map_err(readable_error)?.clear();
    Ok(())
}
fn start_gateway(kind: &str, port: u16, token: &str) -> Outcome<()> {
    if port == 0 {
        return Err("端口无效".into());
    }
    let mut children = CHILDREN.lock().map_err(readable_error)?;
    if let Some(child) = children.get_mut(kind) {
        if child.try_wait().map_err(readable_error)?.is_none() {
            return Err("已启动本应用提交的网关进程，可再次检测。".into());
        }
    }
    if std::net::TcpStream::connect_timeout(
        &([127, 0, 0, 1], port).into(),
        Duration::from_millis(400),
    )
    .is_ok()
    {
        return Err("该端口已有服务，请先检测或核对令牌。".into());
    }
    let mut cmd = if kind == "hermes" {
        let exe = find_exe("hermes.exe")
            .or_else(|| {
                std::env::var_os("LOCALAPPDATA")
                    .map(|p| PathBuf::from(p).join("KivotosHermesLab/bin/hermes.exe"))
                    .filter(|p| p.is_file())
            })
            .ok_or("请在安装 Hermes 的环境中运行 hermes gateway run。")?;
        let mut c = std::process::Command::new(exe);
        c.args(["gateway", "run"])
            .env("API_SERVER_ENABLED", "true")
            .env("API_SERVER_HOST", "127.0.0.1")
            .env("API_SERVER_PORT", port.to_string());
        if !token.is_empty() {
            c.env("API_SERVER_KEY", token);
        }
        c
    } else {
        let script = std::env::var_os("APPDATA")
            .map(|p| PathBuf::from(p).join("npm/node_modules/openclaw/openclaw.mjs"))
            .filter(|p| p.is_file())
            .ok_or("请在 Windows Hub 或安装 OpenClaw 的环境中启动网关。")?;
        let mut c = std::process::Command::new(find_exe("node.exe").ok_or("未找到 Node.js")?);
        c.arg(script)
            .args(["gateway", "run", "--bind", "loopback", "--port"])
            .arg(port.to_string());
        c
    };
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x08000000);
    }
    use std::process::Stdio;
    cmd.stdin(Stdio::null())
        .stdout(Stdio::null())
        .stderr(Stdio::null());
    children.insert(
        kind.into(),
        crate::managed_child::ManagedChild::spawn(&mut cmd).map_err(|e| format!("启动网关失败：{e}"))?,
    );
    Ok(())
}
fn client() -> Outcome<reqwest::Client> {
    reqwest::Client::builder()
        .no_proxy()
        .redirect(reqwest::redirect::Policy::none())
        .connect_timeout(Duration::from_secs(3))
        .build()
        .map_err(readable_error)
}
fn request(req: reqwest::RequestBuilder, token: &str) -> reqwest::RequestBuilder {
    if token.is_empty() {
        req
    } else {
        req.bearer_auth(token)
    }
}
async fn models(kind: &str, cfg: &Adapter) -> Outcome<Vec<String>> {
    let host = effective_host(&cfg.host);
    let req = client()?
        .get(format!("http://{host}:{}/v1/models", cfg.port))
        .timeout(Duration::from_secs(6));
    let body = api_json(request(req, &cfg.token)).await?;
    let ids: Vec<_> = body["data"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|r| r["id"].as_str())
        .filter(|s| {
            !s.is_empty()
                && s.len() <= 200
                && (kind != "openclaw" || *s == "openclaw" || s.starts_with("openclaw/"))
        })
        .take(128)
        .map(str::to_owned)
        .collect();
    if ids.is_empty() {
        Err("接口未公布此后端可用的模型。请检查端口和 API 配置。".into())
    } else {
        Ok(ids)
    }
}
fn public(cfg: &Adapter, kind: &str) -> Value {
    json!({"kind":kind,"host":effective_host(&cfg.host),"port":cfg.port,"model":cfg.model,"enabled":cfg.enabled,"hasToken":!cfg.token.is_empty(),"installedHint":install_hint(kind)})
}
#[tauri::command]
pub async fn assistant_adapter(
    workspace: State<'_, Workspace>,
    kind: String,
    action: String,
    host: Option<String>,
    port: Option<u16>,
    token: Option<String>,
    model: Option<String>,
) -> Outcome<Value> {
    let mut cfg = load(&workspace, &kind)?;
    if action == "status" {
        return Ok(public(&cfg, &kind));
    }
    if action == "disable" {
        CHILDREN.lock().map_err(readable_error)?.remove(&kind);
        cfg.enabled = false;
        save(&workspace, &kind, &cfg)?;
        return Ok(public(&cfg, &kind));
    }
    if !matches!(action.as_str(), "detect" | "enable" | "start" | "connect") {
        return Err("不支持的连接操作".into());
    }
    let next_host = match host {
        Some(raw) => valid_lan_host(&raw)?,
        None => effective_host(&cfg.host).to_owned(),
    };
    let port = port.unwrap_or(cfg.port);
    if port == 0 {
        return Err("请输入 1–65535 的端口".into());
    }
    if cfg.port != port || effective_host(&cfg.host) != next_host {
        if token.is_none() {
            cfg.token.clear();
        }
    }
    cfg.host = next_host;
    cfg.port = port;
    if let Some(key) = token {
        if key.len() > 4096 || key.chars().any(char::is_control) {
            return Err("令牌格式无效".into());
        }
        if !key.is_empty() {
            cfg.token = key;
        }
    }
    if action == "start" {
        if effective_host(&cfg.host) != "127.0.0.1" {
            return Err("远程局域网网关请在对应设备上启动，本机仅可自动启动 127.0.0.1 网关。".into());
        }
        start_gateway(&kind, cfg.port, &cfg.token)?;
        if let Err(err) = save(&workspace, &kind, &cfg) {
            CHILDREN.lock().map_err(readable_error)?.remove(&kind);
            return Err(err);
        }
        return Ok(public(&cfg, &kind));
    }
    let started_at = std::time::Instant::now();
    let mut result = public(&cfg, &kind);
    let mut ids_result = models(&kind, &cfg).await;
    if ids_result.is_err() && action == "connect" && effective_host(&cfg.host) == "127.0.0.1" && install_hint(&kind) {
        let _ = start_gateway(&kind, cfg.port, &cfg.token);
        for _ in 0..4 {
            let _ = tauri::async_runtime::spawn_blocking(|| std::thread::sleep(Duration::from_millis(650))).await;
            ids_result = models(&kind, &cfg).await;
            if ids_result.is_ok() {
                break;
            }
        }
    }
    let ids = match ids_result {
        Ok(ids) => ids,
        Err(e) if action == "detect" => {
            result["issue"] = json!(e);
            result["latencyMs"] = json!(started_at.elapsed().as_millis() as u64);
            return Ok(result);
        }
        Err(e) => return Err(e),
    };
    let latency = started_at.elapsed().as_millis() as u64;
    if action == "enable" || action == "connect" {
        cfg.model = model
            .filter(|m| !m.is_empty() && ids.contains(m))
            .or_else(|| (!cfg.model.is_empty() && ids.contains(&cfg.model)).then(|| cfg.model.clone()))
            .unwrap_or_else(|| ids[0].clone());
        cfg.enabled = true;
        save(&workspace, &kind, &cfg)?;
        result = public(&cfg, &kind);
    }
    result["models"] = json!(ids);
    result["latencyMs"] = json!(latency);
    Ok(result)
}
pub(crate) async fn lan_check(dir: &Path, kind: &str) -> Outcome<Value> {
    let cfg = load_from_dir(dir, kind)?;
    let mut result = public(&cfg, kind);
    let started_at = std::time::Instant::now();
    match models(kind, &cfg).await {
        Ok(ids) => {
            result["connected"] = json!(true);
            result["models"] = json!(ids);
            result["latencyMs"] = json!(started_at.elapsed().as_millis() as u64);
            Ok(result)
        }
        Err(e) => {
            result["connected"] = json!(false);
            result["issue"] = json!(e);
            result["latencyMs"] = json!(started_at.elapsed().as_millis() as u64);
            Ok(result)
        }
    }
}
pub(crate) async fn lan_connect(dir: &Path, kind: &str) -> Outcome<Value> {
    let mut cfg = load_from_dir(dir, kind)?;
    let started_at = std::time::Instant::now();
    let mut ids_result = models(kind, &cfg).await;
    if ids_result.is_err() && effective_host(&cfg.host) == "127.0.0.1" && install_hint(kind) {
        let _ = start_gateway(kind, cfg.port, &cfg.token);
        for _ in 0..4 {
            let _ = tauri::async_runtime::spawn_blocking(|| std::thread::sleep(Duration::from_millis(650))).await;
            ids_result = models(kind, &cfg).await;
            if ids_result.is_ok() {
                break;
            }
        }
    }
    let ids = ids_result?;
    if cfg.model.is_empty() || !ids.contains(&cfg.model) {
        cfg.model = ids[0].clone();
    }
    cfg.enabled = true;
    write_atomic(
        &dir.join(format!("assistant-{kind}.enc")),
        &protect_secret(&serde_json::to_vec(&cfg).map_err(readable_error)?, true)?,
    )?;
    let mut result = public(&cfg, kind);
    result["connected"] = json!(true);
    result["models"] = json!(ids);
    result["latencyMs"] = json!(started_at.elapsed().as_millis() as u64);
    Ok(result)
}
pub(crate) async fn lan_reply(
    dir: &Path,
    kind: &str,
    messages: Vec<Value>,
    room: Option<&str>,
) -> Outcome<String> {
    let cfg = load_from_dir(dir, kind)?;
    if !cfg.enabled {
        return Err(format!("电脑端尚未启用 Wi-Fi 版 {}，请在电脑「助手与后端」中点击请求连接。", if kind == "hermes" { "Hermes" } else { "OpenClaw" }));
    }
    dispatch(kind, &cfg, messages, room, Some(dir)).await
}
#[tauri::command]
pub async fn local_assistant_reply(
    workspace: State<'_, Workspace>,
    kind: String,
    messages: Vec<Value>,
    room: Option<String>,
) -> Outcome<Option<String>> {
    let cfg = load(&workspace, &kind)?;
    if !cfg.enabled {
        return Ok(None);
    }
    dispatch(&kind, &cfg, messages, room.as_deref(), Some(&workspace.directory))
        .await
        .map(Some)
}
async fn dispatch(
    kind: &str,
    cfg: &Adapter,
    messages: Vec<Value>,
    room: Option<&str>,
    raw_root: Option<&Path>,
) -> Outcome<String> {
    if messages.is_empty()
        || messages.len() > 100
        || !messages.iter().all(|m| {
            matches!(m["role"].as_str(), Some("system" | "user" | "assistant"))
                && m["content"].is_string()
        })
        || serde_json::to_vec(&messages).map_err(readable_error)?.len() > 240000
    {
        return Err("文件助手上下文超出限制。".into());
    }
    let host = effective_host(&cfg.host);
    let req = client()?
        .post(format!("http://{host}:{}/v1/chat/completions", cfg.port))
        .timeout(Duration::from_secs(180));
    let mut req = request(req, &cfg.token);
    let mut payload = json!({"model":cfg.model,"messages":messages,"stream":false});
    if let Some(id) = room.filter(|v| valid_id(v)) {
        let session = format!("kivotos-files-{id}");
        if kind == "hermes" {
            req = req.header("X-Hermes-Session-Key", session);
        } else {
            payload["user"] = json!(session);
        }
    }
    let response = api_json_stream(req.json(&payload),None,None,raw_root).await?;
    reply_text(&response, false, false)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{BufRead, BufReader};

    #[test]
    fn both_gateways_authenticate_and_receive_the_file_request() {
        for kind in ["openclaw", "hermes"] {
            let listener = std::net::TcpListener::bind(("127.0.0.1", 0)).unwrap();
            let port = listener.local_addr().unwrap().port();
            let model = if kind == "hermes" {
                "hermes-agent"
            } else {
                "openclaw/default"
            };
            let server = std::thread::spawn(move || {
                for step in 0..3 {
                    let (mut stream, _) = listener.accept().unwrap();
                    stream
                        .set_read_timeout(Some(Duration::from_secs(5)))
                        .unwrap();
                    let mut reader = BufReader::new(&stream);
                    let mut headers = String::new();
                    loop {
                        let mut line = String::new();
                        assert!(reader.read_line(&mut line).unwrap() > 0);
                        if line == "\r\n" {
                            break;
                        }
                        headers.push_str(&line);
                    }
                    let lower = headers.to_lowercase();
                    let (status, data) = match step {
                        0 => {
                            assert!(lower.starts_with("get /v1/models "));
                            ("401 Unauthorized", json!({}))
                        }
                        1 => {
                            assert!(lower.contains("authorization: bearer fixture-key"));
                            ("200 OK", json!({"data":[{"id":model}]}))
                        }
                        _ => {
                            assert!(lower.starts_with("post /v1/chat/completions "));
                            assert!(lower.contains("authorization: bearer fixture-key"));
                            let bytes = lower
                                .lines()
                                .find_map(|l| l.strip_prefix("content-length: "))
                                .unwrap()
                                .trim()
                                .parse()
                                .unwrap();
                            let mut buffer = vec![0; bytes];
                            reader.read_exact(&mut buffer).unwrap();
                            let body: Value = serde_json::from_slice(&buffer).unwrap();
                            assert_eq!(body["model"], model);
                            assert_eq!(body["messages"][0]["content"], "整理附件");
                            if kind == "openclaw" {
                                assert_eq!(body["user"], "kivotos-files-room1");
                            } else {
                                assert!(lower.contains("x-hermes-session-key: kivotos-files-room1"));
                            }
                            (
                                "200 OK",
                                json!({"choices":[{"message":{"content":"已整理"}}]}),
                            )
                        }
                    };
                    let data = data.to_string();
                    write!(stream,"HTTP/1.1 {status}\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: {}\r\n\r\n{data}",data.len()).unwrap();
                }
            });
            tauri::async_runtime::block_on(async {
                let mut cfg = Adapter {
                    port,
                    model: model.into(),
                    ..Default::default()
                };
                assert!(models(kind, &cfg).await.unwrap_err().contains("401"));
                cfg.token = "fixture-key".into();
                assert_eq!(models(kind, &cfg).await.unwrap(), [model]);
                assert!(!public(&cfg, kind).to_string().contains("fixture-key"));
                assert_eq!(
                    dispatch(
                        kind,
                        &cfg,
                        vec![json!({"role":"user","content":"整理附件"})],
                        Some("room1"),None
                    )
                    .await
                    .unwrap(),
                    "已整理"
                );
            });
            server.join().unwrap();
        }
    }
}
