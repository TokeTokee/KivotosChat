use super::*;
use base64::{Engine as _, engine::general_purpose::STANDARD};
use std::path::{Path, PathBuf};

static PUBLISH: Mutex<()> = Mutex::new(());
pub(super) fn artifact_folder(root: &Path, pair: &str) -> Outcome<PathBuf> {
    if pair.len() != 64 || !pair.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err("配对标识无效".into());
    }
    Ok(root.join("assistant-workspace").join(pair))
}
pub(super) fn array_at(path: &Path) -> Outcome<Vec<Value>> {
    match File::open(path) {
        Ok(file) => {
            serde_json::from_slice(&read_bounded(file, 96 * 1024 * 1024)?).map_err(readable_error)
        }
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(Vec::new()),
        Err(e) => Err(readable_error(e)),
    }
}
pub(super) fn artifact_catalog(root: &Path, pair: &str) -> Outcome<Value> {
    let dir = artifact_folder(root, pair)?;
    let mut files = array_at(&root.join("device-sync").join(format!("sync_files_{pair}")))?;
    let known: HashSet<String> = files
        .iter()
        .filter_map(|f| f["id"].as_str().map(str::to_owned))
        .collect();
    files.extend(
        array_at(&dir.join("deliveries.json"))?
            .into_iter()
            .filter(|f| f["id"].as_str().is_some_and(|id| !known.contains(id))),
    );
    Ok(Value::Array(files))
}
pub(super) fn room_actor(
    work: &Value,
    room: &Value,
    requested: &str,
    instruction: &str,
) -> Option<Value> {
    if room["kind"] != "group" {
        return Some(json!({"id":room["id"],"name":room["name"]}));
    }
    let roles = work["conversations"].as_array()?;
    let roster: Vec<Value> = room["members"]
        .as_array()?
        .iter()
        .filter_map(|id| {
            let member = roles
                .iter()
                .find(|r| r["id"] == *id && r["world"] == room["world"])
                .or_else(|| room["actorCards"].get(id.as_str()?))?;
            Some(json!({"id":id,"name":member["name"]}))
        })
        .collect();
    roster
        .iter()
        .find(|r| r["id"] == requested)
        .or_else(|| {
            roster.iter().find(|r| {
                r["name"]
                    .as_str()
                    .is_some_and(|n| !n.is_empty() && instruction.contains(&format!("@{n}")))
            })
        })
        .or_else(|| roster.first())
        .cloned()
}
pub(super) fn deliver_artifact(root: &Path, pair: &str, query: &Value) -> Outcome<Value> {
    publish(root, pair, query, None)
}
pub(super) fn publish(
    root: &Path,
    pair: &str,
    query: &Value,
    rendered: Option<Vec<u8>>,
) -> Outcome<Value> {
    let dir = artifact_folder(root, pair)?;
    let room = query["room"]
        .as_str()
        .filter(|s| valid_id(s))
        .ok_or("请选择交付会话")?;
    let job = query["job"]
        .as_str()
        .filter(|s| s.len() == 36 && valid_id(s))
        .ok_or("任务编号无效")?;
    let mut actor = json!({"name":query["actorName"],"id":query["actorId"]});
    if let Some(w) = crate::read_workspace_file(root)? {
        let role = w["conversations"]
            .as_array()
            .and_then(|r| r.iter().find(|r| r["id"] == room))
            .ok_or("交付会话已移除")?;
        actor = room_actor(
            &w,
            role,
            query["actorId"].as_str().unwrap_or(""),
            query["instruction"].as_str().unwrap_or(""),
        )
        .ok_or("请先为群聊添加成员")?;
    }
    let format = query["format"]
        .as_str()
        .filter(|s| {
            matches!(*s, "docx" | "xlsx" | "csv" | "txt" | "md" | "pptx" | "html" | "json")
                || rendered.is_some() && !s.is_empty() && s.bytes().all(|c|c.is_ascii_alphanumeric())
                    && super::workspace_files::supported(std::path::Path::new(&format!("snapshot.{s}")))
        })
        .ok_or("不支持的交付格式")?;
    let input = query["text"]
        .as_str()
        .filter(|s| !s.trim().is_empty() && s.len() <= 4 * 1024 * 1024)
        .ok_or("正文为空或超过 4 MiB")?;
    let name = query["name"].as_str().unwrap_or("文件");
    let stem = Path::new(name)
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("文件")
        .chars()
        .filter(|c| !c.is_control() && !"<>:/\\|?*\"".contains(*c))
        .take(76)
        .collect::<String>();
    let stem = stem.trim_matches([' ', '.']);
    let label = format!("{}.{format}", if stem.is_empty() { "文档" } else { stem });
    // The same submitted job yields the same card, including after both clients restart.
    let key = format!("{pair}/{room}/{job}/{format}");
    let hex = crate::sha256_hex(key.as_bytes());
    let id = format!(
        "{}-{}-{}-{}-{}",
        &hex[..8],
        &hex[8..12],
        &hex[12..16],
        &hex[16..20],
        &hex[20..32]
    );
    let _guard = PUBLISH.lock().map_err(readable_error)?;
    let index = dir.join("deliveries.json");
    let mut rows = array_at(&index)?;
    if let Some(previous) = rows.iter().find(|r| r["id"] == id) {
        let original_name=previous["name"].as_str().ok_or("交付历史缺少文件名")?;
        if Path::new(original_name).file_name().and_then(|n|n.to_str())!=Some(original_name){return Err("交付历史文件名无效".into());}
        let base=fs::canonicalize(super::workspace_files::folder(root,pair,room)?).map_err(readable_error)?;
        let workspace_file=format!("{}-{original_name}",&id[..13]);
        let path=base.join(&workspace_file);
        let blob=root.join("device-files").join(format!("{id}.blob"));
        let read=|p:&Path|->Outcome<Vec<u8>>{
            let data=read_bounded(File::open(p).map_err(readable_error)?,32*1024*1024)?;
            if previous["digest"]!=crate::sha256_hex(&data){return Err("已交付的原件被修改，无法复用旧的交付记录".into());}
            Ok(data)
        };
        if path.try_exists().map_err(readable_error)?{
            let bytes=read(&path)?;
            if !blob.is_file(){write_atomic(&blob,&bytes)?;}
        }else{
            let bytes=read(&blob)?;
            let mut tmp=tempfile::NamedTempFile::new_in(&base).map_err(readable_error)?;
            tmp.write_all(&bytes).map_err(readable_error)?;tmp.as_file().sync_all().map_err(readable_error)?;
            tmp.persist_noclobber(path).map_err(readable_error)?;
        }
        let mut out=previous.clone();
        if out.get("workspaceFile").is_none(){out["workspaceFile"]=json!(workspace_file);}
        return Ok(out);
    }
    if artifact_catalog(root, pair)?
        .as_array()
        .unwrap()
        .iter()
        .filter(|r| r["removed"] != true)
        .count()
        >= 1000
    {
        return Err("工作区文件列表已满".into());
    }
    let bytes = if let Some(data) = rendered {
        data
    } else {
        match format {
            "txt" | "md" => input.as_bytes().to_vec(),
            "html" | "json" => {
                let trimmed = input.trim();
                let clean = if trimmed.starts_with("```") && trimmed.ends_with("```") {
                    trimmed.split_once('\n').map(|(_, rest)| rest.trim_end_matches("```").trim()).unwrap_or(trimmed)
                } else {
                    trimmed
                };
                clean.as_bytes().to_vec()
            }
            "pptx" => {
                let data = query["encoded"]
                    .as_str()
                    .filter(|s| s.len() <= 24 * 1024 * 1024)
                    .ok_or("未收到演示文稿")?;
                let bytes = STANDARD.decode(data).map_err(readable_error)?;
                let zip =
                    zip::ZipArchive::new(std::io::Cursor::new(&bytes)).map_err(readable_error)?;
                if !zip.file_names().any(|n| n == "ppt/presentation.xml") {
                    return Err("演示文稿结构无效".into());
                }
                bytes
            }
            _ => {
                let lines = input
                    .lines()
                    .enumerate()
                    .map(|(i, s)| (i as u64 + 1, s.to_owned()))
                    .collect::<Vec<_>>();
                encode_shared_lines(format, &lines)?
            }
        }
    };
    let digest = crate::sha256_hex(&bytes);
    // Prefix also keeps Windows reserved device names away from filesystem paths.
    let workspace_file = format!("{}-{label}", &id[..13]);
    let path = fs::canonicalize(super::workspace_files::folder(root, pair, room)?)
        .map_err(readable_error)?
        .join(&workspace_file);
    if path.try_exists().map_err(readable_error)? {
        let old = read_bounded(File::open(&path).map_err(readable_error)?, 32 * 1024 * 1024)?;
        if crate::sha256_hex(&old) != digest {
            return Err("工作区中已有同名文件，请检查后重试".into());
        }
    } else {
        let mut tmp =
            tempfile::NamedTempFile::new_in(path.parent().unwrap()).map_err(readable_error)?;
        tmp.write_all(&bytes).map_err(readable_error)?;
        tmp.as_file().sync_all().map_err(readable_error)?;
        tmp.persist_noclobber(&path).map_err(readable_error)?;
    }
    write_atomic(
        &root.join("device-files").join(format!("{id}.blob")),
        &bytes,
    )?;
    let created = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_err(readable_error)?
        .as_millis() as u64;
    let row = json!({"id":id,"room":room,"mode":if query["mode"]=="story"{"story"}else{"dialogue"},"created":created,
        "name":label,"workspaceFile":workspace_file,"workspaceSaved":true,"digest":digest,"size":bytes.len(),"ready":true,"offset":bytes.len(),"owner":"desktop","auto":true,
        "artifact":true,"actorName":actor["name"].as_str().unwrap_or("").chars().take(80).collect::<String>(),
        "actorId":actor["id"].as_str().filter(|s|valid_id(s)).unwrap_or("")});
    rows.push(row.clone());
    write_atomic(&index, &serde_json::to_vec(&rows).map_err(readable_error)?)?;
    Ok(row)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn generated_word_is_saved_synced_and_recovered_once() {
        let temp = tempfile::tempdir().unwrap();
        let root = temp.path();
        let pair = "a".repeat(64);
        let q = json!({"room":"group","job":"01234567-89ab-cdef-0123-456789abcdef","name":"角色名字.txt","format":"docx","text":"阿罗娜\n普拉娜","actorName":"阿罗娜","actorId":"arona"});
        let card = deliver_artifact(root, &pair, &q).unwrap();
        let blob = root
            .join("device-files")
            .join(format!("{}.blob", card["id"].as_str().unwrap()));
        let text = crate::local_docs::shared_document_text(&blob, "docx").unwrap();
        assert!(text.contains("阿罗娜") && text.contains("普拉娜"));
        let file = fs::read_dir(workspace_files::folder(root,&pair,"group").unwrap())
            .unwrap()
            .next()
            .unwrap()
            .unwrap();
        assert_eq!(fs::read(file.path()).unwrap(), fs::read(blob).unwrap());
        assert_eq!(card, deliver_artifact(root, &pair, &q).unwrap());
        assert_eq!(json!([card]), artifact_catalog(root, &pair).unwrap());
        let mut hidden = card.clone();
        hidden["removed"] = json!(true);
        write_atomic(
            &root.join("device-sync").join(format!("sync_files_{pair}")),
            &serde_json::to_vec(&vec![hidden.clone()]).unwrap(),
        )
        .unwrap();
        assert_eq!(json!([hidden]), artifact_catalog(root, &pair).unwrap());
        assert_eq!(json!([]), artifact_catalog(root, &"b".repeat(64)).unwrap());
    }
}
