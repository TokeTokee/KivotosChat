use super::*;
use std::path::{Path, PathBuf};
static OPERATIONS: Mutex<()> = Mutex::new(());

fn config(root: &Path, pair: &str, room: &str) -> Outcome<PathBuf> {
    if !valid_id(room) {
        return Err("请选择会话".into());
    }
    Ok(deliveries::artifact_folder(root, pair)?
        .join(".settings")
        .join(format!("{room}.json")))
}
fn normal_folder(path: &Path) -> Outcome<()> {
    for part in path.ancestors() {
        let meta = fs::symlink_metadata(part).map_err(readable_error)?;
        #[cfg(windows)]
        {
            use std::os::windows::fs::MetadataExt;
            if meta.file_attributes() & 0x400 != 0 && !cloud_directory(part)? {
                return Err("此工作区包含目录链接".into());
            }
        }
        if meta.is_symlink() {
            return Err("此工作区包含链接".into());
        }
    }
    Ok(())
}
#[cfg(windows)]
fn cloud_directory(path: &Path) -> Outcome<bool> {
    use std::os::windows::ffi::OsStrExt;
    use windows_sys::Win32::{Foundation::INVALID_HANDLE_VALUE, Storage::FileSystem::{FindFirstFileW,FindClose,WIN32_FIND_DATAW}};
    let wide: Vec<_> = path.as_os_str().encode_wide().chain(Some(0)).collect();
    let mut data: WIN32_FIND_DATAW = unsafe { std::mem::zeroed() };
    let handle = unsafe { FindFirstFileW(wide.as_ptr(), &mut data) };
    if handle == INVALID_HANDLE_VALUE {return Err(readable_error(std::io::Error::last_os_error()));}
    unsafe { FindClose(handle); }
    Ok(is_cloud_tag(data.dwReserved0))
}
#[cfg(any(windows,test))]
fn is_cloud_tag(tag:u32)->bool { tag & !0x0000_f000 == 0x9000_001a }
fn standard_path(root:&Path)->Outcome<PathBuf>{
    if cfg!(test)||(cfg!(debug_assertions)&&std::env::var_os("KIVOTOS_WORKSPACE_TEST_DIRECTORY").is_some()){
        Ok(root.join("KivotosAssistantFiles"))
    }else{
        Ok(PathBuf::from(std::env::var_os("USERPROFILE").ok_or("无法找到 Windows 用户目录")?).join("KivotosAssistantFiles"))
    }
}
pub(super) fn folder_status(root:&Path)->Outcome<Value>{
    let default=standard_path(root)?;
    let cfg=root.join("assistant-shared-folder.json");
    let custom=cfg.try_exists().map_err(readable_error)?;
    let path=if custom {serde_json::from_slice(&fs::read(cfg).map_err(readable_error)?).map_err(readable_error)?}else{default.clone()};
    let issue=default_folder(root).err();
    Ok(json!({"path":path,"defaultPath":default,"custom":custom,"exists":path.is_dir(),"issue":issue}))
}
pub(super) fn has_override(root:&Path,pair:&str,room:&str)->Outcome<bool>{
    config(root,pair,room)?.try_exists().map_err(readable_error)
}
pub(super) fn default_folder(root:&Path)->Outcome<PathBuf>{
    match fs::read(root.join("assistant-shared-folder.json")){
        Ok(bytes)=>{
            let path:PathBuf=serde_json::from_slice(&bytes).map_err(readable_error)?;
            if !path.is_dir(){return Err("共用工作文件夹已移动，请在电脑的 Wi-Fi 文件助手设置中重新选择".into());}
            validate_binding(root,&path)?;return Ok(path)
        }
        Err(e) if e.kind()==std::io::ErrorKind::NotFound=>{},
        Err(e)=>return Err(readable_error(e))
    }
    let path=standard_path(root)?;
    if !path.exists(){fs::create_dir_all(&path).map_err(readable_error)?;}
    normal_folder(&path)?; Ok(path)
}
pub(super) fn folder(root: &Path, pair: &str, room: &str) -> Outcome<PathBuf> {
    let settings = config(root, pair, room)?;
    let path = match fs::read(&settings) {
        Ok(bytes) => {
            let chosen=PathBuf::from(serde_json::from_slice::<String>(&bytes).map_err(readable_error)?);
            validate_binding(root,&chosen)?;
            chosen
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => {
            default_folder(root)?
        }
        Err(e) => return Err(readable_error(e)),
    };
    normal_folder(&path)?;
    if !path.is_dir() {
        return Err("工作区目录已移动，请在电脑端重新选择".into());
    }
    Ok(path)
}
fn component(s: &str) -> bool {
    let stem = s.split('.').next().unwrap_or("").to_uppercase();
    !s.is_empty()
        && s.len() <= 250
        && !s.starts_with('.')
        && !s.ends_with([' ', '.'])
        && !s
            .chars()
            .any(|c| c.is_control() || "<>:\"/\\|?*".contains(c))
        && !matches!(
            stem.as_str(),
            "CON" | "PRN" | "AUX" | "NUL" | "CONIN$" | "CONOUT$"
        )
        && !(stem.len() > 3
            && (stem.starts_with("COM") || stem.starts_with("LPT"))
            && stem[3..].chars().all(char::is_numeric))
}
pub(super) fn resolve(base: &Path, relative: &str) -> Outcome<PathBuf> {
    if relative.len() > 2000 {
        return Err("路径过长".into());
    }
    let mut dest = base.to_owned();
    if !relative.is_empty() {
        for part in relative.split('/') {
            if !component(part) {
                return Err("工作区相对路径无效".into());
            }
            dest.push(part);
        }
    }
    normal_folder(&dest)?;
    Ok(dest)
}
pub(super) fn supported(path: &Path) -> bool {
    plain_source(path) || matches!(
        ext(path).as_str(),
        "txt"
            | "md"
            | "log"
            | "csv"
            | "tsv"
            | "json"
            | "rtf"
            | "doc" | "ppt"
            | "docx"
            | "xlsx"
            | "pptx"
            | "ods"
            | "xls"
            | "pdf"
            | "png"
            | "jpg"
            | "jpeg"
            | "bmp"
            | "tif"
            | "tiff"
    )
}
pub(super) fn ext(path: &Path) -> String {
    path.extension()
        .and_then(|s| s.to_str())
        .unwrap_or("")
        .to_ascii_lowercase()
}
fn plain_source(path: &Path) -> bool {
    matches!(ext(path).as_str(), "rs"|"kt"|"java"|"js"|"ts"|"vue"|"py"|"c"|"cpp"|"h"|"css"|"html"|"xml"|"toml"|"yaml"|"yml"|"ini"|"sql"|"sh"|"ps1")
}
pub(super) fn read_library_text(path: &Path) -> Outcome<String> {
    if plain_source(path) {
        let bytes=read_bounded(File::open(path).map_err(readable_error)?,1024*1024)?;
        return String::from_utf8(bytes).map_err(|_|"此源文件未使用 UTF-8".into());
    }
    crate::local_docs::shared_document_text(path,&ext(path))
}
fn search_folder(base: &Path, start: &Path, query: &Value) -> Outcome<Value> {
    use std::collections::VecDeque;
    let term=query["keyword"].as_str().unwrap_or("").trim().to_lowercase();
    if term.is_empty()||term.chars().count()>120||!start.is_dir(){return Err("请选择目录并输入 1 至 120 字的关键词".into());}
    let mut queue=VecDeque::from([start.to_owned()]);
    let mut seen=0;let mut skipped=0;let mut bytes=0u64;let mut more=false;let mut hits=Vec::new();
    'scan: while let Some(dir)=queue.pop_front(){
        let entries=match fs::read_dir(dir){Ok(v)=>v,Err(_)=>{skipped+=1;continue}};
        for entry in entries {
            seen+=1;
            if seen>2500 || hits.len()>=50{more=true;break 'scan;}
            let Ok(entry)=entry else{skipped+=1;continue};
            let p=entry.path();let name=entry.file_name().to_string_lossy().into_owned();
            if !component(&name)||normal_folder(&p).is_err(){continue;}
            if p.is_dir(){queue.push_back(p);continue;}
            if !p.is_file()||(!supported(&p)&&!file_jobs::media(&ext(&p))){continue;}
            let relative=p.strip_prefix(base).map_err(readable_error)?.to_string_lossy().replace('\\',"/");
            let named=name.to_lowercase().contains(&term);
            let mut matched=false;
            if plain_source(&p)||matches!(ext(&p).as_str(),"md"|"txt"|"log"|"csv"|"tsv"|"json"){
                let n=p.metadata().map(|v|v.len()).unwrap_or(u64::MAX);
                if n<=1024*1024 && bytes+n<=24*1024*1024{
                    bytes+=n;
                    match read_library_text(&p){
                        Ok(body)=>{if let Some((line,text))=body.lines().enumerate().find(|(_,s)|s.to_lowercase().contains(&term)){
                            hits.push(json!({"path":relative,"line":line+1,"text":text.chars().take(180).collect::<String>()}));matched=true;
                        }},
                        Err(_)=>skipped+=1
                    }
                }else{skipped+=1;}
            }
            if named&&!matched{hits.push(json!({"path":relative,"line":0,"text":""}));}
        }
    }
    hits.sort_by(|a,b|a["path"].as_str().cmp(&b["path"].as_str()));
    Ok(json!({"hits":hits,"more":more,"skipped":skipped}))
}
fn stamp(path: &Path) -> Outcome<String> {
    if !path.is_file() || path.metadata().map_err(readable_error)?.len() > 32 * 1024 * 1024 {
        return Err("单个文件操作限 32 MiB".into());
    }
    let bytes = read_bounded(File::open(path).map_err(readable_error)?, 32 * 1024 * 1024)?;
    Ok(crate::sha256_hex(&bytes))
}
fn replace_office(path: &Path, find: &str, replace: &str) -> Outcome<(Vec<u8>, usize)> {
    use quick_xml::events::{BytesText, Event};
    use std::io::Cursor;
    let mut zip =
        zip::ZipArchive::new(File::open(path).map_err(readable_error)?).map_err(readable_error)?;
    if zip.len() > 2500
        || zip
            .file_names()
            .any(|n| n.to_lowercase().starts_with("_xmlsignatures/"))
    {
        return Err("签名或过大的文档请先另存一份".into());
    }
    let mut out = zip::ZipWriter::new(Cursor::new(Vec::new()));
    let mut changes = 0;
    let mut consumed = 0;
    for i in 0..zip.len() {
        let entry = zip.by_index(i).map_err(readable_error)?;
        let name = entry.name().to_owned();
        let editable = crate::local_docs::edit::editable(&name)
            && !name.ends_with(".rels")
            && !name.ends_with("workbook.xml");
        if !editable {
            out.raw_copy_file(entry).map_err(readable_error)?;
            continue;
        }
        let xml = read_bounded(entry, 8 * 1024 * 1024)?;
        consumed += xml.len();
        if consumed > 24 * 1024 * 1024 {
            return Err("Office 文档结构过大".into());
        }
        let mut reader = quick_xml::Reader::from_reader(xml.as_slice());
        let mut writer = quick_xml::Writer::new(Vec::new());
        let mut text_node=false;
        let mut text=String::new();
        loop {
            let event=reader.read_event().map_err(readable_error)?;
            match &event {
                Event::Text(e) if text_node=>{text.push_str(&e.xml10_content());continue}
                Event::CData(e) if text_node=>{text.push_str(&e.xml10_content());continue}
                Event::GeneralRef(e) if text_node=>{
                    let entity:&str=e.as_ref();
                    let escaped=format!("&{entity};");
                    text.push_str(&quick_xml::escape::unescape(&escaped).map_err(readable_error)?);
                    continue
                }
                Event::DocType(_)=>return Err("此文档含外部声明".into()),
                _=>()
            }
            if !text.is_empty(){
                let occurrences=text.matches(find).count();
                changes+=occurrences;
                if changes>20000 || occurrences.saturating_mul(replace.len())>4*1024*1024{return Err("替换结果过长".into())}
                let value=text.replace(find,replace);
                writer.write_event(Event::Text(BytesText::new(&value))).map_err(readable_error)?;
                if writer.get_ref().len()>24*1024*1024{return Err("替换结果过长".into())}
                text.clear();
            }
            match &event{
                Event::Eof=>break,
                Event::Start(e)=>text_node=e.local_name().as_ref()=="t",
                Event::End(_)=>text_node=false,
                _=>()
            }
            writer.write_event(event).map_err(readable_error)?;
        }
        out.start_file(
            name,
            zip::write::SimpleFileOptions::default()
                .compression_method(zip::CompressionMethod::Deflated),
        )
        .map_err(readable_error)?;
        out.write_all(&writer.into_inner())
            .map_err(readable_error)?;
    }
    Ok((out.finish().map_err(readable_error)?.into_inner(), changes))
}
pub(super) fn job_for(seed: &Value) -> Outcome<String> {
    let key = crate::sha256_hex(&serde_json::to_vec(seed).map_err(readable_error)?);
    Ok(format!(
        "{}-{}-{}-{}-{}",
        &key[..8],
        &key[8..12],
        &key[12..16],
        &key[16..20],
        &key[20..32]
    ))
}
fn destination(base: &Path, to: &str) -> Outcome<PathBuf> {
    let (parent, name) = to.rsplit_once('/').unwrap_or(("", to));
    if !component(name) {
        return Err("文件名无效".into());
    }
    Ok(resolve(base, parent)?.join(name))
}
#[cfg(windows)]
fn move_new(from: &Path, to: &Path) -> Outcome<()> {
    use std::os::windows::ffi::OsStrExt;
    let wide = |p: &Path| {
        p.as_os_str()
            .encode_wide()
            .chain(Some(0))
            .collect::<Vec<u16>>()
    };
    let destination = std::fs::canonicalize(to.parent().ok_or("路径无效")?)
        .map_err(readable_error)?
        .join(to.file_name().ok_or("路径无效")?);
    let (a, b) = (
        wide(&std::fs::canonicalize(from).map_err(readable_error)?),
        wide(&destination),
    );
    if unsafe { windows_sys::Win32::Storage::FileSystem::MoveFileW(a.as_ptr(), b.as_ptr()) } == 0 {
        return Err(readable_error(std::io::Error::last_os_error()));
    }
    Ok(())
}
#[cfg(not(windows))]
fn move_new(from: &Path, to: &Path) -> Outcome<()> {
    fs::hard_link(from, to).map_err(readable_error)?;
    fs::remove_file(from).map_err(readable_error)
}
pub(super) fn card_path(card:&Value)->Outcome<String>{
    let id=card["id"].as_str().filter(|s|s.is_ascii()&&s.len()==36).ok_or("产物没有编号")?;
    Ok(format!("{}-{}",&id[..13],card["name"].as_str().ok_or("产物缺少文件名")?))
}
pub(super) fn access(root: &Path, pair: &str, query: &Value) -> Outcome<Value> {
    let _activity=crate::ASSISTANT_ACTIVITY.try_read().map_err(|_|"本机数据正在清除")?;
    let _guard = OPERATIONS.lock().map_err(readable_error)?;
    let room = query["room"].as_str().ok_or("请选择会话")?;
    let base = folder(root, pair, room)?;
    let rel = query["path"].as_str().unwrap_or("");
    let path = resolve(&base, rel)?;
    let journal = config(root, pair, room)?.with_extension("move");
    match query["action"].as_str() {
        Some("folder-open-desktop"|"folder-open-status")=>super::desktop_open::request(root,pair,room,&path,query),
        Some("folder-search")=>search_folder(&base,&path,query),
        Some("folder-note")=>{
            let title=query["title"].as_str().map(str::trim).filter(|s|component(s)&&s.chars().count()<=80).ok_or("笔记标题无效")?;
            let text=query["text"].as_str().map(str::trim).filter(|s|!s.is_empty()&&s.chars().count()<=12000).ok_or("笔记正文限 1 至 12000 字")?;
            let job=job_for(&json!(["knowledge",room,title,text]))?;
            let item=deliveries::publish(root,pair,&json!({"room":room,"job":job,"name":format!("{title}.md"),"format":"md","text":text}),None)?;
            Ok(json!({"path":card_path(&item)?}))
        }
        Some("folder-location")=>{
            let legacy=deliveries::artifact_folder(root,pair)?.join(room);
            Ok(json!({"directory":base,"custom":config(root,pair,room)?.exists(),"legacy":legacy!=base&&legacy.is_dir()&&fs::read_dir(legacy).map_err(readable_error)?.next().is_some()}))
        }
        Some("folder-restore-legacy")=>{
            let source=deliveries::artifact_folder(root,pair)?.join(room);
            if source==base || !source.is_dir(){return Err("没有需要取回的旧版文件".into());}
            let destination=base.join(format!("历史会话-{room}"));
            if destination.starts_with(&source){return Err("请选择旧目录以外的目标目录".into());}
            let mut copied=0;
            copy_legacy(&source,&destination,&mut copied,0)?;
            Ok(json!({"count":copied,"path":destination.file_name().unwrap_or_default().to_string_lossy()}))
        }
        Some("folder-list") => {
            if !path.is_dir() {
                return Err("请选择目录".into());
            }
            let mut rows = Vec::new();
            for entry in fs::read_dir(path).map_err(readable_error)? {
                let entry = entry.map_err(readable_error)?;
                let name = entry.file_name().to_string_lossy().into_owned();
                let file = entry.path();
                if !component(&name) || normal_folder(&file).is_err() {
                    continue;
                }
                let folder = file.is_dir();
                if !folder
                    && (!file.is_file()
                        || (!supported(&file) && !super::file_jobs::media(&ext(&file))))
                {
                    continue;
                }
                rows.push((!folder, name));
                if rows.len() > 10000 {
                    return Err("此目录条目过多，请在电脑上分目录整理".into());
                }
            }
            rows.sort();
            let offset = query["offset"].as_u64().unwrap_or(0).min(10000) as usize;
            let count = rows.len();
            Ok(
                json!({"items":rows.into_iter().skip(offset).take(50).map(|(file,name)|json!({"name":name,"dir":!file})).collect::<Vec<_>>(),"total":count,"undo":journal.exists()}),
            )
        }
        Some("folder-read") => {
            if path.is_file() && super::file_jobs::media(&ext(&path)) {
                return Ok(json!({"media":true,"text":"请选择转写模型并确认发送此媒体。"}));
            }
            if !supported(&path) || !path.is_file() {
                return Err("此文件不支持阅读".into());
            }
            let text = read_library_text(&path)?;
            let offset = query["offset"].as_u64().unwrap_or(0).min(4000000) as usize;
            let mut chars = text.chars().skip(offset);
            let page: String = chars.by_ref().take(6000).collect();
            Ok(json!({"text":page,"more":chars.next().is_some()}))
        }
        Some("folder-document-tool")=>super::document_tools::run(root,pair,room,&path,query),
        Some("folder-office")=>super::office_worker::apply(root,pair,room,&path,query),
        Some("folder-export")=>{
            let format=query["format"].as_str().filter(|s|matches!(*s,"docx"|"xlsx"|"md"|"txt"|"csv")).ok_or("请选择输出格式")?;
            if !supported(&path){return Err("请选择资料文件".into())}
            let body=read_library_text(&path)?;
            let name=path.file_name().unwrap_or_default().to_string_lossy();
            let job=job_for(&json!([room,path,crate::sha256_hex(body.as_bytes()),format]))?;
            let card=deliveries::deliver_artifact(root,pair,&json!({"room":room,"job":job,"name":name,"format":format,"text":body}))?;
            Ok(json!({"id":card["id"],"name":card["name"],"path":card_path(&card)?}))
        }
        Some("folder-edit") => {
            if !path.is_file()
                || !matches!(
                    ext(&path).as_str(),
                    "docx" | "xlsx" | "pptx" | "txt" | "md" | "csv"
                )
            {
                return Err("请选择 Word、Excel、PPT 或文本文件".into());
            }
            let find = query["find"]
                .as_str()
                .filter(|s| !s.is_empty() && s.chars().count() <= 120)
                .ok_or("查找内容限 1 至 120 字")?;
            let value = query["replace"]
                .as_str()
                .filter(|s| {
                    s.chars().count() <= 240
                        && !s.chars().any(|c| c.is_control() && !c.is_whitespace())
                })
                .ok_or("替换内容限 240 字")?;
            if find == value {
                return Err("请更改替换内容".into());
            }
            let digest = stamp(&path)?;
            let kind = ext(&path);
            let (bytes, count) = if matches!(kind.as_str(), "docx" | "xlsx" | "pptx") {
                replace_office(&path, find, value)?
            } else {
                let text = crate::local_docs::shared_document_text(&path, &kind)?;
                let n = text.matches(find).count();
                if text.len() + n.saturating_mul(value.len()) > 8 * 1024 * 1024 {
                    return Err("替换结果过长".into());
                }
                (text.replace(find, value).into_bytes(), n)
            };
            if count == 0 {
                return Err("没有找到匹配的正文。Office 仅替换同一文字片段中的内容".into());
            }
            let job = job_for(&json!([room, rel, digest, find, value]))?;
            let card = deliveries::publish(
                root,
                pair,
                &json!({"room":room,"mode":query["mode"],"job":job,"text":"副本",
                "name":format!("{}-修订.{}",path.file_stem().unwrap_or_default().to_string_lossy(),kind),"format":kind}),
                Some(bytes),
            )?;
            Ok(json!({"name":card["name"],"count":count,"path":card_path(&card)?}))
        }
        Some("folder-snapshot" | "folder-versions" | "folder-restore") => {
            let key = crate::sha256_hex(base.to_string_lossy().as_bytes());
            let vault = deliveries::artifact_folder(root, pair)?
                .join(".versions")
                .join(room)
                .join(key);
            let index = vault.join("versions.json");
            let mut entries = deliveries::array_at(&index)?;
            match query["action"].as_str() {
                Some("folder-versions") => {
                    let offset = query["offset"].as_u64().unwrap_or(0).min(1000) as usize;
                    Ok(
                        json!({"versions":entries.iter().rev().skip(offset).take(40).collect::<Vec<_>>(),"total":entries.len()}),
                    )
                }
                Some("folder-snapshot") => {
                    if !supported(&path) {
                        return Err("请选择资料文件".into());
                    }
                    let digest = stamp(&path)?;
                    if entries
                        .iter()
                        .any(|v| v["path"] == rel && v["digest"] == digest)
                    {
                        return Ok(json!({"saved":true,"existing":true}));
                    }
                    if entries.len() >= 1000 {
                        return Err("此目录的快照索引已满".into());
                    }
                    let raw =
                        read_bounded(File::open(&path).map_err(readable_error)?, 32 * 1024 * 1024)?;
                    if crate::sha256_hex(&raw) != digest {
                        return Err("文件正在变化，请重试".into());
                    }
                    write_atomic(&vault.join(&digest), &raw)?;
                    entries.push(json!({"path":rel,"digest":digest,"at":now(),"size":raw.len()}));
                    write_atomic(
                        &index,
                        &serde_json::to_vec(&entries).map_err(readable_error)?,
                    )?;
                    Ok(json!({"saved":true}))
                }
                _ => {
                    let entry = entries
                        .iter()
                        .find(|v| v["digest"] == query["digest"] && v["path"] == query["original"])
                        .ok_or("快照不存在")?;
                    let digest = entry["digest"]
                        .as_str()
                        .filter(|s| s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit()))
                        .ok_or("快照索引无效")?;
                    let raw = read_bounded(
                        File::open(vault.join(digest)).map_err(readable_error)?,
                        32 * 1024 * 1024,
                    )?;
                    if crate::sha256_hex(&raw) != digest {
                        return Err("快照校验失败".into());
                    }
                    let original = Path::new(entry["path"].as_str().ok_or("快照路径无效")?);
                    let job = job_for(&json!(["restore", room, original, digest]))?;
                    let name = format!(
                        "{}-恢复.{}",
                        original.file_stem().unwrap_or_default().to_string_lossy(),
                        ext(original)
                    );
                    let card = deliveries::publish(
                        root,
                        pair,
                        &json!({"room":room,"job":job,"name":name,"text":"历史版本","format":ext(original)}),
                        Some(raw),
                    )?;
                    Ok(json!({"name":card["name"]}))
                }
            }
        }
        Some("folder-move") => {
            let fallback = vec![json!({"from":rel,"to":query["to"]})];
            let moves = query["moves"].as_array().unwrap_or(&fallback);
            if moves.is_empty() || moves.len() > 50 {
                return Err("每次选择 1–50 个文件".into());
            }
            let mut records = Vec::new();
            let mut occupied = HashSet::new();
            for item in moves {
                let from = item["from"].as_str().ok_or("缺少原路径")?;
                let to = item["to"].as_str().ok_or("缺少目标路径")?;
                let source = resolve(&base, from)?;
                let target = destination(&base, to)?;
                if !supported(&source)
                    || ext(&source) != ext(&target)
                    || target.try_exists().map_err(readable_error)?
                    || !occupied.insert(from.to_lowercase())
                    || !occupied.insert(to.to_lowercase())
                {
                    return Err("来源和目标必须唯一，目标须为同格式且尚未占用的文件名".into());
                }
                records.push(json!({"from":from,"to":to,"digest":stamp(&source)?}));
            }
            let record = json!({"root":base,"moves":records});
            write_atomic(
                &journal,
                &serde_json::to_vec(&record).map_err(readable_error)?,
            )?;
            for op in &records {
                let from = resolve(&base, op["from"].as_str().unwrap())?;
                let to = destination(&base, op["to"].as_str().unwrap())?;
                if stamp(&from)? != op["digest"] {
                    return Err("文件已变化，可撤回本次已移动部分".into());
                }
                if move_new(&from, &to).is_err() {
                    return Err("部分文件未移动。可撤回已完成的移动，再核对目标目录".into());
                }
            }
            Ok(json!({"done":true,"count":records.len()}))
        }
        Some("folder-undo") => {
            let record: Value =
                serde_json::from_slice(&fs::read(&journal).map_err(readable_error)?)
                    .map_err(readable_error)?;
            if record["root"] != json!(base) {
                return Err("授权目录已更换".into());
            }
            let mut undo = Vec::new();
            for op in record["moves"]
                .as_array()
                .ok_or("移动记录无效")?
                .iter()
                .rev()
            {
                let from = destination(&base, op["from"].as_str().ok_or("移动记录无效")?)?;
                let to = destination(&base, op["to"].as_str().ok_or("移动记录无效")?)?;
                if from.try_exists().map_err(readable_error)?
                    && !to.try_exists().map_err(readable_error)?
                {
                    continue;
                }
                normal_folder(&to)?;
                if from.try_exists().map_err(readable_error)? || stamp(&to)? != op["digest"] {
                    return Err("文件已变化或原路径已占用，无法撤回".into());
                }
                undo.push((to, from));
            }
            for (to, from) in undo {
                move_new(&to, &from)?;
            }
            fs::remove_file(journal).map_err(readable_error)?;
            Ok(json!({"done":true}))
        }
        _ => Err("未知工作区操作".into()),
    }
}
fn copy_legacy(source:&Path,dest:&Path,count:&mut usize,depth:u8)->Outcome<()>{
    if depth>32{return Err("旧目录层级过深".into());}
    normal_folder(source)?;
    if !dest.exists(){fs::create_dir(dest).map_err(readable_error)?;}
    normal_folder(dest)?;
    for entry in fs::read_dir(source).map_err(readable_error)?{
        let entry=entry.map_err(readable_error)?;let p=entry.path();
        let name=entry.file_name();if !name.to_str().is_some_and(component){continue;}
        normal_folder(&p)?;
        let to=dest.join(name);
        if p.is_dir(){copy_legacy(&p,&to,count,depth+1)?;continue;}
        if !p.is_file(){continue;}
        if to.exists(){
            normal_folder(&to)?;
            let digest=|path:&Path| file_digest(&mut File::open(path).map_err(readable_error)?,std::io::sink());
            if digest(&p)?!=digest(&to)?{return Err(format!("已有同名不同内容的文件：{}",to.display()));}
            continue;
        }
        let mut tmp=tempfile::NamedTempFile::new_in(dest).map_err(readable_error)?;
        std::io::copy(&mut File::open(&p).map_err(readable_error)?,tmp.as_file_mut()).map_err(readable_error)?;
        tmp.as_file().sync_all().map_err(readable_error)?;tmp.persist_noclobber(&to).map_err(readable_error)?;*count+=1;
    }
    Ok(())
}
pub(super) fn bind(root: &Path, pair: &str, room: &str, path: Option<PathBuf>) -> Outcome<()> {
    let _guard = OPERATIONS.lock().map_err(readable_error)?;
    let cfg = config(root, pair, room)?;
    save_binding(root,&cfg,path)
}
pub(super) fn bind_shared(root:&Path,path:Option<PathBuf>)->Outcome<()>{
    let _guard=OPERATIONS.lock().map_err(readable_error)?;
    save_binding(root,&root.join("assistant-shared-folder.json"),path)
}
fn validate_binding(root:&Path,path:&Path)->Outcome<()>{
    normal_folder(path)?;
    if !path.is_dir() || path.parent().is_none(){return Err("请选择一个资料文件夹".into());}
    fn comparison(p:&Path)->Outcome<PathBuf>{
        let abs=fs::canonicalize(p).map_err(readable_error)?;
        #[cfg(windows)]
        return Ok(PathBuf::from(abs.to_string_lossy().to_lowercase()));
        #[cfg(not(windows))]
        Ok(abs)
    }
    let chosen=comparison(path)?;
    let internal=comparison(root)?;
    if internal.starts_with(&chosen)||chosen.starts_with(&internal){return Err("请选择应用数据目录及其上级目录以外的资料文件夹".into());}
    for protected in ["SystemRoot","ProgramFiles","ProgramFiles(x86)","ProgramW6432"].iter().filter_map(std::env::var_os){
        if comparison(Path::new(&protected)).is_ok_and(|folder|chosen.starts_with(folder)){return Err("不能使用系统或程序安装目录作为工作区".into());}
    }
    Ok(())
}
fn save_binding(root:&Path,cfg:&Path,path:Option<PathBuf>)->Outcome<()>{
    if let Some(path) = path {
        validate_binding(root,&path)?;
        write_atomic(&cfg, &serde_json::to_vec(&path).map_err(readable_error)?)?;
    } else if cfg.exists() {
        fs::remove_file(cfg).map_err(readable_error)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn validates_bindings_and_reports_unavailable_folder(){
        let temp=tempfile::tempdir().unwrap();
        let root=temp.path().join("app");fs::create_dir(&root).unwrap();
        let child=root.join("private");fs::create_dir(&child).unwrap();
        for denied in [&child,&root,&temp.path().to_owned()]{assert!(bind_shared(&root,Some(denied.clone())).is_err());}
        let outside=temp.path().join("docs");fs::create_dir(&outside).unwrap();
        bind_shared(&root,Some(outside.clone())).unwrap();fs::remove_dir(&outside).unwrap();
        let state=folder_status(&root).unwrap();
        assert_eq!(state["path"],json!(outside));assert_eq!(state["custom"],true);assert_eq!(state["exists"],false);assert!(state["issue"].is_string());
        assert!(is_cloud_tag(0x9000301a));assert!(!is_cloud_tag(0xa0000003));assert!(!is_cloud_tag(0xa000000c));
    }
    #[test]
    fn replaces_text_across_xml_character_references() {
        let temp=tempfile::tempdir().unwrap();
        let path=temp.path().join("sample.docx");
        let mut out=zip::ZipWriter::new(File::create(&path).unwrap());
        out.start_file("word/document.xml",zip::write::SimpleFileOptions::default()).unwrap();
        out.write_all(b"<doc><t>A&amp;B&lt;C&#62;</t></doc>").unwrap();
        out.finish().unwrap();
        let (bytes,count)=replace_office(&path,"A&B<C>","Q & R").unwrap();
        assert_eq!(count,1);
        let mut archive=zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
        let mut text=String::new();
        archive.by_name("word/document.xml").unwrap().read_to_string(&mut text).unwrap();
        assert!(text.contains("<t>Q &amp; R</t>"));
    }

    #[test]
    fn paired_workspace_preserves_office_parts_and_supports_verified_undo() {
        let temp = tempfile::tempdir().unwrap();
        let root = temp.path();
        let pair = "a".repeat(64);
        let other = tempfile::tempdir().unwrap();
        bind(root, &pair, "room", Some(other.path().to_owned())).unwrap();
        let file = other.path().join("名单.docx");
        let rows = vec![(1, "阿罗娜 <同伴> 普拉娜".to_owned())];
        fs::write(&file, excerpt_docx(&rows).unwrap()).unwrap();
        let ask = |q: Value| access(root, &pair, &q);
        for illegal in ["../", "C:/Windows", ".settings", "/outside"] {
            assert!(ask(json!({"room":"room","action":"folder-list","path":illegal})).is_err());
        }
        let list = ask(json!({"room":"room","action":"folder-list"})).unwrap();
        assert_eq!(list["items"][0]["name"], "名单.docx");
        let edit = json!({"room":"room","action":"folder-edit","path":"名单.docx","find":"普拉娜","replace":"凯伊"});
        let out = ask(edit.clone()).unwrap();
        assert_eq!(out["count"], 1);
        assert_eq!(out, ask(edit).unwrap());
        let cards = deliveries::artifact_catalog(root, &pair).unwrap();
        let blob = root
            .join("device-files")
            .join(format!("{}.blob", cards[0]["id"].as_str().unwrap()));
        assert!(
            crate::local_docs::shared_document_text(&blob, "docx")
                .unwrap()
                .contains("阿罗娜 <同伴> 凯伊")
        );
        assert!(
            crate::local_docs::shared_document_text(&file, "docx")
                .unwrap()
                .contains("普拉娜")
        );
        ask(json!({"room":"room","action":"folder-snapshot","path":"名单.docx"})).unwrap();
        let v = ask(json!({"room":"room","action":"folder-versions"})).unwrap();
        let restored=ask(json!({"room":"room","action":"folder-restore","original":"名单.docx","digest":v["versions"][0]["digest"]})).unwrap();
        assert!(restored["name"].as_str().unwrap().ends_with("恢复.docx"));
        fs::write(other.path().join("a.txt"), "a").unwrap();
        fs::write(other.path().join("b.txt"), "b").unwrap();
        let batch = json!({"room":"room","action":"folder-move","moves":[{"from":"a.txt","to":"c.txt"},{"from":"b.txt","to":"d.txt"}]});
        ask(batch).unwrap();
        assert!(other.path().join("d.txt").exists());
        ask(json!({"room":"room","action":"folder-undo"})).unwrap();
        assert!(other.path().join("b.txt").exists());
        let op = json!({"room":"room","action":"folder-move","path":"名单.docx","to":"成员.docx"});
        ask(op.clone()).unwrap();
        assert!(!file.exists());
        ask(json!({"room":"room","action":"folder-undo"})).unwrap();
        assert!(file.exists());
        ask(op).unwrap();
        fs::write(other.path().join("成员.docx"), b"updated").unwrap();
        assert!(ask(json!({"room":"room","action":"folder-undo"})).is_err());
    }
}
