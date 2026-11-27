use crate::{Outcome, API_STREAM_WIRE_LIMIT};
use serde_json::{json, Value};
use tauri::ipc::Channel;

#[derive(Default)]
struct Stream {
    line: Vec<u8>,
    event: Vec<String>,
    text: String,
    finish: Option<String>,
    done: bool,
    meta: Value,
    reasoning:String,
    tools:std::collections::BTreeMap<usize, Value>,
}

impl Stream {
    fn dispatch(&mut self, on_chunk: &mut impl FnMut(&str)) -> Outcome<()> {
        if self.event.is_empty() { return Ok(()) }
        let data = std::mem::take(&mut self.event).join("\n");
        if data.trim() == "[DONE]" { self.done = true; return Ok(()) }
        let frame: Value = serde_json::from_str(&data).map_err(|_| "流式回复格式无效")?;
        if frame.get("error").is_some_and(|v| !v.is_null()) { return Err("模型报告流式生成失败".into()) }
        for k in ["model","id","usage","system_fingerprint"]{if !frame[k].is_null(){self.meta[k]=frame[k].clone();}}
        let Some(choice) = frame["choices"].as_array().and_then(|a| a.first()) else { return Ok(()) };
        if choice["delta"]["refusal"].as_str().is_some_and(|s| !s.is_empty()) || choice["finish_reason"] == "content_filter" {
            return Err("服务商终止了本次生成".into());
        }
        if let Some(s)=choice["delta"]["reasoning_content"].as_str(){if self.reasoning.len()<512*1024{self.reasoning.push_str(s)}}
        if let Some(parts)=choice["delta"]["tool_calls"].as_array(){for part in parts{
            let idx=part["index"].as_u64().unwrap_or(0);if idx>=16{return Err("工具索引超出范围".into())}
            let item=self.tools.entry(idx as usize).or_insert_with(||json!({"function":{}}));
            for key in ["id","type"]{if let Some(s)=part[key].as_str().filter(|s|!s.is_empty()){item[key]=json!(s)}}
            for key in ["name","arguments"]{if let Some(s)=part["function"][key].as_str(){let mut value=item["function"][key].take().as_str().unwrap_or("").to_owned();value.push_str(s);item["function"][key]=json!(value)}}
        }}
        if let Some(text) = choice["delta"]["content"].as_str().filter(|s| !s.is_empty()) {
            if self.text.len() + text.len() > 4 * 1024 * 1024 { return Err("模型回复超过大小限制".into()) }
            self.text.push_str(text);
            on_chunk(text);
        }
        if let Some(reason) = choice["finish_reason"].as_str() { self.finish = Some(reason.to_owned()) }
        Ok(())
    }

    fn end_line(&mut self, on_chunk: &mut impl FnMut(&str)) -> Outcome<()> {
        let bytes = std::mem::take(&mut self.line);
        let line = std::str::from_utf8(&bytes).map_err(|_| "流式回复编码无效")?.trim_end_matches('\r');
        if line.is_empty() { return self.dispatch(on_chunk) }
        if let Some(data) = line.strip_prefix("data:") { self.event.push(data.strip_prefix(' ').unwrap_or(data).to_owned()) }
        Ok(())
    }

    fn feed(&mut self, bytes: &[u8], on_chunk: &mut impl FnMut(&str)) -> Outcome<()> {
        for byte in bytes {
            if *byte == b'\n' { self.end_line(on_chunk)? } else { self.line.push(*byte) }
        }
        Ok(())
    }
}

pub(super) async fn receive(mut response:reqwest::Response, channel:&Channel<String>,mut capture:impl FnMut(&[u8])) -> Outcome<Value> {
    let mut stream = Stream::default();
    let mut size = 0usize;
    let mut notify = |delta:&str| { let _ = channel.send(delta.to_owned()); };
    while let Some(chunk) = response.chunk().await.map_err(|_| "接收模型正文时连接断开")? {
        capture(&chunk);
        size += chunk.len();
        if size > API_STREAM_WIRE_LIMIT { return Err("模型回复超过大小限制".into()) }
        stream.feed(&chunk, &mut notify)?;
        if stream.done { break }
    }
    stream.end_line(&mut notify)?;
    stream.dispatch(&mut notify)?;
    if !stream.done && stream.finish.is_none() { return Err("模型流式回复未完成".into()) }
    let mut message=json!({"role":"assistant","content":stream.text,"reasoning_content":stream.reasoning});
    if !stream.tools.is_empty(){if stream.tools.keys().copied().ne(0..stream.tools.len()){return Err("工具调用不完整".into())}message["tool_calls"]=json!(stream.tools.into_values().collect::<Vec<_>>())}
    stream.meta["choices"]=json!([{"finish_reason":stream.finish.unwrap_or_else(||"stop".into()),"message":message}]);
    Ok(stream.meta)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn splits_unicode_and_crlf_across_chunks() {
        let mut stream = Stream::default();
        let mut seen = Vec::new();
        let input = "data: {\"choices\":[{\"delta\":{\"content\":\"你好\"}}]}\r\n\r\ndata: [DONE]\n\n";
        for b in input.as_bytes(){stream.feed(&[*b],&mut |s|seen.push(s.to_owned())).unwrap()}
        assert_eq!(seen, ["你好"]);assert!(stream.done);
    }
}