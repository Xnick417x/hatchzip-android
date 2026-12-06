//! Everything the app asks of the engine, in plain Rust with JSON replies, so
//! it is tested on the desktop. `lib.rs` only moves strings across JNI.
//!
//! Every reply is `{"ok": ...}` or `{"error": {"kind": ..., "message": ...}}`.
//! Archives and tasks are kept in tables under ids the app holds, so an id
//! that is stale or wrong is an error, never a dangling pointer.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicI64, Ordering};
use std::sync::{Arc, LazyLock, Mutex, MutexGuard};

use anyhow::{Result, anyhow, bail};
use hatchzip_core::archive::storage::Reads;
use hatchzip_core::archive::{Damaged, PasswordNeeded, Unsupported, WrongPassword};
use hatchzip_core::engine::Job;
use hatchzip_core::journal::Journal;
use hatchzip_core::replace::Choices;
use hatchzip_core::session::{self, Output, SpacePlan, State};
use hatchzip_driver::{Counters, Request, Update, sentence};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::tree::{Entry, Tree};

static NEXT_ID: AtomicI64 = AtomicI64::new(1);

fn next_id() -> i64 {
    NEXT_ID.fetch_add(1, Ordering::Relaxed)
}

struct Opened {
    /// Locked while a plan is worked out; `None` once everything is
    /// extracted and only the clean up is left.
    job: Mutex<Option<Job>>,
    tree: Tree,
    resuming: bool,
}

type Table<T> = LazyLock<Mutex<HashMap<i64, Arc<T>>>>;

static ARCHIVES: Table<Opened> = LazyLock::new(Default::default);
static READS: Table<Reads> = LazyLock::new(Default::default);
static TASKS: Table<TaskState> = LazyLock::new(Default::default);

pub struct TaskState {
    pub counters: Arc<Counters>,
    pub running: AtomicBool,
}

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    // A panic on another thread poisons the table; what it holds is still
    // consistent, since every change is one insert or remove.
    m.lock().unwrap_or_else(|e| e.into_inner())
}

pub fn ok(value: impl Serialize) -> String {
    json!({ "ok": value }).to_string()
}

pub fn error(e: &anyhow::Error) -> String {
    let kind = if e.is::<PasswordNeeded>() {
        "password_needed"
    } else if e.is::<WrongPassword>() {
        "wrong_password"
    } else if e.is::<Unsupported>() {
        "unsupported"
    } else if e.is::<Damaged>() {
        "damaged"
    } else {
        "failed"
    };
    json!({ "error": { "kind": kind, "message": sentence(&format!("{e:#}")) } }).to_string()
}

pub fn reply<T: Serialize>(r: Result<T>) -> String {
    match r {
        Ok(v) => ok(v),
        Err(e) => error(&e),
    }
}

fn text(p: &Path) -> String {
    p.to_string_lossy().into_owned()
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Info {
    pub version: &'static str,
    pub rar: bool,
}

/// Called once when the app starts, with its own files folder.
pub fn init(state_dir: &str) -> Info {
    if !state_dir.is_empty() {
        session::set_state_dir(PathBuf::from(state_dir));
    }
    Info {
        version: env!("CARGO_PKG_VERSION"),
        rar: cfg!(feature = "rar"),
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Located {
    pub primary: String,
    pub has_progress: bool,
    pub journal: String,
    pub default_output: String,
}

/// Where the archive's first volume and progress file are, without opening
/// it.
pub fn locate(path: &str) -> Result<Located> {
    let (primary, paths) = session::locate(Path::new(path))?;
    Ok(Located {
        default_output: text(&session::default_output(&primary)),
        has_progress: paths.exists(),
        journal: text(&paths.journal),
        primary: text(&primary),
    })
}

/// A counter the app polls while [`open`] reads a compressed tar in full.
pub fn reads_new() -> i64 {
    let id = next_id();
    lock(&READS).insert(id, Arc::new(Reads::default()));
    id
}

pub fn reads_get(id: i64) -> [i64; 2] {
    match lock(&READS).get(&id) {
        Some(r) => [
            r.done.load(Ordering::Relaxed) as i64,
            r.total.load(Ordering::Relaxed) as i64,
        ],
        None => [0, 0],
    }
}

pub fn reads_free(id: i64) {
    lock(&READS).remove(&id);
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Opening {
    pub handle: i64,
    pub primary: String,
    /// `game.7z.001 (+4 more parts)` for a split archive.
    pub name: String,
    pub parts: Vec<String>,
    pub format: String,
    /// `fresh`, `resume` (half extracted) or `orphan` (everything is out,
    /// only the clean up is left).
    pub state: &'static str,
    pub encrypted: bool,
    /// The password that opened it, so extracting needn't ask again.
    pub password: Option<String>,
    /// A half-extracted archive that is being kept goes on being kept.
    pub keeps_archive: bool,
    /// Where it extracts: the folder named after the archive, or where a
    /// half-extracted run was going.
    pub output: String,
    /// Where "Extract here" puts it: next to the archive when it has one
    /// folder or file at its top, otherwise the folder named after it.
    pub here_output: String,
    pub single_root: bool,
    pub archive_size: u64,
    pub total_size: u64,
    pub remaining_size: u64,
    pub item_count: u64,
    pub file_count: u64,
    /// Why it can only be extracted while keeping the archive, such as a
    /// solid RAR.
    pub in_place_refusal: Option<String>,
}

/// Opens an archive for looking only: nothing on disk changes and no lock is
/// taken. A needed or wrong password comes back as its own error kind, and
/// the app asks and calls again.
pub fn open(path: &str, password: Option<String>, reads: i64) -> Result<Opening> {
    let reads = lock(&READS)
        .get(&reads)
        .cloned()
        .unwrap_or_else(|| Arc::new(Reads::default()));
    let (primary, paths) = session::locate(Path::new(path))?;
    let given = password.clone();
    let (state, used) =
        session::open_encrypted(&primary, &paths, Output::Default, None, false, password, &reads, |_| None)?;
    let default = session::default_output(&primary);
    let (job, journal, output, state_name) = match state {
        State::Fresh(job, out) => (Some(job), None, out, "fresh"),
        State::Resume(job, journal) => {
            let out = journal.output.clone();
            (Some(job), Some(journal), out, "resume")
        }
        State::Orphan(journal) => {
            let out = journal.output.clone();
            (None, Some(journal), out, "orphan")
        }
    };
    let tree = Tree::new(job.as_ref());
    let single_root = journal.is_none() && job.as_ref().is_some_and(session::single_root);
    let here_output = match default.parent() {
        Some(next_to) if single_root => next_to.to_path_buf(),
        _ => output.clone(),
    };
    let parts = match &job {
        Some(j) => j.storage.parts().iter().map(|p| text(&p.path)).collect(),
        None => journal
            .as_ref()
            .map(|j| j.parts.iter().map(|p| text(&p.0)).collect())
            .unwrap_or_default(),
    };
    let opening = Opening {
        handle: next_id(),
        primary: text(&primary),
        name: match &job {
            Some(j) => session::display_name(j),
            None => primary
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_default(),
        },
        parts,
        format: match (&job, &journal) {
            (Some(j), _) => j.format_name.to_string(),
            (None, Some(j)) => j.format.to_string(),
            _ => String::new(),
        },
        state: state_name,
        encrypted: job.as_ref().is_some_and(Job::encrypted),
        password: used.or(given),
        keeps_archive: journal.as_ref().is_some_and(|j| j.keep),
        output: text(&output),
        here_output: text(&here_output),
        single_root,
        archive_size: job.as_ref().map_or(0, |j| j.storage.original_len()),
        total_size: match &journal {
            Some(j) => j.total_size,
            None => job.as_ref().map_or(0, Job::remaining_size),
        },
        remaining_size: job.as_ref().map_or(0, Job::remaining_size),
        item_count: job.as_ref().map_or(0, |j| j.item_count() as u64),
        file_count: tree.files(),
        in_place_refusal: job.as_ref().and_then(Job::in_place_refusal),
    };
    lock(&ARCHIVES).insert(
        opening.handle,
        Arc::new(Opened {
            job: Mutex::new(job),
            tree,
            resuming: journal.is_some(),
        }),
    );
    Ok(opening)
}

fn opened(handle: i64) -> Result<Arc<Opened>> {
    lock(&ARCHIVES)
        .get(&handle)
        .cloned()
        .ok_or_else(|| anyhow!("the archive was closed; open it again"))
}

pub fn list(handle: i64, dir: &str) -> Result<Vec<Entry>> {
    opened(handle)?
        .tree
        .list(dir)
        .ok_or_else(|| anyhow!("the archive has no folder {dir}"))
}

pub fn search(handle: i64, query: &str, limit: usize) -> Result<Vec<Entry>> {
    Ok(opened(handle)?.tree.search(query, limit))
}

// Extracts one file entry from an open archive session without modifying the archive.
pub fn extract_entry(handle: i64, entry_path: &str, dest_path: &str) -> Result<String> {
    let opened = opened(handle)?;
    let guard = lock(&opened.job);
    let job = guard
        .as_ref()
        .ok_or_else(|| anyhow!("this archive has no remaining entries to extract"))?;
    job.extract_entry(entry_path, Path::new(dest_path))?;
    Ok(dest_path.to_string())
}

// Extracts one folder subtree from an open archive session without modifying the archive.
pub fn extract_folder(handle: i64, folder_path: &str, dest_dir: &str) -> Result<u64> {
    let opened = opened(handle)?;
    let guard = lock(&opened.job);
    let job = guard
        .as_ref()
        .ok_or_else(|| anyhow!("this archive has no remaining entries to extract"))?;
    job.extract_folder(folder_path, Path::new(dest_dir))
}

/// Lets go of the archive's open files. The app closes an archive before it
/// extracts it, and whenever it leaves the archive's screen.
pub fn close(handle: i64) {
    lock(&ARCHIVES).remove(&handle);
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Plan {
    pub free: u64,
    pub needed: u64,
    pub keep_free: u64,
    pub fits: bool,
    pub free_after: u64,
    pub keep_archive: bool,
    pub normal_needs: u64,
    pub in_place_needs: u64,
    pub normal_fits: bool,
    pub in_place_fits: bool,
    pub either: bool,
    pub reclaims: bool,
    pub solid_block_bound: bool,
    pub archive_kept_whole: bool,
    /// Why this mode can't be used at all, such as a solid RAR extracted in
    /// place. `fits` is false then.
    pub refusal: Option<String>,
    /// Files already at paths the archive extracts to, relative to the
    /// output, the first 200 of them; the run asks what to do with them
    /// before touching anything.
    pub existing: Vec<String>,
    pub existing_count: u64,
}

impl From<&SpacePlan> for Plan {
    fn from(p: &SpacePlan) -> Self {
        Self {
            free: p.free,
            needed: p.needed,
            keep_free: p.keep_free,
            fits: p.fits,
            free_after: p.free_after,
            keep_archive: p.keep_archive,
            normal_needs: p.normal_needs,
            in_place_needs: p.in_place_needs,
            normal_fits: p.normal_fits(),
            in_place_fits: p.in_place_fits(),
            either: p.either,
            reclaims: p.reclaims,
            solid_block_bound: p.solid_block_bound,
            archive_kept_whole: p.archive_kept_whole,
            refusal: None,
            existing: Vec::new(),
            existing_count: 0,
        }
    }
}

/// How much space extracting into `output` needs, keeping the archive or
/// not, and which files are in the way. Reads only.
pub fn plan(handle: i64, output: &str, keep_archive: bool, keep_free: u64) -> Result<Plan> {
    let opened = opened(handle)?;
    let job = lock(&opened.job);
    let Some(job) = job.as_ref() else {
        bail!("everything in this archive is already extracted")
    };
    let out = std::path::absolute(output)?;
    let mut plan = Plan::from(&session::plan(
        job,
        &out,
        opened.resuming,
        keep_free,
        keep_archive,
    )?);
    if !keep_archive && let Some(why) = job.in_place_refusal() {
        plan.fits = false;
        plan.refusal = Some(sentence(&format!(
            "{why}. Turn on \"Keep the archive\" to extract it"
        )));
    }
    if !opened.resuming {
        let found = session::existing(job, &out)?;
        plan.existing_count = found.len() as u64;
        plan.existing = found.iter().take(200).map(|p| text(p)).collect();
    }
    Ok(plan)
}

#[derive(Deserialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum TaskRequest {
    #[serde(rename_all = "camelCase")]
    Extract {
        archive: String,
        output: Option<String>,
        keep_free: u64,
        #[serde(default)]
        verify_first: bool,
        #[serde(default)]
        keep_archive: bool,
        password: Option<String>,
        #[serde(default)]
        here: bool,
    },
    Test {
        archive: String,
        password: Option<String>,
    },
    Restore {
        archive: String,
    },
}

impl From<TaskRequest> for Request {
    fn from(r: TaskRequest) -> Self {
        match r {
            TaskRequest::Extract {
                archive,
                output,
                keep_free,
                verify_first,
                keep_archive,
                password,
                here,
            } => Request::Extract {
                archive: archive.into(),
                output: output.map(PathBuf::from),
                keep_free,
                verify_first,
                keep_archive,
                password,
                here,
            },
            TaskRequest::Test { archive, password } => Request::Test {
                archive: archive.into(),
                password,
            },
            TaskRequest::Restore { archive } => Request::Restore {
                archive: archive.into(),
            },
        }
    }
}

pub fn parse_request(json: &str) -> Result<Request> {
    let r: TaskRequest = serde_json::from_str(json)
        .map_err(|e| anyhow!("the app sent a request the engine can't read: {e}"))?;
    Ok(r.into())
}

/// An update as the app reads it: `{"type": "working", ...}`.
pub fn update_json(u: &Update) -> Value {
    match u {
        Update::Checking => json!({ "type": "checking" }),
        Update::Unlocked(p) => json!({ "type": "unlocked", "password": p }),
        Update::Planned(p) => json!({ "type": "planned", "plan": Plan::from(p) }),
        Update::NoSpace(p) => json!({ "type": "no_space", "plan": Plan::from(p) }),
        Update::Verifying => json!({ "type": "verifying" }),
        Update::Working { output, keep, block } => {
            json!({ "type": "working", "output": text(output), "keep": keep, "block": block })
        }
        Update::Paused => json!({ "type": "paused" }),
        Update::Extracted { output, keep } => {
            json!({ "type": "extracted", "output": text(output), "keep": keep })
        }
        Update::Tested(n) => json!({ "type": "tested", "entries": n }),
        Update::Restored {
            entries,
            output,
            kept,
            set_aside,
        } => json!({
            "type": "restored",
            "entries": entries,
            "output": text(output),
            "kept": kept,
            "setAside": set_aside,
        }),
        Update::Failed(f) => json!({
            "type": "failed",
            "message": f.message,
            "resumable": f.resumable,
        }),
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ReplaceQuestion {
    existing: Vec<String>,
    output: String,
    removes_archive: bool,
}

#[derive(Deserialize, Default)]
struct ReplaceAnswer {
    #[serde(default)]
    keep: Vec<String>,
    #[serde(default)]
    both: Vec<String>,
}

pub fn replace_question(existing: &[PathBuf], output: &Path, removes_archive: bool) -> String {
    serde_json::to_string(&ReplaceQuestion {
        existing: existing.iter().map(|p| text(p)).collect(),
        output: text(output),
        removes_archive,
    })
    .unwrap_or_default()
}

/// Files the person left out of both lists are replaced. `None` when the
/// answer can't be read, which cancels rather than replaces.
pub fn replace_answer(json: &str) -> Option<Choices> {
    let a: ReplaceAnswer = serde_json::from_str(json).ok()?;
    Some(Choices {
        keep: a.keep.into_iter().map(PathBuf::from).collect(),
        both: a.both.into_iter().map(PathBuf::from).collect(),
    })
}

/// What a running task calls back into the app with. Implemented over JNI in
/// `lib.rs` and by a recorder in the tests.
pub trait Listener {
    fn update(&mut self, json: &str);
    fn ask_password(&mut self, wrong: bool) -> Option<String>;
    fn confirm_replace(&mut self, question: &str) -> Option<String>;
}

pub fn task_new() -> (i64, Arc<TaskState>) {
    let state = Arc::new(TaskState {
        counters: Arc::new(Counters::default()),
        running: AtomicBool::new(true),
    });
    let id = next_id();
    lock(&TASKS).insert(id, state.clone());
    (id, state)
}

/// Runs a request to its end on the calling thread.
pub fn task_run(request: &Request, state: &TaskState, listener: &mut dyn Listener) {
    // The three callbacks all need the listener; they run one at a time on
    // this thread, so a RefCell shares it.
    let listener = std::cell::RefCell::new(listener);
    let fallback_failed: std::cell::RefCell<Option<Update>> = std::cell::RefCell::new(None);
    // The fallback is only for archives the engine can't open; once it opens, asks or checks one, a cancel or failed check stands.
    let got_past_open = std::cell::Cell::new(false);
    let can_fallback = matches!(request, Request::Extract { archive, .. } if crate::compress::is_compressed_tar(archive));
    let send = |u: Update| {
        if matches!(
            &u,
            Update::Unlocked(_)
                | Update::Planned(_)
                | Update::NoSpace(_)
                | Update::Verifying
                | Update::Working { .. }
        ) {
            got_past_open.set(true);
        }
        if can_fallback && !got_past_open.get() && matches!(&u, Update::Failed(f) if !f.resumable) {
            *fallback_failed.borrow_mut() = Some(u);
            return;
        }
        listener.borrow_mut().update(&update_json(&u).to_string());
    };
    let mut ask = |wrong: bool| {
        got_past_open.set(true);
        listener.borrow_mut().ask_password(wrong)
    };
    let mut confirm = |found: &[PathBuf], out: &Path, removes: bool| {
        got_past_open.set(true);
        let q = replace_question(found, out, removes);
        listener
            .borrow_mut()
            .confirm_replace(&q)
            .and_then(|a| replace_answer(&a))
    };
    hatchzip_driver::run(request, &state.counters, &send, &mut ask, &mut confirm);
    match (fallback_failed.into_inner(), request) {
        (Some(original_fail), Request::Extract { archive, output, here, .. }) => {
            let dest = output.clone().unwrap_or_else(|| {
                if *here {
                    archive
                        .parent()
                        .unwrap_or_else(|| Path::new("."))
                        .to_path_buf()
                } else {
                    session::default_output(archive)
                }
            });
            listener.borrow_mut().update(
                &update_json(&Update::Working {
                    output: dest.clone(),
                    keep: true,
                    block: 0,
                })
                .to_string(),
            );
            match crate::compress::extract_compressed_tar_fallback(archive, &dest, &state.counters)
            {
                Ok(true) => listener.borrow_mut().update(
                    &update_json(&Update::Extracted {
                        output: dest,
                        keep: true,
                    })
                    .to_string(),
                ),
                Ok(false) => listener
                    .borrow_mut()
                    .update(&update_json(&Update::Paused).to_string()),
                Err(_) => listener
                    .borrow_mut()
                    .update(&update_json(&original_fail).to_string()),
            }
        }
        (Some(original_fail), _) => {
            listener
                .borrow_mut()
                .update(&update_json(&original_fail).to_string());
        }
        (None, _) => {}
    }
    state.running.store(false, Ordering::Release);
}

/// `[done, total, archive left, read, read total, running]`.
pub fn task_progress(id: i64) -> [i64; 6] {
    let Some(t) = lock(&TASKS).get(&id).cloned() else {
        return [0; 6];
    };
    let c = &t.counters;
    [
        c.done.load(Ordering::Relaxed) as i64,
        c.total.load(Ordering::Relaxed) as i64,
        c.archive.load(Ordering::Relaxed) as i64,
        c.reading.done.load(Ordering::Relaxed) as i64,
        c.reading.total.load(Ordering::Relaxed) as i64,
        i64::from(t.running.load(Ordering::Acquire)),
    ]
}

/// Asks the run to stop at its next safe point. The journal keeps what is
/// done, so the extraction continues from there next time.
pub fn task_stop(id: i64) {
    if let Some(t) = lock(&TASKS).get(&id) {
        t.counters.stop.store(true, Ordering::Relaxed);
    }
}

pub fn task_free(id: i64) {
    lock(&TASKS).remove(&id);
}

/// Whether a file next to the archive says it is half extracted, and what
/// that run recorded, without opening the archive. `null` when it isn't.
pub fn progress_of(path: &str) -> Result<Value> {
    let (_, paths) = session::locate(Path::new(path))?;
    if !paths.exists() {
        return Ok(Value::Null);
    }
    let (journal, _) = Journal::load(&paths)?;
    Ok(json!({
        "output": text(&journal.output),
        "keep": journal.keep,
        "totalSize": journal.total_size,
        "format": journal.format,
    }))
}
