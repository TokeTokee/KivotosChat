use crate::{Outcome, readable_error};
use std::path::Path;
use windows::Win32::Storage::IndexServer::*;
use windows::{
    Data::Pdf::{PdfDocument, PdfPageRenderOptions},
    Graphics::Imaging::{BitmapAlphaMode, BitmapDecoder, BitmapPixelFormat},
    Media::Ocr::OcrEngine,
    Storage::{
        FileAccessMode, StorageFile,
        Streams::{IRandomAccessStream, InMemoryRandomAccessStream},
    },
    Win32::System::WinRT::{RO_INIT_MULTITHREADED, RoInitialize, RoUninitialize},
    core::{HSTRING, Interface},
};
struct Apartment;
impl Apartment {
    fn new() -> Outcome<Self> {
        unsafe { RoInitialize(RO_INIT_MULTITHREADED) }.map_err(readable_error)?;
        Ok(Self)
    }
}
impl Drop for Apartment {
    fn drop(&mut self) {
        unsafe { RoUninitialize() }
    }
}

fn apartment_path(path: &Path) -> HSTRING {
    use std::os::windows::ffi::{OsStrExt,OsStringExt};
    let mut wide: Vec<u16> = path.as_os_str().encode_wide().collect();
    let unc:Vec<u16>=r"\\?\UNC\".encode_utf16().collect();
    let local:Vec<u16>=r"\\?\".encode_utf16().collect();
    if wide.starts_with(&unc) {
        wide.splice(..unc.len(), [92u16,92]);
    } else if wide.starts_with(&local) && wide.get(5)==Some(&58) {
        wide.drain(..local.len());
    }
    HSTRING::from(std::ffi::OsString::from_wide(&wide).as_os_str())
}
pub fn filter_text(path: &Path) -> Outcome<String> {
    std::thread::scope(|scope|scope.spawn(||filter_in_apartment(path)).join())
        .map_err(|_|"Windows 文档筛选器已退出".to_string())?
}
fn filter_in_apartment(path: &Path) -> Outcome<String> {
    let _apartment = Apartment::new()?;
    let name = apartment_path(path);
    let mut raw = std::ptr::null_mut();
    // Query.dll is asked for IFilter itself. The selected file remains read-only.
    unsafe { LoadIFilterEx(&name, 0, &IFilter::IID, &mut raw) }
        .map_err(|_| "Windows 未安装此格式的文档筛选器。")?;
    if raw.is_null() {
        return Err("系统未提供文档筛选器。".into());
    }
    let filter = unsafe { IFilter::from_raw(raw) };
    let flags = (IFILTER_INIT_CANON_PARAGRAPHS.0
        | IFILTER_INIT_CANON_SPACES.0
        | IFILTER_INIT_DISABLE_EMBEDDED.0) as u32;
    windows::core::HRESULT(unsafe { filter.Init(flags, &[], &mut 0) })
        .ok()
        .map_err(readable_error)?;
    let mut result = String::new();
    for _ in 0..30000 {
        let mut chunk = STAT_CHUNK::default();
        let hr = windows::core::HRESULT(unsafe { filter.GetChunk(&mut chunk) });
        if hr == FILTER_E_END_OF_CHUNKS {
            return if result.trim().is_empty() {
                Err("筛选器未读取到正文。".into())
            } else {
                Ok(result)
            };
        }
        hr.ok().map_err(readable_error)?;
        if chunk.flags.0 & CHUNK_TEXT.0 == 0 {
            continue;
        }
        let mut units = Vec::new();
        loop {
            let mut buffer = [0u16; 2048];
            let mut count = buffer.len() as u32;
            let code = windows::core::HRESULT(unsafe {
                filter.GetText(&mut count, windows::core::PWSTR(buffer.as_mut_ptr()))
            });
            if code == FILTER_E_NO_MORE_TEXT {
                break;
            }
            code.ok().map_err(readable_error)?;
            if count > buffer.len() as u32 {
                return Err("文档筛选器返回无效长度。".into());
            }
            units.extend_from_slice(&buffer[..count as usize]);
            if result.len() + units.len() > 2 * 1024 * 1024 {
                return Err("文档正文超过 2 MiB。".into());
            }
            if count == 0 || code == FILTER_S_LAST_TEXT {
                break;
            }
        }
        result.push_str(String::from_utf16_lossy(&units).trim_matches('\0'));
        result.push('\n');
    }
    Err("文档分段超过上限。".into())
}

fn recognize(stream: &IRandomAccessStream, engine: &OcrEngine) -> Outcome<String> {
    let run = || -> windows::core::Result<String> {
        stream.Seek(0)?;
        let decoder = BitmapDecoder::CreateAsync(stream)?.join()?;
        let w = decoder.PixelWidth()?;
        let h = decoder.PixelHeight()?;
        let limit = OcrEngine::MaxImageDimension()?;
        if w > limit || h > limit || u64::from(w) * u64::from(h) > 16_000_000 {
            return Err(windows::core::Error::new(
                windows::core::HRESULT(0x80070057u32 as i32),
                "图片过大，请缩小或分割后识别。",
            ));
        }
        let bitmap = decoder
            .GetSoftwareBitmapConvertedAsync(
                BitmapPixelFormat::Bgra8,
                BitmapAlphaMode::Premultiplied,
            )?
            .join()?;
        Ok(engine.RecognizeAsync(&bitmap)?.join()?.Text()?.to_string())
    };
    run().map_err(readable_error)
}
pub fn scan(path: &Path, pdf: bool) -> Outcome<String> {
    std::thread::scope(|scope|scope.spawn(||scan_in_apartment(path,pdf)).join())
        .map_err(|_|"Windows 文字识别线程已退出".to_string())?
}
fn scan_in_apartment(path:&Path,pdf:bool)->Outcome<String> {
    let _apartment = Apartment::new()?;
    let engine = OcrEngine::TryCreateFromUserProfileLanguages()
        .map_err(|_| "Windows 文字识别不可用，请安装所需语言的 OCR 组件。")?;
    let file = StorageFile::GetFileFromPathAsync(&apartment_path(path))
        .map_err(readable_error)?
        .join()
        .map_err(readable_error)?;
    if !pdf {
        let stream = file
            .OpenAsync(FileAccessMode::Read)
            .map_err(readable_error)?
            .join()
            .map_err(readable_error)?;
        return recognize(&stream, &engine);
    }
    let document = PdfDocument::LoadFromFileAsync(&file)
        .map_err(readable_error)?
        .join()
        .map_err(readable_error)?;
    let pages = document.PageCount().map_err(readable_error)?;
    if pages > 80 {
        return Err("本机扫描识别单次最多 80 页，请拆分 PDF。".into());
    }
    let mut sections = Vec::new();
    let mut has_text = false;
    for index in 0..pages {
        let page = document.GetPage(index).map_err(readable_error)?;
        let size = page.Size().map_err(readable_error)?;
        if !(size.Width > 0.0 && size.Height > 0.0) {
            return Err("无效的 PDF 页面尺寸。".into());
        }
        let scale = 2000.0 / size.Width.max(size.Height);
        let options = PdfPageRenderOptions::new().map_err(readable_error)?;
        options
            .SetDestinationWidth((size.Width * scale).round().max(1.0) as u32)
            .map_err(readable_error)?;
        options
            .SetDestinationHeight((size.Height * scale).round().max(1.0) as u32)
            .map_err(readable_error)?;
        let stream = InMemoryRandomAccessStream::new().map_err(readable_error)?;
        page.RenderWithOptionsToStreamAsync(&stream, &options)
            .map_err(readable_error)?
            .join()
            .map_err(readable_error)?;
        let text = recognize(&stream.cast().map_err(readable_error)?, &engine)?;
        has_text |= !text.trim().is_empty();
        sections.push(format!("第 {} 页\n{}", index + 1, text));
        page.Close().map_err(readable_error)?;
    }
    if !has_text {
        return Err("当前识别语言没有从 PDF 中提取到文字。".into());
    }
    Ok(sections.join("\n\n"))
}
