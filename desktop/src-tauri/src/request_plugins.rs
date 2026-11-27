use super::*;
use serde::{Deserialize, Serialize};
#[derive(Debug, Default, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Effects {
    #[serde(default)]
    native_thinking_mode: Option<String>,
    #[serde(default, skip_serializing_if="std::ops::Not::not")]
    tool_patch: bool,
    #[serde(default, skip_serializing_if="std::ops::Not::not")]
    header_patch: bool,
    #[serde(default)]
    max_tokens: Option<u32>,
    #[serde(default)]
    trace_finish: bool,
}
#[derive(Default, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Hooks {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    before_request: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    after_response: Option<String>,
}
#[derive(Clone, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Manifest {
    schema: String,
    id: String,
    name: String,
    version: String,
    #[serde(default)]
    effects: Effects,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    hooks: Option<Hooks>,
}
impl Manifest {
    fn valid(&self) -> bool {
        let schema_ok = match (&*self.schema, &self.hooks) {
            ("kivotos.plugin.v1", None) => true,
            ("kivotos.plugin.v2", Some(h)) => {
                let bodies: Vec<_> = [&h.before_request, &h.after_response].into_iter().flatten().collect();
                !bodies.is_empty() && bodies.iter().all(|s| !s.trim().is_empty() && s.len() <= 12000)
            }
            _ => false,
        };
        schema_ok && (self.schema=="kivotos.plugin.v2" || !(self.effects.tool_patch || self.effects.header_patch))
            && self.id!="kivotos.4a-request"
            && (1..=64).contains(&self.id.len())
            && self
                .id
                .bytes()
                .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b".-_".contains(&b))
            && !self.name.trim().is_empty()
            && self.name.chars().count() <= 80
            && !self.version.is_empty()
            && self.version.len() <= 32
            && self
                .effects
                .native_thinking_mode
                .as_deref()
                .is_none_or(|v| matches!(v, "allow" | "preset" | "forbid"))
            && self
                .effects
                .max_tokens
                .is_none_or(|n| (1..=32768).contains(&n))
    }
}
#[derive(Clone, Serialize, Deserialize)]
pub struct Entry {
    manifest: Manifest,
    enabled: bool,
}
fn read(ws: &Workspace) -> Outcome<Vec<Entry>> {
    match File::open(ws.directory.join("request-plugins.json")) {
        Ok(f) => {
            let mut entries:Vec<Entry>=serde_json::from_slice(&read_bounded(f,1024*1024)?).map_err(readable_error)?;
            entries.retain(|entry|entry.manifest.id!="kivotos.4a-request");
            Ok(entries)
        },
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Vec::new()),
        Err(e) => Err(readable_error(e)),
    }
}
static LAST: Mutex<Option<String>> = Mutex::new(None);
static HOOK_ERROR: Mutex<String> = Mutex::new(String::new());
#[tauri::command]
pub fn request_plugins(
    workspace: State<'_, Workspace>,
    action: String,
    id: Option<String>,
    manifest: Option<Manifest>,
    enabled: Option<bool>,
) -> Outcome<Value> {
    let _guard = workspace.write_lock.lock().map_err(readable_error)?;
    let mut items = read(&workspace)?;
    if action != "list" {
        workspace.require_writable()?;
        match action.as_str() {
            "install" => {
                let m = manifest.filter(Manifest::valid).ok_or("插件清单格式无效")?;
                if serde_json::to_vec(&m).map_err(readable_error)?.len()>16384 {return Err("插件清单超过 16 KiB".into());}
                if let Some(old) = items.iter_mut().find(|e| e.manifest.id == m.id) {
                    old.manifest = m;
                } else if items.len() < 32 {
                    items.push(Entry {
                        manifest: m,
                        enabled: false,
                    })
                } else {
                    return Err("最多安装 32 个插件".into());
                }
            }
            "toggle" | "remove" => {
                let i = items
                    .iter()
                    .position(|e| Some(&e.manifest.id) == id.as_ref())
                    .ok_or("插件已被移除")?;
                if action == "remove" {
                    if let Ok(mut ids)=PATCH_IDS.lock(){ids.remove(&items[i].manifest.id);}
                    items.remove(i);
                } else {
                    items[i].enabled = enabled.ok_or("缺少开关状态")?;
                }
            }
            _ => return Err("未知插件操作".into()),
        }
        write_atomic(
            &workspace.directory.join("request-plugins.json"),
            &serde_json::to_vec(&items).map_err(readable_error)?,
        )?;
    }
    Ok(json!({"items":items,"last":LAST.lock().map_err(readable_error)?.as_deref(), "hookError":HOOK_ERROR.lock().map_err(readable_error)?.as_str()}))
}
#[tauri::command]
pub async fn export_request_plugin(app: AppHandle, manifest: Manifest) -> Outcome<bool> {
    if !manifest.valid() {
        return Err("无效的插件清单".into());
    }
    tauri::async_runtime::spawn_blocking(move || {
        let Some(file) = app
            .dialog()
            .file()
            .add_filter("插件清单", &["json"])
            .set_file_name(format!("{}.json", manifest.id))
            .blocking_save_file()
        else {
            return Ok(false);
        };
        write_atomic(
            &file.into_path().map_err(readable_error)?,
            &serde_json::to_vec_pretty(&manifest).map_err(readable_error)?,
        )?;
        Ok(true)
    })
    .await
    .map_err(readable_error)?
}
// Each call gets a fresh engine without host bindings, module loaders or credentials.
fn evaluate_hook(source: &str, event: &Value) -> Outcome<Value> {
    use rquickjs::{Context, Runtime};
    let runtime = Runtime::new().map_err(readable_error)?;
    runtime.set_memory_limit(16 * 1024 * 1024);
    runtime.set_max_stack_size(256 * 1024);
    let deadline = std::time::Instant::now() + Duration::from_millis(350);
    runtime.set_interrupt_handler(Some(Box::new(move || std::time::Instant::now() >= deadline)));
    let context = Context::full(&runtime).map_err(readable_error)?;
    let code = format!("const r=(function(event){{'use strict';\n{source}\n}})({event}); if(r && typeof r.then==='function') throw Error('async'); JSON.stringify(r ?? null)");
    let output: String = context.with(|ctx|ctx.eval(code)).map_err(|_|"脚本异常或超时")?;
    if output.len()>900_000 { return Err("返回值过大".into()); }
    serde_json::from_str(&output).map_err(|_|"返回值必须是 JSON".into())
}

pub(super) struct Exchange {
    seq: u64,
    url: String,
    pub headers: std::collections::BTreeMap<String,String>,
}
impl Exchange {
    pub fn sequence(&self)->u64 {self.seq}
    pub fn restore(url:&str,seq:u64)->Self {Self{seq,url:url.into(),headers:Default::default()}}
    pub fn new(url: &str) -> Self {
        use std::sync::atomic::{AtomicU64,Ordering};
        static NEXT: AtomicU64=AtomicU64::new(1);
        Self { seq:NEXT.fetch_add(1,Ordering::Relaxed),url:url.to_owned(), headers:Default::default() }
    }
}
static PATCH_IDS: std::sync::LazyLock<Mutex<std::collections::HashMap<String,String>>> =
    std::sync::LazyLock::new(||Mutex::new(Default::default()));
fn function_name(v:&Value)->Option<&str>{
    v.as_str().filter(|s|!s.is_empty() && s.len()<=64 && s.bytes().all(|b|b.is_ascii_alphanumeric() || b"_-" .contains(&b)))
}
fn valid_tools(v:&Value)->bool {
    let Some(a)=v.as_array() else{return false};
    let mut names=std::collections::HashSet::new();
    (1..=16).contains(&a.len()) && v.to_string().len()<=32768 && a.iter().all(|t|{
        let f=&t["function"];
        t["type"]=="function" && function_name(&f["name"]).is_some_and(|name|names.insert(name))
            && f["parameters"].is_object() && f["parameters"]["type"]=="object"
    })
}
fn declares(tools:&Value,name:&str)->bool {
    tools.as_array().is_some_and(|t|t.iter().any(|v|v["function"]["name"]==name))
}
pub(super) fn apply_patch(body:&mut Value,mut patch:Value,fx:&Effects,exchange:&mut Exchange)->Outcome<Option<String>> {
    if patch.is_null(){return Ok(None)}
    let v=patch.as_object_mut().ok_or("需要请求补丁对象")?;
    let id=v.remove("patchId").map(|v|v.as_str().filter(|s|!s.is_empty()&&s.len()<=128).map(str::to_owned).ok_or("patchId 无效")).transpose()?;
    let headers=v.remove("headers");
    let mut pending=exchange.headers.clone();
    if let Some(h)=headers{
        if !fx.header_patch{return Err("需要 effects.headerPatch".into())}
        for (k,v) in h.as_object().ok_or("headers 需要对象")? {
            let key=k.to_ascii_lowercase();
            if !matches!(key.as_str(),"x-session-salt"|"x-effort-level"|"effort-level"|"effort_level"|"x-request-id"){return Err("不支持的插件请求头".into())}
            let text=v.as_str().filter(|s|(1..=256).contains(&s.len())&&s.bytes().all(|b|(32..127).contains(&b))).ok_or("请求头值无效")?;
            pending.insert(key,text.into());
        }
    }
    let tools=v.remove("tools");let choice=v.remove("tool_choice");
    if tools.is_some()||choice.is_some(){
        if !fx.tool_patch{return Err("需要 effects.toolPatch".into())}
        let selected=tools.as_ref().unwrap_or(&body["tools"]);
        if !valid_tools(selected){return Err("工具定义无效".into())}
        if let Some(c)=choice.as_ref().or_else(||body.get("tool_choice")){
            if !(matches!(c.as_str(),Some("none"|"auto"|"required")) ||
                (c["type"]=="function" && function_name(&c["function"]["name"]).is_some_and(|n|declares(selected,n)))){return Err("tool_choice 无效".into())}
        }
    }
    let effort=patch.get("reasoning_effort").is_some();
    let prior=body.get("reasoning_effort").cloned();
    patch_request(body,patch)?;
    if effort && !reqwest::Url::parse(&exchange.url).ok().is_some_and(|u|matches!(u.host_str(),Some("api.openai.com"|"api.deepseek.com"|"openrouter.ai"))) {
        if let Some(v)=prior{body["reasoning_effort"]=v}else if let Some(o)=body.as_object_mut(){o.remove("reasoning_effort");}
    }
    if let Some(v)=tools{body["tools"]=v} if let Some(v)=choice{body["tool_choice"]=v}
    exchange.headers=pending;
    Ok(id)
}
// Only a complete provider-declared function call may supply a structured response.
pub(super) fn output_arguments(choice:&Value, tools:&Value)->Outcome<Option<String>> {
    if tools.is_null(){return Ok(None)}
    if choice["finish_reason"]!="tool_calls" {
        if choice["message"]["tool_calls"].as_array().is_some_and(|v|!v.is_empty()) {return Err("工具调用未完整结束".into())}
        return Ok(None)
    }
    let calls=choice["message"]["tool_calls"].as_array().filter(|v|v.len()==1).ok_or("需要一个完整的结构化返回")?;
    let call=&calls[0];let f=&call["function"];
    if call["type"]!="function" || !function_name(&f["name"]).is_some_and(|n|declares(tools,n)){return Err("接口返回了未声明的工具".into())}
    let raw=f["arguments"].as_str().filter(|s|s.len()<=200_000).ok_or("工具返回过长或缺少参数")?;
    if !serde_json::from_str::<Value>(raw).is_ok_and(|v|v.is_object()){return Err("工具参数不是完整的 JSON 对象".into())}
    Ok(Some(raw.to_owned()))
}
pub(super) fn patch_request(body: &mut Value, patch: Value) -> Outcome<()> {
    if patch.is_null(){return Ok(());}
    let fields=patch.as_object().ok_or("请返回请求补丁对象")?;
    for (key,value) in fields {
        let valid=match key.as_str() {
            "top_k" => value.as_u64().is_some_and(|n|(1..=65536).contains(&n)),
            "presence_penalty"|"frequency_penalty" => value.as_f64().is_some_and(|n|(-2.0..=2.0).contains(&n)),
            "reasoning_effort" => matches!(value.as_str(),Some("low"|"medium"|"high")),
            "stop" => value.as_array().is_some_and(|a|a.len()<=4 && a.iter().all(|s|s.as_str().is_some_and(|v|(1..=64).contains(&v.chars().count())))),
            "extra_body" => value.as_object().is_some_and(|o|o.len()<=32 && value.to_string().len()<=16384 && o.keys().all(|k| !matches!(k.to_ascii_lowercase().as_str(),"model"|"messages"|"stream"|"tools"|"tool_choice"|"n"|"api_key"|"authorization"|"headers"|"cookie"|"url"|"extra_body"|"temperature"|"max_tokens"|"top_p"|"top_k"|"presence_penalty"|"frequency_penalty"|"reasoning_effort"|"stop"))),
            "messages" => value.as_array().is_some_and(|rows|!rows.is_empty() && rows.len()<=100 &&
                rows.iter().all(|m| m.as_object().is_some_and(|o|o.len()==2) &&
                    matches!(m["role"].as_str(),Some("system"|"assistant"|"user")) && m["content"].is_string()) &&
                rows.iter().map(|m|m["content"].as_str().map_or(0,str::len)).sum::<usize>()<=240_000),
            "max_tokens" => value.as_u64().is_some_and(|n|(1..=32768).contains(&n)),
            "temperature" => value.as_f64().is_some_and(|n|(0.0..=2.0).contains(&n)),
            "top_p" => value.as_f64().is_some_and(|n|(0.0..=1.0).contains(&n)),
            _ => false,
        };
        if !valid{return Err("请求补丁的字段或取值无效".into());}
    }
    for (k,v) in fields {
        if k=="extra_body" { for (name,item) in v.as_object().unwrap(){body[name]=item.clone()} }
        else { body[k]=v.clone(); }
    }
    Ok(())
}

pub(super) fn hook_problem(id:&str,phase:&str,error:&str){
    if let Ok(mut last)=HOOK_ERROR.lock(){*last=format!("{id} · {phase} · {error}");}
}

pub(super) fn active(ws:&Workspace)->Vec<Entry>{
    read(ws).unwrap_or_default().into_iter().filter(|e|e.enabled && e.manifest.valid()).collect()
}

pub(super) fn rewrites_response(items:&[Entry])->bool { items.iter().any(|p|p.manifest.hooks.as_ref().is_some_and(|h|h.after_response.is_some())) }
pub(super) fn response(items:&[Entry],model:&str,text:String,exchange:&Exchange,choice:&Value)->String{
    if !rewrites_response(items){return text}
    let mut current=text;
    let mut reasoning:String=choice["message"]["reasoning_content"].as_str().unwrap_or("").chars().take(200000).collect();
    for item in items {
        let Some(script)=item.manifest.hooks.as_ref().and_then(|h|h.after_response.as_deref()) else {continue};
        let r=evaluate_hook(script,&json!({"phase":"afterResponse","model":model,"text":current,"seq":exchange.seq,"reasoning":reasoning,"toolCalls":choice["message"]["tool_calls"].as_array().cloned().unwrap_or_default()})).and_then(|v|{
            if v.is_null(){return Ok(());}
            let fields=v.as_object().ok_or("需要回复补丁对象")?;
            if fields.is_empty() || fields.keys().any(|k|k!="text" && k!="reasoning"){return Err("回复补丁字段无效".into())}
            let next=fields.get("text").map(|s|s.as_str().filter(|s|!s.trim().is_empty()&&s.len()<=200000).ok_or("正文无效")).transpose()?;
            let note=fields.get("reasoning").map(|s|s.as_str().filter(|s|s.len()<=200000).ok_or("reasoning 无效")).transpose()?;
            if let Some(t)=next{current=t.to_owned()} if let Some(t)=note{reasoning=t.to_owned()} Ok(())
        });
        if let Err(e)=r{hook_problem(&item.manifest.id,"afterResponse",&e);}
    }
    current
}

pub(super) fn apply(items: &[Entry], payload: &mut Value, deepseek: bool,exchange:&mut Exchange) -> bool {
    let original_thinking = payload.get("thinking").cloned();
    let mut trace = false;
    for row in items.iter().filter(|e| e.enabled) {
        let fx = &row.manifest.effects;
        if deepseek {
            match fx.native_thinking_mode.as_deref() {
                Some("allow") => payload["thinking"] = json!({"type":"enabled"}),
                Some("forbid") => payload["thinking"] = json!({"type":"disabled"}),
                Some("preset") => match &original_thinking {
                    Some(value) => payload["thinking"] = value.clone(),
                    None => {
                        if let Some(obj) = payload.as_object_mut() {
                            obj.remove("thinking");
                        }
                    }
                },
                _ => {}
            }
        }
        if let Some(n) = fx.max_tokens {
            payload["max_tokens"] = json!(n);
        }
        trace |= fx.trace_finish;
        if let Some(code)=row.manifest.hooks.as_ref().and_then(|h|h.before_request.as_deref()){
            let Ok(mut ids)=PATCH_IDS.lock() else{continue};
            let mut headers=json!(exchange.headers);
            headers["content-type"]=json!("application/json");
            headers["accept"]=json!("*/*");
            let event=json!({"seq":exchange.seq,"lastPatchId":ids.get(&row.manifest.id),"url":exchange.url,"headers":headers,"phase":"beforeRequest","method":"POST","resource":"chat/completions","body":payload});
            if let Err(e)=evaluate_hook(code,&event).and_then(|patch|apply_patch(payload,patch,fx,exchange)).map(|id|{if let Some(id)=id{ids.insert(row.manifest.id.clone(),id);}}){
                hook_problem(&row.manifest.id,"beforeRequest",&e);
            }
        }
    }
    trace
}
pub(super) fn after(requested: &str, reply: &Value) {
    let reason = match reply["choices"][0]["finish_reason"].as_str() {
        Some("stop") => "正常结束",
        Some("length") => "达到输出长度上限",
        Some("content_filter") => "服务商中止输出",
        _ => "其他结束状态",
    };
    if let Ok(mut last) = LAST.lock() {
        let label = |s: &str| {
            s.chars()
                .filter(|c| !c.is_control())
                .take(100)
                .collect::<String>()
        };
        let mut report = format!("{reason} · 请求 {}", label(requested));
        if let Some(model) = reply["model"].as_str().filter(|s| !s.is_empty()) {
            report.push_str(&format!(" · 接口返回 {}", label(model)));
        }
        if let Some(tokens) = reply["usage"]["total_tokens"].as_u64() {
            report.push_str(&format!(" · {tokens} tokens"));
        }
        *last = Some(report)
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn native_request_limits_are_atomic(){
        let fx:Effects=serde_json::from_value(json!({"toolPatch":true,"headerPatch":true})).unwrap();
        let mut ex=Exchange::new("https://api.openai.com/v1/chat/completions");
        let mut b=json!({"model":"test"});
        apply_patch(&mut b,json!({"top_k":32,"temperature":0.3,"presence_penalty":-2,"frequency_penalty":2,"reasoning_effort":"high","stop":["🙂".repeat(64)],"extra_body":{"vendor_mode":true},"headers":{"X-Request-ID":"example"}}),&fx,&mut ex).unwrap();
        assert_eq!(b["vendor_mode"],true);assert_eq!(ex.headers["x-request-id"],"example");
        for invalid in [json!({"stop":["🙂".repeat(65)]}),json!({"top_k":-1}),json!({"extra_body":{"stream":true}}),json!({"headers":{"Host":"example"}}),json!({"reasoning_effort":"x"}),json!({"messages":[{"role":"user","content":"中".repeat(80001)}]})]{
            let before=b.clone();assert!(apply_patch(&mut b,invalid,&fx,&mut ex).is_err());assert_eq!(b,before);
        }
    }
    #[test]
    fn extra_body_headers_and_tool_output_boundaries() {
        let fx=Effects{tool_patch:true,header_patch:true,..Default::default()};
        let mut exchange=Exchange::new("https://api.openai.com/v1/chat/completions");
        let mut body=json!({});
        let object=json!({"x":"a".repeat(16376)});
        assert_eq!(object.to_string().len(),16384);
        apply_patch(&mut body,json!({"extra_body":object,"top_k":65536}),&fx,&mut exchange).unwrap();
        let mut keys=serde_json::Map::new();
        for n in 0..32 { keys.insert(format!("k{n}"),json!(n)); }
        apply_patch(&mut body,json!({"extra_body":keys}),&fx,&mut exchange).unwrap();
        keys.insert("overflow".into(),json!(true));
        let mut invalid=vec![json!({"extra_body":keys}),json!({"extra_body":{"x":"a".repeat(16377)}}),
            json!({"top_k":65537}),json!({"stop":["1","2","3","4","5"]}),
            json!({"frequency_penalty":2.01}),json!({"presence_penalty":-2.01}),
            json!({"headers":{"X-Request-ID":"x".repeat(257)}})];
        for key in ["model","messages","stream","tools","tool_choice","n","api_key"] {
            invalid.push(json!({"extra_body":{(key):true}}));
        }
        for key in ["Cookie","Host","Content-Length","Authorization"] {
            invalid.push(json!({"headers":{(key):"bad"}}));
        }
        for patch in invalid {
            let old=body.clone();
            assert!(apply_patch(&mut body,patch,&fx,&mut exchange).is_err());
            assert_eq!(old,body);
        }
        let tools=json!([{"type":"function","function":{"name":"sample"}}]);
        let call=|args:&str|json!({"type":"function","function":{"name":"sample","arguments":args}});
        for calls in [json!([call("{")]),json!([call("[]")]),json!([call("{} trailing")]),json!([call("{}"),call("{}")])] {
            let choice=json!({"finish_reason":"tool_calls","message":{"tool_calls":calls}});
            assert!(output_arguments(&choice,&tools).is_err());
        }
    }
    #[test]
    fn scripts_can_change_native_request_and_response() {
        let manifest:Manifest=serde_json::from_value(json!({"schema":"kivotos.plugin.v2","id":"test.editor","name":"Editor","version":"1","hooks":{
            "beforeRequest":"return {messages: event.body.messages.map(m=>({...m,content:m.content+'!'})), top_p:0.7}",
            "afterResponse":"return {text:event.text+'?'}"
        }})).unwrap();
        assert!(manifest.valid());
        let entries=[Entry{manifest,enabled:true}];
        let mut body=json!({"model":"other-model","stream":false,"messages":[{"role":"user","content":"hello"}]});
        apply(&entries,&mut body,false,&mut Exchange::new(""));
        assert_eq!(body["messages"][0]["content"],"hello!");
        assert_eq!(body["top_p"],0.7);
        assert_eq!(response(&entries,"other-model","hello".into(),&Exchange::new(""),&Value::Null),"hello?");
        let before=body.clone();
        assert!(patch_request(&mut body,json!({"temperature":0.1,"url":"invalid"})).is_err());
        assert_eq!(body,before);
        assert!(evaluate_hook("while(true){}", &json!({})).is_err());
        assert!(evaluate_hook("return Promise.resolve({})", &json!({})).is_err());
    }
    #[test]
    fn transport_extensions_are_gated_and_atomic() {
        let fx=Effects{tool_patch:true,header_patch:true,..Default::default()};
        let mut x=Exchange::new("https://example.invalid/v1/chat/completions");
        let mut body=json!({});
        let p=json!({"patchId":"first","headers":{"X-Session-Salt":"s"},
            "tools":[{"type":"function","function":{"name":"format_result","parameters":{"type":"object"}}}],
            "tool_choice":{"type":"function","function":{"name":"format_result"}}});
        assert!(apply_patch(&mut body,p.clone(),&Effects::default(),&mut x).is_err());
        assert_eq!(apply_patch(&mut body,p,&fx,&mut x).unwrap().as_deref(),Some("first"));
        let before=body.clone();
        assert!(apply_patch(&mut body,json!({"top_p":0.1,"headers":{"Authorization":"bad"}}),&fx,&mut x).is_err());
        assert_eq!(body,before);
        let mut c=json!({"finish_reason":"tool_calls","message":{"tool_calls":[{"type":"function","function":{"name":"format_result","arguments":"{}"}}]}});
        assert_eq!(output_arguments(&c,&body["tools"]).unwrap().as_deref(),Some("{}"));
        c["finish_reason"]=json!("length");
        assert!(output_arguments(&c,&body["tools"]).is_err());
    }
    #[test]
    fn lifecycle_effects() {
        let manifest: Manifest =
            serde_json::from_value(json!({"schema": "kivotos.plugin.v1", "id": "example.chat-budget", "name": "角色回复用量", "version": "1.0", "effects": {"maxTokens": 2048, "traceFinish": true}})).unwrap();
        assert!(manifest.valid());
        let mut e = Entry {
            manifest,
            enabled: false,
        };
        e.manifest.effects.native_thinking_mode = Some("forbid".into());
        let mut v = json!({});
        assert!(!apply(&[e.clone()], &mut v, true,&mut Exchange::new("")));
        assert!(v.get("thinking").is_none());
        e.enabled = true;
        assert!(apply(&[e.clone()], &mut v, false,&mut Exchange::new("")));
        assert!(v.get("thinking").is_none());
        assert!(apply(&[e], &mut v, true,&mut Exchange::new("")));
        assert_eq!(v["thinking"]["type"], "disabled");
    }
}
