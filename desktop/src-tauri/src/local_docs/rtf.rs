use crate::Outcome;
use encoding_rs::{Encoding, WINDOWS_1252};

#[derive(Clone, Copy)]
struct Group {
    hidden: bool,
    skip_fallback: usize,
    charset: &'static Encoding,
}

fn charset(page: i32) -> Option<&'static Encoding> {
    match page {
        65001 => Some(encoding_rs::UTF_8),
        936 => Some(encoding_rs::GBK),
        950 => Some(encoding_rs::BIG5),
        932 => Some(encoding_rs::SHIFT_JIS),
        949 => Some(encoding_rs::EUC_KR),
        874 | 1250..=1258 => Encoding::for_label(format!("windows-{page}").as_bytes()),
        _ => None,
    }
}

pub fn text(raw: &[u8]) -> Outcome<String> {
    if !raw.starts_with(b"{\\rtf") {
        return Err("文件缺少 RTF 表头。".into());
    }
    let mut state = Group {
        hidden: false,
        skip_fallback: 1,
        charset: WINDOWS_1252,
    };
    let mut stack = Vec::new();
    let mut ansi = Vec::new();
    let mut out = Vec::<u16>::new();
    let mut skip = 0;
    let mut at = 0;
    fn flush(ansi: &mut Vec<u8>, out: &mut Vec<u16>, state: Group) {
        if !ansi.is_empty() {
            if !state.hidden {
                out.extend(
                    state
                        .charset
                        .decode_without_bom_handling(ansi)
                        .0
                        .encode_utf16(),
                );
            }
            ansi.clear();
        }
    }
    fn add_byte(b: u8, ansi: &mut Vec<u8>, skip: &mut usize, state: Group) {
        if *skip > 0 {
            *skip -= 1;
        } else if !state.hidden {
            ansi.push(b);
        }
    }
    while at < raw.len() {
        let ch = raw[at];
        at += 1;
        match ch {
            b'{' => {
                flush(&mut ansi, &mut out, state);
                if stack.len() >= 128 {
                    return Err("RTF 分组过深。".into());
                }
                stack.push(state);
                skip = 0;
            }
            b'}' => {
                flush(&mut ansi, &mut out, state);
                state = stack.pop().ok_or("RTF 分组无效。")?;
                skip = 0;
            }
            b'\r' | b'\n' => {}
            b'\\' => {
                let next = *raw.get(at).ok_or("RTF 转义不完整。")?;
                at += 1;
                if next == b'\'' {
                    let end = at + 2;
                    let hex = std::str::from_utf8(raw.get(at..end).ok_or("RTF 转义不完整。")?)
                        .map_err(|_| "RTF 转义无效。")?;
                    let b = u8::from_str_radix(hex, 16).map_err(|_| "RTF 转义无效。")?;
                    at = end;
                    add_byte(b, &mut ansi, &mut skip, state);
                    continue;
                }
                if matches!(next, b'{' | b'}' | b'\\') {
                    add_byte(next, &mut ansi, &mut skip, state);
                    continue;
                }
                flush(&mut ansi, &mut out, state);
                if !next.is_ascii_alphabetic() {
                    if next == b'*' {
                        state.hidden = true;
                    } else if skip > 0 {
                        skip -= 1;
                    } else if !state.hidden {
                        match next {
                            b'~' => out.push(0x00a0),
                            b'_' => out.push(0x2011),
                            _ => {}
                        }
                    }
                    continue;
                }
                let start = at - 1;
                while raw.get(at).is_some_and(u8::is_ascii_alphabetic) {
                    at += 1;
                }
                let word = &raw[start..at];
                let n = at;
                if raw.get(at) == Some(&b'-') {
                    at += 1;
                }
                while raw.get(at).is_some_and(u8::is_ascii_digit) {
                    at += 1;
                }
                let number = std::str::from_utf8(&raw[n..at])
                    .ok()
                    .and_then(|s| s.parse::<i32>().ok());
                if raw.get(at) == Some(&b' ') {
                    at += 1;
                }
                match word {
                    b"bin" => {
                        let len = number.filter(|n| *n >= 0).ok_or("RTF 内嵌长度无效。")? as usize;
                        at = at
                            .checked_add(len)
                            .filter(|end| *end <= raw.len())
                            .ok_or("RTF 内嵌数据不完整。")?;
                    }
                    b"fonttbl" | b"colortbl" | b"stylesheet" | b"info" | b"pict" | b"object"
                    | b"fldinst" | b"generator" | b"datastore" | b"themedata" | b"shppict"
                    | b"nonshppict" | b"listtable" | b"listoverridetable" => state.hidden = true,
                    b"ansicpg" if !state.hidden => {
                        state.charset = number.and_then(charset).ok_or("RTF 字符集尚不支持。")?;
                    }
                    b"uc" => {
                        state.skip_fallback = number
                            .filter(|n| (0..=32).contains(n))
                            .ok_or("RTF Unicode 兼容长度无效。")?
                            as usize
                    }
                    b"u" if !state.hidden => {
                        let n = number
                            .filter(|n| (-32768..=65535).contains(n))
                            .ok_or("RTF Unicode 字符无效。")?;
                        out.push(n as u16);
                        skip = state.skip_fallback;
                    }
                    _ if !state.hidden => {
                        let c = match word {
                            b"par" | b"line" | b"row" => Some(10),
                            b"tab" | b"cell" => Some(9),
                            b"emdash" => Some(0x2014),
                            b"endash" => Some(0x2013),
                            b"bullet" => Some(0x2022),
                            b"lquote" => Some(0x2018),
                            b"rquote" => Some(0x2019),
                            b"ldblquote" => Some(0x201c),
                            b"rdblquote" => Some(0x201d),
                            _ => None,
                        };
                        if let Some(c) = c {
                            if skip > 0 {
                                skip -= 1;
                            } else {
                                out.push(c);
                            }
                        }
                    }
                    _ => {}
                }
            }
            b => add_byte(b, &mut ansi, &mut skip, state),
        }
        if ansi.len() + out.len() > 2 * 1024 * 1024 {
            return Err("RTF 正文超过 2 MiB。".into());
        }
    }
    if !stack.is_empty() {
        return Err("RTF 分组不完整。".into());
    }
    flush(&mut ansi, &mut out, state);
    Ok(String::from_utf16_lossy(&out))
}

#[cfg(test)]
mod tests {
    #[test]
    fn skips_metadata_and_respects_codepage_unicode_and_escaped_braces() {
        let body=br"{\rtf1\ansi\ansicpg936{\fonttbl{\f0 PrivateFont;}}{\*\generator ignored;}\'c4\'e3\'ba\'c3\par\uc1\u25105?\{ok\}}";
        assert_eq!(super::text(body).unwrap(), "你好\n我{ok}");
    }
}
