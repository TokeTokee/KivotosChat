use super::*;
use reqwest::{Client, Url, redirect::Policy};
use std::{
    net::{IpAddr, ToSocketAddrs},
    path::Path,
    time::Duration,
};

fn public(ip: IpAddr) -> bool {
    match ip {
        IpAddr::V4(v) => {
            let [a, b, c, _] = v.octets();
            !(v.is_private()
                || v.is_loopback()
                || v.is_link_local()
                || v.is_documentation()
                || v.is_broadcast()
                || a == 0
                || a >= 224
                || (a == 100 && (64..=127).contains(&b))
                || (a == 198 && (18..=19).contains(&b))
                || (a == 192 && ((b == 0 && c == 0) || (b == 88 && c == 99))))
        }
        IpAddr::V6(v) => {
            let s = v.segments();
            (s[0] & 0xe000) == 0x2000
                && s[0] != 0x2002
                && !(s[0] == 0x2001 && (s[1] < 0x0200 || s[1] == 0xdb8))
        }
    }
}
fn https(raw: &str) -> Outcome<Url> {
    let u = Url::parse(raw).map_err(|_| "请输入完整的 HTTPS 网址")?;
    if u.scheme() != "https"
        || u.port_or_known_default() != Some(443)
        || !u.username().is_empty()
        || u.password().is_some()
        || u.host_str().is_none()
        || raw.len() > 2048
    {
        return Err("请输入公开网页的 HTTPS 地址".into());
    }
    Ok(u)
}
async fn body(mut response: reqwest::Response, max: usize) -> Outcome<Vec<u8>> {
    if !response.status().is_success() {
        return Err(format!("来源返回 HTTP {}", response.status().as_u16()));
    }
    let mut data = Vec::new();
    while let Some(part) = response.chunk().await.map_err(readable_error)? {
        if part.len() > max - data.len() {
            return Err("来源内容超过单次读取上限".into());
        }
        data.extend_from_slice(&part);
    }
    Ok(data)
}
fn article(html: &str) -> Outcome<(String, String)> {
    let page = dom_query::Document::from(html);
    let title: String = page
        .select("title")
        .first()
        .text()
        .trim()
        .chars()
        .take(100)
        .collect();
    page.select("script,style,template,noscript,nav,footer,iframe,svg,form,aside")
        .remove();
    for selector in ["article", "main", "body"] {
        let s = page.select(selector).first().formatted_text();
        if !s.trim().is_empty() {
            let mut chars = s.trim().chars();
            let mut text: String = chars.by_ref().take(60000).collect();
            if chars.next().is_some() {
                text.push_str("\n\n（正文截至 60000 字）");
            }
            return Ok((title, text));
        }
    }
    Err("页面没有可读取的正文".into())
}
async fn read_page(raw: &str) -> Outcome<(String, String)> {
    let mut url = https(raw)?;
    for _ in 0..4 {
        let host = url
            .host_str()
            .ok_or("缺少网站名称")?
            .trim_matches(['[', ']']);
        let addresses: Vec<_> = (host, 443)
            .to_socket_addrs()
            .map_err(readable_error)?
            .collect();
        if addresses.is_empty() || addresses.iter().any(|v| !public(v.ip())) {
            return Err("网页阅读仅支持公开网站".into());
        }
        let client = Client::builder()
            .redirect(Policy::none())
            .no_proxy()
            .timeout(Duration::from_secs(9))
            .resolve_to_addrs(host, &addresses)
            .build()
            .map_err(readable_error)?;
        let response = client
            .get(url.clone())
            .header("User-Agent", "KivotosChat/0.1")
            .send()
            .await
            .map_err(readable_error)?;
        if response.status().is_redirection() {
            let link = response
                .headers()
                .get("location")
                .and_then(|x| x.to_str().ok())
                .ok_or("网页重定向缺少地址")?;
            url = https(url.join(link).map_err(readable_error)?.as_str())?;
            continue;
        }
        let mime = response
            .headers()
            .get("content-type")
            .and_then(|x| x.to_str().ok())
            .unwrap_or("")
            .to_lowercase();
        if !mime.starts_with("text/html")
            && !mime.starts_with("application/xhtml+xml")
            && !mime.starts_with("text/plain")
        {
            return Err("此地址没有返回网页或纯文本".into());
        }
        let encoding = mime
            .split("charset=")
            .nth(1)
            .and_then(|s| {
                encoding_rs::Encoding::for_label(
                    s.split(';').next()?.trim().trim_matches('"').as_bytes(),
                )
            })
            .unwrap_or(encoding_rs::UTF_8);
        let bytes = body(response, 2 * 1024 * 1024).await?;
        let (text, _, _) = encoding.decode(&bytes);
        let (title, content) = if mime.starts_with("text/plain") {
            (String::new(), text.chars().take(60000).collect())
        } else {
            article(&text)?
        };
        let title = if title.trim().is_empty() {
            "网页摘录".to_owned()
        } else {
            title
        };
        let report = format!("# {title}\n\n来源：{url}\n\n{content}");
        return Ok((title, report));
    }
    Err("网页重定向次数过多".into())
}
async fn search(root: &Path, work: &Value, term: &str) -> Outcome<(String, String)> {
    if term.is_empty() || term.chars().count() > 128 {
        return Err("搜索词限 1 至 128 字".into());
    }
    let provider = work["providers"]
        .as_array()
        .and_then(|all| {
            all.iter()
                .filter(|p| {
                    p["base"]
                        .as_str()
                        .and_then(|s| https(s).ok())
                        .is_some_and(|u| u.host_str() == Some("api.deepseek.com"))
                })
                .max_by_key(|p| p["id"] == work["defaultProvider"])
        })
        .ok_or("请先在电脑的模型设置中配置 DeepSeek 官方 API，或直接输入网页地址")?;
    let client = Client::builder()
        .redirect(Policy::none())
        .timeout(Duration::from_secs(20))
        .build()
        .map_err(readable_error)?;
    let state = Workspace {
        directory: root.to_owned(),
        client: client.clone(),
        write_lock: Default::default(),
        jobs: Default::default(),
        resetting: Default::default(),
    };
    let request = client
        .post("https://api.deepseek.com/v1/tools/search")
        .json(&json!({"query":term,"count":5,"need_content":false}));
    let response = crate::authenticated(
        request,
        &state,
        provider["id"].as_str().ok_or("无效的模型配置")?,
        None,
    )?
    .send()
    .await
    .map_err(readable_error)?;
    let data: Value =
        serde_json::from_slice(&body(response, 512 * 1024).await?).map_err(readable_error)?;
    let mut result = Vec::new();
    for row in data["results"]
        .as_array()
        .ok_or("检索服务没有返回来源列表")?
        .iter()
        .take(5)
    {
        let Some(url) = row["url"].as_str().and_then(|s| https(s).ok()) else {
            continue;
        };
        let title: String = row["title"]
            .as_str()
            .unwrap_or("")
            .chars()
            .take(200)
            .collect();
        let summary: String = row["summary"]
            .as_str()
            .or(row["snippet"].as_str())
            .unwrap_or("")
            .chars()
            .take(1600)
            .collect();
        result.push(format!("## {title}\n{url}\n\n{summary}"));
    }
    if result.is_empty() {
        return Err("没有找到匹配的公开来源".into());
    }
    Ok((format!("网页检索-{term}"), result.join("\n\n")))
}
pub(super) fn handle(root: &Path, pair: &str, room: &str, q: &Value) -> Outcome<Value> {
    let base = workspace_files::folder(root, pair, room)?;
    let work = crate::read_workspace_file(root)?.ok_or("工作区未就绪")?;
    let enabled = |w: &Value| {
        w["conversations"]
            .as_array()
            .and_then(|a| a.iter().find(|r| r["id"] == room))
            .is_some_and(|r| {
                r["fileAssistantEnabled"]
                    .as_bool()
                    .unwrap_or(r["desktopTaskRecognition"] == true)
            })
    };
    if !enabled(&work) {
        return Err("请先开启本会话文件助手".into());
    }
    let keyword = q["keyword"].as_str().unwrap_or("").trim();
    let (title, text) = tauri::async_runtime::block_on(async {
        if q["action"] == "folder-web-read" {
            read_page(keyword).await
        } else {
            search(root, &work, keyword).await
        }
    })?;
    if workspace_files::folder(root, pair, room)? != base
        || !crate::read_workspace_file(root)?.is_some_and(|w| enabled(&w))
    {
        return Err("会话或工作文件夹已更改".into());
    }
    let id = workspace_files::job_for(&json!([
        q["action"],
        room,
        keyword,
        crate::sha256_hex(text.as_bytes())
    ]))?;
    let out = deliveries::publish(
        root,
        pair,
        &json!({"room":room,"job":id,"name":format!("{title}.md"),"format":"md","text":text}),
        None,
    )?;
    Ok(json!({"path":workspace_files::card_path(&out)?}))
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn public_research_keeps_source_text_and_skips_site_chrome() {
        let (_,text)=article("<title>标题</title><nav>导航</nav><article>甲<p>第二段 &amp; 来源</p><script>ignored()</script></article>").unwrap();
        assert!(
            text.contains("第二段 & 来源") && !text.contains("导航") && !text.contains("ignored")
        );
        for address in [
            "127.0.0.1",
            "192.168.1.1",
            "::1",
            "::ffff:127.0.0.1",
            "2002::1",
        ] {
            assert!(!public(address.parse().unwrap()));
        }
        assert!(public("8.8.8.8".parse().unwrap()));
        assert!(https("https://user@example.org/").is_err());
    }
}
