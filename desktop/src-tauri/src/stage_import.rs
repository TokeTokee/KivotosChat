use std::{collections::HashSet, fs::{self, File}, io::{self,Read}, path::{Path,PathBuf}};
use serde_json::{json,Value};
use tauri::{AppHandle,Manager};
use tauri_plugin_dialog::DialogExt;
use super::{Outcome,readable_error};

fn root(app:&AppHandle)->Outcome<PathBuf>{
    let path=app.path().app_data_dir().map_err(readable_error)?.join("stage-packs");
    #[cfg(debug_assertions)]
    let path=if let Some(dir)=std::env::var_os("KIVOTOS_WORKSPACE_TEST_DIRECTORY"){
        let temp=PathBuf::from(dir).join("stage-packs");
        app.asset_protocol_scope().allow_directory(&temp,true).map_err(readable_error)?;
        temp
    }else{path};
    fs::create_dir_all(&path).map_err(readable_error)?;
    Ok(path)
}
fn safe_id(id:&str)->bool{
    !id.is_empty() && id.len()<=60 && id.as_bytes()[0].is_ascii_alphanumeric() &&
        id.bytes().all(|c|c.is_ascii_lowercase()||c.is_ascii_digit()||b"-_".contains(&c))
}
fn safe_entry(s:&str)->bool{
    if s=="manifest.json" || s=="credits.json" {return true;}
    let Some((stem,extension))=s.rsplit_once('.') else{return false};
    matches!(extension.to_ascii_lowercase().as_str(),"webp"|"jpg"|"jpeg"|"png"|"mp3"|"ogg"|"wav") &&
        stem.split('/').all(|p|!p.is_empty()&&p.bytes().all(|b|b.is_ascii_alphanumeric()||b"-_".contains(&b)))
}
fn metadata(dir:&Path)->Outcome<Value>{
    let raw=fs::read(dir.join("manifest.json")).map_err(|_|"缺少 manifest.json".to_owned())?;
    let m:Value=serde_json::from_slice(&raw).map_err(readable_error)?;
    if !m["id"].as_str().is_some_and(safe_id){return Err("素材包编号无效".into());}
    Ok(json!({"manifest":m,"directory":dir,"token":dir.file_name().and_then(|n|n.to_str())}))
}
fn unpack(file:&Path,root:&Path)->Outcome<Value>{
    let mut zip=zip::ZipArchive::new(File::open(file).map_err(readable_error)?).map_err(readable_error)?;
    if zip.len()>15000{return Err("素材包文件过多".into());}
    let dir=tempfile::Builder::new().prefix("content-").tempdir_in(root).map_err(readable_error)?;
    let mut sum=0u64;
    let mut paths=HashSet::new();
    for i in 0..zip.len(){
        let mut entry=zip.by_index(i).map_err(readable_error)?;
        if entry.is_dir(){continue;}
        let name=entry.name().to_owned();
        if !safe_entry(&name)||!paths.insert(name.clone()){return Err(format!("无效或重复的文件路径：{name}"));}
        let limit=16*1024*1024;
        let size=entry.size();
        if size==0||size>limit || sum+size>2*1024*1024*1024{return Err("素材包文件为空或超过容量限制".into());}
        let path=dir.path().join(&name);
        fs::create_dir_all(path.parent().unwrap()).map_err(readable_error)?;
        let mut out=File::create_new(path).map_err(readable_error)?;
        let copied=io::copy(&mut (&mut entry).take(size+1),&mut out).map_err(readable_error)?;
        if copied!=size{return Err("文件长度不一致".into());}
        sum+=copied;
    }
    let mut preview=metadata(dir.path())?;
    preview["paths"]=json!(paths);
    let _=dir.keep();
    Ok(preview)
}
#[tauri::command]
pub(super) async fn pick_stage_pack(app:AppHandle)->Outcome<Option<Value>>{
    tauri::async_runtime::spawn_blocking(move ||{
        let Some(file)=app.dialog().file().add_filter("互动演出素材包",&["zip"]).blocking_pick_file() else{return Ok(None)};
        unpack(&file.into_path().map_err(readable_error)?,&root(&app)?).map(Some)
    }).await.map_err(readable_error)?
}
#[tauri::command]
pub(super) async fn finish_stage_pack(app:AppHandle,token:String,install:bool)->Outcome<()>{
    tauri::async_runtime::spawn_blocking(move || finish_pack(&app,token,install)).await.map_err(readable_error)?
}
fn finish_pack(app:&AppHandle,token:String,install:bool)->Outcome<()>{
    if !token.strip_prefix("content-").is_some_and(|s|!s.is_empty()&&s.bytes().all(|b|b.is_ascii_alphanumeric())){return Err("素材预览已失效".into());}
    let root=root(&app)?;
    let dir=root.join(&token);
    let m=metadata(&dir)?;
    let pointer=root.join(format!("{}.active",m["manifest"]["id"].as_str().unwrap()));
    let old=fs::read_to_string(&pointer).ok();
    if old.as_deref()==Some(&token){return Ok(());}
    if !install{return fs::remove_dir_all(&dir).map_err(readable_error);}
    let temp=tempfile::NamedTempFile::new_in(&root).map_err(readable_error)?;
    fs::write(temp.path(),&token).map_err(readable_error)?;
    temp.persist(pointer).map_err(readable_error)?;
    if let Some(v)=old.filter(|s|s.starts_with("content-")&&s.bytes().all(|b|b.is_ascii_alphanumeric()||b==b'-')){let _=fs::remove_dir_all(root.join(v));}
    Ok(())
}
#[tauri::command]
pub(super) fn stage_pack_catalog(app:AppHandle)->Outcome<Vec<Value>>{
    let root=root(&app)?;
    let mut packs=vec![];
    for f in fs::read_dir(&root).map_err(readable_error)?.flatten(){
        if f.path().extension().and_then(|s|s.to_str())!=Some("active"){continue;}
        if let Ok(t)=fs::read_to_string(f.path()){
            if t.starts_with("content-")&&t.bytes().all(|b|b.is_ascii_alphanumeric()||b==b'-'){
                if let Ok(m)=metadata(&root.join(t)){packs.push(m);}
            }
        }
    }
    Ok(packs)
}

fn archive_tree(writer:&mut zip::ZipWriter<&mut File>,base:&Path,dir:&Path)->Outcome<()> {
    for entry in fs::read_dir(dir).map_err(readable_error)? {
        let entry=entry.map_err(readable_error)?;
        let kind=entry.file_type().map_err(readable_error)?;
        let path=entry.path();
        if kind.is_dir(){archive_tree(writer,base,&path)?;continue;}
        let name=path.strip_prefix(base).map_err(readable_error)?.to_str().ok_or("素材路径无效")?.replace('\\',"/");
        if !kind.is_file()||!safe_entry(&name){return Err("素材包中有不支持的文件".into());}
        writer.start_file(name,zip::write::SimpleFileOptions::default().compression_method(zip::CompressionMethod::Stored)).map_err(readable_error)?;
        io::copy(&mut File::open(path).map_err(readable_error)?,writer).map_err(readable_error)?;
    }
    Ok(())
}

#[tauri::command]
pub(super) async fn stage_sync_export(app:AppHandle,workspace:tauri::State<'_,super::Workspace>,pack:String,token:String,id:String)->Outcome<Value>{
    workspace.require_writable()?;
    if !safe_id(&pack){return Err("素材包编号无效".into());}
    let (blob,_)=super::device_sync::file_paths(&workspace,&id)?;
    tauri::async_runtime::spawn_blocking(move||{
        let root=root(&app)?;
        if !token.starts_with("content-")||!token.bytes().all(|b|b.is_ascii_alphanumeric()||b==b'-')||
            fs::read_to_string(root.join(format!("{pack}.active"))).map_err(readable_error)?!=token{return Err("素材包已更新，请重试".into());}
        let dir=root.join(token);
        let mut temp=tempfile::NamedTempFile::new_in(blob.parent().ok_or("设备文件目录无效")?).map_err(readable_error)?;
        let mut writer=zip::ZipWriter::new(temp.as_file_mut());
        archive_tree(&mut writer,&dir,&dir)?;writer.finish().map_err(readable_error)?;
        use std::io::Seek;
        temp.as_file_mut().rewind().map_err(readable_error)?;
        let (size,digest)=super::device_sync::file_digest(temp.as_file_mut(),io::sink())?;
        temp.persist_noclobber(blob).map_err(readable_error)?;
        Ok(json!({"size":size,"digest":digest}))
    }).await.map_err(readable_error)?
}
#[tauri::command]
pub(super) async fn stage_sync_preview(app:AppHandle,workspace:tauri::State<'_,super::Workspace>,id:String)->Outcome<Value>{
    workspace.require_writable()?;
    let (blob,_)=super::device_sync::file_paths(&workspace,&id)?;
    tauri::async_runtime::spawn_blocking(move||unpack(&blob,&root(&app)?)).await.map_err(readable_error)?
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write;
    fn archive(path:&Path,files:&[(&str,&[u8])]){
        let mut w=zip::ZipWriter::new(File::create(path).unwrap());
        for (name,bytes) in files{
            w.start_file(*name,zip::write::SimpleFileOptions::default()).unwrap();
            w.write_all(bytes).unwrap();
        }
        w.finish().unwrap();
    }
    #[test]
    fn extracts_to_preview_and_rejects_escape(){
        let root=tempfile::tempdir().unwrap();let file=root.path().join("sample.zip");
        archive(&file,&[("manifest.json",br#"{"id":"demo"}"#),("portraits/a.webp",b"sample")]);
        let p=unpack(&file,root.path()).unwrap();assert_eq!(p["manifest"]["id"],"demo");
        assert!(Path::new(p["directory"].as_str().unwrap()).join("portraits/a.webp").is_file());
        archive(&file,&[("../wrong.webp",b"sample")]);assert!(unpack(&file,root.path()).is_err());
        assert!(!root.path().join("wrong.webp").exists());
    }
    #[test]
    fn delivered_collection_imports_when_supplied(){
        if let Some(zip)=std::env::var_os("KIVOTOS_TEST_STAGE_ZIP"){
            let root=tempfile::tempdir().unwrap();
            let p=unpack(Path::new(&zip),root.path()).unwrap();
            assert!(p["manifest"]["characters"].as_array().unwrap().len()>100);
            assert!(p["manifest"]["shared"].as_array().unwrap().len()>600);
        }
    }
}
