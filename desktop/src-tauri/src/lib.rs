use futures_util::future::{AbortHandle, Abortable};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::{
    fs::{self, File},
    io::{Read, Write},
    path::{Path, PathBuf},
    sync::{Mutex, atomic::{AtomicBool, Ordering}},
    time::Duration,
};
use tauri::{AppHandle, Manager, State};
use tauri_plugin_dialog::DialogExt;
use tauri_plugin_notification::NotificationExt;

#[cfg(all(windows,test))]
mod stage_rehearsal;
mod stage_import;
mod local_docs;
mod companion_rpc;
mod assistant_adapter;
mod managed_child;
mod request_plugins;
mod native_turn;
mod raw_history;
mod chat_script_stream;
mod device_sync;
#[cfg(windows)]
mod role_notification;

type Outcome<T> = Result<T, String>;
fn sha256_hex(bytes:&[u8])->String {
    use sha2::{Digest,Sha256};
    Sha256::digest(bytes).iter().map(|b|format!("{b:02x}")).collect()
}
const FILE_LIMIT: u64 = 64 * 1024 * 1024;
const ANDROID_ENTRY_LIMIT: u64 = 16 * 1024 * 1024;
const API_REPLY_LIMIT: usize = 16 * 1024 * 1024;
const API_STREAM_WIRE_LIMIT: usize = 32 * 1024 * 1024;

static ASSISTANT_ACTIVITY: tauri::async_runtime::RwLock<()> = tauri::async_runtime::RwLock::const_new(());
struct Workspace {
    directory: PathBuf,
    write_lock: Mutex<()>,
    client: reqwest::Client,
    jobs: Mutex<HashMap<String, AbortHandle>>,
    resetting: AtomicBool,
}

impl Workspace {
    fn require_writable(&self) -> Outcome<()> {
        if self.resetting.load(Ordering::Acquire) { Err("本机数据正在清除，请重新打开应用。".into()) }
        else { Ok(()) }
    }
}

fn readable_error(error: impl std::fmt::Display) -> String {
    error.to_string()
}

fn read_bounded(reader: impl Read, limit: u64) -> Outcome<Vec<u8>> {
    let mut bytes = Vec::new();
    reader
        .take(limit + 1)
        .read_to_end(&mut bytes)
        .map_err(readable_error)?;
    if bytes.len() as u64 > limit {
        return Err("内容超过大小限制。".into());
    }
    Ok(bytes)
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Outcome<()> {
    let directory = path.parent().ok_or("保存目录无效。")?;
    fs::create_dir_all(directory).map_err(readable_error)?;
    // Windows native renames need an extended path for deeply nested workspaces.
    let directory=fs::canonicalize(directory).map_err(readable_error)?;
    let path=directory.join(path.file_name().ok_or("文件名无效")?);
    let mut temporary = tempfile::NamedTempFile::new_in(&directory).map_err(readable_error)?;
    temporary.write_all(bytes).map_err(readable_error)?;
    temporary.as_file().sync_all().map_err(readable_error)?;
    temporary.persist(path).map_err(readable_error)?;
    Ok(())
}

fn valid_id(id: &str) -> bool {
    (1..=80).contains(&id.len())
        && id
            .bytes()
            .all(|ch| ch.is_ascii_alphanumeric() || b"-_".contains(&ch))
}

fn secret_path(workspace: &Workspace, id: &str) -> Outcome<PathBuf> {
    if !valid_id(id) {
        return Err("模型配置编号无效。".into());
    }
    Ok(workspace
        .directory
        .join("credentials")
        .join(format!("{id}.dpapi")))
}

#[cfg(windows)]
fn protect_secret(input: &[u8], encrypt: bool) -> Outcome<Vec<u8>> {
    use std::ptr::{null, null_mut};
    use windows_sys::Win32::{
        Foundation::LocalFree,
        Security::Cryptography::{
            CRYPT_INTEGER_BLOB, CRYPTPROTECT_UI_FORBIDDEN, CryptProtectData, CryptUnprotectData,
        },
    };
    let mut source = input.to_vec();
    let data = CRYPT_INTEGER_BLOB {
        cbData: source.len() as u32,
        pbData: source.as_mut_ptr(),
    };
    let mut output = CRYPT_INTEGER_BLOB {
        cbData: 0,
        pbData: null_mut(),
    };
    // DPAPI allocates the output with LocalAlloc. Copy it before releasing that buffer.
    let ok = unsafe {
        if encrypt {
            CryptProtectData(
                &data,
                null(),
                null(),
                null(),
                null(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut output,
            )
        } else {
            CryptUnprotectData(
                &data,
                null_mut(),
                null(),
                null(),
                null(),
                CRYPTPROTECT_UI_FORBIDDEN,
                &mut output,
            )
        }
    };
    source.fill(0);
    if ok == 0 || output.pbData.is_null() {
        return Err("Windows 无法访问当前用户的模型密钥。".into());
    }
    let bytes =
        unsafe { std::slice::from_raw_parts(output.pbData, output.cbData as usize).to_vec() };
    unsafe {
        LocalFree(output.pbData.cast());
    }
    Ok(bytes)
}

#[cfg(not(windows))]
fn protect_secret(_: &[u8], _: bool) -> Outcome<Vec<u8>> {
    Err("此版本使用 Windows 密钥存储。".into())
}

#[tauri::command]
fn read_workspace(workspace: State<'_, Workspace>) -> Outcome<Option<Value>> {
    read_workspace_file(&workspace.directory)
}

fn read_workspace_file(directory:&Path)->Outcome<Option<Value>> {
    let path = directory.join("workspace-v1.json");
    let file = match File::open(path) {
        Ok(file) => file,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(readable_error(error)),
    };
    let value: Value =
        serde_json::from_slice(&read_bounded(file, FILE_LIMIT)?).map_err(readable_error)?;
    if value["version"] != 1 {
        return Err("此工作区的数据版本不受支持。".into());
    }
    Ok(Some(value))
}

#[tauri::command]
fn save_workspace(workspace: State<'_, Workspace>, data: Value, credential: Option<(String,String)>) -> Outcome<()> {
    if data["version"] != 1 || !data["worlds"].is_array() || !data["conversations"].is_array() {
        return Err("工作区数据版本无效。".into());
    }
    let bytes = serde_json::to_vec(&data).map_err(readable_error)?;
    if bytes.len() as u64 > FILE_LIMIT {
        return Err("工作区超过 64 MiB，未保存此次修改。".into());
    }
    let _guard = workspace
        .write_lock
        .lock()
        .map_err(|_| "工作区暂时不可写。")?;
    workspace.require_writable()?;
    let target=workspace.directory.join("workspace-v1.json");
    if let Some((id,key))=credential{
        let path=secret_path(&workspace,&id)?;
        let prior=match fs::read(&path){Ok(bytes)=>Some(bytes),Err(e) if e.kind()==std::io::ErrorKind::NotFound=>None,Err(e)=>return Err(readable_error(e))};
        store_secret(&path,&key)?;
        if let Err(issue)=write_atomic(&target,&bytes){
            match prior{Some(old)=>write_atomic(&path,&old)?,None=>store_secret(&path,"")?}
            return Err(issue)
        }
        Ok(())
    }else{write_atomic(&target,&bytes)}
}

#[tauri::command]
fn save_secret(workspace: State<'_, Workspace>, id: String, key: String) -> Outcome<()> {
    let _guard = workspace.write_lock.lock().map_err(readable_error)?;
    workspace.require_writable()?;
    store_secret(&secret_path(&workspace,&id)?,&key)
}
fn store_secret(path:&std::path::Path,key:&str)->Outcome<()>{
    if key.len() > 4096 || key.chars().any(char::is_control) {
        return Err("API 密钥格式无效。".into());
    }
    if key.is_empty() {
        return match fs::remove_file(path) {
            Ok(()) => Ok(()),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
            Err(error) => Err(readable_error(error)),
        };
    }
    write_atomic(&path, &protect_secret(key.as_bytes(), true)?)
}

fn endpoint(base: &str, leaf: &str) -> Outcome<reqwest::Url> {
    let mut url = reqwest::Url::parse(base.trim()).map_err(|_| "请输入有效的 API 地址。")?;
    let local = matches!(url.host_str(), Some("localhost" | "127.0.0.1" | "[::1]"));
    if url.host_str().is_none()
        || (url.scheme() != "https" && !(local && url.scheme() == "http"))
        || !url.username().is_empty()
        || url.password().is_some()
        || url.query().is_some()
        || url.fragment().is_some()
    {
        return Err("请使用 HTTPS API 地址。本机 localhost 可使用 HTTP。".into());
    }
    let path = url
        .path()
        .trim_end_matches('/')
        .trim_end_matches("/chat/completions")
        .trim_end_matches("/models");
    let path = format!("{}/{leaf}", if path.is_empty() { "/v1" } else { path });
    url.set_path(&path);
    Ok(url)
}

fn authenticated(
    request: reqwest::RequestBuilder,
    workspace: &Workspace,
    id: &str,
    override_key: Option<&str>,
) -> Outcome<reqwest::RequestBuilder> {
    let path = secret_path(workspace, id)?;
    let key = match override_key.filter(|value| !value.is_empty()) {
        Some(key) if key.len() <= 4096 && !key.chars().any(char::is_control) => key.to_owned(),
        Some(_) => return Err("API 密钥格式无效。".into()),
        None => match File::open(path) {
            Ok(file) => String::from_utf8(protect_secret(&read_bounded(file, 16384)?, false)?)
                .map_err(readable_error)?,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(request),
            Err(error) => return Err(readable_error(error)),
        },
    };
    Ok(request.bearer_auth(key))
}

async fn api_json(request: reqwest::RequestBuilder) -> Outcome<Value> {
    api_json_stream(request,None,None,None).await
}

async fn api_json_stream(request:reqwest::RequestBuilder, channel:Option<&tauri::ipc::Channel<String>>, diagnostics:Option<&tauri::ipc::Channel<Value>>,raw_root:Option<&Path>) -> Outcome<Value> {
    let mut capture=raw_root.and_then(|root|request.try_clone()?.build().ok().map(|r|raw_history::Capture::begin(root,&r)));
    if let Some(sink)=diagnostics {
        // reqwest shares the immutable serialized body when cloning a JSON request.
        if let Some(bytes)=request.try_clone().and_then(|r|r.build().ok())
            .and_then(|r|r.body()?.as_bytes().map(|b|b.len())) {
            let _=sink.send(json!({"bodyBytes":bytes}));
        }
    }
    let mut response = request.send().await.map_err(|error| {
        if error.is_timeout() {
            "模型接口超时。请检查服务状态后重试。"
        } else {
            "无法连接模型接口。请核对地址、网络和证书。"
        }
    })?;
    let status = response.status();
    if let Some(raw)=&mut capture{raw.status(status.as_u16())}
    if !status.is_success() {
        if let Some(raw)=&mut capture {
            while let Ok(Some(part))=response.chunk().await {
                raw.chunk(&part);
                if raw.error_preview_complete(){break}
            }
        }
        return Err(match status.as_u16() {
            401 | 403 => format!("模型接口返回 {status}。请核对 API 密钥和模型权限。"),
            429 => "模型接口限流或额度不足（429）。".into(),
            _ => format!("模型接口返回 {status}。请核对地址和模型名称。"),
        });
    }
    if let Some(channel)=channel {
        let mime=response.headers().get("content-type").and_then(|h|h.to_str().ok()).unwrap_or_default();
        if mime.split(';').next().unwrap_or_default().trim().eq_ignore_ascii_case("text/event-stream") {
            if let Some(sink)=diagnostics {let _=sink.send(json!({"responseType":"sse"}));}
            return chat_script_stream::receive(response,channel,|bytes|{if let Some(raw)=&mut capture{raw.chunk(bytes)}}).await;
        }
    }
    if let Some(sink)=diagnostics {let _=sink.send(json!({"responseType":"json"}));}
    let mut body = Vec::new();
    while let Some(chunk) = response
        .chunk()
        .await
        .map_err(|err| if err.is_timeout() { "等待模型输出超时，未收到完整回复。" } else { "接收模型正文时连接断开，未收到完整回复。" })?
    {
        if let Some(raw)=&mut capture{raw.chunk(&chunk)}
        if body.len() + chunk.len() > API_REPLY_LIMIT {
            return Err("模型回复超过大小限制。".into());
        }
        body.extend_from_slice(&chunk);
    }
    serde_json::from_slice(&body).map_err(|_| "接口没有返回兼容的 JSON。".into())
}

#[tauri::command]
async fn fetch_models(
    workspace: State<'_, Workspace>,
    id: String,
    base: String,
    key: Option<String>,
) -> Outcome<Vec<String>> {
    let url = endpoint(&base, "models")?;
    let request = authenticated(workspace.client.get(url), &workspace, &id, key.as_deref())?;
    let data = api_json(request).await?;
    let rows = data["data"]
        .as_array()
        .ok_or("接口未返回模型列表。可手动填写模型名称。")?;
    let mut models: Vec<_> = rows
        .iter()
        .filter_map(|m| m["id"].as_str())
        .filter(|id| !id.is_empty() && id.len() <= 200)
        .take(1000)
        .map(str::to_owned)
        .collect();
    models.sort_unstable();
    models.dedup();
    Ok(models)
}

#[tauri::command]
async fn generate_reply(
    workspace: State<'_, Workspace>,
    id: String,
    base: String,
    model: String,
    messages: Vec<Value>,
    job: Option<String>,
    stage_lines: Option<u32>,
    stage_frame: Option<bool>,
    short_stage: Option<bool>,
    short_options: Option<bool>,
    usage_report: Option<bool>,
    chat_plugins: Option<bool>,
    reply_metadata: Option<bool>, continuations: Option<u8>, webview:tauri::Webview, on_chunk:Option<tauri::ipc::JavaScriptChannelId>, on_transport:Option<tauri::ipc::JavaScriptChannelId>,
) -> Outcome<Value> {
    request_reply_with_stream(&workspace, &id, &base, &model, messages, job, stage_lines, stage_frame == Some(true),
        short_stage == Some(true), short_options == Some(true), usage_report == Some(true), chat_plugins == Some(true),on_chunk.map(|id|id.channel_on(webview.clone())),None,continuations.unwrap_or(0).min(3),on_transport.map(|id|id.channel_on(webview)),reply_metadata==Some(true)).await
}

#[tauri::command]
async fn generate_script_structured(
    workspace: State<'_, Workspace>, id:String, base:String, model:String,
    messages:Vec<Value>, job:String, options:Value,
)->Outcome<Value>{
    request_reply_with_stream(&workspace,&id,&base,&model,messages,Some(job),None,false,false,false,false,true,None,Some(options),0,None,false).await
}

#[tauri::command]
async fn generate_script_stream(
    workspace: State<'_, Workspace>, id: String, base: String, model: String,
    messages: Vec<Value>, job: String, on_chunk: tauri::ipc::Channel<String>,
) -> Outcome<Value> {
    request_reply_with_stream(&workspace,&id,&base,&model,messages,Some(job),None,false,false,false,false,true,Some(on_chunk),None,0,None,false).await
}

async fn request_reply(
    workspace: &Workspace, id: &str, base: &str, model: &str, messages: Vec<Value>, job: Option<String>,
    stage_lines: Option<u32>, stage_frame: bool, short_stage: bool, short_options: bool, usage_report: bool, chat_plugins: bool,
) -> Outcome<Value> {
    request_reply_with_stream(workspace,id,base,model,messages,job,stage_lines,stage_frame,short_stage,short_options,usage_report,chat_plugins,None,None,0,None,false).await
}

async fn request_reply_with_stream(
    workspace: &Workspace, id: &str, base: &str, model: &str, messages: Vec<Value>, job: Option<String>,
    stage_lines: Option<u32>, stage_frame: bool, short_stage: bool, short_options: bool, usage_report: bool, chat_plugins: bool,
    on_chunk:Option<tauri::ipc::Channel<String>>, script_options:Option<Value>, retries:u8,on_transport:Option<tauri::ipc::Channel<Value>>,reply_metadata:bool,
) -> Outcome<Value> {
    if model.trim().is_empty() || model.len() > 200 || messages.is_empty() || messages.len() > 100 {
        return Err("模型名称或对话上下文无效。".into());
    }
    let mut size = 0;
    for message in &messages {
        let role = message["role"].as_str().unwrap_or("");
        if let Some(text)=message["content"].as_str(){size+=text.len()}
        else if script_options.is_some()&&message["content"].as_array().is_some_and(|parts|!parts.is_empty()&&parts.iter().all(|v|
            (v["type"]=="text"&&v["text"].is_string())||(v["type"]=="image_url"&&v["image_url"]["url"].as_str().is_some_and(|s|s.starts_with("https://")||s.starts_with("data:image/"))))){
            size+=message["content"].to_string().len();
        }else{return Err("对话上下文无效。".into())}
        if !matches!(role, "system" | "user" | "assistant") || size > if script_options.is_some(){2_000_000}else{240_000} {
            return Err("对话上下文过长或格式无效。".into());
        }
    }
    let url = endpoint(base, "chat/completions")?;
    let is_stage = stage_lines.is_some() || stage_frame;
    let native_deepseek = url.host_str() == Some("api.deepseek.com");
    let stage_json = is_stage && !short_stage && native_deepseek;
    let mut exchange=request_plugins::Exchange::new(url.as_str());
    let mut request = authenticated(workspace.client.post(url), workspace, id, None)?;
    let mut payload = json!({"model": model, "messages": messages, "stream": false});
    if let Some(options)=&script_options{
        let fields=options.as_object().ok_or("脚本生成参数无效")?;
        if options.to_string().len()>128_000{return Err("脚本生成参数过大".into())}
        for (key,value) in fields{
            if !matches!(key.as_str(),"response_format"|"tools"|"tool_choice"|"max_tokens"|"temperature"|"top_p"|"frequency_penalty"|"presence_penalty"|"top_k"){return Err("不支持的脚本生成参数".into())}
            payload[key]=value.clone();
        }
    }
    let plugins = if chat_plugins && !is_stage && !short_stage && model!="openclaw/main" {
        request_plugins::active(workspace)
    } else {Vec::new()};
    let channel=on_chunk.as_ref().filter(|_|!request_plugins::rewrites_response(&plugins) && !is_stage);
    payload["stream"]=json!(channel.is_some());
    let trace=request_plugins::apply(&plugins,&mut payload,native_deepseek,&mut exchange);
    for (key,value) in &exchange.headers { request=request.header(key,value); }
    if stage_json {
        payload["response_format"] = json!({"type": "json_object"});
    }
    let request = if short_stage {
        payload["max_tokens"] = json!(if short_options { 360 } else if stage_lines.is_some_and(|n| n<=6) { 900 } else { 1500 });
        if native_deepseek { payload["thinking"] = json!({"type":"disabled"}); }
        request.timeout(Duration::from_secs(if short_options { 15 } else { 90 }))
    } else if let Some(lines) = stage_lines {
        payload["max_tokens"] = json!((lines.clamp(3, 60) * 180 + 900).clamp(2500, 12288));
        request.timeout(Duration::from_secs(300))
    } else {
        if is_stage { payload["max_tokens"] = json!(4096); }
        request
    };
    let fetch=async {
        if retries==0{return api_json_stream(request.json(&payload),channel,on_transport.as_ref(),Some(&workspace.directory)).await}
        let url=endpoint(base,"chat/completions")?;
        let mut reply=api_json_stream(request.json(&payload),channel,on_transport.as_ref(),Some(&workspace.directory)).await?;
        let mut text=reply["choices"][0]["message"]["content"].as_str().unwrap_or("").to_owned();
        for _ in 0..retries {
            if !matches!(reply["choices"][0]["finish_reason"].as_str(),Some("length"|"max_tokens"|"max_output_tokens")) || text.is_empty() || text.len()>=200000{break}
            let mut history=payload["messages"].clone();
            let list=history.as_array_mut().unwrap();
            list.push(json!({"role":"assistant","content":text}));
            list.push(json!({"role":"user","content":"请从上一段结束处继续，只输出新增内容。"}));
            let mut next=json!({"model":model,"messages":history,"stream":channel.is_some()});
            let mut ex=request_plugins::Exchange::new(url.as_str());
            request_plugins::apply(&plugins,&mut next,native_deepseek,&mut ex);
            next.as_object_mut().unwrap().remove("max_tokens");
            let mut req=authenticated(workspace.client.post(url.clone()),workspace,id,None)?;
            for (k,v) in &ex.headers{req=req.header(k,v)}
            if let Some(ch)=channel { let _=ch.send(String::new()); }
            let mut more=match api_json_stream(req.json(&next),channel,on_transport.as_ref(),Some(&workspace.directory)).await{Ok(v)=>v,Err(e)=>{request_plugins::hook_problem("native","continuation",&e);break}};
            let Some(part)=more["choices"][0]["message"]["content"].as_str().filter(|s|!s.is_empty()) else{break};
            let end:Vec<char>=text.chars().rev().take(200).collect();
            let head:Vec<char>=part.chars().take(200).collect();
            let overlap=(1..=end.len().min(head.len())).rev().find(|&n|end[..n].iter().rev().eq(head[..n].iter())).unwrap_or(0);
            let suffix:String=part.chars().skip(overlap).collect();
            if text.len()+suffix.len()>200000{break}
            exchange=ex;
            text.push_str(&suffix);more["choices"][0]["message"]["content"]=json!(text);reply=more;
        }
        Ok(reply)
    };
    let reply = if let Some(job) = job {
        if !valid_id(&job) {
            return Err("生成编号无效。".into());
        }
        let (handle, registration) = AbortHandle::new_pair();
        {
            let mut jobs = workspace.jobs.lock().map_err(|_| "模型任务暂时不可用。")?;
            if jobs.len() >= 12 || jobs.contains_key(&job) {
                return Err("当前并行模型请求过多。".into());
            }
            jobs.insert(job.clone(), handle);
        }
        let result = Abortable::new(fetch, registration).await;
        if let Ok(mut jobs) = workspace.jobs.lock() {
            jobs.remove(&job);
        }
        result.map_err(|_| "已停止等待模型。")??
    } else {
        fetch.await?
    };
    if trace{request_plugins::after(model,&reply);}
    let choice=&reply["choices"][0];
    if script_options.is_some(){
        if choice["finish_reason"]=="content_filter"||!choice["message"].is_object(){return Err("模型未返回完整的结构化回复".into())}
        let mut message=choice["message"].clone();
        if let Some(s)=message["content"].as_str(){
            message["content"]=json!(request_plugins::response(&plugins,model,s.to_owned(),&exchange,choice));
        }
        return Ok(json!({"choices":[{"message":message,"finish_reason":choice["finish_reason"]}]}))
    }
    let result = if !plugins.is_empty() && (choice["finish_reason"]=="content_filter" || choice["message"]["refusal"].as_str().is_some_and(|s|!s.is_empty())) {
        Err("服务商未提供本轮回复。".into())
    } else if let Some(args)=request_plugins::output_arguments(choice,&payload["tools"])? { Ok(args) }
    else { reply_text(&reply,is_stage,short_stage) }
    .map(|text|request_plugins::response(&plugins,model,text,&exchange,choice));
    if reply_metadata && !is_stage && !short_stage {
        return result.map(|text|json!({"text":text,"finishReason":choice["finish_reason"],"model":reply["model"].as_str().unwrap_or(model)}));
    }
    if !usage_report || !short_stage {
        return result.map(Value::String);
    }
    let usage = &reply["usage"];
    let counts = json!({
        "input": usage["prompt_tokens"].as_u64(),
        "output": usage["completion_tokens"].as_u64(),
        "cached": usage["prompt_cache_hit_tokens"].as_u64()
            .or_else(|| usage["prompt_tokens_details"]["cached_tokens"].as_u64())
    });
    Ok(match result {
        Ok(text) => json!({"text": text, "usage": counts}),
        Err(reason) => json!({"error": reason, "usage": counts}),
    })
}

fn reply_text(reply: &Value, is_stage: bool, short_stage: bool) -> Outcome<String> {
    let choice = &reply["choices"][0];
    if short_stage && (choice["finish_reason"] == "content_filter" || choice["message"]["refusal"].as_str().is_some_and(|s| !s.is_empty())) {
        return Err("模型拒绝了本段请求。".into());
    }
    let clipped = choice["finish_reason"] == "length";
    if is_stage && !short_stage && clipped {
        return Err("STAGE_OUTPUT_LENGTH".into());
    }
    let text = &reply["choices"][0]["message"]["content"];
    let mut output = match text {
        Value::String(text) if short_stage && clipped => text.to_owned(),
        Value::String(text) => text.trim().to_owned(),
        Value::Array(parts) => parts
            .iter()
            .filter_map(|part| part["text"].as_str())
            .collect::<Vec<_>>()
            .join(if short_stage { "" } else { "\n" }),
        _ => String::new(),
    };
    if short_stage && clipped {
        let end = output.rfind('\n').ok_or("STAGE_OUTPUT_LENGTH")?;
        output.truncate(end);
        if output.trim().is_empty() { return Err("STAGE_OUTPUT_LENGTH".into()); }
    }
    if output.trim().is_empty() {
        return Err("模型没有返回聊天正文。".into());
    }
    if (is_stage && output.chars().count()>32_000)||(!is_stage&&output.len()>500_000) {
        return Err("模型回复超过消息长度限制。".into());
    }
    Ok(output)
}

#[tauri::command]
async fn describe_chat_photo(workspace: State<'_, Workspace>, id: String, base: String, model: String, image: String) -> Outcome<String> {
    let data = image
        .strip_prefix("data:image/jpeg;base64,")
        .or_else(|| image.strip_prefix("data:image/webp;base64,"))
        .or_else(|| image.strip_prefix("data:image/png;base64,"))
        .ok_or("图片格式无效。")?;
    if model.is_empty() || model.len() > 200 || data.is_empty() || data.len() > 1_700_000 ||
        !data.bytes().all(|b| b.is_ascii_alphanumeric() || b"+/=".contains(&b)) {
        return Err("模型或图片无效。".into());
    }
    let url = endpoint(&base, "chat/completions")?;
    let request = authenticated(workspace.client.post(url), &workspace, &id, None)?;
    let body = json!({"model":model,"messages":[{"role":"user","content":[
        {"type":"text","text":"请用简短中文描述图片中能直接看到的内容，转录重要文字。"},
        {"type":"image_url","image_url":{"url":image}}]}],"max_tokens":600});
    let result = api_json_stream(request.json(&body),None,None,Some(&workspace.directory)).await?;
    result["choices"][0]["message"]["content"].as_str().filter(|s| !s.trim().is_empty())
        .map(|s| s.chars().take(1600).collect()).ok_or_else(|| "模型没有返回图片描述。请检查模型是否支持识图。".into())
}

#[tauri::command]
fn cancel_reply(workspace: State<'_, Workspace>, job: String) {
    if let Ok(jobs) = workspace.jobs.lock() {
        if let Some(handle) = jobs.get(&job) {
            handle.abort();
        }
    }
}

#[tauri::command]
fn notify_reply(app: AppHandle, workspace:State<'_,Workspace>, title: String, preview: String, room:Option<String>, avatar:Option<String>, quiet:Option<bool>) -> Outcome<()> {
    let title: String = title.chars().take(80).collect();
    let preview: String = preview.chars().take(130).collect();
    #[cfg(windows)]
    if let Some(id)=room.filter(|s| valid_id(s)) {
        if role_notification::show(&workspace,&app.config().identifier,&id,&title,&preview,avatar.as_deref(),quiet.unwrap_or(false)).is_ok(){return Ok(())}
    }
    app.notification()
        .builder()
        .title(title)
        .body(preview)
        .show()
        .map_err(readable_error)
}

fn read_android_file(path: &Path) -> Outcome<Value> {
    let file = File::open(path).map_err(readable_error)?;
    if file.metadata().map_err(readable_error)?.len() > FILE_LIMIT {
        return Err("备份文件超过 64 MiB。".into());
    }
    let mut archive = zip::ZipArchive::new(file).map_err(|_| "无法打开 Android 聊天备份。")?;
    if archive.len() > 1000 {
        return Err("备份条目过多。".into());
    }
    let mut read_entry = |name: &str, optional| -> Outcome<Value> {
        let entry = match archive.by_name(name) {
            Ok(entry) => entry,
            Err(zip::result::ZipError::FileNotFound) if optional => return Ok(Value::Null),
            Err(_) => return Err(format!("备份缺少可读取的 {name}。")),
        };
        let bytes = read_bounded(entry, ANDROID_ENTRY_LIMIT)?;
        serde_json::from_slice(&bytes).map_err(|_| format!("无法读取备份中的 {name}。"))
    };
    let manifest = read_entry("manifest.json", false)?;
    if manifest["format"] != "kivotos-chat-backup" || manifest["version"] != 1 {
        return Err("所选文件不是受支持的 KivotosChat Android 备份。".into());
    }
    let conversations = read_entry("conversations.json", false)?;
    let rows = conversations.as_array().ok_or("备份会话结构无效。")?;
    if rows.len() > 200
        || rows
            .iter()
            .filter_map(|row| row["messages"].as_array())
            .map(Vec::len)
            .sum::<usize>()
            > 100_000
    {
        return Err("备份中的会话或消息过多。".into());
    }
    Ok(json!({
        "conversations": conversations,
        "relationships": read_entry("relationships.json", true)?,
        "social": manifest["social"],
        "createdAt": manifest["createdAt"]
    }))
}

#[tauri::command]
async fn android_backup(app: AppHandle) -> Outcome<Option<Value>> {
    tauri::async_runtime::spawn_blocking(move || {
        let Some(file) = app
            .dialog()
            .file()
            .add_filter("KivotosChat Android 备份", &["zip"])
            .blocking_pick_file()
        else {
            return Ok(None);
        };
        let path = file.into_path().map_err(readable_error)?;
        read_android_file(&path).map(Some)
    })
    .await
    .map_err(readable_error)?
}

#[tauri::command]
async fn save_backup(app: AppHandle, data: Value, suggested: Option<String>) -> Outcome<bool> {
    tauri::async_runtime::spawn_blocking(move || {
        let Some(file) = app
            .dialog()
            .file()
            .add_filter("KivotosChat 工作区", &["json"])
            .set_file_name(suggested.as_deref().filter(|name| matches!(*name,
                "KivotosChat-双端交换.json" | "KivotosChat-单世界线.json")).unwrap_or("kivotos-desktop-backup.json"))
            .blocking_save_file()
        else {
            return Ok(false);
        };
        let path = file.into_path().map_err(readable_error)?;
        let bytes = serde_json::to_vec_pretty(&data).map_err(readable_error)?;
        if bytes.len() as u64 > FILE_LIMIT {
            return Err("备份超过 64 MiB。".into());
        }
        write_atomic(&path, &bytes)?;
        Ok(true)
    })
    .await
    .map_err(readable_error)?
}

#[tauri::command]
async fn open_backup(app: AppHandle) -> Outcome<Option<Value>> {
    tauri::async_runtime::spawn_blocking(move || {
        let Some(file) = app
            .dialog()
            .file()
            .add_filter("KivotosChat 工作区", &["json"])
            .blocking_pick_file()
        else {
            return Ok(None);
        };
        let path = file.into_path().map_err(readable_error)?;
        let bytes = read_bounded(File::open(path).map_err(readable_error)?, FILE_LIMIT)?;
        serde_json::from_slice(&bytes)
            .map(Some)
            .map_err(|_| "桌面备份 JSON 无法读取。".into())
    })
    .await
    .map_err(readable_error)?
}

fn clear_workspace_files(directory: &Path) -> Outcome<()> {
    if !directory.exists() { return Ok(()); }
    let root = directory.canonicalize().map_err(readable_error)?;
    let mut targets = Vec::new();
    for name in ["workspace-v1.json", "credentials", "raw-history", "device-sync", "device-files","tools","assistant-workspace","assistant-shared-folder.json","notification-avatars","stage-packs","request-plugins.json","assistant-hermes.enc","assistant-openclaw.enc"] {
        let path = root.join(name);
        let meta = match fs::symlink_metadata(&path) {
            Ok(meta) => meta,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => continue,
            Err(error) => return Err(readable_error(error)),
        };
        let resolved = path.canonicalize().map_err(readable_error)?;
        #[cfg(windows)]
        {
            use std::os::windows::fs::MetadataExt;
            if meta.file_attributes() & 0x400 != 0 { return Err("发现目录链接，请在本机检查数据目录。".into()); }
        }
        if meta.file_type().is_symlink() || resolved.parent() != Some(root.as_path()) {
            return Err("本机数据路径校验失败。".into());
        }
        targets.push((resolved, meta.is_dir()));
    }
    for (path, directory) in targets {
        if directory { fs::remove_dir_all(path) } else { fs::remove_file(path) }.map_err(readable_error)?;
    }
    Ok(())
}

#[tauri::command]
async fn reset_local_data(app: AppHandle, workspace: State<'_, Workspace>,
    sync: State<'_, device_sync::SyncState>, code: String) -> Outcome<()> {
    if code != "1568" { return Err("确认文字不正确。".into()); }
    if workspace.resetting.swap(true, Ordering::AcqRel) { return Err("已经在清除本机数据。".into()); }
    device_sync::reset_file_answers(true);
    let _exclusive=ASSISTANT_ACTIVITY.write().await;
    let result = (|| {
        device_sync::stop_lan(&sync)?;
        assistant_adapter::stop_gateways()?;
        for (_, job) in workspace.jobs.lock().map_err(readable_error)?.drain() { job.abort(); }
        if let Some(window) = app.get_webview_window("main") {
            window.clear_all_browsing_data().map_err(readable_error)?;
        }
        let _guard = workspace.write_lock.lock().map_err(readable_error)?;
        clear_workspace_files(&workspace.directory)
    })();
    if result.is_ok() { app.exit(0); }
    else {device_sync::reset_file_answers(false); workspace.resetting.store(false, Ordering::Release); }
    result
}

pub fn run() {
    let isolated_test = cfg!(debug_assertions) && std::env::var_os("KIVOTOS_WORKSPACE_TEST_DIRECTORY").is_some();
    let builder = tauri::Builder::default();
    let builder = if isolated_test { builder } else {
        builder.plugin(tauri_plugin_single_instance::init(|app, _, _| {
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.unminimize();
                let _ = window.set_focus();
            }
        }))
    };
    builder
        .register_uri_scheme_protocol("chat-panel", |_, request| {
            let page: &[u8] = match request.uri().path() {
                "/floor.html" => include_bytes!("../../src/richFloor.html"),
                _ => include_bytes!("chat-panel.html"),
            };
            tauri::http::Response::builder().header("Content-Type","text/html; charset=utf-8")
                .body(page.to_vec()).unwrap()
        })
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_notification::init())
        .manage(local_docs::edit::Editor::default())
        .on_window_event(|window, event| {
            if window.label() == "main" {
                if let tauri::WindowEvent::DragDrop(tauri::DragDropEvent::Drop { paths, .. }) = event {
                    device_sync::remember_drop(paths);
                }
            }
        })
        .setup(|app| {
            let directory = app.path().app_data_dir()?;
            #[cfg(debug_assertions)]
            let directory = std::env::var_os("KIVOTOS_WORKSPACE_TEST_DIRECTORY")
                .map(PathBuf::from)
                .unwrap_or(directory);
            let client = reqwest::Client::builder()
                .connect_timeout(Duration::from_secs(12))
                .timeout(Duration::from_secs(110))
                .redirect(reqwest::redirect::Policy::none())
                .build()?;
            app.manage(Workspace {
                directory,
                write_lock: Mutex::new(()),
                client,
                jobs: Mutex::new(HashMap::new()),
                resetting: AtomicBool::new(false),
            });
            app.manage(device_sync::SyncState::default());
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            assistant_adapter::assistant_adapter, assistant_adapter::local_assistant_reply, request_plugins::request_plugins, request_plugins::export_request_plugin,
            stage_import::pick_stage_pack, stage_import::finish_stage_pack, stage_import::stage_pack_catalog, stage_import::stage_sync_export, stage_import::stage_sync_preview,
            read_workspace,
            save_workspace,
            save_secret,
            reset_local_data, raw_history::raw_history,
            fetch_models,
            generate_reply,
            generate_script_stream,
            native_turn::prepare_turn,native_turn::patch_turn,native_turn::send_turn,native_turn::finish_turn,
            generate_script_structured,
            cancel_reply,
            describe_chat_photo,
            notify_reply,
            android_backup,
            save_backup,
            open_backup,
            device_sync::sync_configure,
            device_sync::sync_discoverable,
            device_sync::sync_diagnostics,
            device_sync::sync_addresses,
            device_sync::sync_allow_lan,
            device_sync::sync_exchange,
            device_sync::sync_read_local,
            device_sync::sync_write_local,
            device_sync::sync_pick_files,
            device_sync::sync_export_file,
            device_sync::sync_discard_draft_blob,
            device_sync::sync_file_chunk,
            device_sync::sync_read_wire_block,
            device_sync::sync_save_wire_block,
            device_sync::sync_assistant_text,
            device_sync::sync_assistant_stats,
            device_sync::sync_assistant_compare,
            device_sync::office_worker::office_worker_ready,device_sync::office_worker::office_worker_input,device_sync::office_worker::office_worker_finish,device_sync::sync_make_artifact,device_sync::sync_store_phone_delivery,device_sync::sync_open_artifacts,device_sync::sync_open_file,device_sync::sync_workspace_folder,device_sync::sync_shared_folder_path,device_sync::sync_workspace_files,device_sync::sync_assistant_preview,device_sync::sync_assistant_copy,
            device_sync::sync_save_chunk,
            device_sync::sync_file_status,
            device_sync::sync_file_space,
            local_docs::open_local_document,
            local_docs::save_local_spreadsheet,
            local_docs::save_office_delivery,
            local_docs::edit::open_office_copy,
            local_docs::edit::save_office_copy,
            local_docs::transcription::transcribe_local_media,
            companion_rpc::companion_rpc,
            companion_rpc::save_workshop_artifact,
            local_docs::save_local_output
        ])
        .run(tauri::generate_context!())
        .expect("KivotosChat could not start");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn clear_local_profile_keeps_external_exports() {
        let parent = tempfile::tempdir().unwrap();
        let profile = parent.path().join("profile");
        fs::create_dir(&profile).unwrap();
        for name in ["credentials", "device-sync", "device-files"] {
            fs::create_dir(profile.join(name)).unwrap();
            fs::write(profile.join(name).join("fixture"), b"local only").unwrap();
        }
        fs::write(profile.join("assistant-shared-folder.json"), b"local folder selection").unwrap();
        fs::write(profile.join("workspace-v1.json"), b"private data").unwrap();
        let export = parent.path().join("export.json");
        fs::write(&export, b"user backup").unwrap();
        clear_workspace_files(&profile).unwrap();
        assert_eq!(fs::read_dir(&profile).unwrap().count(), 0);
        assert_eq!(fs::read(export).unwrap(), b"user backup");
    }

    #[test]
    fn model_endpoint_retains_custom_path_and_limits_cleartext() {
        assert_eq!(
            endpoint("https://example.com/api/v1/chat/completions/", "models")
                .unwrap()
                .as_str(),
            "https://example.com/api/v1/models"
        );
        assert_eq!(
            endpoint("http://127.0.0.1:11434", "models")
                .unwrap()
                .as_str(),
            "http://127.0.0.1:11434/v1/models"
        );
        assert!(endpoint("http://example.com/v1", "models").is_err());
        assert!(endpoint("https://user@example.com/v1", "models").is_err());
    }

    #[test]
    fn atomic_write_replaces_existing_data_and_dpapi_roundtrips() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("state.json");
        write_atomic(&path, b"first").unwrap();
        write_atomic(&path, b"second").unwrap();
        assert_eq!(fs::read(path).unwrap(), b"second");
        #[cfg(windows)]
        {
            let protected = protect_secret(b"test-value", true).unwrap();
            assert_ne!(&protected, b"test-value");
            assert_eq!(protect_secret(&protected, false).unwrap(), b"test-value");
        }
    }

    #[test]
    fn android_backup_verifies_manifest_and_extracts_selected_entries() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("android.zip");
        let mut zip = zip::ZipWriter::new(File::create(&path).unwrap());
        for (name, value) in [
            (
                "manifest.json",
                json!({"format":"kivotos-chat-backup", "version":1, "createdAt":100}),
            ),
            (
                "conversations.json",
                json!([{"id":"c1", "name":"角色", "messages":[]}]),
            ),
            ("unrelated.json", json!({"secret":"ignored"})),
        ] {
            zip.start_file(
                name,
                zip::write::SimpleFileOptions::default()
                    .compression_method(zip::CompressionMethod::Deflated),
            )
            .unwrap();
            zip.write_all(&serde_json::to_vec(&value).unwrap()).unwrap();
        }
        zip.finish().unwrap();
        let imported = read_android_file(&path).unwrap();
        assert_eq!(imported["conversations"][0]["name"], "角色");
        assert!(imported.get("unrelated.json").is_none());
        assert!(read_bounded(std::io::Cursor::new([1, 2]), 1).is_err());
    }
}
