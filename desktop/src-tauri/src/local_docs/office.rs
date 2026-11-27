use super::{TEXT_LIMIT, decode_text, word_text};
use crate::{Outcome, read_bounded, readable_error};
use calamine::{Reader, open_workbook_auto};
use rust_xlsxwriter::{Chart, ChartType, Format, Workbook};
use std::{fs::File, io::{self,Read}, path::Path};

fn append(output: &mut String, part: &str) -> Outcome<()> {
    if output.len() + part.len() > TEXT_LIMIT as usize {
        return Err("提取文字超过 2 MiB。".into());
    }
    output.push_str(part);
    Ok(())
}

pub fn read(path: &Path, kind: &str) -> Outcome<String> {
    let mut text = String::new();
    if kind == "xls" && path.metadata().map_err(readable_error)?.len() > 16 * 1024 * 1024 {
        return Err("旧版工作簿超过 16 MiB。".into());
    }
    if kind != "xls" {
        let mut archive = zip::ZipArchive::new(File::open(path).map_err(readable_error)?)
            .map_err(readable_error)?;
        if archive.len() > 2500 {
            return Err("文件内条目过多。".into());
        }
        let mut total = 0u64;
        for i in 0..archive.len() {
            let entry = archive.by_index(i).map_err(readable_error)?;
            let remaining = 64 * 1024 * 1024 - total;
            if entry.size() > remaining { return Err("解压后超过 64 MiB。".into()); }
            total += io::copy(&mut entry.take(remaining+1), &mut io::sink()).map_err(readable_error)?;
            if total > 64 * 1024 * 1024 {
                return Err("解压后超过 64 MiB。".into());
            }
        }
        if kind == "pptx" {
            let mut slides = archive
                .file_names()
                .filter_map(|name| {
                    let n = name
                        .strip_prefix("ppt/slides/slide")?
                        .strip_suffix(".xml")?
                        .parse::<u32>()
                        .ok()?;
                    Some((n, name.to_string()))
                })
                .collect::<Vec<_>>();
            slides.sort_by_key(|s| s.0);
            for (n, name) in slides {
                let part = read_bounded(
                    archive.by_name(&name).map_err(readable_error)?,
                    8 * 1024 * 1024,
                )?;
                append(
                    &mut text,
                    &format!("幻灯片部件 {n}\n{}\n", word_text(&part)?),
                )?;
            }
            return Ok(text);
        }
        if kind == "zip" {
            for index in 0..archive.len() {
                let entry = archive.by_index(index).map_err(readable_error)?;
                if entry.is_dir() {
                    continue;
                }
                let name = entry.name().to_string();
                append(&mut text, &format!("{name} · {} B\n", entry.size()))?;
                let ext = Path::new(&name)
                    .extension()
                    .and_then(|v| v.to_str())
                    .unwrap_or("")
                    .to_ascii_lowercase();
                if matches!(ext.as_str(), "txt" | "md" | "csv" | "tsv" | "json" | "log")
                    && entry.size() <= 128 * 1024
                {
                    let bytes = read_bounded(entry, 128 * 1024)?;
                    if let Ok((body, _)) = decode_text(&bytes) {
                        if !body.contains('\0') {
                            append(&mut text, &body)?;
                            append(&mut text, "\n\n")?;
                        }
                    }
                }
            }
            return Ok(text);
        }
    }
    let mut book = open_workbook_auto(path).map_err(readable_error)?;
    for sheet in book.sheet_names() {
        append(&mut text, &format!("工作表 · {sheet}\n"))?;
        let range = book.worksheet_range(&sheet).map_err(readable_error)?;
        if range.width().saturating_mul(range.height()) > 2_000_000 {
            return Err("工作表超过 200 万个单元格。".into());
        }
        for row in range.rows() {
            for (i, cell) in row.iter().enumerate() {
                if i > 0 {
                    append(&mut text, "\t")?;
                }
                append(&mut text, &cell.to_string())?;
            }
            append(&mut text, "\n")?;
        }
    }
    Ok(text)
}

#[derive(serde::Deserialize)]
pub struct SheetInput {
    pub name: String,
    pub rows: Vec<Vec<String>>,
}

fn sheet_name(raw: &str, used: &mut std::collections::HashSet<String>, index: usize) -> String {
    let cleaned = raw
        .chars()
        .filter(|c| !c.is_control() && !"[]:*?/\\".contains(*c))
        .collect::<String>();
    let cleaned = cleaned.trim().trim_matches('\'').trim();
    let default = format!("表格 {index}");
    let base = if cleaned.is_empty() || cleaned.eq_ignore_ascii_case("History") {
        default.as_str()
    } else {
        cleaned
    };
    for n in 1.. {
        let suffix = if n == 1 {
            String::new()
        } else {
            format!(" ({n})")
        };
        let limit = 31 - suffix.len();
        let mut units = 0;
        let prefix: String = base
            .chars()
            .take_while(|c| {
                units += c.len_utf16();
                units <= limit
            })
            .collect();
        let name = format!("{}{suffix}", prefix.trim_end_matches('\''));
        if used.insert(name.to_lowercase()) {
            return name;
        }
    }
    unreachable!()
}

fn write_sheet(
    workbook: &mut Workbook,
    name: &str,
    rows: &[Vec<String>],
    chart: bool,
) -> Outcome<bool> {
    if rows.is_empty()
        || rows.len() > 20001
        || rows.iter().any(|r| r.len() > 64)
        || rows.iter().flatten().map(|s| s.len()).sum::<usize>() > 2 * 1024 * 1024
    {
        return Err("表格上限为 20,001 行、64 列、2 MiB。".into());
    }
    let sheet = workbook.add_worksheet();
    sheet.set_name(name).map_err(readable_error)?;
    let heading = Format::new().set_bold();
    let mut numeric = false;
    for (i, row) in rows.iter().enumerate() {
        for (j, value) in row.iter().enumerate() {
            let ri = i as u32;
            let ci = j as u16;
            if i == 0 {
                sheet
                    .write_string_with_format(ri, ci, value, &heading)
                    .map_err(readable_error)?;
            } else if let Some(number) = value.parse::<f64>().ok().filter(|v| {
                v.is_finite()
                    && (!value.starts_with('0') || value == "0" || value.starts_with("0."))
                    && value.len() <= 15
            }) {
                sheet.write_number(ri, ci, number).map_err(readable_error)?;
                numeric |= j == 1;
            } else {
                sheet.write_string(ri, ci, value).map_err(readable_error)?;
            }
        }
    }
    if chart && numeric {
        let end = (rows.len() - 1) as u32;
        let mut drawing = Chart::new(ChartType::Column);
        drawing
            .add_series()
            .set_categories((name, 1, 0, end, 0))
            .set_values((name, 1, 1, end, 1))
            .set_name((name, 0, 1));
        let col = rows.iter().map(Vec::len).max().unwrap_or(2) as u16 + 1;
        sheet
            .insert_chart(1, col, &drawing)
            .map_err(readable_error)?;
    }
    Ok(numeric)
}

pub fn spreadsheet(rows: &[Vec<String>], chart: bool) -> Outcome<Vec<u8>> {
    let mut book = Workbook::new();
    if !write_sheet(&mut book, "数据", rows, chart)? && chart {
        return Err("绘图需要首行列名、第一列分类及第二列数值。".into());
    }
    book.save_to_buffer().map_err(readable_error)
}

pub fn combined(tables: &[SheetInput], chart: bool) -> Outcome<Vec<u8>> {
    if tables.is_empty()
        || tables.len() > 20
        || tables
            .iter()
            .flat_map(|t| t.rows.iter().flatten())
            .map(String::len)
            .sum::<usize>()
            > 4 * 1024 * 1024
    {
        return Err("每份工作簿最多 20 张表、4 MiB 正文。".into());
    }
    let mut book = Workbook::new();
    let mut names = std::collections::HashSet::new();
    let mut numeric = false;
    for (i, table) in tables.iter().enumerate() {
        let name = sheet_name(&table.name, &mut names, i + 1);
        numeric |= write_sheet(&mut book, &name, &table.rows, chart)?;
    }
    if chart && !numeric {
        return Err("所选表格都没有可用于绘图的数值列。".into());
    }
    book.save_to_buffer().map_err(readable_error)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn multitable_names_survive_roundtrip_and_charts_keep_their_source() {
        let input = ["销售", "销售", "[]", "'", "History", "销售 (2)"].map(|n| SheetInput {
            name: n.into(),
            rows: vec![
                vec!["品项".into(), "数量".into()],
                vec!["A".into(), "7".into()],
            ],
        });
        let bytes = combined(&input, true).unwrap();
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("book.xlsx");
        std::fs::write(&path, &bytes).unwrap();
        let book = open_workbook_auto(&path).unwrap();
        assert_eq!(
            book.sheet_names(),
            [
                "销售",
                "销售 (2)",
                "表格 3",
                "表格 4",
                "表格 5",
                "销售 (2) (2)"
            ]
        );
        let mut zip = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
        let xml = String::from_utf8(
            read_bounded(zip.by_name("xl/charts/chart2.xml").unwrap(), 65536).unwrap(),
        )
        .unwrap();
        assert!(xml.contains("销售 (2)"));
    }
    #[test]
    fn spreadsheet_roundtrip_contains_chart_and_literal_formula() {
        let dir = tempfile::tempdir().unwrap();
        let path = dir.path().join("report.xlsx");
        let rows = vec![
            vec!["日期".into(), "分数".into()],
            vec!["=literal".into(), "42".into()],
        ];
        let bytes = spreadsheet(&rows, true).unwrap();
        std::fs::write(&path, bytes).unwrap();
        let result = read(&path, "xlsx").unwrap();
        assert!(result.contains("=literal\t42"));
        let mut zip = zip::ZipArchive::new(File::open(path).unwrap()).unwrap();
        assert!(zip.by_name("xl/charts/chart1.xml").is_ok());
    }
}
