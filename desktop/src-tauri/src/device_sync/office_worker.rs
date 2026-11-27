use super::*;
use std::{
    collections::BTreeMap,
    path::Path,
    sync::{LazyLock, OnceLock, mpsc},
    time::Duration,
};
use tauri::Emitter;
type Parts = BTreeMap<String, String>;
type Reply = Outcome<(Parts, u64)>;
type Notify = Box<dyn Fn(&str) -> Outcome<()> + Send + Sync>;
static NOTIFY: OnceLock<Notify> = OnceLock::new();
static NEXT: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);
struct Pending {
    input: Option<Value>,
    sender: mpsc::SyncSender<Reply>,
}
static REQUESTS: LazyLock<Mutex<HashMap<String, Pending>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));
#[tauri::command]
pub fn office_worker_ready(app: AppHandle) {
    let _ = NOTIFY.set(Box::new(move |id| {
        app.emit_to("main", "workspace-office", id)
            .map_err(readable_error)
    }));
}
#[tauri::command]
pub fn office_worker_input(id: String) -> Outcome<Value> {
    REQUESTS
        .lock()
        .map_err(readable_error)?
        .get_mut(&id)
        .and_then(|p| p.input.take())
        .ok_or_else(|| "编辑请求已结束".into())
}
#[tauri::command]
pub fn office_worker_finish(
    id: String,
    parts: Option<Parts>,
    count: Option<u64>,
    error: Option<String>,
) -> Outcome<()> {
    let Some(p) = REQUESTS.lock().map_err(readable_error)?.remove(&id) else {
        return Ok(());
    };
    let result = if let Some(e) = error {
        Err(e)
    } else {
        Ok((parts.ok_or("没有修改")?, count.ok_or("未收到修改数量")?))
    };
    let _ = p.sender.send(result);
    Ok(())
}
pub(super) fn apply(root: &Path, pair: &str, room: &str, path: &Path, q: &Value) -> Outcome<Value> {
    let kind = workspace_files::ext(path);
    if !matches!(kind.as_str(), "docx" | "pptx" | "xlsx") {
        return Err("请选择 DOCX、PPTX 或 XLSX".into());
    }
    let bytes = read_bounded(File::open(path).map_err(readable_error)?, 16 * 1024 * 1024)?;
    let digest = crate::sha256_hex(&bytes);
    let job = workspace_files::job_for(&json!([room, path, digest, q["edit"]]))?;
    let parts = crate::local_docs::edit::office_parts(&bytes)?;
    let name = path.file_name().unwrap_or_default().to_string_lossy();
    let notify = NOTIFY.get().ok_or("电脑编辑器尚未就绪")?;
    let id = NEXT
        .fetch_add(1, std::sync::atomic::Ordering::Relaxed)
        .to_string();
    let (sender, receiver) = mpsc::sync_channel(1);
    let input =
        json!({"source":{"name":name,"kind":kind,"token":digest,"parts":parts},"edit":q["edit"]});
    REQUESTS.lock().map_err(readable_error)?.insert(
        id.clone(),
        Pending {
            input: Some(input),
            sender,
        },
    );
    let run = (|| {
        notify(&id)?;
        let (result, count) = receiver
            .recv_timeout(Duration::from_secs(25))
            .map_err(|_| "电脑编辑器未在时限内返回，请重试")??;
        let output = crate::local_docs::edit::edited_bytes(&bytes, &result)?;
        if crate::sha256_hex(&read_bounded(
            File::open(path).map_err(readable_error)?,
            16 * 1024 * 1024,
        )?) != digest
        {
            return Err("源文件已变化，请重新核对".into());
        }
        let title = format!(
            "{}-修订.{}",
            path.file_stem().unwrap_or_default().to_string_lossy(),
            kind
        );
        let card = deliveries::publish(
            root,
            pair,
            &json!({"room":room,"job":job,"format":kind,"name":title,"text":"修订副本"}),
            Some(output),
        )?;
        Ok(
            json!({"name":card["name"],"id":card["id"],"path":workspace_files::card_path(&card)?,"count":count}),
        )
    })();
    REQUESTS.lock().map_err(readable_error)?.remove(&id);
    run
}
