use crate::{Outcome, Workspace, protect_secret, read_bounded, readable_error};
use serde_json::Value;
use std::{fs::File, time::Duration};
use tauri::State;

fn route(service: &str, body: &Value) -> Outcome<&'static str> {
    let action = body["action"].as_str().unwrap_or("");
    match service {
        "outreach-sync" if body["enabled"].is_boolean() && body["id"].is_string() => {
            Ok("/cloud/sync")
        }
        "outreach-inbox" if body["id"].is_string() => Ok("/cloud/inbox"),
        "outreach-presence" if body["ids"].is_array() && body["online"].is_boolean() => {
            Ok("/cloud/presence")
        }
        "workshop" if action == "mobile-status" && body["ids"].as_array().is_some_and(|ids|
            (1..=30).contains(&ids.len()) && ids.iter().all(|id| id.as_str().is_some_and(|s| s.len()==36 && crate::valid_id(s)))) =>
        {
            Ok("/cloud/workshop/owner")
        }
        "workshop" if action == "cancel" && body["id"].as_str().is_some_and(|s| s.len()==36 && crate::valid_id(s)) =>
        {
            Ok("/cloud/workshop/owner")
        }
        "qq" if matches!(action, "list" | "probe" | "pause" | "save" | "records") => {
            Ok("/cloud/messaging/manage")
        }
        "qq" if matches!(action, "delete" | "clear-history")
            && body["id"].is_string()
            && body["revision"].as_u64().is_some_and(|n| n > 0) =>
        {
            Ok("/cloud/messaging/manage")
        }
        "qq" if body["routeId"]
            .as_str()
            .is_some_and(|s| !s.is_empty() && s.len() <= 100)
            && matches!(
                action,
                "reminder-list"
                    | "reminder-preview"
                    | "reminder-save"
                    | "reminder-confirm"
                    | "reminder-cancel"
                    | "sticker-list"
                    | "sticker-save"
                    | "sticker-remove"
                    | "sticker-preview"
                    | "sticker-tag"
                    | "sticker-describe"
                    | "sticker-review-list"
                    | "sticker-review-start"
                    | "sticker-review-accept"
                    | "sticker-review-reject"
                    | "sticker-review-cancel"
                    | "memory-list"
                    | "memory-save"
                    | "memory-preview"
                    | "memory-approve"
                    | "memory-reject"
                    | "memory-forget"
                    | "context-list"
                    | "context-remove"
            ) =>
        {
            Ok("/cloud/messaging/manage")
        }
        "workshop"
            if matches!(
                action,
                "list"
                    | "job"
                    | "runtime-status"
                    | "hermes-list"
                    | "hermes-status"
                    | "hermes-get"
                    | "hermes-stop"
                    | "hermes-chat-submit"
                    | "workflow-list"
                    | "workflow-get"
                    | "create"
                    | "workflow-create"
                    | "workflow-pause"
                    | "workflow-stop"
                    | "workflow-resume"
                    | "workflow-step-retry"
                    | "continuation-inputs"
                    | "artifact"
            ) =>
        {
            Ok("/cloud/workshop/owner")
        }
        "workshop"
            if action == "hermes-native-submit"
                && matches!(
                    body["request"]["operation"].as_str(),
                    Some(
                        "skills"
                            | "skill"
                            | "read"
                            | "readpage"
                            | "searchset"
                            | "readset"
                            | "write-delivery"
                    )
                ) =>
        {
            Ok("/cloud/workshop/owner")
        }
        _ => Err("未知的服务操作。".into()),
    }
}

#[tauri::command]
pub async fn companion_rpc(
    workspace: State<'_, Workspace>,
    service: String,
    body: Value,
    expected_server: String,
) -> Outcome<Value> {
    if body["action"] == "artifact" {
        return Err("请通过保存产物入口下载。".into());
    }
    request(
        &workspace,
        &service,
        body,
        &expected_server,
        4 * 1024 * 1024,
    )
    .await
}
async fn request(
    workspace: &Workspace,
    service: &str,
    body: Value,
    expected_server: &str,
    limit: usize,
) -> Outcome<Value> {
    let route = route(&service, &body)?;
    let file = File::open(workspace.directory.join("device-sync/sync_settings"))
        .map_err(|_| "请在设备与数据中保存 Pro 档位和服务器信息。")?;
    let settings: Value =
        serde_json::from_slice(&protect_secret(&read_bounded(file, 32768)?, false)?)
            .map_err(readable_error)?;
    if settings["tier"].as_u64() != Some(3) {
        return Err("此功能需要 Pro 档位。".into());
    }
    if settings["server"].as_str() != Some(expected_server) {
        return Err("服务器已切换，请重新打开服务面板。".into());
    }
    let mut url = reqwest::Url::parse(settings["server"].as_str().unwrap_or(""))
        .map_err(|_| "请填写 HTTPS 服务器根地址。")?;
    if url.scheme() != "https"
        || !url.username().is_empty()
        || url.password().is_some()
        || url.path() != "/"
        || url.fragment().is_some()
        || url.query().is_some()
        || url.host().is_none()
    {
        return Err("服务器根地址无效。".into());
    }
    let key = settings["token"]
        .as_str()
        .filter(|s| s.len() >= 32 && s.len() <= 512 && !s.chars().any(char::is_control))
        .ok_or("请检查服务器令牌。")?;
    url.set_path(route);
    let raw = serde_json::to_vec(&body).map_err(readable_error)?;
    if raw.len() > 260 * 1024 {
        return Err("请求过长。".into());
    }
    let request = workspace
        .client
        .post(url)
        .bearer_auth(key)
        .timeout(Duration::from_secs(20))
        .header("Content-Type", "application/json")
        .body(raw);
    if service=="workshop" && body["action"]=="hermes-chat-submit"{
        return crate::api_json_stream(request,None,None,Some(&workspace.directory)).await
    }
    let mut response=request.send()
        .await
        .map_err(|_| "无法连通服务器，请检查网络。")?;
    if !response.status().is_success() {
        return Err(format!("服务器返回 HTTP {}。", response.status().as_u16()));
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(|_| "读取响应中断。")? {
        if bytes.len() + chunk.len() > limit {
            return Err("响应超过本次操作的大小上限。".into());
        }
        bytes.extend_from_slice(&chunk);
    }
    let result:Value=serde_json::from_slice(&bytes).map_err(|_| "服务端未返回有效 JSON。")?;
    if service=="workshop" && body["action"]=="hermes-get" && result["job"]["state"]=="completed"
        && body["thread"].as_str().is_some_and(|s|s.starts_with("desktop:")) {
        crate::raw_history::Capture::completed_bridge(&workspace.directory,key,&bytes);
    }
    Ok(result)
}

#[tauri::command]
pub async fn save_workshop_artifact(
    app: tauri::AppHandle,
    workspace: State<'_, Workspace>,
    server: String,
    job: String,
    idx: u32,
    digest: String,
) -> Outcome<bool> {
    use base64::Engine;
    use tauri_plugin_dialog::DialogExt;
    let file = request(
        &workspace,
        "workshop",
        serde_json::json!({"action":"artifact","id":job,"idx":idx}),
        &server,
        45 * 1024 * 1024,
    )
    .await?;
    let name = file["name"]
        .as_str()
        .filter(|s| {
            !s.is_empty()
                && s.len() <= 300
                && !s.contains(['/', '\\', ':'])
                && !s.chars().any(char::is_control)
        })
        .ok_or("产物名称无效。")?
        .to_string();
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(file["data"].as_str().ok_or("产物正文缺失。")?)
        .map_err(readable_error)?;
    if file["sha256"].as_str() != Some(digest.as_str()) || crate::sha256_hex(&bytes) != digest {
        return Err("产物校验不一致，请刷新后重试。".into());
    }
    tauri::async_runtime::spawn_blocking(move || {
        let Some(dest) = app.dialog().file().set_file_name(name).blocking_save_file() else {
            return Ok(false);
        };
        crate::write_atomic(&dest.into_path().map_err(readable_error)?, &bytes)?;
        Ok(true)
    })
    .await
    .map_err(readable_error)?
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    #[test]
    fn scope_actions_by_service() {
        assert!(route("qq", &json!({"action":"pause"})).is_ok());
        assert!(route("qq", &json!({"action":"login-secret"})).is_err());
        assert!(
            route(
                "workshop",
                &json!({"action":"hermes-native-submit","request":{"operation":"skills"}})
            )
            .is_ok()
        );
        assert!(
            route(
                "workshop",
                &json!({"action":"hermes-native-submit","request":{"operation":"execute"}})
            )
            .is_err()
        );
    }
}
