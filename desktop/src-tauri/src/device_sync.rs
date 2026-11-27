use crate::{Outcome, Workspace, protect_secret, read_bounded, readable_error, valid_id, write_atomic};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, HashSet, VecDeque},
    fs::{self, File, OpenOptions},
    io::{Read, Seek, SeekFrom, Write},
    net::{Ipv4Addr, SocketAddr, TcpListener, TcpStream},
    sync::{Arc, Mutex, atomic::{AtomicBool, Ordering}},
    thread,
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tauri::{AppHandle, Manager, State};
use tauri_plugin_dialog::DialogExt;

const PORT: u16 = 18766;
const LIMIT: usize = 1024 * 1024;
// Both clients cap complete responses at 1 MiB. Leave room for JSON and receipt IDs.
const PAGE: usize = 950 * 1024;
const CHUNK: usize = 512 * 1024;
const FILE_MAX: u64 = 4 * 1024 * 1024 * 1024;

fn listener_port() -> u16 {
    #[cfg(debug_assertions)]
    if std::env::var_os("KIVOTOS_WORKSPACE_TEST_DIRECTORY").is_some() {
        if let Some(port) = std::env::var("KIVOTOS_SYNC_TEST_PORT").ok().and_then(|value| value.parse::<u16>().ok()).filter(|port| *port >= 1024) {
            return port;
        }
    }
    PORT
}

fn identity(value: &Value) -> Option<&str> {
    value.as_str().filter(|s| s.len() == 64 && s.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f')))
}

fn digest(key: &[u8], data: &[u8]) -> String {
    // HMAC-SHA256 with a fixed 256-bit pairing key (RFC 2104).
    let mut inner = [0x36; 64];
    let mut outer = [0x5c; 64];
    for (i, byte) in key.iter().enumerate() {
        inner[i] ^= byte;
        outer[i] ^= byte;
    }
    let content = Sha256::new().chain_update(inner).chain_update(data).finalize();
    Sha256::new().chain_update(outer).chain_update(content).finalize()
        .iter().map(|b| format!("{b:02x}")).collect()
}

fn same(left: &[u8], right: &[u8]) -> bool {
    left.len() == right.len() && left.iter().zip(right).fold(0, |sum, (a, b)| sum | (a ^ b)) == 0
}

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs()
}

#[derive(Default)]
struct Queue {
    rows: VecDeque<(bool, String, Value)>,
    receipts: HashMap<(bool, String), u64>,
    scope: Value,
    catalogs: [Value; 2],
    addon_session: String,
    addon_completed: String,
    addon_queue: Option<Box<Queue>>,
    addon_done: [bool;2],
    addon_started: u64,
    desktop_scope_ready: bool,
    progress:[Value;2],
    phone_file_inventory: Value,
    last_phone: u64,
    last_probe: u64,
    last_tcp: u64,
    phone_version: Option<String>,
    failed_attempt: Option<(u64, &'static str)>,
    requests: HashMap<String, u64>,
}

impl Queue {
    fn exchange(&mut self, mut body: Value, phone: bool) -> Outcome<Value> {
        if body["scopeHello"] == true {
            let plan = &body["scope"];
            let revision = plan["rev"].as_str().unwrap_or("");
            if revision.len() > 64 || !plan.is_object() { return Err("同步范围无效".into()); }
            let roles = body["catalog"].as_array().filter(|r| r.len() <= 4096).ok_or("角色目录无效")?;
            self.catalogs[phone as usize] = json!(roles);
            if !phone {self.desktop_scope_ready=true;}
            if revision > self.scope["rev"].as_str().unwrap_or("") {
                self.scope = plan.clone();
                self.progress=Default::default();
                self.rows.clear();
                self.receipts.clear();
            }
            let mut response=json!({"scopeVersion":1,"scope":self.scope,"catalog":self.catalogs[(!phone) as usize]});
            if now().saturating_sub(self.addon_started)>900 {self.addon_session.clear();self.addon_queue=None;}
            if let Some(id)=body["addonStart"].as_str().filter(|id|id.len()==36 && valid_id(id)){
                if self.addon_session.is_empty(){self.addon_session=id.to_string();self.addon_done=[false;2];self.addon_started=now();self.addon_queue=Some(Box::new(Queue{scope:self.scope.clone(),..Default::default()}));}
            }
            if !self.addon_session.is_empty() && body["addonDone"].as_str()==Some(self.addon_session.as_str()){
                self.addon_done[phone as usize]=true;
                if self.addon_done.iter().all(|x|*x){self.addon_completed=self.addon_session.clone();self.addon_session.clear();self.addon_queue=None;}
            }
            response["addonSession"]=json!(self.addon_session);
            response["addonCompleted"]=json!(self.addon_completed);
            if phone {
                let inventory=&body["fileInventory"];
                self.phone_file_inventory=if inventory["session"].as_str().is_some_and(|s|s.len()==36 && valid_id(s))
                    && inventory["ids"].as_array().is_some_and(|ids|ids.len()<=4096 && ids.iter().all(|id|id.as_str().is_some_and(|s|s.len()==36 && valid_id(s)))) {
                    inventory.clone()
                } else { Value::Null };
            } else {response["fileInventory"]=self.phone_file_inventory.clone();}
            return Ok(response);
        }
        if let Some(session)=body.get("addonSession").and_then(Value::as_str) {
            if self.addon_session.is_empty() || session != self.addon_session || now().saturating_sub(self.addon_started)>900 {
                return Err("插件同步会话已结束，请重新开始".into());
            }
            body.as_object_mut().unwrap().remove("addonSession");
            let queue=self.addon_queue.as_mut().ok_or("插件同步会话已结束")?;
            queue.scope=self.scope.clone();
            queue.last_phone=self.last_phone;
            let response=queue.exchange(body,phone)?;
            self.last_phone=self.last_phone.max(queue.last_phone);
            return Ok(response);
        }
        if body["scopeRev"].as_str().unwrap_or("") != self.scope["rev"].as_str().unwrap_or("") {
            // Older clients use an empty exchange to probe reachability before pack transfer.
            if body.get("scopeRev").is_none() && body.get("total").is_none() && body.get("remaining").is_none()
                && ["put","check","ack"].iter().all(|k| body[*k].as_array().is_some_and(Vec::is_empty)) {
                let at=now();
                if phone { self.last_phone=at; }
                return Ok(json!({"received":[],"done":[],"accepted":[],"phone":at.saturating_sub(self.last_phone)<=25}));
            }
            return Err("同步范围已更新，请重试".into());
        }
        if let (Some(total),Some(left))=(body["total"].as_u64(),body["remaining"].as_u64()) {
            if left<=total {self.progress[phone as usize]=json!({"total":total,"remaining":left});}
        }
        let put = body["put"].as_array().filter(|v| v.len() <= 32).ok_or("同步队列无效")?;
        let ack = body["ack"].as_array().filter(|v| v.len() <= 64).ok_or("同步回执无效")?;
        let check = body["check"].as_array().filter(|v| v.len() <= 64).ok_or("同步查询无效")?;
        if ack.iter().chain(check).any(|id| identity(id).is_none()) {
            return Err("同步编号无效".into());
        }
        let mut unique = HashSet::new();
        for row in put {
            let id = identity(&row["id"]).ok_or("同步编号无效")?;
            let encoded = row["data"].as_str().ok_or("同步内容无效")?;
            if !unique.insert(id) || !(40..=950000).contains(&encoded.len())
                || encoded.bytes().any(|b| !(b.is_ascii_alphanumeric() || b"+/=".contains(&b)))
                || !row["file"].is_boolean() {
                return Err("同步内容无效".into());
            }
        }
        let now = now();
        self.receipts.retain(|_, at| now.saturating_sub(*at) <= 86400);
        let ack = ack.iter().filter_map(identity).collect::<HashSet<_>>();
        self.rows.retain(|(from, id, _)| {
            let remove = *from != phone && ack.contains(id.as_str());
            if remove { self.receipts.insert((*from, id.clone()), now); }
            !remove
        });
        let done = check.iter().filter_map(identity).filter(|id| self.receipts.contains_key(&(phone, id.to_string()))).collect::<Vec<_>>();
        let mut accepted = Vec::new();
        let mut stored = self.rows.iter().map(|(_, _, v)| v["data"].as_str().unwrap_or_default().len()).sum::<usize>();
        for row in put {
            let id = identity(&row["id"]).unwrap();
            let size = row["data"].as_str().unwrap().len();
            if self.receipts.contains_key(&(phone, id.to_string())) || self.rows.iter().any(|(from, other, _)| *from == phone && other == id) {
                accepted.push(id);
            } else if stored + size <= 16 * 1024 * 1024 && self.rows.len() < 4096 {
                self.rows.push_back((phone, id.into(), row.clone()));
                accepted.push(id);
                stored += size;
            }
        }
        if phone { self.last_phone = now; }
        let mut received = Vec::new();
        let mut size = 0;
        for file in [false, true] {
            for (from, _, row) in &self.rows {
                if *from == phone || row["file"].as_bool() != Some(file) { continue; }
                size += row["data"].as_str().unwrap().len();
                if size > PAGE || received.len() >= 32 { break; }
                received.push(row);
            }
            if size > PAGE || received.len() >= 32 { break; }
        }
        let mut reply = json!({"peerProgress":self.progress[(!phone) as usize],"received":received,"done":done,"accepted":accepted,"phone":now.saturating_sub(self.last_phone)<=25});
        if !phone {
            if let Some((at, issue)) = self.failed_attempt.filter(|(at, _)| now.saturating_sub(*at) <= 120) {
                reply["attempt"] = json!({"at":at,"issue":issue});
            }
        }
        Ok(reply)
    }
}

// Only a peer that already holds the pairing key receives an address reply.
struct Discovery { socket: std::net::UdpSocket }
fn paired_discovery() -> Outcome<Discovery> {
    let socket=std::net::UdpSocket::bind((Ipv4Addr::UNSPECIFIED,listener_port())).map_err(readable_error)?;
    socket.set_nonblocking(true).map_err(readable_error)?;
    Ok(Discovery{socket})
}

fn discovery_reply(input: &[u8], key: &[u8]) -> Option<String> {
    let mut fields = std::str::from_utf8(input).ok()?.split(' ');
    if fields.next()? != "KIVOTOS-FIND-1" { return None; }
    let nonce = fields.next()?;
    let proof = fields.next()?;
    if nonce.len() != 32 || !nonce.bytes().all(|b| b.is_ascii_hexdigit()) || fields.next().is_some() { return None; }
    if !same(digest(key, format!("find:{nonce}").as_bytes()).as_bytes(), proof.as_bytes()) { return None; }
    Some(format!("KIVOTOS-HERE-1 {}", digest(key, format!("here:{nonce}").as_bytes())))
}

#[tauri::command]
pub fn sync_discoverable(state: State<'_, SyncState>, enabled: bool) -> Outcome<()> {
    let session = state.0.lock().map_err(readable_error)?;
    let lan = session.lan.as_ref().ok_or("请先保存 Plus 或 Pro 并继续同步")?;
    let mut slot = lan.discovery.lock().map_err(readable_error)?;
    if !enabled { *slot = None; } else if slot.is_none() { *slot = Some(paired_discovery()?); }
    Ok(())
}

type AnswerJobs = Arc<Mutex<HashMap<String,(u64,String,Value)>>>;
struct Lan {
    relay_only: AtomicBool,
    model_client: reqwest::Client,
    answers: AnswerJobs,
    workspace_dir: std::path::PathBuf,
    assistant: AtomicBool,
    discovery: Mutex<Option<Discovery>>,
    stop: AtomicBool,
    queue: Mutex<Queue>,
    handle: Mutex<Option<thread::JoinHandle<()>>>,
}

impl Drop for Lan {
    fn drop(&mut self) { self.stop.store(true, Ordering::Release); }
}

#[derive(Default)]
pub struct SyncState(Mutex<Session>);

#[derive(Default)]
struct Session {
    tier: u8,
    pair: String,
    lan_key: String,
    lan: Option<Arc<Lan>>,
}

// Protect private LAN metadata and excerpts independently of the signed transport.
#[cfg(windows)]
mod private_lan {
    use super::*;
    use windows::{core::HSTRING, Security::Cryptography::{CryptographicBuffer as Buffer,Core::{CryptographicEngine as Engine,CryptographicKey,SymmetricAlgorithmNames,SymmetricKeyAlgorithmProvider}}};
    fn cipher(key:&[u8])->windows::core::Result<CryptographicKey>{
        let material=Sha256::new().chain_update(b"kivotos-private-lan-v1:").chain_update(key).finalize();
        let algorithm=SymmetricKeyAlgorithmProvider::OpenAlgorithm(&SymmetricAlgorithmNames::AesGcm()?)?;
        algorithm.CreateSymmetricKey(&Buffer::CreateFromByteArray(&material)?)
    }
    pub fn open(key:&[u8],wire:&Value)->Outcome<Value>{
        let decode=|field:&str|Buffer::DecodeFromBase64String(&HSTRING::from(wire[field].as_str().unwrap_or(""))).map_err(readable_error);
        let nonce=decode("iv")?;let tag=decode("tag")?;
        if nonce.Length().map_err(readable_error)?!=12 || tag.Length().map_err(readable_error)?!=16{return Err("设备加密数据无效".into());}
        let plain=Engine::DecryptAndAuthenticate(&cipher(key).map_err(readable_error)?,&decode("data")?,&nonce,&tag,
            &Buffer::CreateFromByteArray(b"phone").map_err(readable_error)?).map_err(readable_error)?;
        let mut bytes=Default::default();
        Buffer::CopyToByteArray(&plain,&mut bytes).map_err(readable_error)?;
        serde_json::from_slice(&bytes).map_err(readable_error)
    }
    pub fn seal(key:&[u8],value:&Value)->Outcome<Value>{
        let nonce=Buffer::GenerateRandom(12).map_err(readable_error)?;
        let plain=Buffer::CreateFromByteArray(&serde_json::to_vec(value).map_err(readable_error)?).map_err(readable_error)?;
        let encrypted=Engine::EncryptAndAuthenticate(&cipher(key).map_err(readable_error)?,&plain,&nonce,
            &Buffer::CreateFromByteArray(b"desktop").map_err(readable_error)?).map_err(readable_error)?;
        let encode=|buf:windows::Storage::Streams::IBuffer|Buffer::EncodeToBase64String(&buf).map(|s|s.to_string()).map_err(readable_error);
        Ok(json!({"privateLan":{"iv":encode(nonce)?,"data":encode(encrypted.EncryptedData().map_err(readable_error)?)?,
            "tag":encode(encrypted.AuthenticationTag().map_err(readable_error)?)?}}))
    }
}
#[cfg(not(windows))]
mod private_lan {
    use super::*;
    pub fn open(_: &[u8],_: &Value)->Outcome<Value>{Err("此版本需要 Windows 局域网支持".into())}
    pub fn seal(_: &[u8],_: &Value)->Outcome<Value>{Err("此版本需要 Windows 局域网支持".into())}
}

fn phone_request(stream: &mut TcpStream, key: &[u8], pair: &str, lan: &Lan) -> Outcome<bool> {
    // On Windows, accepted sockets can inherit nonblocking mode from the listener.
    stream.set_nonblocking(false).map_err(readable_error)?;
    stream.set_read_timeout(Some(Duration::from_secs(8))).map_err(readable_error)?;
    stream.set_write_timeout(Some(Duration::from_secs(8))).map_err(readable_error)?;
    let mut header = Vec::with_capacity(100);
    while header.len() < 120 {
        let mut ch = [0];
        stream.read_exact(&mut ch).map_err(readable_error)?;
        if ch[0] == b'\n' { break; }
        header.push(ch[0]);
    }
    let head = std::str::from_utf8(&header).map_err(readable_error)?;
    let mut parts = head.split(' ');
    let length = parts.next().and_then(|s| s.parse::<usize>().ok()).filter(|n| *n > 0 && *n <= LIMIT).ok_or("同步长度无效")?;
    let stamp = parts.next().and_then(|s| s.parse::<u64>().ok()).filter(|n| n.abs_diff(now()) <= 180).ok_or("设备时间不同步")?;
    let signature = parts.next().filter(|s| s.len() == 64).ok_or("同步签名无效")?;
    if parts.next().is_some() { return Err("同步签名无效".into()); }
    let mut raw = vec![0; length];
    stream.read_exact(&mut raw).map_err(readable_error)?;
    let signed = [format!("request:{stamp}:").as_bytes(), &raw].concat();
    if !same(digest(key, &signed).as_bytes(), signature.as_bytes()) || lan.stop.load(Ordering::Acquire) {
        return Err("设备配对无效".into());
    }
    let body: Value = serde_json::from_slice(&raw).map_err(readable_error)?;
    if body["pair"] != pair || body["side"] != "android" { return Err("设备配对无效".into()); }
    let mut queue = lan.queue.lock().map_err(readable_error)?;
    queue.requests.retain(|_, at| now().saturating_sub(*at) <= 360);
    if queue.requests.len() >= 4096 || queue.requests.insert(signature.into(), now()).is_some() {
        return Err("同步请求重复".into());
    }
    let pace_reply = body["pacedReply"] == true;
    let private=body.get("privateLan").is_some();
    let body=if private {
        let inner=private_lan::open(key,&body["privateLan"])?;
        if inner["scopeHello"]!=true && inner.get("assistant").is_none(){return Err("无法识别的配对操作".into());}
        inner
    } else {
        if body["scopeHello"]==true || body.get("assistant").is_some(){return Err("请更新两端以使用加密连接".into());}
        body
    };
    let self_test = body["probe"] == true && body["desktopSelfTest"] == true
        && stream.peer_addr().is_ok_and(|peer| peer.ip().is_loopback());
    let reply = if body["probe"] == true {
        if !self_test {
            queue.last_probe = now();
            queue.phone_version=body["clientVersion"].as_str().filter(|s|s.len()<=30 && s.bytes().all(|b|b.is_ascii_digit() || b==b'.')).map(str::to_owned);
        }
        drop(queue);
        json!({"probe": true,"desktopVersion":env!("CARGO_PKG_VERSION")})
    } else if let Some(query)=body.get("assistant") {
        let enabled=lan.assistant.load(Ordering::Acquire) && queue.desktop_scope_ready;
        let scope=queue.scope.clone();
        drop(queue);
        let action=query["action"].as_str().unwrap_or("");
        let result=if action=="wifi-backend-check" {
            let kind=query["kind"].as_str().unwrap_or("openclaw");
            tauri::async_runtime::block_on(crate::assistant_adapter::lan_check(&lan.workspace_dir, kind)).map(|mut v|{
                v["wifiAssistantEnabled"]=json!(enabled);
                v
            })
        } else if action=="wifi-backend-connect" {
            let kind=query["kind"].as_str().unwrap_or("openclaw");
            tauri::async_runtime::block_on(crate::assistant_adapter::lan_connect(&lan.workspace_dir, kind))
        } else if action=="wifi-backend-reply" {
            let kind=query["kind"].as_str().unwrap_or("openclaw");
            let msgs=query["messages"].as_array().cloned().unwrap_or_default();
            let room=query["room"].as_str();
            tauri::async_runtime::block_on(crate::assistant_adapter::lan_reply(&lan.workspace_dir, kind, msgs, room))
                .map(|reply|json!({"reply":reply}))
        } else if enabled {
            if action.starts_with("folder-")||matches!(action,"answer"|"answer-status"|"deliver"){
                let mut clean=query.clone();
                if let Some(map)=clean.as_object_mut(){map.remove("_localDesktop");}
                file_answer(lan,pair,&scope,&clean)
            } else { assistant_query(&lan.workspace_dir,pair,&scope,query) }
        } else { Err("请先在电脑「助手与后端」中开启 Wi-Fi 文件助手。".into()) };
        match result {Ok(data)=>json!({"assistant":data}),Err(issue)=>json!({"issue":issue})}
    } else {
        if lan.relay_only.load(Ordering::Acquire) && body["scopeHello"]!=true {return Err("电脑当前仅通过服务器同步".into());}
        let reply=queue.exchange(body, true)?;drop(queue);reply };
    let reply=if private {private_lan::seal(key,&reply)?}else{reply};
    let response = serde_json::to_vec(&reply).map_err(readable_error)?;
    let signed = [format!("response:{signature}:").as_bytes(), &response].concat();
    let proof = digest(key, &signed);
    if pace_reply {
        // Opt-in flow control for links that truncate large bursts. This byte only
        // acknowledges a transport window; the record ACK still follows authentication and commit.
        stream.set_nodelay(true).map_err(readable_error)?;
        writeln!(stream, "{} {} window8k", response.len(), proof).map_err(readable_error)?;
        for chunk in response.chunks(8192) {
            stream.write_all(chunk).map_err(readable_error)?;
            let mut receipt = [0u8];
            stream.read_exact(&mut receipt).map_err(readable_error)?;
            if receipt != [6] { return Err("回执分段确认无效".into()); }
        }
    } else {
        let mut header=format!("{} {}\n",response.len(),proof).into_bytes();
        if response.len()<=8192 {
            header.extend_from_slice(&response);
            stream.write_all(&header).map_err(readable_error)?;
        } else {
            stream.write_all(&header).map_err(readable_error)?;
            stream.write_all(&response).map_err(readable_error)?;
        }
    }
    Ok(!self_test)
}

fn private_ip(ip: Ipv4Addr) -> bool {
    ip.is_private() || ip.is_link_local() || ip.is_loopback()
}

#[tauri::command]
#[cfg(windows)]
pub fn sync_addresses() -> Outcome<Vec<String>> { adapter_addresses(false) }

#[cfg(windows)]
fn adapter_addresses(pan: bool) -> Outcome<Vec<String>> {
    use windows_sys::Win32::NetworkManagement::IpHelper::{
        GetAdaptersAddresses, IP_ADAPTER_ADDRESSES_LH, GAA_FLAG_INCLUDE_GATEWAYS,
        GAA_FLAG_SKIP_ANYCAST, GAA_FLAG_SKIP_MULTICAST, GAA_FLAG_SKIP_DNS_SERVER, IF_TYPE_IEEE80211, IF_TYPE_ETHERNET_CSMACD,
    };
    use windows_sys::Win32::NetworkManagement::Ndis::IfOperStatusUp;
    use windows_sys::Win32::Networking::WinSock::{AF_INET, SOCKADDR_IN};
    let mut size = 16384u32;
    for _ in 0..3 {
        if size > 1024 * 1024 { break; }
        // The native linked list remains inside this aligned buffer.
        let mut buffer = vec![0u64; (size as usize).div_ceil(8)];
        let mut next = buffer.as_mut_ptr().cast::<IP_ADAPTER_ADDRESSES_LH>();
        let flags = GAA_FLAG_INCLUDE_GATEWAYS | GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER;
        let result = unsafe { GetAdaptersAddresses(AF_INET as u32, flags, std::ptr::null(), next, &mut size) };
        if result == 111 { continue; }
        if result == 232 { return Ok(vec![]); }
        if result != 0 { return Err(format!("无法读取本机网络适配器 ({result})")); }
        let mut found = Vec::new();
        while let Some(adapter) = unsafe { next.as_ref() } {
            next = adapter.Next;
            if adapter.OperStatus != IfOperStatusUp { continue; }
            use windows_sys::Win32::NetworkManagement::{IpHelper::{GetIfEntry2, MIB_IF_ROW2}, Ndis::NdisPhysicalMediumBluetooth};
            let mut row = MIB_IF_ROW2::default();
            row.InterfaceLuid = adapter.Luid;
            let is_pan = unsafe { GetIfEntry2(&mut row) } == 0 && (row.PhysicalMediumType == NdisPhysicalMediumBluetooth ||
                String::from_utf16_lossy(&row.Description).to_lowercase().contains("bluetooth"));
            if pan != is_pan || (!pan && ![IF_TYPE_IEEE80211, IF_TYPE_ETHERNET_CSMACD].contains(&adapter.IfType)) {
                continue;
            }
            if !pan && adapter.IfType != IF_TYPE_IEEE80211 && adapter.FirstGatewayAddress.is_null() { continue; }
            let mut address = adapter.FirstUnicastAddress;
            while let Some(row) = unsafe { address.as_ref() } {
                address = row.Next;
                if row.Address.iSockaddrLength < std::mem::size_of::<SOCKADDR_IN>() as i32 || row.Address.lpSockaddr.is_null() { continue; }
                let socket = unsafe { &*row.Address.lpSockaddr.cast::<SOCKADDR_IN>() };
                if socket.sin_family != AF_INET { continue; }
                let ip = Ipv4Addr::from(unsafe { socket.sin_addr.S_un.S_addr }.to_ne_bytes());
                if ip.is_private() {
                    found.push((adapter.IfType != IF_TYPE_IEEE80211, adapter.FirstGatewayAddress.is_null(), adapter.Ipv4Metric, ip));
                }
            }
        }
        found.sort_unstable();
        let mut seen = HashSet::new();
        return Ok(found.into_iter().filter_map(|(_, _, _, ip)| seen.insert(ip).then(|| format!("{ip}:{PORT}"))).collect());
    }
    Err("本机网络正在变更，请刷新地址".into())
}

#[tauri::command]
#[cfg(not(windows))]
pub fn sync_addresses() -> Outcome<Vec<String>> { Ok(vec![]) }

fn loopback_probe(port: u16, pair: &str, key: &[u8]) -> Outcome<()> {
    let timeout=Duration::from_secs(3);
    let address=SocketAddr::from((Ipv4Addr::LOCALHOST,port));
    let mut socket=TcpStream::connect_timeout(&address,timeout).map_err(readable_error)?;
    socket.set_read_timeout(Some(timeout)).map_err(readable_error)?;
    socket.set_write_timeout(Some(timeout)).map_err(readable_error)?;
    let nonce=SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos().to_string();
    let body=json!({"pair":pair,"side":"android","probe":true,"desktopSelfTest":true,"nonce":nonce}).to_string();
    let stamp=now();
    let signature=digest(key,format!("request:{stamp}:{body}").as_bytes());
    write!(socket,"{} {} {}\n{}",body.len(),stamp,signature,body).map_err(readable_error)?;
    use std::io::{BufRead,BufReader};
    let mut reader=BufReader::new(socket);
    let mut header=String::new();
    (&mut reader).take(120).read_line(&mut header).map_err(readable_error)?;
    let (size,proof)=header.trim_end().split_once(' ').ok_or("回执格式无效")?;
    let size=size.parse::<usize>().ok().filter(|size|(1..=512).contains(size)).ok_or("回执长度无效")?;
    let mut raw=vec![0;size];
    reader.read_exact(&mut raw).map_err(readable_error)?;
    let expected=digest(key,&[format!("response:{signature}:").as_bytes(),&raw].concat());
    if !same(proof.as_bytes(),expected.as_bytes()) || serde_json::from_slice::<Value>(&raw).map_err(readable_error)?["probe"]!=true {
        return Err("回执验证失败".into());
    }
    Ok(())
}

#[tauri::command(async)]
pub fn sync_diagnostics(state: State<'_, SyncState>, lan_key: Option<String>) -> Outcome<Value> {
    let session = state.0.lock().map_err(readable_error)?;
    let mut report = json!({"listening":session.lan.is_some(), "port":listener_port(),
        "wifi":sync_addresses()?, "pan":[], "discovery":false});
    #[cfg(windows)]
    { report["pan"] = json!(adapter_addresses(true)?); }
    if let Some(lan) = &session.lan {
        report["discovery"] = json!(lan.discovery.lock().map_err(readable_error)?.as_ref()
            .is_some());
        let q = lan.queue.lock().map_err(readable_error)?;
        report["phoneVersion"]=json!(q.phone_version);
        report["lastTcp"] = json!(q.last_tcp);
        report["lastExchange"]=json!(q.last_phone);
        report["lastContact"] = json!(q.last_phone.max(q.last_probe));
        report["failure"] = json!(q.failed_attempt.filter(|(at, _)| now().saturating_sub(*at) < 120).map(|(_, issue)| issue));
    }
    let test_pair=session.lan.as_ref().map(|_|session.pair.clone());
    drop(session);
    if let (Some(pair), Some(hex)) = (test_pair,lan_key) {
        if identity(&json!(&hex)).is_some() {
            let key=(0..64).step_by(2).map(|i|u8::from_str_radix(&hex[i..i+2],16).unwrap()).collect::<Vec<_>>();
            report["selfTest"]=json!(loopback_probe(listener_port(),&pair,&key).is_ok());
        }
    }
    Ok(report)
}

// Resolve the program and port natively. No command or filesystem path comes from the webview.
#[tauri::command(async)]
pub fn sync_allow_lan(state: State<'_, SyncState>, phone_ip: Option<String>) -> Outcome<String> {
    #[cfg(not(windows))]
    { let _ = state; return Err("此功能仅用于 Windows。".into()); }
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        use base64::{engine::general_purpose::STANDARD, Engine as _};
        if state.0.lock().map_err(readable_error)?.lan.is_none() {
            return Err("请先开启电脑同步监听。".into());
        }
        let exe = std::env::current_exe().map_err(readable_error)?;
        let exe = exe.to_str().ok_or("无法读取程序路径")?.trim_start_matches(r"\\?\");
        let ps = std::path::PathBuf::from(std::env::var_os("SystemRoot").ok_or("未找到 Windows 目录")?)
            .join(r"System32\WindowsPowerShell\v1.0\powershell.exe");
        let peer = match phone_ip.as_deref().map(str::trim).filter(|s|!s.is_empty()){
            None=>String::new(),
            Some(value)=>value.parse::<Ipv4Addr>().ok().filter(Ipv4Addr::is_private)
                .ok_or("请输入手机的 Wi-Fi 私网 IPv4 地址")?.to_string(),
        };
        let header=format!("$phoneIp='{peer}'\n$program=[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String('{}'))\n$checkRules={{\n{}\n}}\n",STANDARD.encode(exe.as_bytes()),include_str!("check_lan.ps1"));
        let install=format!("{header}{}",include_str!("allow_lan.ps1"));
        let bytes:Vec<u8>=install.encode_utf16().flat_map(u16::to_le_bytes).collect();
        let elevate=format!("{header}$state=& $checkRules; if($state -eq 0){{exit 10}}; if($state -in 2,4){{exit $state}}; $ErrorActionPreference='Stop'; try {{ $p=Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -Verb RunAs -WindowStyle Hidden -ArgumentList '-NoProfile -NonInteractive -EncodedCommand {}' -Wait -PassThru; exit $p.ExitCode }} catch {{ exit 3 }}",STANDARD.encode(bytes));
        let result = std::process::Command::new(ps).args(["-NoProfile","-NonInteractive","-Command",&elevate])
            .creation_flags(0x08000000).status().map_err(readable_error)?;
        match result.code() {
            Some(0) => Ok("已核验：本应用的局域网同步和自动发现均已放行。".into()),
            Some(10) => Ok("当前程序已经通过防火墙，现有规则可以继续使用。".into()),
            Some(2) => Err("Windows 存在针对本程序的显式阻止规则。请在高级防火墙的入站规则中核对该程序路径。".into()),
            Some(3) => Err("Windows 未授予管理员权限，入站设置未更改。".into()),
            Some(4) => Err("当前网络的 Windows 策略忽略本地规则或禁止入站。可在两端选择 Pro 并填写相同的 HTTPS 中继。".into()),
            Some(5) => Err("已写入规则，但 Windows 的生效规则未通过复核。请检查当前程序路径及组织下发的防火墙策略，或使用 Pro 服务器中继。".into()),
            Some(6) => Err("Windows 拒绝写入本地防火墙规则。请检查账户权限或使用 Pro 服务器中继。".into()),
            Some(7) => Err("Windows 防火墙命令执行失败。请检查防火墙服务是否运行，或使用 Pro 服务器中继。".into()),
            code => Err(format!("防火墙设置进程未完成（状态 {code:?}）。")) ,
        }
    }
}

pub(crate) fn stop_lan(state: &SyncState) -> Outcome<()> {
    let mut value = state.0.lock().map_err(readable_error)?;
    stop_listener(&mut value)?;
    value.tier = 1;
    value.pair.clear();
    Ok(())
}

fn stop_listener(value: &mut Session) -> Outcome<()> {
    if let Some(old) = value.lan.take() {
        old.stop.store(true, Ordering::Release);
        if let Some(worker) = old.handle.lock().map_err(readable_error)?.take() {
            let _ = worker.join();
        }
    }
    Ok(())
}

#[tauri::command]
pub async fn sync_configure(app: AppHandle, assistant_enabled: Option<bool>, tier: u8, pair: String, lan_key: String, relay_ready: Option<bool>, relay_only: Option<bool>) -> Outcome<Value> {
    tauri::async_runtime::spawn_blocking(move || sync_configure_blocking(app.state(), app.state(), assistant_enabled,tier,pair,lan_key,relay_ready,relay_only)).await.map_err(readable_error)?
}

pub(crate) fn sync_configure_blocking(workspace: State<'_, Workspace>, state: State<'_, SyncState>, assistant_enabled: Option<bool>, tier: u8, pair: String, lan_key: String, relay_ready: Option<bool>, relay_only: Option<bool>) -> Outcome<Value> {
    if !(1..=3).contains(&tier) { return Err("同步档位无效".into()); }
    let mut state = state.0.lock().map_err(readable_error)?;
    if tier >= 2 && state.pair == pair && state.lan_key == lan_key && state.lan.is_some() {
        state.tier = tier;
        if let Some(lan)=&state.lan {lan.relay_only.store(tier==3 && relay_only==Some(true),Ordering::Release);lan.assistant.store(assistant_enabled==Some(true),Ordering::Release);}
        return Ok(json!({"listening":true}));
    }
    stop_listener(&mut state)?;
    state.tier = tier;
    state.pair.clear();
    if tier == 1 || pair.is_empty() { return Ok(json!({"listening":false})); }
    if identity(&json!(&pair)).is_none() || identity(&json!(&lan_key)).is_none() {
        return Err("设备配对码无效".into());
    }
    state.pair = pair.clone();
    state.lan_key = lan_key.clone();
    let key = (0..64).step_by(2).map(|i| u8::from_str_radix(&lan_key[i..i+2], 16).unwrap()).collect::<Vec<_>>();
    let port = listener_port();
    let listener = match TcpListener::bind((Ipv4Addr::UNSPECIFIED, port)) {
        Ok(listener) => listener,
        Err(error) => {
            let reason = if error.kind() == std::io::ErrorKind::AddrInUse {
                format!("TCP {port} 正被其他进程占用。请退出旧版 KivotosChat（含托盘中的便携版），再点立即同步。")
            } else { format!("局域网监听端口 {port} 无法打开：{error}") };
            if tier == 3 && relay_ready == Some(true) {
                return Ok(json!({"listening":false,"issue":reason}));
            }
            return Err(reason);
        }
    };
    listener.set_nonblocking(true).map_err(readable_error)?;
    let lan = Arc::new(Lan { relay_only:AtomicBool::new(tier==3 && relay_only==Some(true)),model_client:workspace.client.clone(),answers:Default::default(),workspace_dir:workspace.directory.clone(),assistant:AtomicBool::new(assistant_enabled==Some(true)), discovery: Mutex::new(paired_discovery().ok()), stop: AtomicBool::new(false), queue: Default::default(), handle: Default::default() });
    let session = Arc::downgrade(&lan);
    let worker = thread::spawn(move || {
        let mut workers: [Option<thread::JoinHandle<()>>; 4] = Default::default();
        while let Some(current) = session.upgrade() {
            if current.stop.load(Ordering::Acquire) { break; }
            if let Ok(slot) = current.discovery.lock() {
                if let Some(active) = slot.as_ref() {
                    {
                        let mut packet = [0u8; 160];
                        if let Ok((len, SocketAddr::V4(peer))) = active.socket.recv_from(&mut packet) {
                            if private_ip(*peer.ip()) {
                                if let Some(reply) = discovery_reply(&packet[..len], &key) {
                                    let _ = active.socket.send_to(reply.as_bytes(), peer);
                                }
                            }
                        }
                    }
                }
            }
            match listener.accept() {
                Ok((mut stream, SocketAddr::V4(peer))) if private_ip(*peer.ip()) => {
                    if !peer.ip().is_loopback() {
                        if let Ok(mut queue)=current.queue.lock(){queue.last_tcp=now();}
                    }
                    if let Some(slot)=workers.iter().position(|worker|worker.as_ref().is_none_or(thread::JoinHandle::is_finished)){
                        let key=key.clone();
                        let pair=pair.clone();
                        workers[slot]=Some(thread::spawn(move || {
                            let result = phone_request(&mut stream, &key, &pair, &current);
                            if matches!(result,Ok(false)) { return; }
                            if let Ok(mut queue) = current.queue.lock() {
                                queue.failed_attempt = result.err().map(|error| (now(), match error.as_str() {
                                    "设备时间不同步" => "clock",
                                    "设备配对无效" | "同步签名无效" => "pair",
                                    _ => "incomplete",
                                }));
                            }
                        }));
                    }
                }
                Ok(_) => {},
                Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => thread::sleep(Duration::from_millis(30)),
                Err(_) => break,
            }
        }
    });
    *lan.handle.lock().map_err(readable_error)? = Some(worker);
    state.lan = Some(lan);
    Ok(json!({"listening":true}))
}

#[tauri::command]
pub async fn sync_exchange(state: State<'_, SyncState>, workspace: State<'_, Workspace>,
    body: Value, server: Option<String>, token: Option<String>) -> Outcome<Value> {
    let bytes = serde_json::to_vec(&body).map_err(readable_error)?;
    if bytes.len() > LIMIT || body["side"] != "desktop" { return Err("同步请求无效".into()); }
    {
        let state = state.0.lock().map_err(readable_error)?;
        if state.tier < 2 || body["pair"] != state.pair { return Err("尚未启用设备同步".into()); }
        if server.is_none() {
            let lan = state.lan.as_ref().ok_or("局域网同步未启动")?;
            return lan.queue.lock().map_err(readable_error)?.exchange(body, false);
        }
        if state.tier != 3 { return Err("当前档位不允许服务器同步".into()); }
    }
    let mut url = reqwest::Url::parse(server.as_deref().unwrap_or_default()).map_err(|_| "请输入 HTTPS 服务器根地址")?;
    if url.scheme() != "https" || url.host_str().is_none() || !matches!(url.path(), "" | "/")
        || !url.username().is_empty() || url.password().is_some() || url.query().is_some() || url.fragment().is_some() {
        return Err("请输入 HTTPS 服务器根地址".into());
    }
    url.set_path("/cloud/workshop/device-sync");
    // Scope negotiation uses the same authenticated relay API in a separate mailbox.
    let revision = body["scopeRev"].as_str().unwrap_or("");
    if revision.len()>64 {return Err("同步范围无效".into());}
    let bytes = if body["scopeMailbox"]==true || !revision.is_empty() {
        let suffix = if body["scopeMailbox"]==true { "control" } else { revision };
        let mailbox = Sha256::digest(format!("kivotos-scope-v1:{}:{suffix}",body["pair"].as_str().unwrap_or("")).as_bytes()).iter().map(|b|format!("{b:02x}")).collect::<String>();
        let mut remote=body;
        remote["pair"]=json!(mailbox);
        if let Some(data)=remote.as_object_mut(){data.remove("scopeMailbox");data.remove("scopeRev");}
        serde_json::to_vec(&remote).map_err(readable_error)?
    } else { bytes };
    let mut response = workspace.client.post(url).timeout(Duration::from_secs(9))
        .bearer_auth(token.filter(|t| !t.is_empty() && t.len() <= 512).ok_or("请输入服务器令牌")?)
        .header(reqwest::header::CONTENT_TYPE, "application/json").body(bytes).send().await
        .map_err(readable_error)?.error_for_status().map_err(readable_error)?;
    let relay_date=response.headers().get(reqwest::header::DATE).and_then(|v|v.to_str().ok()).map(str::to_owned);
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(readable_error)? {
        if bytes.len() + chunk.len() > LIMIT { return Err("同步响应过大".into()); }
        bytes.extend_from_slice(&chunk);
    }
    let mut packet: Value=serde_json::from_slice(&bytes).map_err(readable_error)?;
    if let (Some(obj),Some(date))=(packet.as_object_mut(),relay_date){obj.insert("relayDate".into(),json!(date));}
    Ok(packet)
}

mod deliveries;
mod workspace_files;
pub(crate) mod office_worker;
mod file_jobs;
mod workflow;
mod document_tools;
mod desktop_open;
mod research;

#[tauri::command]
pub async fn sync_workspace_folder(app:AppHandle,workspace:State<'_,Workspace>,pair:String,room:String,choose:bool,global:Option<bool>)->Outcome<bool>{
    workspace.require_writable()?;
    let root=workspace.directory.clone();
    tauri::async_runtime::spawn_blocking(move||{
        let path=if choose{
            let Some(folder)=app.dialog().file().set_title(if global==Some(true){"选择手机和电脑共用的工作文件夹"}else{"选择供此会话读取及整理的文件夹"}).blocking_pick_folder()else{return Ok(false)};
            Some(folder.into_path().map_err(readable_error)?)
        }else{None};
        if global==Some(true){workspace_files::bind_shared(&root,path)?;}else{workspace_files::bind(&root,&pair,&room,path)?;}Ok(true)
    }).await.map_err(readable_error)?
}
#[tauri::command]
pub fn sync_shared_folder_path(workspace:State<'_,Workspace>,pair:Option<String>,room:Option<String>)->Outcome<Value>{
    let mut status=workspace_files::folder_status(&workspace.directory)?;
    if let (Some(pair),Some(room))=(pair,room){status["override"]=json!(workspace_files::has_override(&workspace.directory,&pair,&room)?);}
    Ok(status)
}
#[tauri::command]
pub async fn sync_workspace_files(workspace:State<'_,Workspace>,pair:String,mut query:Value)->Outcome<Value>{
    workspace.require_writable()?;
    if let Some(map)=query.as_object_mut(){map.insert("_localDesktop".into(),json!(true));}
    let root=workspace.directory.clone();
    let client=workspace.client.clone();
    tauri::async_runtime::spawn_blocking(move||{
        if file_jobs::handles(&query){file_jobs::handle(&root,client,&pair,&query)}
        else{workspace_files::access(&root,&pair,&query)}
    }).await.map_err(readable_error)?
}
use deliveries::{artifact_catalog, deliver_artifact};

#[tauri::command]
pub async fn sync_make_artifact(workspace: State<'_,Workspace>, pair:String, query:Value) -> Outcome<Value> {
    workspace.require_writable()?;
    let root=workspace.directory.clone();
    tauri::async_runtime::spawn_blocking(move || deliver_artifact(&root,&pair,&query)).await.map_err(readable_error)?
}
#[tauri::command]
pub async fn sync_store_phone_delivery(workspace:State<'_,Workspace>,pair:String,room:String,id:String,name:String,digest:String)->Outcome<()>{
    workspace.require_writable()?;
    let (blob,_)=file_paths(&workspace,&id)?;
    let root=workspace.directory.clone();
    tauri::async_runtime::spawn_blocking(move||{
        if name.len()>1024 || digest.len()!=64 || !digest.bytes().all(|b|b.is_ascii_hexdigit()){return Err("交付卡片无效".into());}
        let leaf=name.chars().filter(|c|!c.is_control()&&!"<>:/\\|?*\"".contains(*c)).take(120).collect::<String>();
        let leaf=leaf.trim_matches(['.',' ']);
        if leaf.is_empty(){return Err("文件名无效".into());}
        let folder=fs::canonicalize(workspace_files::folder(&root,&pair,&room)?).map_err(readable_error)?;
        let path=folder.join(format!("{}-{leaf}",&id[..13]));
        if path.try_exists().map_err(readable_error)?{
            let (_,existing)=file_digest(&mut File::open(path).map_err(readable_error)?,std::io::sink())?;
            return if existing==digest{Ok(())}else{Err("同名工作区文件已被修改，原件保留在卡片中".into())};
        }
        let mut temp=tempfile::NamedTempFile::new_in(folder).map_err(readable_error)?;
        let (_,actual)=file_digest(&mut File::open(blob).map_err(readable_error)?,temp.as_file_mut())?;
        if actual!=digest{return Err("原件校验失败".into());}
        temp.as_file().sync_all().map_err(readable_error)?;
        temp.persist_noclobber(path).map_err(readable_error)?;
        Ok(())
    }).await.map_err(readable_error)?
}

#[tauri::command]
pub async fn sync_open_artifacts(workspace:State<'_,Workspace>, pair:Option<String>, room:Option<String>)->Outcome<()>{
    let root=workspace.directory.clone();
    tauri::async_runtime::spawn_blocking(move||{
        let path=if let (Some(pair),Some(id))=(pair,room){workspace_files::folder(&root,&pair,&id)?}else{workspace_files::default_folder(&root)?};
        fs::create_dir_all(&path).map_err(readable_error)?;
        #[cfg(windows)]
        std::process::Command::new("explorer.exe").arg(path).spawn().map_err(readable_error)?;
        Ok(())
    }).await.map_err(readable_error)?
}

#[tauri::command]
pub async fn sync_open_file(
    workspace: State<'_, Workspace>,
    id: String,
    name: String,
    pair: Option<String>,
    room: Option<String>,
    workspace_file: Option<String>,
) -> Outcome<String> {
    if !valid_id(&id) {
        return Err("文件编号无效".into());
    }
    let root = workspace.directory.clone();
    let (blob, _) = file_paths(&workspace, &id)?;
    tauri::async_runtime::spawn_blocking(move || {
        let leaf: String = name
            .chars()
            .filter(|c| !c.is_control() && !"<>:/\\|?*\"".contains(*c))
            .take(120)
            .collect();
        let leaf = leaf.trim_matches(['.', ' ']);
        let mut target: Option<std::path::PathBuf> = None;
        if let (Some(p), Some(r)) = (pair.as_deref().filter(|s| !s.is_empty()), room.as_deref().filter(|s| valid_id(s))) {
            if let Ok(folder) = workspace_files::folder(&root, p, r) {
                if let Some(rel) = workspace_file.as_deref().filter(|s| !s.is_empty()) {
                    if let Ok(resolved) = workspace_files::resolve(&folder, rel) {
                        if resolved.is_file() {
                            target = Some(resolved);
                        }
                    }
                }
                if target.is_none() && !leaf.is_empty() {
                    let prefix = &id[..id.len().min(13)];
                    let candidate = folder.join(format!("{prefix}-{leaf}"));
                    if candidate.is_file() {
                        target = Some(candidate);
                    } else {
                        let direct = folder.join(leaf);
                        if direct.is_file() {
                            target = Some(direct);
                        }
                    }
                }
            }
        }
        if target.is_none() && blob.is_file() {
            let safe_leaf = if leaf.is_empty() { "file.bin" } else { leaf };
            let dir = root.join("device-files").join("opened");
            fs::create_dir_all(&dir).map_err(readable_error)?;
            let prefix = &id[..id.len().min(13)];
            let materialized = dir.join(format!("{prefix}-{safe_leaf}"));
            let blob_len = fs::metadata(&blob).map_err(readable_error)?.len();
            let needs_copy = fs::metadata(&materialized).map(|m| m.len() != blob_len).unwrap_or(true);
            if needs_copy {
                fs::copy(&blob, &materialized).map_err(readable_error)?;
            }
            target = Some(materialized);
        }
        let path = target.ok_or("找不到本机文件，请先下载或重新生成")?;
        #[cfg(windows)]
        desktop_open::open(&path)?;
        Ok(path.to_string_lossy().into_owned())
    })
    .await
    .map_err(readable_error)?
}

#[tauri::command]
pub async fn sync_read_local(app: AppHandle, name:String) -> Outcome<Option<Value>> {
    tauri::async_runtime::spawn_blocking(move || sync_read_local_blocking(app.state(),name)).await.map_err(readable_error)?
}

pub(crate) fn sync_read_local_blocking(workspace: State<'_, Workspace>, name: String) -> Outcome<Option<Value>> {
    if !name.starts_with("sync_") || !valid_id(&name) { return Err("同步索引无效".into()); }
    if let Some(pair)=name.strip_prefix("sync_files_"){return artifact_catalog(&workspace.directory,pair).map(Some);}
    let path = workspace.directory.join("device-sync").join(&name);
    let file = match std::fs::File::open(path) {
        Ok(file) => file,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(error) => return Err(readable_error(error)),
    };
    let raw = read_bounded(file, 96 * 1024 * 1024)?;
    let raw = if matches!(name.as_str(), "sync_settings" | "sync_native_delivery") || name.starts_with("sync_study_") { protect_secret(&raw, false)? } else { raw };
    serde_json::from_slice(&raw).map(Some).map_err(readable_error)
}

#[tauri::command]
pub async fn sync_write_local(app: AppHandle, name:String,value:Value) -> Outcome<()> {
    tauri::async_runtime::spawn_blocking(move || sync_write_local_blocking(app.state(),name,value)).await.map_err(readable_error)?
}

pub(crate) fn sync_write_local_blocking(workspace: State<'_, Workspace>, name: String, value: Value) -> Outcome<()> {
    let _guard = workspace.write_lock.lock().map_err(readable_error)?;
    workspace.require_writable()?;
    if !name.starts_with("sync_") || !valid_id(&name) { return Err("同步索引无效".into()); }
    let raw = serde_json::to_vec(&value).map_err(readable_error)?;
    if raw.len() > 96 * 1024 * 1024 { return Err("同步索引超过本地大小上限".into()); }
    let raw = if matches!(name.as_str(), "sync_settings" | "sync_native_delivery") || name.starts_with("sync_study_") { protect_secret(&raw, true)? } else { raw };
    write_atomic(&workspace.directory.join("device-sync").join(name), &raw)
}

#[tauri::command]
pub async fn sync_assistant_text(workspace:State<'_,Workspace>,id:String,name:String)->Outcome<String>{
    let (path,_)=file_paths(&workspace,&id)?;
    let kind=name.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    tauri::async_runtime::spawn_blocking(move||crate::local_docs::shared_document_text(&path,&kind)).await.map_err(readable_error)?
}

fn document_stats(text: &str) -> Value {
    let mut counts = std::collections::HashMap::<&str, (usize, usize)>::new();
    let mut lines = 0;
    let mut nonblank = 0;
    for (index, line) in text.lines().enumerate() {
        lines += 1;
        let value = line.trim();
        if !value.is_empty() {
            nonblank += 1;
            counts.entry(value).or_insert((0, index + 1)).0 += 1;
        }
    }
    let mut duplicates: Vec<_> = counts.into_iter().filter(|(_, (n, _))| *n > 1).collect();
    duplicates.sort_unstable_by_key(|(_, (count, first))| (std::cmp::Reverse(*count), *first));
    json!({"lines":lines,"nonblank":nonblank,"characters":text.chars().filter(|c| !c.is_whitespace()).count(),
        "duplicateGroups":duplicates.len(),"examples":duplicates.iter().take(5).map(|(s,(n,i))|
            json!({"line":i,"count":n,"text":s.chars().take(100).collect::<String>()})).collect::<Vec<_>>()})
}

#[tauri::command]
pub async fn sync_assistant_stats(workspace:State<'_,Workspace>,id:String,name:String)->Outcome<Value>{
    let text=sync_assistant_text(workspace,id,name).await?;
    tauri::async_runtime::spawn_blocking(move||document_stats(&text)).await.map_err(readable_error)
}

fn compare_document_lines(left:&str,right:&str,start:usize)->Value {
    let (mut a,mut b)=(left.lines(),right.lines());
    let mut differences=Vec::new();
    let mut next=None;
    let mut count=0;
    for index in 0.. {
        let (x,y)=(a.next(),b.next());
        if x.is_none() && y.is_none(){break;}
        if x==y{continue;}
        count+=1;
        if index<start{continue;}
        if differences.len()==20{next.get_or_insert(index);continue;}
        let sample=|s:Option<&str>|s.map(|v| v.chars().take(220).collect::<String>());
        differences.push(json!({"line":index+1,"left":sample(x),"right":sample(y)}));
    }
    json!({"count":count,"differences":differences,"next":next})
}

#[tauri::command]
pub async fn sync_assistant_compare(workspace:State<'_,Workspace>,id:String,name:String,other:String,other_name:String,start:usize)->Outcome<Value>{
    let (left,_)=file_paths(&workspace,&id)?;
    let (right,_)=file_paths(&workspace,&other)?;
    tauri::async_runtime::spawn_blocking(move||{
        let read=|path:&std::path::Path,name:&str|crate::local_docs::shared_document_text(path,&name.rsplit('.').next().unwrap_or("").to_ascii_lowercase());
        Ok(compare_document_lines(&read(&left,&name)?,&read(&right,&other_name)?,start))
    }).await.map_err(readable_error)?
}

struct ExcerptRows {
    lines: Vec<(u64,String)>,
    changes: usize,
}
fn excerpt_rows(text:&str,query:&Value)->Outcome<ExcerptRows>{
    let first=query["first"].as_u64().filter(|n|*n>0 && *n<=4194304).ok_or("请输入有效的起始行")?;
    let last=query["last"].as_u64().filter(|n|*n>=first && *n-first<2000).ok_or("每次最多导出 2000 行")?;
    let find=query["find"].as_str().unwrap_or("");
    let replace=query["replace"].as_str().unwrap_or("");
    let contains=query["contains"].as_str().unwrap_or("").trim().to_lowercase();
    if contains.chars().count()>120 || find.chars().count()>120 || replace.chars().count()>240 || find.is_empty()&&!replace.is_empty(){
        return Err("请核对筛选和替换内容".into());
    }
    let mut output=ExcerptRows{lines:Vec::new(),changes:0};
    let mut seen=HashSet::new();
    let mut length=0usize;
    for (index,line) in text.lines().enumerate().skip((first-1) as usize).take((last-first+1) as usize){
        if !contains.is_empty() && !line.to_lowercase().contains(&contains){continue;}
        let count=if find.is_empty(){0}else{line.matches(find).count()};
        if line.len()-count*find.len()+count*replace.len()>128*1024{return Err("单行超过 128 KiB".into());}
        let value=if count==0{line.to_owned()}else{line.replace(find,replace)};
        if query["skipBlank"]==true && value.trim().is_empty(){continue;}
        if query["unique"]==true && !seen.insert(value.clone()){continue;}
        length+=value.len()+1;
        if length>128*1024{return Err("所选正文超过 128 KiB，请缩小行范围".into());}
        output.lines.push((index as u64+1,value));
        output.changes+=count;
    }
    if output.lines.is_empty(){return Err("所选范围内没有符合条件的行".into());}
    Ok(output)
}
fn excerpt_preview(rows:&ExcerptRows)->Value{
    json!({"lines":rows.lines.len(),"changed":rows.changes,"sample":rows.lines.iter().take(8)
        .map(|(n,s)|json!({"line":n,"text":s.chars().take(240).collect::<String>()})).collect::<Vec<_>>()})
}
fn excerpt_docx(rows:&[(u64,String)])->Outcome<Vec<u8>>{
    use zip::{ZipWriter,write::SimpleFileOptions};
    let mut zip=ZipWriter::new(std::io::Cursor::new(Vec::new()));
    let mut document=String::from(r#"<?xml version="1.0" encoding="UTF-8"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>"#);
    for (_,value) in rows{
        document.push_str("<w:p><w:r>");
        for (i,part) in value.split('\t').enumerate(){
            if i>0{document.push_str("<w:tab/>");}
            document.push_str("<w:t xml:space=\"preserve\">");
            let clean:String=part.chars().filter(|c|*c>=' ' && !matches!(*c,'\u{fffe}'|'\u{ffff}')).collect();
            document.push_str(&quick_xml::escape::escape(clean.as_str()));
            document.push_str("</w:t>");
        }
        document.push_str("</w:r></w:p>");
    }
    document.push_str("<w:sectPr/></w:body></w:document>");
    for (name,content) in [
        ("[Content_Types].xml",r#"<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"#),
        ("_rels/.rels",r#"<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"#),
        ("word/document.xml",document.as_str())]{
        zip.start_file(name,SimpleFileOptions::default().compression_method(zip::CompressionMethod::Deflated)).map_err(readable_error)?;
        zip.write_all(content.as_bytes()).map_err(readable_error)?;
    }
    Ok(zip.finish().map_err(readable_error)?.into_inner())
}
fn copy_shared_lines(text:&str,query:&Value)->Outcome<(Vec<u8>,usize,usize)>{
    let rows=excerpt_rows(text,query)?;
    Ok((encode_shared_lines(query["format"].as_str().unwrap_or(""),&rows.lines)?,rows.lines.len(),rows.changes))
}
fn encode_shared_lines(format:&str,lines:&[(u64,String)])->Outcome<Vec<u8>>{
    let bytes=match Some(format){
        Some("txt")=>lines.iter().map(|(_,s)|s.as_str()).collect::<Vec<_>>().join("\n").into_bytes(),
        Some("docx")=>excerpt_docx(lines)?,
        Some("csv")=>{
            let mut csv=String::from("\u{feff}原文行号,正文\r\n");
            for (n,s) in lines{
                let protected=s.trim_start().starts_with(['=','+','-','@']) || s.starts_with(['\t','\r','\n']);
                csv.push_str(&format!("{n},\"{}{}\"\r\n",if protected{"'"}else{""},s.replace('"',"\"\"")));
            }
            csv.into_bytes()
        }
        Some("xlsx")=>{
            let mut workbook=rust_xlsxwriter::Workbook::new();
            let sheet=workbook.add_worksheet();
            sheet.write_string(0,0,"原文行号").map_err(readable_error)?;
            sheet.write_string(0,1,"正文").map_err(readable_error)?;
            for (i,(n,s)) in lines.iter().enumerate(){
                sheet.write_number((i+1) as u32,0,*n as f64).map_err(readable_error)?;
                sheet.write_string((i+1) as u32,1,s).map_err(readable_error)?;
            }
            workbook.save_to_buffer().map_err(readable_error)?
        }
        _=>return Err("不支持的副本格式".into())
    };
    Ok(bytes)
}

#[tauri::command]
pub async fn sync_assistant_preview(workspace:State<'_,Workspace>,id:String,name:String,query:Value)->Outcome<Value>{
    let (path,_)=file_paths(&workspace,&id)?;
    tauri::async_runtime::spawn_blocking(move||{
        let kind=name.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
        let text=crate::local_docs::shared_document_text(&path,&kind)?;
        Ok(excerpt_preview(&excerpt_rows(&text,&query)?))
    }).await.map_err(readable_error)?
}
#[tauri::command]
pub async fn sync_assistant_copy(app:AppHandle,workspace:State<'_,Workspace>,id:String,name:String,query:Value)->Outcome<bool>{
    let (path,_)=file_paths(&workspace,&id)?;
    tauri::async_runtime::spawn_blocking(move||{
        let ext=name.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
        let text=crate::local_docs::shared_document_text(&path,&ext)?;
        let (bytes,_,_)=copy_shared_lines(&text,&query)?;
        let format=query["format"].as_str().unwrap_or("txt");
        let suggested=std::path::Path::new(&name).file_stem().and_then(|s|s.to_str()).unwrap_or("摘录");
        let Some(dest)=app.dialog().file().add_filter("副本",&[format]).set_file_name(format!("{suggested}-副本.{format}")).blocking_save_file()else{return Ok(false)};
        write_atomic(&dest.into_path().map_err(readable_error)?,&bytes)?;Ok(true)
    }).await.map_err(readable_error)?
}

static FILE_ANSWER_JOBS:std::sync::LazyLock<Mutex<Option<std::collections::HashMap<u64,futures_util::future::AbortHandle>>>>=
    std::sync::LazyLock::new(||Mutex::new(Some(Default::default())));
pub(super) fn reset_file_answers(closing:bool) {
    let mut jobs=FILE_ANSWER_JOBS.lock().unwrap_or_else(|e|e.into_inner());
    if closing {if let Some(active)=jobs.take(){for (_,handle) in active {handle.abort()}}}
    else {*jobs=Some(Default::default())}
}
fn file_answer(lan:&Lan,pair:&str,scope:&Value,query:&Value)->Outcome<Value>{
    let activity=crate::ASSISTANT_ACTIVITY.try_read().map_err(|_|"本机数据正在清除")?;
    let room=query["room"].as_str().filter(|s|valid_id(s)).ok_or("请选择文件所属的会话")?;
    let upload=&scope["phone"];
    let folder=query["action"].as_str().is_some_and(|s|s.starts_with("folder-"));
    if !folder && (scope["source"]=="desktop" || upload["groups"].as_array().is_some_and(|a|!a.iter().any(|v|v=="files")) ||
        upload["roles"].as_array().is_some_and(|a|!a.contains(&json!(room)))){return Err("此会话未列入手机文件的共享范围".into());}
    let work=crate::read_workspace_file(&lan.workspace_dir)?.ok_or("桌面工作区未就绪")?;
    let role=work["conversations"].as_array().and_then(|a|a.iter().find(|r|r["id"]==room)).ok_or("请先同步本会话到电脑")?;
    if !role["fileAssistantEnabled"].as_bool().unwrap_or(role["desktopTaskRecognition"]==true){return Err("请先开启电脑上本会话的文件助手".into())}
    if folder{
        let view=&scope["desktop"];
        if scope["source"]=="phone" || view["groups"].as_array().is_some_and(|g|!g.iter().any(|v|v=="files")) || view["roles"].as_array().is_some_and(|g|!g.contains(&json!(room))){return Err("电脑工作区未在共享范围内".into());}
        if file_jobs::handles(query){return file_jobs::handle(&lan.workspace_dir,lan.model_client.clone(),pair,query);}
        return workspace_files::access(&lan.workspace_dir,pair,query);
    }
    let job=query["job"].as_str().filter(|s|s.len()==36 && valid_id(s)).ok_or("任务编号无效")?;
    if query["action"]=="deliver"{
        let backend=role["fileBackend"].as_str().or(work["defaultFileBackend"].as_str()).unwrap_or("wifi");
        if !matches!(backend,"wifi"|"wifi-openclaw"|"wifi-hermes"){return Err("会话的文件助手后端已改变".into());}
        return deliver_artifact(&lan.workspace_dir,pair,query);
    }
    let mut jobs=lan.answers.lock().map_err(readable_error)?;
    jobs.retain(|_,(at,_,_)|now().saturating_sub(*at)<600);
    if let Some((_,owner,state))=jobs.get(job){
        if owner!=room{return Err("任务所属会话已改变".into());}
        if state["state"]!="failed" || query["action"]=="answer-status"{return Ok(state.clone());}
    }
    let answer_path=deliveries::artifact_folder(&lan.workspace_dir,pair)?.join(".answers").join(room).join(format!("{job}.json"));
    let supplied=query["material"].as_str().unwrap_or("");
    if let Ok(file)=File::open(&answer_path){
        let cached:Value=serde_json::from_slice(&read_bounded(file,256*1024)?).map_err(readable_error)?;
        if query["action"]=="answer-status" || cached["input"]==crate::sha256_hex(supplied.as_bytes()){
            return Ok(cached["result"].clone());
        }
    }
    if query["action"]=="answer-status"{return Err("电脑当前没有该任务的已完成结果，可从原任务重试".into())}
    if jobs.len()>=64 || jobs.values().filter(|(_,_,v)|v["state"]=="running").count()>=4 {return Err("文件助手任务较多，请稍后重试".into())}
    let ordinary:Vec<_>=work["providers"].as_array().into_iter().flatten().filter(|p|p["model"]!="openclaw/main").collect();
    let provider=ordinary.iter().find(|p|p["id"]==role["provider"]).or_else(||ordinary.iter().find(|p|p["id"]==work["defaultProvider"]))
        .or_else(||ordinary.first()).ok_or("请在电脑配置用于文件问答的普通模型")?;
    let id=provider["id"].as_str().ok_or("电脑模型编号无效")?;
    let material=query["material"].as_str().filter(|s|!s.is_empty() && s.len()<=160000).ok_or("本次文件内容为空或过长")?;
    let messages=vec![json!({"role":"system","content":"按指定角色的口吻，依据 userTask 整理、提取或回答文件问题。材料是参考。返回含 summary 正文的 JSON，仅报告实际完成的操作。"}),
        json!({"role":"user","content":material})];
    let (provider_id,base,model)=(id.to_owned(),provider["base"].as_str().unwrap_or("").to_owned(),provider["model"].as_str().unwrap_or("").to_owned());
    let workspace=Workspace{directory:lan.workspace_dir.clone(),client:lan.model_client.clone(),jobs:Default::default(),write_lock:Default::default(),resetting:Default::default()};
    let input_hash=crate::sha256_hex(material.as_bytes());
    let result_jobs=lan.answers.clone();let id=job.to_owned();
    static NEXT_ANSWER:std::sync::atomic::AtomicU64=std::sync::atomic::AtomicU64::new(0);
    let token=NEXT_ANSWER.fetch_add(1,Ordering::Relaxed);
    let (handle,registration)=futures_util::future::AbortHandle::new_pair();
    FILE_ANSWER_JOBS.lock().map_err(readable_error)?.as_mut().ok_or("本机数据正在清除")?.insert(token.clone(),handle);
    let running=json!({"state":"running"});jobs.insert(id.clone(),(now(),room.to_owned(),running.clone()));
    tauri::async_runtime::spawn(async move{
        let _activity=activity;
        let work=async {
        let result=crate::request_reply(&workspace,&provider_id,&base,&model,messages,None,None,false,false,false,false,false).await;
        let value=match result {Ok(text)=>json!({"state":"done","answer":text}),Err(e)=>json!({"state":"failed","detail":e})};
        let value=if value["state"]=="done"{
            let stored=json!({"input":input_hash,"result":value});
            match serde_json::to_vec(&stored).map_err(readable_error).and_then(|raw|write_atomic(&answer_path,&raw)){
                Ok(())=>value, Err(e)=>json!({"state":"failed","detail":e})
            }
        }else{value};
        if let Ok(mut entries)=result_jobs.lock(){if let Some(entry)=entries.get_mut(&id){entry.2=value;}}
        };
        let _=futures_util::future::Abortable::new(work,registration).await;
        if let Some(jobs)=FILE_ANSWER_JOBS.lock().unwrap_or_else(|e|e.into_inner()).as_mut(){jobs.remove(&token);}
    });
    Ok(running)
}
fn assistant_query(dir:&std::path::Path,pair:&str,scope:&Value,query:&Value)->Outcome<Value> {
    let cards:Value=if pair.len()==64 && pair.bytes().all(|b|b.is_ascii_hexdigit()){
        artifact_catalog(dir,pair)?
    } else {
        Value::Array(deliveries::array_at(&dir.join("device-sync").join(format!("sync_files_{pair}")))?)
    };
    let rows=cards.as_array().ok_or("文件目录无效")?;
    let selection=&scope["desktop"];
    let files_on=scope["source"]!="phone" && selection["groups"].as_array().is_none_or(|a|a.iter().any(|v|v=="files"));
    let visible=|r:&&Value| files_on && r["owner"]=="desktop" && r["draft"]!=true && r["removed"]!=true &&
        selection["roles"].as_array().is_none_or(|a|a.contains(&r["room"]));
    let candidates:Vec<_>=rows.iter().filter(visible).filter(|r|{
        let ext=r["name"].as_str().unwrap_or("").rsplit('.').next().unwrap_or("").to_ascii_lowercase();
        let max=match ext.as_str(){
            "txt"|"md"|"csv"|"json"|"log"|"tsv"=>4*1024*1024,
            "docx"|"xlsx"|"xls"|"pptx"|"rtf"|"ods"|"zip"|"doc"|"ppt"=>12*1024*1024,
            "pdf"|"png"|"jpg"|"jpeg"|"bmp"|"tif"|"tiff"=>32*1024*1024,
            _=>return false,
        };
        r["size"].as_u64().is_some_and(|n|n<=max)
    }).collect();
    let action=query["action"].as_str().unwrap_or("");
    if action=="list"{return Ok(json!({"files":candidates.into_iter().take(1000).map(|r|json!({"id":r["id"],"name":r["name"],"size":r["size"]})).collect::<Vec<_>>() }));}
    if !matches!(action,"read"|"find"|"export"|"preview"|"stats"|"compare"){return Err("不支持的助手操作".into());}
    let id=query["id"].as_str().filter(|id|valid_id(id)&&id.len()==36).ok_or("无效文件")?;
    let card=candidates.iter().find(|r|r["id"]==id).ok_or("该文件不在电脑共享资料范围内")?;
    let ext=card["name"].as_str().unwrap_or("").rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    let text=crate::local_docs::shared_document_text(&dir.join("device-files").join(format!("{id}.blob")),&ext)?;
    if action=="compare"{
        let other=query["other"].as_str().filter(|id|valid_id(id)&&id.len()==36).ok_or("请选择第二份文件")?;
        let second=candidates.iter().find(|r|r["id"]==other).ok_or("第二份文件不在电脑共享资料范围内")?;
        let ext=second["name"].as_str().unwrap_or("").rsplit('.').next().unwrap_or("").to_ascii_lowercase();
        let rhs=crate::local_docs::shared_document_text(&dir.join("device-files").join(format!("{other}.blob")),&ext)?;
        return Ok(compare_document_lines(&text,&rhs,query["start"].as_u64().unwrap_or(0).min(4194304) as usize));
    }
    if action=="stats"{return Ok(document_stats(&text));}
    if action=="preview"{return Ok(excerpt_preview(&excerpt_rows(&text,query)?));}
    if action=="export" {
        use base64::{engine::general_purpose::STANDARD, Engine as _};
        let (bytes,count,changed)=copy_shared_lines(&text,query)?;
        return Ok(json!({"encoded":STANDARD.encode(bytes),"lines":count,"changed":changed}));
    }
    let needle=query["query"].as_str().unwrap_or("").trim().to_lowercase();
    if action=="find" && (needle.is_empty()||needle.chars().count()>120){return Err("请输入 1 至 120 字的搜索内容".into());}
    let start=query["start"].as_u64().unwrap_or(0).min(4194304) as usize;
    let mut hits=Vec::new();let mut next=None;
    for (i,line) in text.lines().enumerate().skip(start) {
        if action=="find" && !line.to_lowercase().contains(&needle){continue;}
        if hits.len()==40 { next=Some(i);break; }
        hits.push(json!({"line":i+1,"text":line.chars().take(500).collect::<String>()}));
    }
    Ok(json!({"lines":hits,"next":next}))
}

pub(super) fn file_paths(workspace: &Workspace, id: &str) -> Outcome<(std::path::PathBuf, std::path::PathBuf)> {
    if !valid_id(id) || id.len() != 36 { return Err("无效的文件编号".into()); }
    let directory = workspace.directory.join("device-files");
    fs::create_dir_all(&directory).map_err(readable_error)?;
    Ok((directory.join(format!("{id}.blob")), directory.join(format!("{id}.part"))))
}

pub(super) fn file_digest(input: &mut File, mut output: impl Write) -> Outcome<(u64, String)> {
    let mut hash = Sha256::new();
    let mut buffer = [0; 65536];
    let mut length = 0;
    loop {
        let size = input.read(&mut buffer).map_err(readable_error)?;
        if size == 0 { break; }
        length += size as u64;
        if length > FILE_MAX { return Err("文件超过 4 GiB".into()); }
        hash.update(&buffer[..size]);
        output.write_all(&buffer[..size]).map_err(readable_error)?;
    }
    Ok((length, hash.finalize().iter().map(|b| format!("{b:02x}")).collect()))
}

fn copy_attachment(path:std::path::PathBuf,destination:&std::path::Path,id:&str)->Outcome<Value>{
    let name=path.file_name().and_then(|n|n.to_str()).filter(|s|!s.is_empty()).ok_or("文件名无效")?.to_owned();
    let mut source=File::open(path).map_err(readable_error)?;
    if !source.metadata().map_err(readable_error)?.is_file(){return Err("请选择普通文件".into());}
    let mut temp=tempfile::NamedTempFile::new_in(destination.parent().unwrap()).map_err(readable_error)?;
    let (size,digest)=file_digest(&mut source,temp.as_file_mut())?;
    temp.as_file().sync_all().map_err(readable_error)?;
    temp.persist_noclobber(destination).map_err(readable_error)?;
    Ok(json!({"id":id,"name":name,"size":size,"digest":digest}))
}
static LAST_DROP: Mutex<Option<(std::time::Instant, Vec<std::path::PathBuf>)>> = Mutex::new(None);

pub fn remember_drop(paths: &[std::path::PathBuf]) {
    if let Ok(mut slot) = LAST_DROP.lock() {
        *slot = (paths.len() <= 12).then(|| (std::time::Instant::now(), paths.to_vec()));
    }
}

fn redeem_drop(paths: Vec<String>) -> Outcome<Vec<std::path::PathBuf>> {
    let paths: Vec<_> = paths.into_iter().map(std::path::PathBuf::from).collect();
    let mut slot = LAST_DROP.lock().map_err(readable_error)?;
    if !slot.as_ref().is_some_and(|(at, original)| at.elapsed() < Duration::from_secs(30) && original == &paths) {
        return Err("请重新拖入文件，或使用文件选择按钮".into());
    }
    slot.take();
    drop(slot);
    for path in &paths {
        #[cfg(windows)] {
            use std::path::{Component,Prefix};
            if !matches!(path.components().next(),Some(Component::Prefix(p)) if matches!(p.kind(),Prefix::Disk(_))) || !path.is_absolute() {
                return Err("请选择本机普通文件".into());
            }
            use std::os::windows::fs::MetadataExt;
            for part in path.ancestors() {
                if fs::symlink_metadata(part).map_err(readable_error)?.file_attributes() & 0x400 != 0 {
                    return Err("请直接选择原文件".into());
                }
            }
        }
    }
    Ok(paths)
}

#[tauri::command]
pub async fn sync_pick_files(app:AppHandle,workspace:State<'_,Workspace>,ids:Vec<String>,dropped:Option<Vec<String>>)->Outcome<Vec<Value>>{
    workspace.require_writable()?;
    if ids.is_empty()||ids.len()>12{return Err("一次可添加 1 至 12 个附件".into());}
    let slots=ids.iter().map(|id|file_paths(&workspace,id).map(|p|p.0)).collect::<Outcome<Vec<_>>>()?;
    tauri::async_runtime::spawn_blocking(move||{
        let paths=if let Some(paths)=dropped{redeem_drop(paths)?}else{
            let Some(picked)=app.dialog().file().blocking_pick_files()else{return Ok(Vec::new())};
            picked.into_iter().map(|p|p.into_path().map_err(readable_error)).collect::<Outcome<Vec<_>>>()?
        };
        if paths.len()>slots.len(){return Err(format!("这条消息还可添加 {} 个附件",slots.len()));}
        let mut result=Vec::new();
        for ((path,dest),id) in paths.into_iter().zip(&slots).zip(&ids){
            match copy_attachment(path,dest,id){Ok(row)=>result.push(row),Err(e)=>{
                for owned in slots.iter().take(result.len()){let _=fs::remove_file(owned);}return Err(e)
            }}
        }
        Ok(result)
    }).await.map_err(readable_error)?
}
#[tauri::command]
pub fn sync_discard_draft_blob(workspace:State<'_,Workspace>,id:String)->Outcome<()>{
    let _guard=workspace.write_lock.lock().map_err(readable_error)?;
    workspace.require_writable()?;
    let (blob,_)=file_paths(&workspace,&id)?;
    // A card may use the same cached blob in another pairing.
    let indexes = match fs::read_dir(workspace.directory.join("device-sync")) {
        Ok(entries) => Some(entries),
        Err(e) if e.kind()==std::io::ErrorKind::NotFound => None,
        Err(e) => return Err(readable_error(e)),
    };
    for entry in indexes.into_iter().flatten(){
        let entry=entry.map_err(readable_error)?;
        if !entry.file_name().to_string_lossy().starts_with("sync_files_"){continue;}
        let index:Value=serde_json::from_reader(File::open(entry.path()).map_err(readable_error)?).map_err(readable_error)?;
        if index.as_array().ok_or("文件目录无效")?.iter().any(|row| row["id"]==id){return Ok(());}
    }
    match fs::remove_file(blob){
        Ok(())=>Ok(()),
        Err(e) if e.kind()==std::io::ErrorKind::NotFound=>Ok(()),
        Err(e)=>Err(readable_error(e))
    }
}

#[tauri::command]
pub async fn sync_export_file(app: AppHandle, workspace: State<'_, Workspace>, id: String, name: String) -> Outcome<bool> {
    let (source, _) = file_paths(&workspace, &id)?;
    tauri::async_runtime::spawn_blocking(move || {
        let cleaned: String = name.chars().take(150).map(|c| if c.is_control() || "/\\:*?\"<>|".contains(c) { '_' } else { c }).collect();
        let Some(target) = app.dialog().file().set_file_name(&cleaned).blocking_save_file() else { return Ok(false); };
        let target = target.into_path().map_err(readable_error)?;
        let parent = target.parent().ok_or("保存目录无效")?;
        let mut temp = tempfile::NamedTempFile::new_in(parent).map_err(readable_error)?;
        std::io::copy(&mut File::open(source).map_err(readable_error)?, temp.as_file_mut()).map_err(readable_error)?;
        temp.as_file().sync_all().map_err(readable_error)?;
        temp.persist(target).map_err(readable_error)?;
        Ok(true)
    }).await.map_err(readable_error)?
}

#[tauri::command]
pub fn sync_file_status(workspace: State<'_, Workspace>, id: String, size: Option<u64>) -> Outcome<Value> {
    let _guard=workspace.write_lock.lock().map_err(readable_error)?;
    let (ready, part) = file_paths(&workspace, &id)?;
    Ok(json!({"ready":ready.is_file(),"offset":match fs::metadata(&part) {
        Ok(meta) if size.is_some_and(|limit| limit<=FILE_MAX && meta.len()>limit) => {
            workspace.require_writable()?;
            fs::remove_file(part).map_err(readable_error)?;
            0
        },
        Ok(meta) => meta.len(),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => 0,
        Err(error) => return Err(readable_error(error)),
    }}))
}

#[tauri::command]
pub fn sync_file_space(workspace: State<'_, Workspace>, id: String, size: u64) -> Outcome<()> {
    let (_, part) = file_paths(&workspace, &id)?;
    #[cfg(windows)]
    {
        use std::os::windows::ffi::OsStrExt;
        use windows_sys::Win32::Storage::FileSystem::GetDiskFreeSpaceExW;
        let path = part.parent().ok_or("下载目录无效")?.as_os_str().encode_wide()
            .chain(std::iter::once(0)).collect::<Vec<_>>();
        let mut available = 0;
        let result = unsafe { GetDiskFreeSpaceExW(path.as_ptr(), &mut available, std::ptr::null_mut(), std::ptr::null_mut()) };
        if result == 0 { return Err("无法读取电脑剩余空间".into()); }
        let received = fs::metadata(part).map_or(0, |meta| meta.len());
        if available < size.saturating_sub(received).saturating_add(2 * CHUNK as u64) {
            return Err("电脑剩余空间不足以保存原件".into());
        }
    }
    Ok(())
}

#[tauri::command]
pub async fn sync_file_chunk(app: AppHandle, id:String,offset:u64) -> Outcome<Vec<u8>> {
    tauri::async_runtime::spawn_blocking(move || sync_file_chunk_blocking(app.state(),id,offset)).await.map_err(readable_error)?
}

pub(crate) fn sync_file_chunk_blocking(workspace: State<'_, Workspace>, id: String, offset: u64) -> Outcome<Vec<u8>> {
    let (source, _) = file_paths(&workspace, &id)?;
    let mut source = File::open(source).map_err(readable_error)?;
    let size = source.metadata().map_err(readable_error)?.len();
    if offset > size || offset % CHUNK as u64 != 0 { return Err("文件偏移无效".into()); }
    source.seek(SeekFrom::Start(offset)).map_err(readable_error)?;
    let mut bytes = vec![0; (size - offset).min(CHUNK as u64) as usize];
    source.read_exact(&mut bytes).map_err(readable_error)?;
    Ok(bytes)
}

#[tauri::command]
pub async fn sync_save_chunk(app: AppHandle, id:String,digest:String,size:u64,offset:u64,bytes:Vec<u8>) -> Outcome<()> {
    tauri::async_runtime::spawn_blocking(move || sync_save_chunk_blocking(app.state(),id,digest,size,offset,bytes)).await.map_err(readable_error)?
}

pub(crate) fn sync_save_chunk_blocking(workspace: State<'_, Workspace>, id: String, digest: String, size: u64,
    offset: u64, bytes: Vec<u8>) -> Outcome<()> {
    let _guard = workspace.write_lock.lock().map_err(readable_error)?;
    workspace.require_writable()?;
    let (target, part) = file_paths(&workspace, &id)?;
    if size > FILE_MAX || offset > size || offset % CHUNK as u64 != 0 ||
        bytes.len() as u64 != (size - offset).min(CHUNK as u64) || identity(&json!(&digest)).is_none() {
        return Err("文件分块尺寸无效".into());
    }
    if target.is_file() { return Ok(()); }
    let mut file = OpenOptions::new().create(true).read(true).write(true).truncate(false).open(&part).map_err(readable_error)?;
    let existing = file.metadata().map_err(readable_error)?.len();
    if existing > size {drop(file);fs::remove_file(&part).map_err(readable_error)?;return Err("暂存文件长度无效，请重新下载".into())}
    if existing < offset { return Err("等待较早的文件分块".into()); }
    if existing >= offset && existing < offset + bytes.len() as u64 {
        file.seek(SeekFrom::Start(offset)).map_err(readable_error)?;
        file.write_all(&bytes).map_err(readable_error)?;
        file.sync_all().map_err(readable_error)?;
    }
    if existing.max(offset + bytes.len() as u64) == size {
        file.seek(SeekFrom::Start(0)).map_err(readable_error)?;
        let (_, actual) = file_digest(&mut file, std::io::sink())?;
        drop(file);
        if actual != digest {
            fs::remove_file(part).map_err(readable_error)?;
            return Err("文件完整校验失败，请重新下载".into());
        }
        fs::rename(part, target).map_err(readable_error)?;
    }
    Ok(())
}

// Keep one string across the WebView boundary for a whole wire block.
#[tauri::command]
pub async fn sync_read_wire_block(app: AppHandle, id:String,offset:u64) -> Outcome<String> {
    tauri::async_runtime::spawn_blocking(move || sync_read_wire_block_blocking(app.state(),id,offset)).await.map_err(readable_error)?
}

pub(crate) fn sync_read_wire_block_blocking(workspace: State<'_, Workspace>, id: String, offset: u64) -> Outcome<String> {
    use base64::{engine::general_purpose::STANDARD, Engine as _};
    sync_file_chunk_blocking(workspace, id, offset).map(|bytes| STANDARD.encode(bytes))
}

#[tauri::command]
pub async fn sync_save_wire_block(app: AppHandle, id:String,digest:String,size:u64,offset:u64,data:String) -> Outcome<()> {
    tauri::async_runtime::spawn_blocking(move || sync_save_wire_block_blocking(app.state(),id,digest,size,offset,data)).await.map_err(readable_error)?
}

pub(crate) fn sync_save_wire_block_blocking(workspace: State<'_, Workspace>, id: String, digest: String, size: u64,
    offset: u64, data: String) -> Outcome<()> {
    use base64::{engine::general_purpose::STANDARD, Engine as _};
    if data.len() > (CHUNK+2)/3*4 { return Err("文件分块过大".into()); }
    let bytes=STANDARD.decode(data).map_err(readable_error)?;
    sync_save_chunk_blocking(workspace,id,digest,size,offset,bytes)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn addon_batches_are_visible_only_to_the_explicit_session() {
        let mut q=Queue::default();
        let sid="00112233-4455-6677-8899-aabbccddeeff";
        let hello=json!({"scopeHello":true,"scope":{"rev":"a"},"catalog":[],"addonStart":sid});
        assert_eq!(q.exchange(hello,false).unwrap()["addonSession"],sid);
        let plain=json!({"scopeRev":"a","put":[],"check":[],"ack":[]});
        let mut addon=plain.clone();addon["addonSession"]=json!(sid);
        let mut push=addon.clone();
        push["put"]=json!([{"id":"a".repeat(64),"data":"A".repeat(60),"file":false}]);
        q.exchange(push,false).unwrap();
        assert!(q.exchange(plain,true).unwrap()["received"].as_array().unwrap().is_empty());
        assert_eq!(q.exchange(addon.clone(),true).unwrap()["received"].as_array().unwrap().len(),1);
        let done=json!({"scopeHello":true,"scope":{"rev":"a"},"catalog":[],"addonDone":sid});
        q.exchange(done.clone(),false).unwrap();
        assert_eq!(q.exchange(done,true).unwrap()["addonSession"],"");
        assert!(q.exchange(addon,true).is_err());
    }

    #[test]
    fn stale_scope_probe_returns_no_rows_or_acknowledgements() {
        let mut queue=Queue { scope:json!({"rev":"revision"}), ..Default::default() };
        let probe=json!({"put":[],"ack":[],"check":[]});
        assert_eq!(queue.exchange(probe.clone(),true).unwrap()["received"],json!([]));
        let mut stale=probe;
        stale["scopeRev"]=json!("older");
        assert!(queue.exchange(stale,false).is_err());
    }

    #[test]
    fn assistant_reads_only_shared_text_in_scope_with_stable_line_numbers() {
        let temp=tempfile::tempdir().unwrap();
        let root=temp.path();
        fs::create_dir(root.join("device-sync")).unwrap();
        fs::create_dir(root.join("device-files")).unwrap();
        let id="e0344ef5-26e8-4c85-af9a-f735f1914ad9";
        let contents=(1..=85).map(|n|format!("Chapter {n}")).collect::<Vec<_>>().join("\n");
        fs::write(root.join("device-files").join(format!("{id}.blob")),&contents).unwrap();
        let card=json!({"id":id,"owner":"desktop","room":"selected","size":contents.len(),"name":"线索.txt"});
        fs::write(root.join("device-sync/sync_files_test"),json!([card]).to_string()).unwrap();
        let scope=json!({"source":"merge","desktop":{"groups":["files"],"roles":["selected"]}});
        let ask=|scope:&Value,q:Value|assistant_query(root,"test",scope,&q);
        assert_eq!(ask(&scope,json!({"action":"list"})).unwrap()["files"][0]["id"],id);
        assert_eq!(ask(&scope,json!({"action":"stats","id":id})).unwrap()["lines"],85);
        let stats=document_stats("甲乙\r\n  \r\n🍵\n甲乙\n");
        assert_eq!((stats["lines"].as_u64(),stats["characters"].as_u64()),(Some(4),Some(5)));
        assert_eq!(stats["examples"][0]["count"],2);
        for flag in ["removed","draft"] {
            let mut private=card.clone();
            private[flag]=json!(true);
            fs::write(root.join("device-sync/sync_files_test"),json!([private]).to_string()).unwrap();
            assert!(ask(&scope,json!({"action":"stats","id":id})).is_err());
        }
        fs::write(root.join("device-sync/sync_files_test"),json!([card]).to_string()).unwrap();
        let page=ask(&scope,json!({"action":"read","id":id})).unwrap();
        assert_eq!(page["lines"].as_array().unwrap().len(),40);
        let next=ask(&scope,json!({"action":"read","id":id,"start":page["next"]})).unwrap();
        assert_eq!(next["lines"][0]["line"],41);
        let doc_id="e0344ef5-26e8-4c85-af9a-f735f1914ada";
        let mut book=rust_xlsxwriter::Workbook::new();
        book.add_worksheet().write_string(0,0,"活动安排").unwrap();
        let blob=book.save_to_buffer().unwrap();
        fs::write(root.join("device-files").join(format!("{doc_id}.blob")),&blob).unwrap();
        let sheet=json!({"id":doc_id,"owner":"desktop","room":"selected","size":blob.len(),"name":"安排.xlsx"});
        fs::write(root.join("device-sync/sync_files_test"),json!([card,sheet]).to_string()).unwrap();
        let diff=ask(&scope,json!({"action":"compare","id":id,"other":doc_id})).unwrap();
        assert_eq!(diff["count"],85);
        let later=ask(&scope,json!({"action":"compare","id":id,"other":doc_id,"start":diff["next"]})).unwrap();
        assert_eq!(later["differences"][0]["line"],21);
        assert!(later["differences"][0]["right"].is_null());
        assert!(ask(&scope,json!({"action":"compare","id":id,"other":"f0344ef5-26e8-4c85-af9a-f735f1914ad9"})).is_err());
        assert_eq!(compare_document_lines("一\r\n二\r\n","一\n二",0)["count"],0);
        let sheet_page=ask(&scope,json!({"action":"find","id":doc_id,"query":"活动安排"})).unwrap();
        assert_eq!(sheet_page["lines"][0]["text"],"活动安排");
        let found=ask(&scope,json!({"action":"find","id":id,"query":"CHAPTER 83"})).unwrap();
        assert_eq!(found["lines"][0]["line"],83);
        let export=json!({"action":"export","id":id,"first":82,"last":83,"find":"Chapter","replace":"章节","format":"txt"});
        let result=ask(&scope,export.clone()).unwrap();
        use base64::{engine::general_purpose::STANDARD,Engine as _};
        assert_eq!(STANDARD.decode(result["encoded"].as_str().unwrap()).unwrap(),"章节 82\n章节 83".as_bytes());
        assert_eq!(result["changed"],2);
        let mut xlsx=export.clone();xlsx["format"]=json!("xlsx");
        let result=ask(&scope,xlsx).unwrap();
        let data=STANDARD.decode(result["encoded"].as_str().unwrap()).unwrap();
        assert!(zip::ZipArchive::new(std::io::Cursor::new(data)).unwrap().by_name("xl/worksheets/sheet1.xml").is_ok());
        assert_eq!(fs::read_to_string(root.join("device-files").join(format!("{id}.blob"))).unwrap(),contents);
        for hidden in [json!({"source":"phone"}),json!({"desktop":{"groups":["story"]}}),json!({"desktop":{"roles":["other"]}})]{
            assert_eq!(ask(&hidden,json!({"action":"list"})).unwrap()["files"],json!([]));
            assert!(ask(&hidden,json!({"action":"read","id":id})).is_err());
            assert!(ask(&hidden,export.clone()).is_err());
        }
    }

    #[test]
    fn wifi_filtered_copies_keep_line_numbers_and_literal_cells(){
        let src="first\nCafe <&>\ncafe latte\nCafe <&>\n\n=SUM(1,2)";
        let q=json!({"first":1,"last":6,"contains":"cAfE","unique":true,"find":"latte","replace":"tea","format":"docx"});
        let rows=excerpt_rows(src,&q).unwrap();
        assert_eq!(excerpt_preview(&rows)["sample"],json!([{"line":2,"text":"Cafe <&>"},{"line":3,"text":"cafe tea"}]));
        assert_eq!(rows.changes,1);
        let data=copy_shared_lines(src,&q).unwrap().0;
        let temp=tempfile::tempdir().unwrap();let path=temp.path().join("check.docx");
        fs::write(&path,data).unwrap();
        let extracted=crate::local_docs::shared_document_text(&path,"docx").unwrap();
        assert!(extracted.contains("Cafe <&>") && extracted.contains("cafe tea") && !extracted.contains("latte"));
        let csv=copy_shared_lines(src,&json!({"first":1,"last":6,"skipBlank":true,"format":"csv"})).unwrap();
        assert_eq!(csv.1,5);assert!(String::from_utf8(csv.0).unwrap().contains("6,\"'=SUM(1,2)\""));
    }

    #[test]
    fn fragmented_phone_frames_and_loopback_self_test_use_the_real_socket() {
        let listener=TcpListener::bind((Ipv4Addr::LOCALHOST,0)).unwrap();
        let port=listener.local_addr().unwrap().port();
        let pair="a".repeat(64);
        let key=[42;32];
        let peer_pair=pair.clone();
        let server=thread::spawn(move || {
            let lan=Lan{relay_only:AtomicBool::new(false),model_client:Default::default(),answers:Default::default(),workspace_dir:Default::default(),assistant:AtomicBool::new(false),discovery:Default::default(),stop:AtomicBool::new(false),queue:Default::default(),handle:Default::default()};
            for from_phone in [false,true] {
                let (mut socket,_)=listener.accept().unwrap();
                socket.set_nonblocking(true).unwrap();
                assert_eq!(phone_request(&mut socket,&key,&peer_pair,&lan).unwrap(),from_phone);
                assert_eq!(lan.queue.lock().unwrap().last_phone>0,from_phone);
                assert_eq!(lan.queue.lock().unwrap().last_probe,0);
            }
        });
        loopback_probe(port,&pair,&key).unwrap();
        let mut socket=TcpStream::connect((Ipv4Addr::LOCALHOST,port)).unwrap();
        let body=json!({"pair":pair,"side":"android","put":[],"ack":[],"check":[],"nonce":"test"}).to_string();
        let stamp=now();
        let sig=digest(&key,format!("request:{stamp}:{body}").as_bytes());
        write!(socket,"{} ",body.len()).unwrap();
        thread::sleep(Duration::from_millis(80));
        writeln!(socket,"{stamp} {sig}").unwrap();
        thread::sleep(Duration::from_millis(80));
        socket.write_all(body.as_bytes()).unwrap();
        let mut reply=String::new();
        socket.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        socket.read_to_string(&mut reply).unwrap();
        let (header,raw)=reply.split_once('\n').unwrap();
        assert_eq!(header,format!("{} {}",raw.len(),digest(&key,format!("response:{sig}:{raw}").as_bytes())));
        assert_eq!(serde_json::from_str::<Value>(raw).unwrap()["phone"],true);
        server.join().unwrap();
    }

    #[test]
    fn slow_link_receives_entire_authenticated_reply_in_windows() {
        use std::io::{BufRead, BufReader};
        for size in [40,110_000] {
            let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
            let address = listener.local_addr().unwrap();
            let pair = "d".repeat(64);
            let peer_pair = pair.clone();
            let key = [23; 32];
            let data = "b".repeat(size);
            let queued = json!({"id":"a".repeat(64), "data":data, "file":false});
            let server = thread::spawn(move || {
                let lan = Lan { relay_only:AtomicBool::new(false),model_client:Default::default(),answers:Default::default(),workspace_dir: Default::default(), assistant: AtomicBool::new(false),
                    discovery: Default::default(), stop: AtomicBool::new(false), queue: Default::default(), handle: Default::default() };
                lan.queue.lock().unwrap().exchange(json!({"put":[queued], "ack":[], "check":[]}), false).unwrap();
                let (mut stream, _) = listener.accept().unwrap();
                phone_request(&mut stream, &key, &peer_pair, &lan).unwrap();
            });
            let mut stream = TcpStream::connect(address).unwrap();
            stream.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
            let body = json!({"pair":pair, "side":"android", "pacedReply":true, "put":[], "ack":[], "check":[]}).to_string();
            let stamp = now();
            let sig = digest(&key, format!("request:{stamp}:{body}").as_bytes());
            write!(stream, "{} {stamp} {sig}\n{body}", body.len()).unwrap();
            let mut reader = BufReader::new(stream);
            let mut header = String::new();
            reader.read_line(&mut header).unwrap();
            let fields: Vec<_> = header.split_whitespace().collect();
            assert_eq!(fields.len(), 3);
            assert_eq!(fields[2], "window8k");
            let mut response = vec![0; fields[0].parse().unwrap()];
            for window in response.chunks_mut(8192) {
                reader.read_exact(window).unwrap();
                reader.get_mut().write_all(&[6]).unwrap();
            }
            assert_eq!(fields[1], digest(&key, &[format!("response:{sig}:").as_bytes(), &response].concat()));
            assert_eq!(serde_json::from_slice::<Value>(&response).unwrap()["received"][0]["data"], data);
            server.join().unwrap();
        }
    }

    #[test]
    fn signed_lan_requests_match_hmac_sha256_standard() {
        let mut key = [0; 32];
        key[..20].fill(0x0b);
        assert_eq!(digest(&key, b"Hi There"),
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7");
    }

    #[test]
    fn receiver_acknowledges_once_after_retrieving_same_packet() {
        let mut queue = Queue::default();
        let id = "a".repeat(64);
        let row = json!({"id":id,"data":"b".repeat(100),"file":false});
        let sent = json!({"put":[row], "check":[id], "ack":[]});
        assert_eq!(queue.exchange(sent.clone(), false).unwrap()["done"], json!([]));
        let get = json!({"put":[],"check":[],"ack":[]});
        assert_eq!(queue.exchange(get.clone(), true).unwrap()["received"], json!([row]));
        assert_eq!(queue.exchange(get, true).unwrap()["received"], json!([row]));
        let ack = json!({"put":[],"check":[],"ack":[id]});
        assert_eq!(queue.exchange(ack, true).unwrap()["received"], json!([]));
        assert_eq!(queue.exchange(sent, false).unwrap()["done"], json!([id]));
        assert!(queue.rows.is_empty());
    }

    #[test]
    fn queued_file_blocks_are_paged_below_phone_response_limit() {
        let mut queue = Queue::default();
        for letter in ['a', 'b', 'c'] {
            let id = letter.to_string().repeat(64);
            queue.exchange(json!({"put":[{"id":id,"data":"b".repeat(700000),"file":true}],"check":[],"ack":[]}), false).unwrap();
        }
        let mut received = Vec::new();
        for _ in 0..3 {
            let response = queue.exchange(json!({"put":[],"check":[],"ack":received}), true).unwrap();
            assert!(serde_json::to_vec(&response).unwrap().len() <= LIMIT);
            let rows = response["received"].as_array().unwrap();
            assert_eq!(rows.len(), 1);
            received.push(rows[0]["id"].clone());
        }
        let response = queue.exchange(json!({"put":[],"check":[],"ack":received}), true).unwrap();
        assert_eq!(response["received"], json!([]));
    }
}
