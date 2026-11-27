use crate::{Outcome, read_bounded, readable_error, write_atomic};
use quick_xml::{Reader, events::Event};
use serde::Serialize;
use std::{fs::File, path::Path};
use tauri::AppHandle;
use tauri_plugin_dialog::DialogExt;
pub(crate) mod edit;
mod office;
mod rtf;
#[cfg(windows)]
mod scan;
pub(crate) mod transcription;

#[tauri::command]
pub async fn save_office_delivery(
    app: AppHandle,
    title: String,
    kind: String,
    encoded: String,
) -> Outcome<bool> {
    use base64::Engine;
    let (part, ext) = match kind.as_str() {
        "docx" => ("word/document.xml", "docx"),
        "pptx" => ("ppt/presentation.xml", "pptx"),
        _ => return Err("不支持的 Office 格式。".into()),
    };
    if encoded.len() > 32 * 1024 * 1024 {
        return Err("导出超过 24 MiB。".into());
    }
    let bytes = base64::engine::general_purpose::STANDARD
        .decode(encoded)
        .map_err(readable_error)?;
    let name = title
        .trim()
        .chars()
        .filter(|c| !c.is_control() && !"<>:/\\|?*\"".contains(*c))
        .take(80)
        .collect::<String>();
    tauri::async_runtime::spawn_blocking(move || {
        let zip = zip::ZipArchive::new(std::io::Cursor::new(&bytes)).map_err(readable_error)?;
        if !zip.file_names().any(|n| n == part)
            || !zip.file_names().any(|n| n == "[Content_Types].xml")
        {
            return Err("Office 包结构无效。".into());
        }
        let Some(path) = app
            .dialog()
            .file()
            .add_filter("Office 副本", &[ext])
            .set_file_name(format!(
                "{}.{ext}",
                if name.is_empty() {
                    "整理结果"
                } else {
                    &name
                }
            ))
            .blocking_save_file()
        else {
            return Ok(false);
        };
        write_atomic(&path.into_path().map_err(readable_error)?, &bytes)?;
        Ok(true)
    })
    .await
    .map_err(readable_error)?
}

const TEXT_LIMIT: u64 = 2 * 1024 * 1024;
const DOCX_LIMIT: u64 = 16 * 1024 * 1024;

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LocalDocument {
    name: String,
    kind: String,
    text: String,
    size: u64,
    encoding: &'static str,
}

fn decode_text(bytes: &[u8]) -> Outcome<(String, &'static str)> {
    if let Some(body) = bytes
        .strip_prefix(b"\xff\xfe")
        .or_else(|| bytes.strip_prefix(b"\xfe\xff"))
    {
        if body.len() % 2 != 0 {
            return Err("UTF-16 文件的字节数无效。".into());
        }
        let words = body
            .chunks_exact(2)
            .map(|part| {
                let pair = [part[0], part[1]];
                if bytes[0] == 255 {
                    u16::from_le_bytes(pair)
                } else {
                    u16::from_be_bytes(pair)
                }
            })
            .collect::<Vec<_>>();
        return String::from_utf16(&words)
            .map(|text| (text, "UTF-16"))
            .map_err(readable_error);
    }
    let body = bytes.strip_prefix(b"\xef\xbb\xbf").unwrap_or(bytes);
    if let Ok(text) = std::str::from_utf8(body) {
        return Ok((text.to_owned(), "UTF-8"));
    }
    let (text, malformed) = encoding_rs::GB18030.decode_without_bom_handling(body);
    if malformed {
        return Err("无法识别编码。请将文件另存为 UTF-8。".into());
    }
    Ok((text.into_owned(), "GB18030"))
}

fn word_text(xml: &[u8]) -> Outcome<String> {
    let mut reader = Reader::from_reader(xml);
    let mut collecting = false;
    let mut output = String::new();
    loop {
        match reader.read_event().map_err(|_| "DOCX 正文结构损坏。")? {
            Event::Start(tag) if tag.local_name().as_ref() == "t" => collecting = true,
            Event::End(tag) if tag.local_name().as_ref() == "t" => collecting = false,
            Event::End(tag) if tag.local_name().as_ref() == "p" => output.push('\n'),
            Event::Empty(tag) if tag.local_name().as_ref() == "tab" => output.push('\t'),
            Event::Empty(tag) if tag.local_name().as_ref() == "br" => output.push('\n'),
            Event::Text(text) if collecting => output.push_str(&text.xml10_content()),
            Event::GeneralRef(reference) if collecting => {
                if let Some(character) = reference.resolve_char_ref().map_err(readable_error)? {
                    output.push(character);
                } else {
                    let name = reference.xml10_content();
                    output.push(match name.as_ref() {
                        "lt" => '<',
                        "gt" => '>',
                        "amp" => '&',
                        "apos" => '\'',
                        "quot" => '"',
                        _ => return Err("DOCX 含不支持的文本实体。".into()),
                    });
                }
            }
            Event::DocType(_) => return Err("DOCX 含不支持的外部文档声明。".into()),
            Event::Eof => break,
            _ => {}
        }
        if output.len() as u64 > TEXT_LIMIT {
            return Err("DOCX 正文超过 2 MiB。".into());
        }
    }
    Ok(output)
}

fn read_document(path: &Path) -> Outcome<LocalDocument> {
    let kind = path
        .extension()
        .and_then(|part| part.to_str())
        .unwrap_or_default()
        .to_ascii_lowercase();
    read_document_kind(path,kind)
}

pub(crate) fn shared_document_text(path:&Path,kind:&str)->Outcome<String>{
    if matches!(kind,"txt"|"md"|"csv"|"tsv"|"log"|"json"){
        let raw=read_bounded(File::open(path).map_err(readable_error)?,4*1024*1024)?;
        let (text,_)=decode_text(&raw)?;
        if text.contains('\0'){return Err("文件含非文本数据。".into());}
        return Ok(text);
    }
    if !matches!(kind,"docx"|"xlsx"|"xls"|"pptx"|"ods"|"rtf"|"zip"|"pdf"|"png"|"jpg"|"jpeg"|"bmp"|"tif"|"tiff"|"ppt"|"doc"){return Err("不支持的共享文件格式。".into());}
    if matches!(kind,"doc"|"ppt"|"pdf") && path.extension().and_then(|v|v.to_str())!=Some(kind){
        let temp=tempfile::tempdir().map_err(readable_error)?;
        let named=temp.path().join(format!("document.{kind}"));
        if std::fs::hard_link(path,&named).is_err(){std::fs::copy(path,&named).map_err(readable_error)?;}
        return Ok(read_document_kind(&named,kind.to_owned())?.text);
    }
    Ok(read_document_kind(path,kind.to_string())?.text)
}

fn read_document_kind(path:&Path,kind:String)->Outcome<LocalDocument>{
    let file = File::open(path).map_err(readable_error)?;
    let size = file.metadata().map_err(readable_error)?.len();
    let (text, encoding) = if kind == "docx" {
        if size > DOCX_LIMIT {
            return Err("DOCX 超过 16 MiB。".into());
        }
        let mut archive = zip::ZipArchive::new(file).map_err(|_| "无法读取 DOCX。")?;
        if archive.len() > 2500 {
            return Err("DOCX 条目过多。".into());
        }
        let body = archive
            .by_name("word/document.xml")
            .map_err(|_| "DOCX 缺少正文。")?;
        (
            word_text(&read_bounded(body, 8 * 1024 * 1024)?)?,
            "Office XML",
        )
    } else if matches!(kind.as_str(), "xlsx" | "xls" | "ods" | "pptx" | "zip") {
        if size > DOCX_LIMIT {
            return Err("资料超过 16 MiB。".into());
        }
        (office::read(path, &kind)?, "Office / ZIP")
    } else if kind == "rtf" {
        (
            rtf::text(&read_bounded(file, 12 * 1024 * 1024)?)?,
            "RTF 正文",
        )
    } else if matches!(kind.as_str(), "doc" | "ppt") {
        if size > 12 * 1024 * 1024 {
            return Err("旧版文档超过 12 MiB。".into());
        }
        #[cfg(windows)]
        {
            (scan::filter_text(path)?, "Windows 文档筛选器")
        }
        #[cfg(not(windows))]
        {
            return Err("此格式使用 Windows 文档筛选器。".into());
        }
    } else if matches!(
        kind.as_str(),
        "pdf" | "png" | "jpg" | "jpeg" | "bmp" | "tif" | "tiff"
    ) {
        if size > 32 * 1024 * 1024 {
            return Err("扫描件超过 32 MiB。".into());
        }
        #[cfg(windows)]
        {
            if kind == "pdf" {
                match scan::filter_text(path) {
                    Ok(text) => (text, "PDF 正文"),
                    Err(_) => (scan::scan(path, true)?, "Windows OCR"),
                }
            } else {
                (scan::scan(path, false)?, "Windows OCR")
            }
        }
        #[cfg(not(windows))]
        {
            return Err("扫描识别需要 Windows。".into());
        }
    } else if matches!(kind.as_str(), "txt" | "md" | "csv" | "tsv" | "json" | "log") {
        decode_text(&read_bounded(file, TEXT_LIMIT)?)?
    } else {
        return Err("文件类型暂不支持。".into());
    };
    if text.contains('\0') || text.trim().is_empty() {
        return Err("文件没有可用的文字正文。".into());
    }
    Ok(LocalDocument {
        name: path
            .file_name()
            .and_then(|part| part.to_str())
            .unwrap_or("本地文件")
            .into(),
        kind,
        text,
        size,
        encoding,
    })
}

#[tauri::command]
pub async fn open_local_document(app: AppHandle) -> Outcome<Option<LocalDocument>> {
    tauri::async_runtime::spawn_blocking(move || {
        let Some(file) = app
            .dialog()
            .file()
            .add_filter(
                "本地资料",
                &[
                    "txt", "md", "csv", "tsv", "json", "log", "docx", "xlsx", "xls", "ods", "pptx",
                    "doc", "ppt", "rtf", "zip", "pdf", "png", "jpg", "jpeg", "bmp", "tif", "tiff",
                ],
            )
            .blocking_pick_file()
        else {
            return Ok(None);
        };
        read_document(&file.into_path().map_err(readable_error)?).map(Some)
    })
    .await
    .map_err(readable_error)?
}

#[tauri::command]
pub async fn save_local_output(app: AppHandle, text: String, kind: String) -> Outcome<bool> {
    if kind == "script-tree" && text.len() as u64 > 1024 * 1024 * 1024 { return Err("脚本树超过 1 GiB。".into()); }
    if text.trim().is_empty() || (kind != "script-tree" && text.len() as u64 > 6 * 1024 * 1024) {
        return Err("输出为空或超过 6 MiB。".into());
    }
    let (name, extension) = match kind.as_str() {
        "script-tree" => ("会话脚本树.json", "json"),
        "refusal-log" => ("会话拒绝记录.json", "json"),
        "request-diagnostics" => ("请求诊断.json", "json"),
        "chapter" => ("章节手记.md", "md"),
        "stage" => ("演出剧本.md", "md"),
        "card" => ("角色卡.json", "json"),
        "summary" => ("文件摘要.md", "md"),
        "text" => ("提取的正文.txt", "txt"),
        "delivery-md" => ("整理报告.md", "md"),
        "delivery-txt" => ("整理结果.txt", "txt"),
        "subtitles" => ("媒体字幕.srt", "srt"),
        _ => return Err("未知的输出类型。".into()),
    };
    tauri::async_runtime::spawn_blocking(move || {
        let Some(file) = app
            .dialog()
            .file()
            .add_filter("输出副本", &[extension])
            .set_file_name(name)
            .blocking_save_file()
        else {
            return Ok(false);
        };
        write_atomic(&file.into_path().map_err(readable_error)?, text.as_bytes())?;
        Ok(true)
    })
    .await
    .map_err(readable_error)?
}

#[tauri::command]
pub async fn save_local_spreadsheet(
    app: AppHandle,
    rows: Option<Vec<Vec<String>>>,
    tables: Option<Vec<office::SheetInput>>,
    title: Option<String>,
    chart: bool,
) -> Outcome<bool> {
    tauri::async_runtime::spawn_blocking(move || {
        let bytes = match (rows, tables) {
            (Some(rows), None) => office::spreadsheet(&rows, chart)?,
            (None, Some(tables)) => office::combined(&tables, chart)?,
            _ => return Err("请选择要导出的表格。".into()),
        };
        let name = title
            .unwrap_or_default()
            .chars()
            .filter(|c| !c.is_control() && !"<>:/\\|?*\"".contains(*c))
            .take(80)
            .collect::<String>();
        let Some(dest) = app
            .dialog()
            .file()
            .add_filter("Excel 工作簿", &["xlsx"])
            .set_file_name(format!(
                "{}.xlsx",
                if name.trim().is_empty() {
                    "数据分析"
                } else {
                    name.trim()
                }
            ))
            .blocking_save_file()
        else {
            return Ok(false);
        };
        write_atomic(&dest.into_path().map_err(readable_error)?, &bytes)?;
        Ok(true)
    })
    .await
    .map_err(readable_error)?
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    #[test]
    fn local_files_decode_bom_gb18030_and_safe_word_text() {
        assert_eq!(decode_text(&[255, 254, 0x2d, 0x4e]).unwrap().0, "中");
        assert_eq!(decode_text(&[0xd6, 0xd0, 0xce, 0xc4]).unwrap().0, "中文");
        let text = word_text(b"<w:d xmlns:w='x'><w:p><w:r><w:t>A &amp; B&#33;</w:t><w:tab/><w:t>C</w:t></w:r></w:p></w:d>").unwrap();
        assert_eq!(text, "A & B!\tC\n");
        assert!(word_text(b"<!DOCTYPE d SYSTEM 'file:///secret'><d/>").is_err());
    }

    #[test]
    fn local_docx_reads_the_saved_package() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("local.docx");
        let mut word = zip::ZipWriter::new(File::create(&path).unwrap());
        word.start_file(
            "word/document.xml",
            zip::write::SimpleFileOptions::default()
                .compression_method(zip::CompressionMethod::Deflated),
        )
        .unwrap();
        word.write_all("<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body><w:p><w:r><w:t>归档确认</w:t></w:r></w:p></w:body></w:document>".as_bytes()).unwrap();
        word.finish().unwrap();
        let document = read_document(&path).unwrap();
        assert_eq!(document.kind, "docx");
        assert_eq!(document.text.trim(), "归档确认");
    }
}
