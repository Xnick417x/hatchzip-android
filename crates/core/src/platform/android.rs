//! Android runs the Linux code but fsyncs each file and folder, since syncfs may not reach disk through the FUSE shared storage.

use std::fs::{self, File};
use std::io;
use std::os::fd::AsRawFd;
use std::path::Path;

pub use super::linux::{
    MAX_PATH_LEN, NORMALIZES_NAMES, allocated_bytes, apply_mode, case_sensitive,
    create_new_no_follow, device, ignores_case, is_locked, link_count, local_parts, local_time,
    mode_hides, name_problem, open_existing_no_follow, open_folder_no_follow, open_read_no_follow,
    path_len, punch_hole, punch_margin, punch_overlap, read_back_open, read_back_read,
    rename_no_replace, same_filesystem, set_len_now, special_file, state_dir, sync_dir,
    system_folders, unlock_file, unlock_folder, unread_cause, zip_link_target, zip_mode,
};

/// Opens the archive for writing with an advisory `flock`, so no other HatchZip run has it and our readers aren't blocked.
pub fn open_exclusive(path: &Path) -> io::Result<File> {
    let file = fs::OpenOptions::new().read(true).write(true).open(path)?;
    loop {
        if unsafe { libc::flock(file.as_raw_fd(), libc::LOCK_EX | libc::LOCK_NB) } == 0 {
            return Ok(file);
        }
        let e = io::Error::last_os_error();
        match e.raw_os_error() {
            Some(libc::EINTR) => continue,
            Some(libc::EWOULDBLOCK) => return Err(io::ErrorKind::WouldBlock.into()),
            // A file system without locks still works: the app runs one extraction of an archive at a time.
            Some(libc::ENOSYS | libc::EOPNOTSUPP | libc::EINVAL) => return Ok(file),
            _ => return Err(e),
        }
    }
}

/// A real link where allowed; shared storage refuses links, so the target goes in a small text file instead, as on Windows.
pub fn create_symlink(link: &Path, target: &Path) -> io::Result<()> {
    match fs::symlink_metadata(link) {
        Ok(_) => fs::remove_file(link)?,
        Err(e) if e.kind() == io::ErrorKind::NotFound => {}
        Err(e) => return Err(e),
    }
    match std::os::unix::fs::symlink(target, link) {
        Ok(()) => Ok(()),
        Err(e)
            if matches!(
                e.raw_os_error(),
                Some(libc::EPERM | libc::EACCES | libc::ENOSYS | libc::EOPNOTSUPP)
            ) =>
        {
            use std::os::unix::ffi::OsStrExt;
            fs::write(link, target.as_os_str().as_bytes())
        }
        Err(e) => Err(e),
    }
}

/// An archive path as UnRAR's C interface takes it: a wide string on Android, as on macOS.
#[cfg(feature = "rar")]
pub struct RarName(Vec<unrar_ng_sys::WCHAR>);

#[cfg(feature = "rar")]
impl RarName {
    pub fn new(path: &Path) -> io::Result<Self> {
        // Shared storage only takes UTF-8 names, and app folders are UTF-8 too.
        let text = path.to_str().ok_or(io::ErrorKind::InvalidInput)?;
        if text.contains('\0') {
            return Err(io::ErrorKind::InvalidInput.into());
        }
        let mut wide: Vec<unrar_ng_sys::WCHAR> =
            text.chars().map(|c| c as unrar_ng_sys::WCHAR).collect();
        wide.push(0);
        Ok(Self(wide))
    }

    pub fn open_data(&self, mode: std::ffi::c_uint) -> unrar_ng_sys::OpenArchiveDataEx {
        unrar_ng_sys::OpenArchiveDataEx::new(self.0.as_ptr(), mode)
    }
}

pub const SYNC_EACH_FILE: bool = true;

/// Each file and folder is synced on its own; see the module comment.
pub fn sync_batch(_output: &Path) -> io::Result<()> {
    Ok(())
}
