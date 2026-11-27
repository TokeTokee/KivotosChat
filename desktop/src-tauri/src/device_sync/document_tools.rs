use super::*;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::time::{Duration, Instant};

const BINARY: &[u8] = include_bytes!("../../vendor/officecli-1.0.158/officecli.exe");
const HASH: &str = "117545f3bc817d7c6d2e78a62e4f73f75b918ccd61558e404c60949a8cb9fd1f";
static INSTALL: Mutex<()> = Mutex::new(());

fn executable(root: &Path) -> Outcome<PathBuf> {
    let _lock = INSTALL.lock().map_err(readable_error)?;
    let dir = root.join("tools/officecli-1.0.158");
    let path = dir.join("officecli.exe");
    if !File::open(&path)
        .ok()
        .and_then(|mut f| file_digest(&mut f, std::io::sink()).ok())
        .is_some_and(|(_, h)| h == HASH)
    {
        if crate::sha256_hex(BINARY) != HASH {
            return Err("内置 Office 工具校验失败".into());
        }
        write_atomic(&path, BINARY)?;
    }
    for (name, data) in [
        (
            "LICENSE",
            include_bytes!("../../vendor/officecli-1.0.158/LICENSE").as_slice(),
        ),
        (
            "NOTICE",
            include_bytes!("../../vendor/officecli-1.0.158/NOTICE").as_slice(),
        ),
        (
            "THIRD-PARTY-NOTICES.txt",
            include_bytes!("../../vendor/officecli-1.0.158/THIRD-PARTY-NOTICES.txt").as_slice(),
        ),
    ] {
        if !dir.join(name).exists() {
            write_atomic(&dir.join(name), data)?;
        }
    }
    Ok(path)
}

pub(super) fn run(
    root: &Path,
    pair: &str,
    room: &str,
    path: &Path,
    query: &Value,
) -> Outcome<Value> {
    use std::os::windows::process::CommandExt;
    let kind = workspace_files::ext(path);
    if !matches!(kind.as_str(), "docx" | "pptx" | "xlsx") {
        return Err("请选择 Word、Excel 或 PowerPoint 文件".into());
    }
    let mode = query["tool"].as_str().unwrap_or("outline");
    let bytes = read_bounded(File::open(path).map_err(readable_error)?, 32 * 1024 * 1024)?;
    let tmp = tempfile::tempdir().map_err(readable_error)?;
    let local = tmp.path().join(format!("document.{kind}"));
    fs::write(&local, &bytes).map_err(readable_error)?;
    let mut command = Command::new(executable(root)?);
    let pdf = tmp.path().join("document.pdf");
    let value = query["value"].as_str().unwrap_or("");
    let numeric = |key: &str, default: u64, max: u64| -> Outcome<String> {
        let n = query
            .get(key)
            .map(|v| v.as_u64().unwrap_or(0))
            .unwrap_or(default);
        if n == 0 || n > max {
            return Err("表格行列数量超出范围".into());
        }
        Ok(n.to_string())
    };
    let mut revision = false;
    match mode {
        "outline" | "stats" | "issues" | "annotated" | "forms" => {
            command
                .arg("view")
                .arg(&local)
                .args([mode, "--max-lines", "1000"]);
        }
        "pdf" => {
            let browser = ["ProgramFiles(x86)", "ProgramW6432", "LOCALAPPDATA"]
                .iter()
                .filter_map(std::env::var_os)
                .map(|p| PathBuf::from(p).join("Microsoft/Edge/Application/msedge.exe"))
                .find(|p| p.is_file())
                .ok_or("正文 PDF 需要电脑安装 Microsoft Edge")?;
            let text = crate::local_docs::shared_document_text(&local, &kind)?;
            let escaped = text
                .replace('&', "&amp;")
                .replace('<', "&lt;")
                .replace('>', "&gt;");
            let html = tmp.path().join("print.html");
            fs::write(&html,format!(r#"<!doctype html><html lang="zh"><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'"><style>@page{{size:A4;margin:18mm}}body{{font:11pt/1.65 "Microsoft YaHei",sans-serif;white-space:pre-wrap;overflow-wrap:anywhere}}</style><body>{escaped}</body></html>"#)).map_err(readable_error)?;
            command = Command::new(browser);
            command
                .args([
                    "--headless",
                    "--disable-gpu",
                    "--disable-extensions",
                    "--disable-background-networking",
                    "--no-first-run",
                    "--no-pdf-header-footer",
                ])
                .arg(format!(
                    "--user-data-dir={}",
                    tmp.path().join("browser").display()
                ))
                .arg(format!("--print-to-pdf={}", pdf.display()))
                .arg(html);
        }
        "validate" => {
            command.arg("validate").arg(&local);
        }
        "sheet" if kind == "xlsx" => {
            if value.is_empty()
                || value.chars().count() > 31
                || value.contains(['[', ']', ':', '*', '?', '/', '\\'])
            {
                return Err("请输入有效的工作表名称".into());
            }
            command
                .arg("add")
                .arg(&local)
                .args(["/", "--type", "sheet", "--prop"])
                .arg(format!("name={value}"));
            revision = true;
        }
        "slide" if kind == "pptx" => {
            command
                .arg("add")
                .arg(&local)
                .args(["/", "--type", "slide"]);
            revision = true;
        }
        "table" if kind == "docx" => {
            command
                .arg("add")
                .arg(&local)
                .args(["/body", "--type", "table", "--prop"])
                .arg(format!("rows={}", numeric("rows", 3, 150)?))
                .arg("--prop")
                .arg(format!("cols={}", numeric("cols", 3, 40)?));
            revision = true;
        }
        _ => return Err("此文件格式与文档操作不匹配".into()),
    };
    let stdout = tmp.path().join("result.txt");
    let stderr = tmp.path().join("error.txt");
    command
        .current_dir(tmp.path())
        .env("OFFICECLI_NO_AUTO_RESIDENT", "1")
        .env("OFFICECLI_SKIP_UPDATE", "1")
        .creation_flags(0x08000000)
        .stdin(Stdio::null())
        .stdout(File::create(&stdout).map_err(readable_error)?)
        .stderr(File::create(&stderr).map_err(readable_error)?);
    let mut child = crate::managed_child::ManagedChild::spawn(&mut command).map_err(readable_error)?;
    let started = Instant::now();
    let status = loop {
        if let Some(status) = child.try_wait().map_err(readable_error)? {
            break status;
        }
        if started.elapsed() > Duration::from_secs(45)
            || [&stdout, &stderr]
                .into_iter()
                .any(|p| fs::metadata(p).is_ok_and(|m| m.len() > 4 * 1024 * 1024))
        {
            return Err("文档工具超时或输出过大".into());
        }
        std::thread::sleep(Duration::from_millis(70));
    };
    let output = read_bounded(
        File::open(&stdout).map_err(readable_error)?,
        4 * 1024 * 1024,
    )?;
    let out = String::from_utf8_lossy(&output);
    let reported_issues =
        mode == "validate" && status.code() == Some(1) && out.contains("validation error");
    if !status.success() && !reported_issues {
        let raw = read_bounded(
            File::open(&stderr).map_err(readable_error)?,
            4 * 1024 * 1024,
        )?;
        return Err(format!(
            "文档工具未完成：{} {}",
            String::from_utf8_lossy(&raw)
                .chars()
                .take(400)
                .collect::<String>(),
            out.chars().take(400).collect::<String>()
        ));
    }
    let title = match mode {
        "pdf" => "正文版",
        "outline" => "大纲",
        "issues" => "问题检查",
        "validate" => "格式校验",
        "stats" => "文档统计",
        "forms" => "表单",
        "annotated" => "带标注正文",
        "table" => "新增表格",
        "sheet" => "新增工作表",
        _ => "新增幻灯片",
    };
    let base = path.file_stem().unwrap_or_default().to_string_lossy();
    let format = if revision {
        kind.as_str()
    } else if mode == "pdf" {
        "pdf"
    } else {
        "md"
    };
    let id = workspace_files::job_for(&json!([
        room,
        path,
        crate::sha256_hex(&bytes),
        mode,
        value,
        query["rows"],
        query["cols"],
        HASH
    ]))?;
    let report = format!("# {base} · {title}\n\n{}", out.trim());
    let data = if revision {
        Some(read_bounded(
            File::open(&local).map_err(readable_error)?,
            32 * 1024 * 1024,
        )?)
    } else if mode == "pdf" {
        let out = read_bounded(File::open(&pdf).map_err(readable_error)?, 32 * 1024 * 1024)?;
        if !out.starts_with(b"%PDF-") {
            return Err("PDF 导出失败".into());
        }
        Some(out)
    } else {
        None
    };
    if revision && data.as_deref() == Some(&bytes) {
        return Err("工具没有生成改动".into());
    }
    let card = deliveries::publish(
        root,
        pair,
        &json!({"room":room,"job":id,"name":format!("{base}-{title}.{format}"),"format":format,"text":report}),
        data,
    )?;
    Ok(json!({"id":card["id"],"name":card["name"],"path":workspace_files::card_path(&card)?}))
}
