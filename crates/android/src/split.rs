// Writing an archive straight into numbered parts (name.zip.001, .002, ...), the layout 7-Zip makes and HatchZip extracts.

use std::fs::{self, File, OpenOptions};
use std::io::{self, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};

use anyhow::{Context, Result};

// The smallest part size accepted, so a slip can't make thousands of files.
pub const MIN_PART: u64 = 64 * 1024;

// One file seen as a run of parts of `size` bytes each; only the last may be shorter.
pub struct PartWriter {
    base: PathBuf,
    size: u64,
    parts: Vec<File>,
    pos: u64,
}

// Part `index` (from 0) of the temporary output: the base name itself, then base.002 and on.
pub fn part_path(base: &Path, index: usize) -> PathBuf {
    if index == 0 {
        return base.to_path_buf();
    }
    let mut name = base.as_os_str().to_owned();
    name.push(format!(".{:03}", index + 1));
    PathBuf::from(name)
}

// The name a finished part gets: output.001, output.002 and so on.
pub fn final_part(output: &Path, index: usize) -> PathBuf {
    let mut name = output.as_os_str().to_owned();
    name.push(format!(".{:03}", index + 1));
    PathBuf::from(name)
}

impl PartWriter {
    // Starts the output at `base`, split every `split` bytes when given, after clearing parts a stopped run left.
    pub fn create(base: &Path, split: Option<u64>) -> io::Result<Self> {
        remove_parts(base, 1);
        let first = File::create(base)?;
        Ok(Self {
            base: base.to_path_buf(),
            size: split.map_or(u64::MAX, |s| s.max(MIN_PART)),
            parts: vec![first],
            pos: 0,
        })
    }

    fn part(&mut self, index: usize) -> io::Result<&mut File> {
        while self.parts.len() <= index {
            let path = part_path(&self.base, self.parts.len());
            let f = OpenOptions::new().read(true).write(true).create(true).truncate(true).open(path)?;
            self.parts.push(f);
        }
        Ok(&mut self.parts[index])
    }

    fn len(&mut self) -> io::Result<u64> {
        let last = self.parts.len() - 1;
        let tail = self.parts[last].metadata()?.len();
        Ok(last as u64 * self.size + tail)
    }
}

impl Write for PartWriter {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        if buf.is_empty() {
            return Ok(0);
        }
        let index = (self.pos / self.size) as usize;
        let offset = self.pos % self.size;
        let room = (self.size - offset).min(buf.len() as u64) as usize;
        let f = self.part(index)?;
        f.seek(SeekFrom::Start(offset))?;
        let n = f.write(&buf[..room])?;
        self.pos += n as u64;
        Ok(n)
    }

    fn flush(&mut self) -> io::Result<()> {
        for f in &mut self.parts {
            f.flush()?;
        }
        Ok(())
    }
}

impl Seek for PartWriter {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let target = match to {
            SeekFrom::Start(n) => Some(n),
            SeekFrom::Current(d) => self.pos.checked_add_signed(d),
            SeekFrom::End(d) => self.len()?.checked_add_signed(d),
        };
        self.pos = target.ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "seek before the start"))?;
        Ok(self.pos)
    }
}

// Every temporary part on disk, in order.
pub fn parts_of(base: &Path) -> Vec<PathBuf> {
    (0..).map(|i| part_path(base, i)).take_while(|p| p.exists()).collect()
}

// Removes temporary parts from `from` on (0 removes the base too).
pub fn remove_parts(base: &Path, from: usize) {
    for i in from.. {
        let p = part_path(base, i);
        if fs::remove_file(&p).is_err() && !p.exists() {
            break;
        }
    }
}

// Gives the finished output its name: one part keeps the plain name, more become output.001 and on, and leftover parts of an older set are removed.
pub fn finish(base: &Path, output: &Path) -> Result<PathBuf> {
    let parts = parts_of(base);
    if parts.len() <= 1 {
        fs::rename(base, output).with_context(|| format!("renaming output to {}", output.display()))?;
        return Ok(output.to_path_buf());
    }
    for (i, p) in parts.iter().enumerate() {
        let to = final_part(output, i);
        fs::rename(p, &to).with_context(|| format!("renaming output to {}", to.display()))?;
    }
    for i in parts.len().. {
        if fs::remove_file(final_part(output, i)).is_err() {
            break;
        }
    }
    Ok(final_part(output, 0))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Read;

    #[test]
    fn writes_seeks_and_joins_back() {
        let dir = std::env::temp_dir().join(format!("hatch-split-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let base = dir.join(".a.zip.tmp");
        let mut w = PartWriter::create(&base, Some(MIN_PART)).unwrap();
        let data: Vec<u8> = (0..(MIN_PART * 3 + 100)).map(|i| (i % 251) as u8).collect();
        w.write_all(&data).unwrap();
        w.seek(SeekFrom::Start(MIN_PART - 2)).unwrap();
        w.write_all(&[9, 9, 9, 9]).unwrap();
        assert_eq!(w.seek(SeekFrom::End(0)).unwrap(), data.len() as u64);
        w.flush().unwrap();
        drop(w);
        let first = finish(&base, &dir.join("a.zip")).unwrap();
        assert_eq!(first, dir.join("a.zip.001"));
        let mut joined = Vec::new();
        for i in 0..4 {
            File::open(final_part(&dir.join("a.zip"), i)).unwrap().read_to_end(&mut joined).unwrap();
        }
        let mut want = data.clone();
        want[(MIN_PART - 2) as usize..(MIN_PART + 2) as usize].copy_from_slice(&[9, 9, 9, 9]);
        assert_eq!(joined, want);
        assert!(!final_part(&dir.join("a.zip"), 4).exists());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn one_part_keeps_the_plain_name() {
        let dir = std::env::temp_dir().join(format!("hatch-split1-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let base = dir.join(".b.zip.tmp");
        let mut w = PartWriter::create(&base, Some(1 << 20)).unwrap();
        w.write_all(b"small").unwrap();
        drop(w);
        assert_eq!(finish(&base, &dir.join("b.zip")).unwrap(), dir.join("b.zip"));
        fs::remove_dir_all(&dir).unwrap();
    }
}
