use super::*;
use request_plugins::{Exchange,Effects};

#[tauri::command]
pub(super) fn prepare_turn(workspace:State<'_,Workspace>, base:String, model:String,messages:Vec<Value>,continued:bool)->Outcome<Value>{
    let max_rows=if continued{102}else{100};
    let max_bytes=if continued{440256}else{240000};
    if model.trim().is_empty()||model.len()>200||messages.is_empty()||messages.len()>max_rows||
        messages.iter().any(|m|!matches!(m["role"].as_str(),Some("system"|"assistant"|"user"))||!m["content"].is_string())||
        messages.iter().map(|m|m["content"].as_str().unwrap().len()).sum::<usize>()>max_bytes{return Err("模型或对话上下文无效".into())}
    let url=endpoint(&base,"chat/completions")?;
    let mut exchange=Exchange::new(url.as_str());
    let mut body=json!({"model":model,"messages":messages,"stream":false});
    let plugins=request_plugins::active(&workspace);
    let trace=request_plugins::apply(&plugins,&mut body,url.host_str()==Some("api.deepseek.com"),&mut exchange);
    if continued { body.as_object_mut().unwrap().remove("max_tokens"); }
    Ok(json!({"body":body,"headers":exchange.headers,"trace":trace,"seq":exchange.sequence()}))
}

#[tauri::command]
pub(super) fn patch_turn(mut body:Value, headers:std::collections::BTreeMap<String,String>, base:String, patch:Value,truncated:bool)->Outcome<Value>{
    if truncated && patch.get("messages").is_some(){return Err("历史已裁剪，不能整段覆盖".into())}
    let mut exchange=Exchange::new(endpoint(&base,"chat/completions")?.as_str());
    exchange.headers=headers;
    let effects:Effects=serde_json::from_value(json!({"headerPatch":true,"toolPatch":true})).unwrap();
    request_plugins::apply_patch(&mut body,patch,&effects,&mut exchange)?;
    Ok(json!({"body":body,"headers":exchange.headers}))
}

#[tauri::command]
pub(super) async fn send_turn(workspace:State<'_,Workspace>,id:String,base:String,body:Value,headers:std::collections::BTreeMap<String,String>,job:String,trace:bool,webview:tauri::Webview,on_chunk:Option<tauri::ipc::JavaScriptChannelId>,on_transport:Option<tauri::ipc::JavaScriptChannelId>)->Outcome<Value>{
    let on_chunk=on_chunk.map(|id|id.channel_on(webview.clone()));
    let on_transport=on_transport.map(|id|id.channel_on(webview));
    let rows=body["messages"].as_array().ok_or("缺少历史")?;
    if !valid_id(&job)||rows.is_empty()||rows.len()>102||body["stream"]!=on_chunk.is_some()||rows.iter().any(|v|!matches!(v["role"].as_str(),Some("system"|"user"|"assistant"))||!v["content"].is_string())||rows.iter().map(|v|v["content"].as_str().unwrap().len()).sum::<usize>()>440_256{return Err("请求历史超出限制".into())}
    let mut req=authenticated(workspace.client.post(endpoint(&base,"chat/completions")?),&workspace,&id,None)?;
    for (k,v) in headers {
        if !matches!(k.as_str(),"x-request-id"|"effort_level"|"effort-level"|"x-effort-level"|"x-session-salt") {return Err("请求头无效".into())}
        req=req.header(k,v);
    }
    let (handle,registration)=AbortHandle::new_pair();
    {let mut jobs=workspace.jobs.lock().map_err(|_|"任务不可用")?;
     if jobs.len()>=12||jobs.contains_key(&job){return Err("生成任务已存在或已满".into())} jobs.insert(job.clone(),handle);}
    let started=std::time::Instant::now();
    let result=Abortable::new(api_json_stream(req.json(&body),on_chunk.as_ref(),on_transport.as_ref(),Some(&workspace.directory)),registration).await;
    if let Ok(mut jobs)=workspace.jobs.lock(){jobs.remove(&job);}
    let reply=result.map_err(|_|"已停止生成")??;
    let choice=&reply["choices"][0];
    if trace{request_plugins::after(body["model"].as_str().unwrap_or(""),&reply);}
    if !choice["message"].is_object()||choice["finish_reason"]=="content_filter"||choice["message"]["refusal"].as_str().is_some_and(|s|!s.is_empty()){return Err("模型未返回可用正文".into())}
    let text=if choice["finish_reason"]=="tool_calls"{String::new()}else if let Some(s)=choice["message"]["content"].as_str(){
        if s.len()>200000||s.trim().is_empty(){return Err("正文为空或超过 200000 字节".into())}s.to_owned()
    }else{reply_text(&reply,false,false)?};
    Ok(json!({"text":text,"reasoning":choice["message"]["reasoning_content"].as_str().unwrap_or(""),"toolCalls":choice["message"]["tool_calls"].as_array().cloned().unwrap_or_default(),"finishReason":choice["finish_reason"],"responseModel":reply["model"],"responseId":reply["id"],"systemFingerprint":reply["system_fingerprint"],"usage":reply["usage"],"elapsed":started.elapsed().as_millis() as u64}))
}

#[tauri::command]
pub(super) fn finish_turn(workspace:State<'_,Workspace>,model:String,base:String,mut text:String,meta:Value,tools:Value,seq:u64,legacy:bool)->Outcome<String>{
    let choice=json!({"finish_reason":meta["finishReason"],"message":{"tool_calls":meta["toolCalls"],"reasoning_content":meta["reasoning"]}});
    if text.trim().is_empty() && choice["finish_reason"]=="tool_calls"{text=request_plugins::output_arguments(&choice,&tools)?.ok_or("缺少已声明工具")?;}
    if text.trim().is_empty() {return Err("回复没有正文".into())}
    let exchange=Exchange::restore(&base,seq);
    Ok(if legacy{request_plugins::response(&request_plugins::active(&workspace),&model,text,&exchange,&choice)}else{text})
}
