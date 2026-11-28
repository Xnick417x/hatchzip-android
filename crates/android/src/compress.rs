// Multi-format native archive compression and single-stream/LZ4 extraction.

use std::collections::HashMap;
use std::fs::{self, File};
use std::io::{self, BufReader, BufWriter, Read, Write};
use std::num::NonZeroU64;
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, LazyLock, Mutex};

use anyhow::{Context, Result, anyhow, bail};
use serde::Deserialize;
use zip::unstable::write::FileOptionsExt;

static NEXT_OP_ID: AtomicI64 = AtomicI64::new(1);

pub struct CompressState {
    pub done: AtomicU64,
    pub total: AtomicU64,
    pub stop: AtomicBool,
}

static OPS: LazyLock<Mutex<HashMap<i64, Arc<CompressState>>>> = LazyLock::new(Default::default);

pub fn op_new() -> i64 {
    let id = NEXT_OP_ID.fetch_add(1, Ordering::Relaxed);
    let state = Arc::new(CompressState {
        done: AtomicU64::new(0),
        total: AtomicU64::new(0),
        stop: AtomicBool::new(false),
    });
    OPS.lock().unwrap_or_else(|e| e.into_inner()).insert(id, state);
    id
}

pub fn op_progress(id: i64) -> [i64; 2] {
    match OPS.lock().unwrap_or_else(|e| e.into_inner()).get(&id) {
        Some(s) => [
            s.done.load(Ordering::Relaxed) as i64,
            s.total.load(Ordering::Relaxed) as i64,
        ],
        None => [0, 0],
    }
}

pub fn op_stop(id: i64) {
    if let Some(s) = OPS.lock().unwrap_or_else(|e| e.into_inner()).get(&id) {
        s.stop.store(true, Ordering::Relaxed);
    }
}

pub fn op_free(id: i64) {
    OPS.lock().unwrap_or_else(|e| e.into_inner()).remove(&id);
}

fn state_for(id: i64) -> Arc<CompressState> {
    OPS.lock()
        .unwrap_or_else(|e| e.into_inner())
        .get(&id)
        .cloned()
        .unwrap_or_else(|| {
            Arc::new(CompressState {
                done: AtomicU64::new(0),
                total: AtomicU64::new(0),
                stop: AtomicBool::new(false),
            })
        })
}

fn check_stop(state: &CompressState) -> io::Result<()> {
    if state.stop.load(Ordering::Relaxed) {
        return Err(io::Error::new(io::ErrorKind::Interrupted, "Cancelled"));
    }
    Ok(())
}

struct ProgressReader<R> {
    inner: R,
    state: Arc<CompressState>,
}

impl<R: Read> ProgressReader<R> {
    fn new(inner: R, state: Arc<CompressState>) -> Self {
        Self { inner, state }
    }
}

impl<R: Read> Read for ProgressReader<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        check_stop(&self.state)?;
        let n = self.inner.read(buf)?;
        if n > 0 {
            self.state.done.fetch_add(n as u64, Ordering::Relaxed);
        }
        Ok(n)
    }
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompressRequest {
    pub sources: Vec<String>,
    pub output: String,
    pub format: String,
    #[serde(default = "default_level")]
    pub level: i32,
    pub password: Option<String>,
    #[serde(default)]
    pub encryption: Option<String>,
}

fn default_level() -> i32 {
    6
}

struct InputEntry {
    disk_path: PathBuf,
    archive_path: String,
    is_dir: bool,
}

fn collect_entries(sources: &[PathBuf], state: &CompressState) -> Result<(Vec<InputEntry>, u64)> {
    let mut out = Vec::new();
    let mut total = 0u64;
    for src in sources {
        let name = src
            .file_name()
            .ok_or_else(|| anyhow!("invalid source path {}", src.display()))?
            .to_string_lossy()
            .into_owned();
        walk_source(src, &name, state, &mut out, &mut total)?;
    }
    Ok((out, total))
}

fn walk_source(
    path: &Path,
    rel: &str,
    state: &CompressState,
    out: &mut Vec<InputEntry>,
    total: &mut u64,
) -> Result<()> {
    check_stop(state)?;
    let meta = fs::symlink_metadata(path)
        .with_context(|| format!("reading metadata for {}", path.display()))?;
    if meta.file_type().is_symlink() {
        return Ok(());
    }
    if meta.is_dir() {
        out.push(InputEntry {
            disk_path: path.to_path_buf(),
            archive_path: rel.to_string(),
            is_dir: true,
        });
        let mut children: Vec<PathBuf> = fs::read_dir(path)
            .with_context(|| format!("reading folder {}", path.display()))?
            .filter_map(|e| e.ok().map(|d| d.path()))
            .collect();
        children.sort();
        for child in children {
            let child_name = child.file_name().unwrap_or_default().to_string_lossy();
            let child_rel = format!("{rel}/{child_name}");
            walk_source(&child, &child_rel, state, out, total)?;
        }
    } else if meta.is_file() {
        *total = total.saturating_add(meta.len());
        out.push(InputEntry {
            disk_path: path.to_path_buf(),
            archive_path: rel.to_string(),
            is_dir: false,
        });
    }
    Ok(())
}

fn zstd_level_for(level: i32) -> i32 {
    match level {
        ..=1 => 1,
        2..=3 => 3,
        4..=6 => 6,
        7..=8 => 12,
        _ => 19,
    }
}

fn append_tar<W: Write>(
    builder: &mut tar::Builder<W>,
    entries: &[InputEntry],
    state: &Arc<CompressState>,
) -> Result<()> {
    for entry in entries {
        check_stop(state)?;
        let mut header = tar::Header::new_gnu();
        if entry.is_dir {
            header.set_entry_type(tar::EntryType::Directory);
            header.set_mode(0o755);
            header.set_size(0);
            builder.append_data(&mut header, &entry.archive_path, io::empty())?;
        } else {
            let file = File::open(&entry.disk_path)
                .with_context(|| format!("opening {}", entry.disk_path.display()))?;
            let meta = file.metadata()?;
            header.set_entry_type(tar::EntryType::Regular);
            header.set_mode(0o644);
            header.set_size(meta.len());
            if let Ok(mtime) = meta
                .modified()
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).map_err(io::Error::other))
            {
                header.set_mtime(mtime.as_secs());
            }
            let mut reader = ProgressReader::new(BufReader::new(file), state.clone());
            builder.append_data(&mut header, &entry.archive_path, &mut reader)?;
        }
    }
    Ok(())
}

fn write_zip(tmp: &Path, entries: &[InputEntry], req: &CompressRequest, state: &Arc<CompressState>) -> Result<()> {
    let file = File::create(tmp)?;
    let mut writer = zip::ZipWriter::new(BufWriter::new(file));
    let method = if req.level <= 0 {
        zip::CompressionMethod::Stored
    } else {
        zip::CompressionMethod::Deflated
    };
    let mut file_opts = zip::write::SimpleFileOptions::default().compression_method(method);
    if req.level > 0 {
        file_opts = file_opts.compression_level(Some(i64::from(req.level.clamp(1, 9))));
    }
    if let Some(pw) = req.password.as_deref().filter(|p| !p.is_empty()) {
        file_opts = match req.encryption.as_deref().unwrap_or("aes256") {
            "aes128" => file_opts.with_aes_encryption(zip::AesMode::Aes128, pw),
            "zipcrypto" => file_opts
                .with_deprecated_encryption(pw.as_bytes())
                .map_err(|e| anyhow!("configuring ZipCrypto encryption: {e}"))?,
            _ => file_opts.with_aes_encryption(zip::AesMode::Aes256, pw),
        };
    }
    for entry in entries {
        check_stop(state)?;
        if entry.is_dir {
            writer.add_directory(
                format!("{}/", entry.archive_path),
                zip::write::SimpleFileOptions::default(),
            )?;
        } else {
            writer.start_file(&entry.archive_path, file_opts)?;
            let src = File::open(&entry.disk_path)?;
            let mut reader = ProgressReader::new(BufReader::new(src), state.clone());
            io::copy(&mut reader, &mut writer)?;
        }
    }
    writer.finish()?;
    Ok(())
}

fn write_7z(tmp: &Path, entries: &[InputEntry], req: &CompressRequest, state: &Arc<CompressState>) -> Result<()> {
    let mut writer = sevenz_rust2::ArchiveWriter::create(tmp)
        .map_err(|e| anyhow!("creating 7z archive: {e}"))?;
    let codec: sevenz_rust2::EncoderConfiguration = if req.level <= 0 {
        sevenz_rust2::EncoderMethod::COPY.into()
    } else {
        sevenz_rust2::encoder_options::Lzma2Options::from_level(req.level.clamp(1, 9) as u32).into()
    };
    if let Some(pw) = req.password.as_deref().filter(|p| !p.is_empty()) {
        writer.set_content_methods(vec![
            sevenz_rust2::encoder_options::AesEncoderOptions::new(sevenz_rust2::Password::new(pw)).into(),
            codec,
        ]);
        writer.set_encrypt_header(req.encryption.as_deref() != Some("aes256_no_headers"));
    } else {
        writer.set_content_methods(vec![codec]);
    }
    for entry in entries {
        check_stop(state)?;
        if entry.is_dir {
            writer
                .push_archive_entry::<&[u8]>(
                    sevenz_rust2::ArchiveEntry::new_directory(&entry.archive_path),
                    None,
                )
                .map_err(|e| anyhow!("adding folder {}: {e}", entry.archive_path))?;
        } else {
            let src = File::open(&entry.disk_path)?;
            let reader = ProgressReader::new(BufReader::new(src), state.clone());
            writer
                .push_archive_entry(
                    sevenz_rust2::ArchiveEntry::new_file(&entry.archive_path),
                    Some(reader),
                )
                .map_err(|e| anyhow!("adding file {}: {e}", entry.archive_path))?;
        }
    }
    writer.finish().map_err(|e| anyhow!("finishing 7z archive: {e}"))?;
    Ok(())
}

fn write_single_stream(
    tmp: &Path,
    sources: &[PathBuf],
    format: &str,
    level: i32,
    state: &Arc<CompressState>,
) -> Result<()> {
    if sources.len() != 1 || !sources[0].is_file() {
        bail!("format {format} only supports compressing a single file");
    }
    let src = File::open(&sources[0])?;
    state.total.store(src.metadata()?.len(), Ordering::Relaxed);
    let mut reader = ProgressReader::new(BufReader::new(src), state.clone());
    let out = BufWriter::new(File::create(tmp)?);
    match format {
        "gz" => {
            let mut enc = flate2::write::GzEncoder::new(out, flate2::Compression::new(level.clamp(0, 9) as u32));
            io::copy(&mut reader, &mut enc)?;
            enc.finish()?;
        }
        "bz2" => {
            let mut enc = bzip2::write::BzEncoder::new(out, bzip2::Compression::new(level.clamp(1, 9) as u32));
            io::copy(&mut reader, &mut enc)?;
            enc.finish()?;
        }
        "xz" => {
            let mut opts = lzma_rust2::XzOptions::with_preset(level.clamp(0, 9) as u32);
            opts.set_block_size(NonZeroU64::new(8 << 20));
            let mut enc = lzma_rust2::XzWriter::new(out, opts)?;
            io::copy(&mut reader, &mut enc)?;
            enc.finish()?;
        }
        "zst" => {
            let mut enc = zstd::stream::write::Encoder::new(out, zstd_level_for(level))?;
            enc.set_parameter(zstd::zstd_safe::CParameter::ChecksumFlag(true))?;
            io::copy(&mut reader, &mut enc)?;
            enc.finish()?;
        }
        "lz4" => {
            let mut enc = lz4_flex::frame::FrameEncoder::new(out);
            io::copy(&mut reader, &mut enc)?;
            enc.finish()?;
        }
        other => bail!("unsupported format: {other}"),
    }
    Ok(())
}

pub fn compress_run(request_json: &str, op_id: i64) -> Result<bool> {
    let req: CompressRequest =
        serde_json::from_str(request_json).context("invalid compression request")?;
    if req.sources.is_empty() {
        bail!("no source files provided");
    }
    let output = PathBuf::from(&req.output);
    if output.exists() {
        bail!("{} already exists", output.display());
    }
    let parent = output.parent().ok_or_else(|| anyhow!("invalid output path"))?;
    let name = output.file_name().unwrap_or_default().to_string_lossy();
    let tmp = parent.join(format!(".{name}.hatchzip-compress"));
    let state = state_for(op_id);
    let sources: Vec<PathBuf> = req.sources.iter().map(PathBuf::from).collect();
    let fmt = req.format.to_ascii_lowercase();

    let res = (|| -> Result<()> {
        if matches!(fmt.as_str(), "gz" | "bz2" | "xz" | "zst" | "lz4") {
            return write_single_stream(&tmp, &sources, &fmt, req.level, &state);
        }
        let (entries, total) = collect_entries(&sources, &state)?;
        state.total.store(total, Ordering::Relaxed);
        match fmt.as_str() {
            "zip" => write_zip(&tmp, &entries, &req, &state)?,
            "7z" => write_7z(&tmp, &entries, &req, &state)?,
            "tar" => {
                let mut builder = tar::Builder::new(BufWriter::new(File::create(&tmp)?));
                append_tar(&mut builder, &entries, &state)?;
                builder.finish()?;
            }
            "tar.gz" => {
                let enc = flate2::write::GzEncoder::new(
                    BufWriter::new(File::create(&tmp)?),
                    flate2::Compression::new(req.level.clamp(0, 9) as u32),
                );
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.bz2" => {
                let enc = bzip2::write::BzEncoder::new(
                    BufWriter::new(File::create(&tmp)?),
                    bzip2::Compression::new(req.level.clamp(1, 9) as u32),
                );
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.xz" => {
                let mut opts = lzma_rust2::XzOptions::with_preset(req.level.clamp(0, 9) as u32);
                opts.set_block_size(NonZeroU64::new(8 << 20));
                let enc = lzma_rust2::XzWriter::new(BufWriter::new(File::create(&tmp)?), opts)?;
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.zst" => {
                let mut enc = zstd::stream::write::Encoder::new(
                    BufWriter::new(File::create(&tmp)?),
                    zstd_level_for(req.level),
                )?;
                enc.set_parameter(zstd::zstd_safe::CParameter::ChecksumFlag(true))?;
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            "tar.lz4" => {
                let enc = lz4_flex::frame::FrameEncoder::new(BufWriter::new(File::create(&tmp)?));
                let mut builder = tar::Builder::new(enc);
                append_tar(&mut builder, &entries, &state)?;
                builder.into_inner()?.finish()?;
            }
            other => bail!("unsupported format: {other}"),
        }
        Ok(())
    })();

    if let Err(e) = res {
        let _ = fs::remove_file(&tmp);
        return Err(e);
    }
    fs::rename(&tmp, &output).with_context(|| format!("renaming output to {}", output.display()))?;
    Ok(true)
}

fn safe_rel_path(raw: &Path) -> Result<PathBuf> {
    let mut clean = PathBuf::new();
    for comp in raw.components() {
        match comp {
            Component::Normal(p) => clean.push(p),
            Component::CurDir => {}
            _ => bail!("unsafe archive path {}", raw.display()),
        }
    }
    if clean.as_os_str().is_empty() {
        bail!("empty archive path");
    }
    Ok(clean)
}

fn unpack_tar_stream<R: Read>(reader: R, out_dir: &Path, state: &CompressState) -> Result<()> {
    fs::create_dir_all(out_dir)?;
    let mut archive = tar::Archive::new(reader);
    for entry in archive.entries()? {
        check_stop(state)?;
        let mut entry = entry?;
        let rel = safe_rel_path(&entry.path()?)?;
        let target = out_dir.join(&rel);
        if entry.header().entry_type().is_dir() {
            fs::create_dir_all(&target)?;
        } else if entry.header().entry_type().is_file() {
            if let Some(p) = target.parent() {
                fs::create_dir_all(p)?;
            }
            let mut out = BufWriter::new(File::create(&target)?);
            io::copy(&mut entry, &mut out)?;
            out.flush()?;
        }
    }
    Ok(())
}

pub fn extract_extra(archive_path: &str, output_dir: &str, op_id: i64) -> Result<String> {
    let archive = PathBuf::from(archive_path);
    let out_dir = PathBuf::from(output_dir);
    let state = state_for(op_id);
    let file = File::open(&archive).with_context(|| format!("opening {}", archive.display()))?;
    state.total.store(file.metadata()?.len(), Ordering::Relaxed);
    let name = archive
        .file_name()
        .ok_or_else(|| anyhow!("invalid archive name"))?
        .to_string_lossy()
        .to_string();
    let lower = name.to_ascii_lowercase();
    let reader = ProgressReader::new(BufReader::new(file), state.clone());

    if lower.ends_with(".tar.lz4") || lower.ends_with(".tlz4") {
        let dec = lz4_flex::frame::FrameDecoder::new(reader);
        unpack_tar_stream(dec, &out_dir, &state)?;
        return Ok(out_dir.to_string_lossy().into_owned());
    }

    let suffix = [".gz", ".bz2", ".xz", ".zst", ".lz4"]
        .into_iter()
        .find(|ext| lower.ends_with(ext))
        .ok_or_else(|| anyhow!("unsupported compressed file: {name}"))?;
    let out_name = name
        .get(..name.len().saturating_sub(suffix.len()))
        .filter(|s| !s.is_empty())
        .unwrap_or("extracted");
    fs::create_dir_all(&out_dir)?;
    let target = out_dir.join(out_name);
    let tmp = out_dir.join(format!(".{out_name}.hatchzip-extract"));
    let res = (|| -> Result<()> {
        let mut out = BufWriter::new(File::create(&tmp)?);
        match suffix {
            ".gz" => {
                let mut dec = flate2::read::GzDecoder::new(reader);
                io::copy(&mut dec, &mut out)?;
            }
            ".bz2" => {
                let mut dec = bzip2::read::BzDecoder::new(reader);
                io::copy(&mut dec, &mut out)?;
            }
            ".xz" => {
                let mut dec = lzma_rust2::XzReader::new(reader, true);
                io::copy(&mut dec, &mut out)?;
            }
            ".zst" => {
                let mut dec = zstd::stream::read::Decoder::new(reader)?;
                io::copy(&mut dec, &mut out)?;
            }
            ".lz4" => {
                let mut dec = lz4_flex::frame::FrameDecoder::new(reader);
                io::copy(&mut dec, &mut out)?;
            }
            _ => unreachable!(),
        }
        out.flush()?;
        Ok(())
    })();
    if let Err(e) = res {
        let _ = fs::remove_file(&tmp);
        return Err(e);
    }
    fs::rename(&tmp, &target)?;
    Ok(target.to_string_lossy().into_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_dir(root: &Path) -> PathBuf {
        let src = root.join("sample");
        fs::create_dir_all(src.join("sub")).unwrap();
        fs::write(src.join("hello.txt"), b"hello hatchzip world").unwrap();
        fs::write(src.join("sub/data.bin"), vec![42u8; 4096]).unwrap();
        src
    }

    #[test]
    fn compresses_all_multi_file_formats() {
        let tmp = tempfile::tempdir().unwrap();
        let src = sample_dir(tmp.path());
        for (fmt, ext, pw, enc) in [
            ("zip", "out.zip", None, None),
            ("zip", "locked-aes256.zip", Some("secret123"), Some("aes256")),
            ("zip", "locked-aes128.zip", Some("secret123"), Some("aes128")),
            ("zip", "locked-legacy.zip", Some("secret123"), Some("zipcrypto")),
            ("7z", "out.7z", None, None),
            ("7z", "locked.7z", Some("secret123"), Some("aes256")),
            ("tar", "out.tar", None, None),
            ("tar.gz", "out.tar.gz", None, None),
            ("tar.bz2", "out.tar.bz2", None, None),
            ("tar.xz", "out.tar.xz", None, None),
            ("tar.zst", "out.tar.zst", None, None),
            ("tar.lz4", "out.tar.lz4", None, None),
        ] {
            let out = tmp.path().join(ext);
            let req = serde_json::json!({
                "sources": [src.to_string_lossy()],
                "output": out.to_string_lossy(),
                "format": fmt,
                "level": 3,
                "password": pw,
                "encryption": enc,
            })
            .to_string();
            let id = op_new();
            compress_run(&req, id).unwrap();
            assert!(out.exists(), "missing output for {fmt}");
            assert!(fs::metadata(&out).unwrap().len() > 0);
            op_free(id);
        }

        // Verify tar.lz4 round-trip extraction.
        let unpack = tmp.path().join("unpacked-lz4");
        let id = op_new();
        extract_extra(
            &tmp.path().join("out.tar.lz4").to_string_lossy(),
            &unpack.to_string_lossy(),
            id,
        )
        .unwrap();
        op_free(id);
        assert_eq!(
            fs::read(unpack.join("sample/hello.txt")).unwrap(),
            b"hello hatchzip world"
        );
    }

    #[test]
    fn compresses_and_extracts_single_file_formats() {
        let tmp = tempfile::tempdir().unwrap();
        let src = tmp.path().join("note.txt");
        fs::write(&src, b"single file payload 1234567890").unwrap();
        for fmt in ["gz", "bz2", "xz", "zst", "lz4"] {
            let out = tmp.path().join(format!("note.txt.{fmt}"));
            let req = serde_json::json!({
                "sources": [src.to_string_lossy()],
                "output": out.to_string_lossy(),
                "format": fmt,
                "level": 3,
            })
            .to_string();
            let id = op_new();
            compress_run(&req, id).unwrap();
            let dest = tmp.path().join(format!("out-{fmt}"));
            let extracted = extract_extra(&out.to_string_lossy(), &dest.to_string_lossy(), id).unwrap();
            op_free(id);
            assert_eq!(fs::read(extracted).unwrap(), b"single file payload 1234567890");
        }
    }

    #[test]
    fn extracts_single_entry_from_open_session() {
        let tmp = tempfile::tempdir().unwrap();
        let src = sample_dir(tmp.path());
        let zip_out = tmp.path().join("single.zip");
        let req = serde_json::json!({
            "sources": [src.to_string_lossy()],
            "output": zip_out.to_string_lossy(),
            "format": "zip",
            "level": 3,
        })
        .to_string();
        let id = op_new();
        compress_run(&req, id).unwrap();
        op_free(id);

        let opened = crate::bridge::open(&zip_out.to_string_lossy(), None, 0).unwrap();
        let out_file = tmp.path().join("extracted-hello.txt");
        crate::bridge::extract_entry(
            opened.handle,
            "sample/hello.txt",
            &out_file.to_string_lossy(),
        )
        .unwrap();
        let out_folder = tmp.path().join("extracted-sub");
        let count = crate::bridge::extract_folder(
            opened.handle,
            "sample/sub",
            &out_folder.to_string_lossy(),
        )
        .unwrap();
        crate::bridge::close(opened.handle);
        assert_eq!(fs::read(out_file).unwrap(), b"hello hatchzip world");
        assert_eq!(count, 1);
        assert_eq!(fs::read(out_folder.join("data.bin")).unwrap(), vec![42u8; 4096]);
    }
}
