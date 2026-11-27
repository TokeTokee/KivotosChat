use super::*;
use std::path::{Path, PathBuf};
use std::sync::LazyLock;

// One runner owns a checkpoint. A pause can arrive while an Office/model step is in flight.
static RUNNING: LazyLock<Mutex<HashSet<PathBuf>>> = LazyLock::new(|| Mutex::new(HashSet::new()));

fn read(path: &Path) -> Outcome<Value> {
    serde_json::from_slice(&read_bounded(
        File::open(path).map_err(readable_error)?,
        100000,
    )?)
    .map_err(readable_error)
}
fn save(path: &Path, value: &Value) -> Outcome<()> {
    write_atomic(path, &serde_json::to_vec(value).map_err(readable_error)?)
}
fn scope(root: &Path, pair: &str, room: &str) -> Outcome<PathBuf> {
    let w = crate::read_workspace_file(root)?.ok_or("工作区尚未就绪")?;
    let role = w["conversations"]
        .as_array()
        .and_then(|rs| rs.iter().find(|r| r["id"] == room))
        .ok_or("会话已移除")?;
    if !role["fileAssistantEnabled"]
        .as_bool()
        .unwrap_or(role["desktopTaskRecognition"] == true)
    {
        return Err("请开启本会话文件助手".into());
    }
    workspace_files::folder(root, pair, room)
}
fn digest(base: &Path, rel: &str) -> Outcome<String> {
    let p = workspace_files::resolve(base, rel)?;
    if !p.is_file() {
        return Err("请选择工作区文件".into());
    }
    Ok(crate::sha256_hex(&read_bounded(
        File::open(p).map_err(readable_error)?,
        32 * 1024 * 1024,
    )?))
}
fn step(
    root: &Path,
    pair: &str,
    room: &str,
    input: &str,
    s: &Value,
    client: &reqwest::Client,
) -> Outcome<Value> {
    let mut q = s.clone();
    let op = s["op"].as_str().ok_or("步骤缺少操作")?;
    q["room"] = json!(room);
    q["path"] = json!(input);
    if matches!(op, "analysis" | "transcribe" | "skill") {
        q["action"] = json!("folder-process");
        q["type"] = json!(if op == "skill" { "analysis" } else { op });
        if op == "skill" && s["skillPath"].as_str().unwrap_or("").is_empty() {
            return Err("请选择技能文件".into());
        }
        q["paths"] = json!([input]);
        let mut job = file_jobs::handle(root, client.clone(), pair, &q)?;
        loop {
            match job["state"].as_str() {
                Some("done") if job["path"].is_string() => return Ok(job),
                Some("done") => return Err("未取得上一步产物的实际路径，请重试".into()),
                Some("running") => std::thread::sleep(std::time::Duration::from_millis(350)),
                _ => return Err(job["detail"].as_str().unwrap_or("资料处理失败").into()),
            }
            job = file_jobs::handle(
                root,
                client.clone(),
                pair,
                &json!({"action":"folder-progress","room":room,"job":job["job"]}),
            )?;
        }
    }
    q["action"] = json!(match op {
        "snapshot" => "folder-snapshot",
        "office" => "folder-office",
        "documentTool"=>"folder-document-tool",
        "edit" => "folder-edit",
        "export" => "folder-export",
        _ => return Err("未知的文件操作".into()),
    });
    workspace_files::access(root, pair, &q)
}
fn run(root: &Path, pair: &str, room: &str, dir: &Path, client: &reqwest::Client) -> Outcome<bool> {
    let spec = read(&dir.join("plan.json"))?;
    let steps = spec["steps"].as_array().ok_or("流程未保存")?;
    let status = dir.join("status.json");
    let mut state = read(&status)?;
    loop {
        let index = state["done"].as_u64().ok_or("进度无效")? as usize;
        if index >= steps.len() {
            state["state"] = json!("done");
            save(&status, &state)?;
            return Ok(true);
        }
        {
            let mut active = RUNNING.lock().map_err(readable_error)?;
            if dir.join("pause").exists() {
                state["state"] = json!("paused");
                save(&status, &state)?;
                active.remove(dir);
                return Ok(false);
            }
        }
        let base = scope(root, pair, room)?;
        if json!(base) != spec["base"] {
            return Err("本会话的共享文件夹已更换".into());
        }
        let input = state["path"].as_str().ok_or("缺少上一步的文件")?.to_owned();
        if digest(&base, &input)? != state["digest"] {
            return Err("工作文件已变化，请核对后新建流程".into());
        }
        if steps[index]["op"] == "skill"
            && digest(&base, steps[index]["skillPath"].as_str().unwrap_or(""))?
                != steps[index]["skillDigest"]
        {
            return Err("技能内容已变化，请重新提交流程".into());
        }
        let output = step(root, pair, room, &input, &steps[index], client)?;
        let rel = output["path"].as_str().unwrap_or(&input);
        state["path"] = json!(rel);
        state["name"] = json!(output["name"].as_str().unwrap_or(rel));
        state["digest"] = json!(digest(&base, rel)?);
        state["done"] = json!(index + 1);
        state["state"] = json!("running");
        save(&status, &state)?;
    }
}
fn plan_steps(value:&Value)->Outcome<&Vec<Value>>{
        let steps = value
            .as_array()
            .filter(|s| !s.is_empty() && s.len() <= 24)
            .ok_or("流程支持 1 至 24 个步骤")?;
        if steps.iter().any(|s| {
            !matches!(
                s["op"].as_str(),
                Some(
                    "snapshot" | "documentTool" | "office" | "edit" | "export" | "analysis" | "transcribe" | "skill"
                )
            ) || s.to_string().len() > 5000
        }) {
            return Err("流程中有无效的步骤".into());
        }
    Ok(steps)
}
pub(super) fn handle(
    root: &Path,
    client: reqwest::Client,
    pair: &str,
    q: &Value,
) -> Outcome<Value> {
    let activity=crate::ASSISTANT_ACTIVITY.try_read().map_err(|_|"本机数据正在清除")?;
    let room = q["room"]
        .as_str()
        .filter(|r| valid_id(r))
        .ok_or("请选择会话")?;
    let base = scope(root, pair, room)?;
    let jobs = deliveries::artifact_folder(root, pair)?
        .join(".flows")
        .join(room);
    let action = q["action"].as_str().unwrap_or("");
    if action=="folder-flow-load-template"{
        let relative=q["template"].as_str().filter(|s|s.ends_with(".flow.json")).ok_or("请填写 .flow.json 工作区路径")?;
        let path=workspace_files::resolve(&base,relative)?;
        let manifest:Value=serde_json::from_slice(&read_bounded(File::open(path).map_err(readable_error)?,160000)?).map_err(readable_error)?;
        if manifest["schema"]!="kivotos-file-flow-v1"{return Err("流程插件格式不受支持".into());}
        return Ok(json!({"steps":plan_steps(&manifest["steps"])?}));
    }
    if action=="folder-flow-save-template"{
        let name=q["title"].as_str().map(str::trim).filter(|s|!s.is_empty()&&s.chars().count()<=60).ok_or("请输入流程名称")?;
        let steps=plan_steps(&q["steps"])?;
        let data=serde_json::to_vec_pretty(&json!({"schema":"kivotos-file-flow-v1","steps":steps})).map_err(readable_error)?;
        let id=workspace_files::job_for(&json!([room,name,steps,"template"]))?;
        let item=deliveries::publish(root,pair,&json!({"room":room,"job":id,"format":"json","name":format!("{name}.flow.json"),"text":name}),Some(data))?;
        return Ok(json!({"path":workspace_files::card_path(&item)?}));
    }
    let mut active = RUNNING.lock().map_err(readable_error)?;
    if action == "folder-flow-list" {
        if !jobs.exists() {
            return Ok(json!({"tasks":[]}));
        }
        let mut rows = Vec::new();
        for item in fs::read_dir(jobs).map_err(readable_error)? {
            let dir = item.map_err(readable_error)?.path();
            let status = dir.join("status.json");
            if let Ok(mut v) = read(&status) {
                if active.contains(&dir) && dir.join("pause").exists() {
                    v["state"] = json!("pausing");
                } else if !active.contains(&dir) && v["state"] == "running" {
                    v["state"] = json!("paused");
                }
                rows.push((status.metadata().and_then(|m| m.modified()).ok(), v));
            }
        }
        rows.sort_by_key(|row| std::cmp::Reverse(row.0));
        return Ok(json!({"tasks":rows.into_iter().map(|(_,s)|s).collect::<Vec<_>>()}));
    }
    let (id, dir) = if action == "folder-flow" {
        let path = q["path"].as_str().ok_or("请选择流程的起始文件")?;
        let hash = digest(&base, path)?;
        let steps=plan_steps(&q["steps"])?;
        let mut plan = steps.clone();
        for step in &mut plan {
            if step["op"] == "skill" {
                let rel = step["skillPath"].as_str().ok_or("请输入技能文件路径")?;
                step["skillDigest"] = json!(digest(&base, rel)?);
            }
        }
        let spec = json!({"base":base,"path":path,"digest":hash,"steps":plan});
        let id = workspace_files::job_for(&json!([room, spec]))?;
        let dir = jobs.join(&id);
        if !dir.join("status.json").exists() {
            save(&dir.join("plan.json"), &spec)?;
            save(
                &dir.join("status.json"),
                &json!({"state":"ready","job":id,"done":0,"total":steps.len(),"path":path,"digest":hash}),
            )?;
        }
        (id, dir)
    } else {
        let id = q["job"]
            .as_str()
            .filter(|s| s.len() == 36 && valid_id(s))
            .ok_or("流程编号无效")?;
        (id.to_owned(), jobs.join(id))
    };
    let status = dir.join("status.json");
    if action == "folder-flow-plan" {
        return Ok(json!({"steps":read(&dir.join("plan.json"))?["steps"]}));
    }
    let mut state = read(&status)?;
    if state["state"] == "done" {
        return Ok(state);
    }
    let flag = dir.join("pause");
    if action == "folder-flow-pause" {
        write_atomic(&flag, b"1")?;
        if !active.contains(&dir) {
            state["state"] = json!("paused");
            save(&status, &state)?;
        } else {
            state["state"] = json!("pausing");
        }
        return Ok(state);
    }
    if action == "folder-flow-status" {
        if active.contains(&dir) && flag.exists() {
            state["state"] = json!("pausing");
        } else if !active.contains(&dir) && state["state"] == "running" {
            state["state"] = json!("paused");
        }
        return Ok(state);
    }
    if action != "folder-flow" && action != "folder-flow-resume" {
        return Err("未知的流程操作".into());
    }
    if flag.exists() {
        if action == "folder-flow" {
            state["state"] = json!("paused");
            return Ok(state);
        }
        fs::remove_file(&flag).map_err(readable_error)?;
    }
    if active.contains(&dir) {
        return Ok(state);
    }
    if active.len() >= 3 {
        return Err("已有三项流程在运行".into());
    }
    state["state"] = json!("running");
    state.as_object_mut().unwrap().remove("detail");
    save(&status, &state)?;
    active.insert(dir.clone());
    let root = root.to_owned();
    let pair = pair.to_owned();
    let room = room.to_owned();
    tauri::async_runtime::spawn_blocking(move || {
        let _activity=activity;
        let outcome = run(&root, &pair, &room, &dir, &client);
        if let Ok(mut set) = RUNNING.lock() {
            // A paused runner released its slot under this same lock.
            if matches!(outcome, Ok(false)) {
                return;
            }
            if let Err(e) = outcome {
                let mut v = read(&status).unwrap_or_else(|_| json!({"job":id}));
                v["state"] = json!("failed");
                v["detail"] = json!(e);
                let _ = save(&status, &v);
            }
            set.remove(&dir);
        }
    });
    Ok(state)
}
