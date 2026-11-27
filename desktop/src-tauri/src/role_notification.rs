use crate::{Outcome, Workspace, readable_error,write_atomic};
use base64::{engine::general_purpose::STANDARD,Engine};
use windows::{core::HSTRING,Data::Xml::Dom::XmlDocument,UI::Notifications::{ToastNotification,ToastNotificationManager}};

fn escape(text:&str)->String {
    text.chars().filter(|c| !c.is_control() || *c=='\n').collect::<String>()
        .replace('&',"&amp;").replace('<',"&lt;").replace('>',"&gt;").replace('"',"&quot;")
}
pub fn show(work:&Workspace,app_id:&str,room:&str,title:&str,preview:&str,avatar:Option<&str>,quiet:bool)->Outcome<()>{
    let tag=crate::sha256_hex(room.as_bytes());
    let mut image=String::new();
    if let Some((header,b64))=avatar.and_then(|s|s.split_once(',')){
        let ext=match header {"data:image/png;base64"=>"png","data:image/jpeg;base64"=>"jpg",_=>""};
        if !ext.is_empty() && b64.len()<520000 {
            if let Ok(bytes)=STANDARD.decode(b64) {
                let path=work.directory.join("notification-avatars").join(format!("{}.{}",&tag[..24],ext));
                let _guard=work.write_lock.lock().map_err(readable_error)?;
                work.require_writable()?;
                write_atomic(&path,&bytes)?;
                if let Ok(url)=reqwest::Url::from_file_path(path){
                    image=format!(r#"<image placement="appLogoOverride" hint-crop="circle" src="{}"/>"#,escape(url.as_str()));
                }
            }
        }
    }
    let xml=XmlDocument::new().map_err(readable_error)?;
    let audio=if quiet { r#"<audio silent="true"/>"# } else { "" };
    let body=format!(r#"<toast><visual><binding template="ToastGeneric">{image}<text>{}</text><text>{}</text></binding></visual>{audio}</toast>"#,escape(title),escape(preview));
    xml.LoadXml(&HSTRING::from(body)).map_err(readable_error)?;
    let toast=ToastNotification::CreateToastNotification(&xml).map_err(readable_error)?;
    toast.SetTag(&HSTRING::from(&tag[..16])).map_err(readable_error)?;
    toast.SetGroup(&HSTRING::from("role-messages")).map_err(readable_error)?;
    toast.SetSuppressPopup(quiet).map_err(readable_error)?;
    ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(app_id)).map_err(readable_error)?
        .Show(&toast).map_err(readable_error)
}
