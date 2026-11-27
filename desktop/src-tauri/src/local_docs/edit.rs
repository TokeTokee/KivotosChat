use crate::{Outcome, read_bounded, readable_error, write_atomic};
use serde_json::{Value, json};
use std::{
    collections::BTreeMap,
    fs::File,
    io::{Cursor, Write},
    path::PathBuf,
    sync::Mutex,
};
use tauri::{AppHandle, State};
use tauri_plugin_dialog::DialogExt;
pub struct OfficeSource {
    path: PathBuf,
    bytes: Vec<u8>,
    token: String,
}
#[derive(Default)]
pub struct Editor(pub Mutex<Option<OfficeSource>>);
pub(crate) fn editable(name: &str) -> bool {
    name == "word/document.xml"
        || name == "word/footnotes.xml"
        || name == "word/endnotes.xml"
        || name == "xl/workbook.xml"
        || name == "xl/_rels/workbook.xml.rels"
        || name == "xl/sharedStrings.xml"
        || [
            "word/header",
            "word/footer",
            "ppt/notesSlides/notesSlide",
            "ppt/slideMasters/slideMaster",
            "ppt/slideLayouts/slideLayout",
            "ppt/slides/slide",
            "xl/worksheets/sheet",
            "word/charts/chart",
            "ppt/charts/chart",
            "xl/charts/chart",
        ]
        .iter()
        .any(|prefix| {
            name.strip_prefix(prefix)
                .and_then(|n| n.strip_suffix(".xml"))
                .is_some_and(|n| !n.is_empty() && n.bytes().all(|c| c.is_ascii_digit()))
        })
}
#[tauri::command]
pub async fn open_office_copy(app: AppHandle, editor: State<'_, Editor>) -> Outcome<Option<Value>> {
    let result=tauri::async_runtime::spawn_blocking(move||->Outcome<_>{
        let Some(src)=app.dialog().file().add_filter("Office 副本",&["docx","xlsx","pptx"]).blocking_pick_file() else{return Ok(None)};
        let path=src.into_path().map_err(readable_error)?.canonicalize().map_err(readable_error)?;
        let kind=path.extension().and_then(|s|s.to_str()).unwrap_or("").to_ascii_lowercase();
        if !matches!(kind.as_str(),"docx"|"xlsx"|"pptx"){return Err("请选择现代 Office 文件。".into());}
        let bytes=read_bounded(File::open(&path).map_err(readable_error)?,16*1024*1024)?;
        let token=crate::sha256_hex(&bytes);
        let parts=office_parts(&bytes)?;
        let model=json!({"kind":kind,"name":path.file_name().unwrap_or_default().to_string_lossy(),"token":token,"parts":parts});
        Ok(Some((OfficeSource{path,bytes,token},model)))
    }).await.map_err(readable_error)??;
    if let Some((source, model)) = result {
        *editor.0.lock().map_err(readable_error)? = Some(source);
        Ok(Some(model))
    } else {
        Ok(None)
    }
}
#[tauri::command]
pub async fn save_office_copy(
    app: AppHandle,
    editor: State<'_, Editor>,
    token: String,
    parts: BTreeMap<String, String>,
) -> Outcome<bool> {
    if parts.is_empty()
        || parts.len() > 2500
        || parts.values().map(String::len).sum::<usize>() > 26 * 1024 * 1024
        || parts
            .keys()
            .any(|name| !editable(name) || name.ends_with(".rels"))
    {
        return Err("修改内容无效。".into());
    }
    let (path, bytes) = {
        let lock = editor.0.lock().map_err(readable_error)?;
        let src = lock
            .as_ref()
            .filter(|s| s.token == token)
            .ok_or("源文件已切换，请重新打开。")?;
        (src.path.clone(), src.bytes.clone())
    };
    tauri::async_runtime::spawn_blocking(move || {
        let ext = path.extension().and_then(|p| p.to_str()).unwrap_or("docx");
        let default = format!(
            "{}-副本.{ext}",
            path.file_stem().unwrap_or_default().to_string_lossy()
        );
        let Some(dest) = app
            .dialog()
            .file()
            .add_filter("Office 副本", &[ext])
            .set_file_name(default)
            .blocking_save_file()
        else {
            return Ok(false);
        };
        let dest = dest.into_path().map_err(readable_error)?;
        if dest.canonicalize().ok().as_ref() == Some(&path) {
            return Err("请选择不同于原文件的副本路径。".into());
        }
        if crate::sha256_hex(&read_bounded(
            File::open(&path).map_err(readable_error)?,
            16 * 1024 * 1024,
        )?) != token
        {
            return Err("原文件已变化，请重新打开后核对。".into());
        }
        write_atomic(&dest,&edited_bytes(&bytes,&parts)?)?;
        Ok(true)
    })
    .await
    .map_err(readable_error)?
}

pub(crate) fn office_parts(bytes:&[u8])->Outcome<BTreeMap<String,String>>{
        let mut zip=zip::ZipArchive::new(Cursor::new(bytes)).map_err(readable_error)?;
        if zip.len()>2500{return Err("文档条目过多。".into());}
        if zip.file_names().any(|name|name.to_lowercase().starts_with("_xmlsignatures/")){return Err("这是签名文档，请先在 Office 中另存未签名副本。".into());}
        let mut parts=BTreeMap::new();
        let mut total=0;
        for i in 0..zip.len(){
            let entry=zip.by_index(i).map_err(readable_error)?;let name=entry.name().to_owned();
            if !editable(&name){continue;}
            let raw=read_bounded(entry,8*1024*1024)?;total+=raw.len();
            if total>24*1024*1024{return Err("文档结构超过编辑预算。".into());}
            let xml=String::from_utf8(raw).map_err(readable_error)?;
            if xml.contains("<!DOCTYPE")||xml.contains("<!ENTITY"){return Err("文档含外部 XML 声明。".into());}
            if parts.insert(name,xml).is_some(){return Err("文档存在重名部件。".into());}
        }
        drop(zip);
    Ok(parts)
}
pub(crate) fn edited_bytes(bytes:&[u8],parts:&BTreeMap<String,String>)->Outcome<Vec<u8>>{
    if parts.is_empty()||parts.len()>2500||parts.values().map(String::len).sum::<usize>()>26*1024*1024||
       parts.iter().any(|(n,x)|!editable(n)||n.ends_with(".rels")||x.contains("<!DOCTYPE")||x.contains("<!ENTITY")){return Err("不支持的文档修改".into());}
        let mut reader = zip::ZipArchive::new(Cursor::new(bytes)).map_err(readable_error)?;
        let mut writer = zip::ZipWriter::new(Cursor::new(Vec::new()));
        let mut matched = 0;
        for i in 0..reader.len() {
            let file = reader.by_index(i).map_err(readable_error)?;
            if let Some(xml) = parts.get(file.name()) {
                writer
                    .start_file(
                        file.name(),
                        zip::write::SimpleFileOptions::default()
                            .compression_method(zip::CompressionMethod::Deflated),
                    )
                    .map_err(readable_error)?;
                writer.write_all(xml.as_bytes()).map_err(readable_error)?;
                matched += 1;
            } else {
                writer.raw_copy_file(file).map_err(readable_error)?;
            }
        }
        if matched != parts.len() {
            return Err("原文档部件不匹配。".into());
        }
    Ok(writer.finish().map_err(readable_error)?.into_inner())
}
