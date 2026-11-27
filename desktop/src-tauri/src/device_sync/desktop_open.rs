use super::*;
use std::{
    path::{Path, PathBuf},
    sync::LazyLock,
};
static LATEST: LazyLock<Mutex<HashMap<String, (u64, String)>>> = LazyLock::new(Default::default);
fn supported(path: &Path) -> bool {
    matches!(
        workspace_files::ext(path).as_str(),
        "docx"
            | "pptx"
            | "xlsx"
            | "pdf"
            | "png"
            | "jpg"
            | "jpeg"
            | "webp"
            | "txt"
            | "md"
            | "csv"
            | "tsv"
            | "log"
            | "json"
            | "html"
            | "htm"
    )
}
#[cfg(windows)]
fn confirm(path: &Path) -> bool {
    use windows_sys::Win32::UI::WindowsAndMessaging::{
        IDYES, MB_DEFBUTTON2, MB_ICONQUESTION, MB_SETFOREGROUND, MB_YESNO, MessageBoxW,
    };
    let parent = std::ptr::null_mut();
    let prompt: Vec<u16> = format!("在这台电脑打开下面的文件？\n\n{}", path.display())
        .encode_utf16()
        .chain(Some(0))
        .collect();
    let title: Vec<u16> = "Wi-Fi 文件助手".encode_utf16().chain(Some(0)).collect();
    unsafe {
        MessageBoxW(
            parent,
            prompt.as_ptr(),
            title.as_ptr(),
            MB_YESNO | MB_ICONQUESTION | MB_SETFOREGROUND | MB_DEFBUTTON2,
        ) == IDYES
    }
}
#[cfg(not(windows))]
fn confirm(_: &Path) -> bool {
    false
}
pub(super) fn open(path: &Path) -> Outcome<()> {
    let windows = PathBuf::from(std::env::var_os("SystemRoot").ok_or("找不到 Windows 目录")?);
    let program = if matches!(
        workspace_files::ext(path).as_str(),
        "txt" | "md" | "tsv" | "log" | "json"
    ) {
        windows.join("System32/notepad.exe")
    } else {
        windows.join("explorer.exe")
    };
    std::process::Command::new(program)
        .arg(path)
        .spawn()
        .map_err(readable_error)?;
    Ok(())
}
pub(super) fn request(
    root: &Path,
    pair: &str,
    room: &str,
    path: &Path,
    q: &Value,
) -> Outcome<Value> {
    let mut tasks = LATEST.lock().map_err(readable_error)?;
    let key = format!("{pair}/{room}");
    let pending = "等待电脑确认";
    if q["action"] == "folder-open-status" {
        return Ok(json!({"state":tasks.get(&key).map(|(_,state)|state.as_str()).unwrap_or("")}));
    }
    if !path.is_file() || !supported(path) {
        return Err("请选择常用文档、文本或图片".into());
    }
    let base = workspace_files::folder(root, pair, room)?;
    let relative = q["path"].as_str().ok_or("请选择文件")?.to_owned();
    let enabled = |r: &Path, room: &str| {
        crate::read_workspace_file(r)
            .ok()
            .flatten()
            .and_then(|w| {
                w["conversations"]
                    .as_array()?
                    .iter()
                    .find(|x| x["id"] == room)
                    .map(|x| {
                        x["fileAssistantEnabled"]
                            .as_bool()
                            .unwrap_or(x["desktopTaskRecognition"] == true)
                    })
            })
            .unwrap_or(false)
    };
    if !enabled(root, room) {
        return Err("请先开启本会话文件助手".into());
    }
    if q["_localDesktop"] == true {
        open(path)?;
        return Ok(json!({"state":"电脑已将打开请求交给应用"}));
    }
    tasks.retain(|_, (t, _)| now().saturating_sub(*t) < 600);
    if tasks.values().any(|(_, v)| v == pending) {
        return Err("电脑上还有一个待确认的打开请求".into());
    }
    let kind = workspace_files::ext(path);
    let path = path.to_owned();
    let root = root.to_owned();
    let pair = pair.to_owned();
    let room = room.to_owned();
    let at = now();
    tasks.insert(key.clone(), (at, pending.to_owned()));
    drop(tasks);
    std::thread::spawn(move || {
        let yes = confirm(&path);
        let result = (|| -> Outcome<String> {
            if !yes {
                return Ok("电脑已取消打开".into());
            }
            if now().saturating_sub(at) >= 600 {
                return Err("打开请求已过期".into());
            }
            if !enabled(&root, &room) || workspace_files::folder(&root, &pair, &room)? != base {
                return Err("会话或文件夹已更改".into());
            }
            let file = workspace_files::resolve(&base, &relative)?;
            if !file.is_file() || workspace_files::ext(&file) != kind {
                return Err("文件已移动".into());
            }
            open(&file)?;
            Ok("电脑已将打开请求交给应用".into())
        })();
        if let Ok(mut states) = LATEST.lock() {
            if states.get(&key).is_some_and(|(t, _)| *t == at) {
                states.insert(key, (at, result.unwrap_or_else(|e| e)));
            }
        }
    });
    Ok(json!({"state":pending}))
}
