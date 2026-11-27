use crate::{Outcome, Workspace, api_json, authenticated, endpoint, read_bounded, readable_error};
use serde_json::{Value, json};
use std::{fs::File, time::Duration};
use tauri::{AppHandle, State};
use tauri_plugin_dialog::DialogExt;

#[tauri::command]
pub async fn transcribe_local_media(
    app: AppHandle,
    workspace: State<'_, Workspace>,
    id: String,
    base: String,
    model: String,
    subtitles: bool,
) -> Outcome<Option<Value>> {
    let selected = tauri::async_runtime::spawn_blocking(move || -> Outcome<_> {
        let Some(file) = app
            .dialog()
            .file()
            .set_title("选择并发送给转写服务")
            .add_filter(
                "音视频",
                &[
                    "wav", "mp3", "m4a", "mp4", "mpeg", "webm", "ogg", "flac", "mpga",
                ],
            )
            .blocking_pick_file()
        else {
            return Ok(None);
        };
        let path = file.into_path().map_err(readable_error)?;
        let ext = path
            .extension()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_ascii_lowercase();
        let raw = read_bounded(File::open(&path).map_err(readable_error)?, 24 * 1024 * 1024)?;
        if raw.is_empty() {
            return Err("媒体文件为空。".into());
        }
        Ok(Some((
            path.file_name()
                .unwrap_or_default()
                .to_string_lossy()
                .into_owned(),
            ext,
            raw,
        )))
    })
    .await
    .map_err(readable_error)??;
    let Some((name, ext, raw)) = selected else {
        return Ok(None);
    };
    transcribe(&workspace,&id,&base,&model,subtitles,name,ext,raw).await.map(Some)
}

pub(crate) async fn transcribe(workspace:&Workspace,id:&str,base:&str,model:&str,subtitles:bool,name:String,ext:String,raw:Vec<u8>)->Outcome<Value>{
    let url = endpoint(&base, "audio/transcriptions")?;
    if model.trim().is_empty() || model.len() > 120 || model.chars().any(char::is_control) {
        return Err("转写模型名称无效。".into());
    }
        let mime = match ext.as_str() {
            "wav" => "audio/wav",
            "mp3" | "mpga" => "audio/mpeg",
            "m4a" => "audio/mp4",
            "mp4" => "video/mp4",
            "mpeg" => "video/mpeg",
            "webm" => "video/webm",
            "ogg" => "audio/ogg",
            "flac" => "audio/flac",
            _ => return Err("不支持此媒体格式。".into()),
        };
    let boundary = format!("kivotos-{}", crate::sha256_hex(&raw));
    let format = if subtitles { "verbose_json" } else { "json" };
    let mut body=format!("--{boundary}\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n{model}\r\n--{boundary}\r\nContent-Disposition: form-data; name=\"response_format\"\r\n\r\n{format}\r\n--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"media.{ext}\"\r\nContent-Type: {mime}\r\n\r\n").into_bytes();
    body.extend_from_slice(&raw);
    body.extend_from_slice(format!("\r\n--{boundary}--\r\n").as_bytes());
    let req = workspace
        .client
        .post(url)
        .timeout(Duration::from_secs(160))
        .header(
            "Content-Type",
            format!("multipart/form-data; boundary={boundary}"),
        )
        .body(body);
    let result = api_json(authenticated(req, &workspace, &id, None)?).await?;
    let text = result["text"]
        .as_str()
        .filter(|s| !s.trim().is_empty() && s.len() <= 1200000)
        .ok_or("服务未返回转写正文。")?;
    Ok(json!({"name":name,"text":text,"segments":result["segments"],"size":raw.len()}))
}
