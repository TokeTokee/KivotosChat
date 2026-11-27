use super::*;
use std::{process::{Command, Stdio},io::{BufRead,BufReader}};

// Explicit live check. Only the fixed two-character fixture is submitted.
#[test]
#[ignore = "uses the configured DeepSeek Flash provider for three batches, including any retries"]
fn fixed_flash_scene() {
    let directory=PathBuf::from(std::env::var_os("APPDATA").unwrap()).join("com.mrfeng.kivotoschat.desktop");
    let config:Value=serde_json::from_reader(File::open(directory.join("workspace-v1.json")).unwrap()).unwrap();
    let provider=config["providers"].as_array().unwrap().iter().find(|p|
        p["hasKey"]==true && p["intentModel"].as_str().is_some_and(|m|m.to_lowercase().contains("flash")) &&
        p["base"].as_str().and_then(|b|endpoint(b,"chat/completions").ok()).is_some_and(|u|u.host_str()==Some("api.deepseek.com")))
        .expect("missing configured DeepSeek Flash provider");
    let (id,base,model)=(provider["id"].as_str().unwrap().to_owned(),provider["base"].as_str().unwrap().to_owned(),provider["intentModel"].as_str().unwrap().to_owned());
    drop(config);
    let workspace=Workspace{directory,client:reqwest::Client::builder().connect_timeout(Duration::from_secs(12))
        .redirect(reqwest::redirect::Policy::none()).build().unwrap(),jobs:Mutex::default(),write_lock:Mutex::default(),resetting:AtomicBool::new(false)};
    let mut child=Command::new("node").arg("../tests/fixtures/flash-scene.mts").arg(&model)
        .current_dir(env!("CARGO_MANIFEST_DIR")).stdin(Stdio::piped()).stdout(Stdio::piped()).spawn().unwrap();
    let mut input=child.stdin.take().unwrap();
    let mut requests=0;
    let mut completed=false;
    for line in BufReader::new(child.stdout.take().unwrap()).lines() {
        let item:Value=serde_json::from_str(&line.unwrap()).unwrap();
        if let Some(report)=item.get("report") {
            println!("FLASH_REHEARSAL {}",report);
            completed=true;
            break;
        }
        requests+=1;
        let started=std::time::Instant::now();
        let response = if requests<=7 {
            tauri::async_runtime::block_on(request_reply(&workspace,&id,&base,&model,item["messages"].as_array().unwrap().clone(),
                None,item["stageLines"].as_u64().map(|n|n as u32),false,true,item["shortOptions"]==true,true,false))
        }else{Err("本次试演已到七次请求限额".into())};
        let packet=response.unwrap_or_else(|reason|json!({"error":reason}));
        println!("FLASH_CALL {}",json!({"attempt":requests,"ms":started.elapsed().as_millis(),"usage":packet["usage"],"error":packet["error"]}));
        if std::env::var_os("KIVOTOS_REHEARSAL_TRANSCRIPT").is_some() {
            println!("FIXTURE_OUTPUT {}",packet["text"]);
            if let Some(content)=item["messages"].as_array().and_then(|r|r.last()).and_then(|m|m["content"].as_str()) {
                println!("FIXTURE_DIRECTION {}",content);
            }
        }
        serde_json::to_writer(&mut input,&json!({"id":item["id"],"packet":packet})).unwrap();
        writeln!(input).unwrap();
        input.flush().unwrap();
    }
    drop(input);
    assert!(child.wait().unwrap().success() && completed,"three short batches did not complete");
}
