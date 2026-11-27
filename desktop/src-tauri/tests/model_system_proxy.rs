use std::io::{BufRead, BufReader, Write};
use std::net::TcpListener;
use std::process::Command;
use std::time::Duration;

// The child sees fixture-only proxy settings. Parallel tests and the user's system keep their configuration.
#[test]
fn native_model_client_uses_https_proxy() {
    const FIXTURE: &str = "KIVOTOS_TEST_MODEL_PROXY_CHILD";
    if std::env::var_os(FIXTURE).is_some() {
        let reply = tauri::async_runtime::block_on(async {
            reqwest::Client::builder().timeout(Duration::from_secs(4)).build().unwrap()
                .get("https://kivotos-test.invalid/v1/models").send().await
        });
        assert!(reply.is_err(), "the test proxy only records the CONNECT request");
        return;
    }
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    listener.set_nonblocking(true).unwrap();
    let address = format!("http://{}", listener.local_addr().unwrap());
    let mut child = Command::new(std::env::current_exe().unwrap())
        .args(["--exact", "native_model_client_uses_https_proxy"])
        .env(FIXTURE, "1").env("HTTPS_PROXY", &address)
        .env_remove("NO_PROXY").spawn().unwrap();
    let deadline = std::time::Instant::now() + Duration::from_secs(8);
    let mut line = String::new();
    while std::time::Instant::now() < deadline {
        if let Ok((mut socket, _)) = listener.accept() {
            socket.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
            BufReader::new(&socket).read_line(&mut line).unwrap();
            socket.write_all(b"HTTP/1.1 502 Fixture\r\nContent-Length: 0\r\n\r\n").unwrap();
            break;
        }
        if child.try_wait().unwrap().is_some() { break; }
        std::thread::sleep(Duration::from_millis(20));
    }
    assert!(child.wait().unwrap().success());
    assert!(line.starts_with("CONNECT kivotos-test.invalid:443 "), "missing local proxy CONNECT");
}
