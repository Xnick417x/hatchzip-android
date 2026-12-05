//! Android runs the Linux code, apart from how a batch is made durable.
//!
//! Shared storage (`/storage/emulated/0`) and most SD cards are reached
//! through a FUSE file system that Android's media provider serves. A
//! `syncfs` there only reaches the lower file system on kernels with
//! `FUSE_SYNCFS`, which older devices lack, and it reports success either
//! way. An `fsync` of each file and of each folder goes to the provider as
//! `FUSE_FSYNC` and `FUSE_FSYNCDIR` on every kernel, so that is what a batch
//! waits for before the journal claims it, as on macOS and Windows.
//!
//! Case: the FUSE mount reports its own magic number, which
//! [`case_sensitive`] does not list, so shared storage counts as ignoring
//! case, which it does.
//!
//! Found by running the test suites on an emulator: the standard library's
//! `File::try_lock` reports "not supported" on Android, and shared storage
//! refuses symbolic links. Both get their own versions here.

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

/// Opens the archive for writing and makes sure no other HatchZip run has it,
/// with `flock` directly. The lock is advisory, so our own readers are never
/// blocked by it.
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
            // A file system without locks can still be extracted on; the app runs one
            // extraction of an archive at a time anyway.
            Some(libc::ENOSYS | libc::EOPNOTSUPP | libc::EINVAL) => return Ok(file),
            _ => return Err(e),
        }
    }
}

/// A real link where the file system allows one. Shared storage and SD cards
/// refuse links, and the run would otherwise stop at its very end, after the
/// archive is used up, so the target is stored in a small text file instead,
/// as on Windows and as Git does.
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

/// An archive path as UnRAR's C interface takes it. The bindings take a
/// wide string on Android, as on macOS, where Linux takes a narrow one.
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
