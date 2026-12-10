// The bridge as the app drives it, checked byte for byte.

use std::io::Write;
use std::path::{Path, PathBuf};

use hatchzip_android::bridge::{self, Listener};
use serde_json::Value;

fn make_zip(dir: &Path, name: &str, password: Option<&str>) -> (PathBuf, Vec<(String, Vec<u8>)>) {
    let path = dir.join(name);
    let mut w = zip::ZipWriter::new(std::fs::File::create(&path).unwrap());
    let mut opts = zip::write::SimpleFileOptions::default();
    if let Some(p) = password {
        opts = opts.with_aes_encryption(zip::AesMode::Aes256, p);
    }
    let mut files = Vec::new();
    w.add_directory("game/", zip::write::SimpleFileOptions::default())
        .unwrap();
    w.add_directory("game/levels/", zip::write::SimpleFileOptions::default())
        .unwrap();
    for i in 0..12u8 {
        let name = if i % 3 == 0 {
            format!("game/levels/level{i}.dat")
        } else {
            format!("game/file{i}.bin")
        };
        let data: Vec<u8> = (0..(20_000 + usize::from(i) * 777))
            .map(|n| (n as u8) ^ i)
            .collect();
        w.start_file(&name, opts).unwrap();
        w.write_all(&data).unwrap();
        files.push((name, data));
    }
    w.finish().unwrap();
    (path, files)
}

fn parse(reply: &str) -> Value {
    serde_json::from_str(reply).unwrap()
}

fn ok(reply: String) -> Value {
    let v = parse(&reply);
    assert!(v.get("error").is_none(), "unexpected error: {reply}");
    v["ok"].clone()
}

fn error_kind(reply: String) -> String {
    let v = parse(&reply);
    v["error"]["kind"].as_str().unwrap_or("").to_string()
}

#[derive(Default)]
struct Recorder {
    updates: Vec<Value>,
    passwords: Vec<String>,
    asked: Vec<bool>,
    replace: Option<String>,
    questions: Vec<Value>,
}

impl Listener for Recorder {
    fn update(&mut self, json: &str) {
        self.updates.push(serde_json::from_str(json).unwrap());
    }
    fn ask_password(&mut self, wrong: bool) -> Option<String> {
        self.asked.push(wrong);
        if self.passwords.is_empty() {
            None
        } else {
            Some(self.passwords.remove(0))
        }
    }
    fn confirm_replace(&mut self, question: &str) -> Option<String> {
        self.questions.push(serde_json::from_str(question).unwrap());
        self.replace.clone()
    }
}

impl Recorder {
    fn types(&self) -> Vec<String> {
        self.updates
            .iter()
            .map(|u| u["type"].as_str().unwrap().to_string())
            .collect()
    }
}

fn run(request: &str, listener: &mut Recorder) -> i64 {
    // Android keeps no records until the app names a folder, as the app does.
    bridge::init(&std::env::temp_dir().join("hatch-bridge-test-state").to_string_lossy());
    let request = bridge::parse_request(request).unwrap();
    let (id, state) = bridge::task_new();
    bridge::task_run(&request, &state, listener);
    id
}

fn extract_request(archive: &Path, output: &Path, keep: bool, password: Option<&str>) -> String {
    serde_json::json!({
        "type": "extract",
        "archive": archive,
        "output": output,
        "keepFree": 0,
        "keepArchive": keep,
        "password": password,
    })
    .to_string()
}

fn assert_extracted(out: &Path, files: &[(String, Vec<u8>)]) {
    for (name, data) in files {
        let got = std::fs::read(out.join(name)).unwrap_or_else(|e| panic!("{name}: {e}"));
        assert!(got == *data, "{name} differs");
    }
}

#[test]
fn opens_lists_plans_and_extracts_in_place() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let info = bridge::init("");
    assert!(!info.version.is_empty());

    let located = ok(bridge::reply(bridge::locate(archive.to_str().unwrap())));
    assert_eq!(located["hasProgress"], false);
    assert_eq!(
        Path::new(located["defaultOutput"].as_str().unwrap()),
        dir.path().join("game")
    );

    let reads = bridge::reads_new();
    let opened = ok(bridge::reply(bridge::open(
        archive.to_str().unwrap(),
        None,
        reads,
    )));
    bridge::reads_free(reads);
    assert_eq!(opened["state"], "fresh");
    assert_eq!(opened["format"], "zip");
    assert_eq!(opened["encrypted"], false);
    assert_eq!(opened["singleRoot"], true);
    assert_eq!(opened["fileCount"], 12);
    // One folder at the top: "Extract here" goes next to the archive.
    assert_eq!(
        Path::new(opened["hereOutput"].as_str().unwrap()),
        dir.path()
    );
    let handle = opened["handle"].as_i64().unwrap();

    let top = ok(bridge::reply(bridge::list(handle, "")));
    assert_eq!(top.as_array().unwrap().len(), 1);
    assert_eq!(top[0]["name"], "game");
    assert_eq!(top[0]["dir"], true);
    assert_eq!(top[0]["files"], 12);
    let game = ok(bridge::reply(bridge::list(handle, "game")));
    // Folders first.
    assert_eq!(game[0]["name"], "levels");
    assert_eq!(game[0]["path"], "game/levels");
    let levels = ok(bridge::reply(bridge::list(handle, "game/levels/")));
    assert_eq!(levels.as_array().unwrap().len(), 4);
    assert_eq!(
        error_kind(bridge::reply(bridge::list(handle, "nope"))),
        "failed"
    );
    let found = ok(bridge::reply(bridge::search(handle, "LEVEL3", 10)));
    assert_eq!(found[0]["path"], "game/levels/level3.dat");

    let out = dir.path().join("out");
    let plan = ok(bridge::reply(bridge::plan(
        handle,
        out.to_str().unwrap(),
        false,
        0,
    )));
    assert_eq!(plan["fits"], true);
    assert_eq!(plan["either"], true);
    assert_eq!(plan["existingCount"], 0);
    bridge::close(handle);
    assert_eq!(
        error_kind(bridge::reply(bridge::list(handle, ""))),
        "failed"
    );

    let mut rec = Recorder::default();
    let id = run(&extract_request(&archive, &out, false, None), &mut rec);
    assert_eq!(
        rec.types(),
        ["checking", "planned", "working", "extracted"],
        "{:?}",
        rec.updates
    );
    assert_extracted(&out, &files);
    assert!(!archive.exists(), "the archive is used up");
    let p = bridge::task_progress(id);
    assert_eq!(p[0], p[1], "every byte counted");
    assert_eq!(p[5], 0, "no longer running");
    bridge::task_free(id);
    assert_eq!(bridge::task_progress(id), [0; 6]);
}

#[test]
fn passwords_are_asked_for_and_wrong_ones_refused() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "secret.zip", Some("hunter2"));
    let path = archive.to_str().unwrap();
    assert_eq!(
        error_kind(bridge::reply(bridge::open(path, None, 0))),
        "password_needed"
    );
    assert_eq!(
        error_kind(bridge::reply(bridge::open(path, Some("nope".into()), 0))),
        "wrong_password"
    );
    let opened = ok(bridge::reply(bridge::open(path, Some("hunter2".into()), 0)));
    assert_eq!(opened["encrypted"], true);
    assert_eq!(opened["password"], "hunter2");
    bridge::close(opened["handle"].as_i64().unwrap());

    // A wrong password in the request: asked again, then right.
    let out = dir.path().join("out");
    let mut rec = Recorder {
        passwords: vec!["still wrong".into(), "hunter2".into()],
        ..Default::default()
    };
    run(
        &extract_request(&archive, &out, true, Some("bad")),
        &mut rec,
    );
    assert_eq!(rec.asked, [true, true]);
    assert!(rec.types().contains(&"unlocked".to_string()));
    assert_eq!(rec.types().last().unwrap(), "extracted");
    assert_extracted(&out, &files);
    assert!(archive.exists(), "kept as asked");

    // Giving up changes nothing.
    let mut rec = Recorder::default();
    run(
        &extract_request(&archive, &dir.path().join("out2"), false, None),
        &mut rec,
    );
    assert_eq!(rec.types().last().unwrap(), "failed");
    assert_eq!(rec.updates.last().unwrap()["resumable"], false);
    assert!(!dir.path().join("out2").exists());
}

#[test]
fn files_in_the_way_are_asked_about_and_kept_when_chosen() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let out = dir.path().join("out");
    std::fs::create_dir_all(out.join("game")).unwrap();
    std::fs::write(out.join("game/file1.bin"), b"mine").unwrap();

    let opened = ok(bridge::reply(bridge::open(
        archive.to_str().unwrap(),
        None,
        0,
    )));
    let handle = opened["handle"].as_i64().unwrap();
    let plan = ok(bridge::reply(bridge::plan(
        handle,
        out.to_str().unwrap(),
        true,
        0,
    )));
    assert_eq!(plan["existingCount"], 1);
    bridge::close(handle);

    // Cancelling the question leaves everything as it was.
    let mut rec = Recorder::default();
    run(&extract_request(&archive, &out, true, None), &mut rec);
    assert_eq!(rec.questions.len(), 1);
    assert_eq!(rec.questions[0]["removesArchive"], false);
    assert_eq!(rec.types().last().unwrap(), "failed");
    assert_eq!(std::fs::read(out.join("game/file1.bin")).unwrap(), b"mine");

    // Keeping it: the person's file stays, the rest is extracted.
    let mut rec = Recorder {
        replace: Some(r#"{"keep":["game/file1.bin"]}"#.into()),
        ..Default::default()
    };
    run(&extract_request(&archive, &out, true, None), &mut rec);
    assert_eq!(
        rec.types().last().unwrap(),
        "extracted",
        "{:?}",
        rec.updates
    );
    assert_eq!(std::fs::read(out.join("game/file1.bin")).unwrap(), b"mine");
    let rest: Vec<_> = files
        .into_iter()
        .filter(|(n, _)| n != "game/file1.bin")
        .collect();
    assert_extracted(&out, &rest);
}

#[test]
fn a_stopped_run_resumes_from_its_journal() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, files) = make_zip(dir.path(), "game.zip", None);
    let out = dir.path().join("out");
    let request = bridge::parse_request(&extract_request(&archive, &out, false, None)).unwrap();
    let (id, state) = bridge::task_new();
    bridge::task_stop(id);
    let mut rec = Recorder::default();
    bridge::task_run(&request, &state, &mut rec);
    assert_eq!(rec.types().last().unwrap(), "paused", "{:?}", rec.updates);
    bridge::task_free(id);

    let progress = ok(bridge::reply(bridge::progress_of(
        archive.to_str().unwrap(),
    )));
    assert_eq!(Path::new(progress["output"].as_str().unwrap()), out);
    assert_eq!(progress["keep"], false);
    // Stopped before its first save; a journal cut back further has progress.
    assert_eq!(progress["saved"], false);
    let journal = dir.path().join("game.zip.hatchzip");
    let before = std::fs::read(&journal).unwrap();
    let mut cut: Value = serde_json::from_slice(&before).unwrap();
    cut["committed_len"] = (cut["committed_len"].as_u64().unwrap() - 1).into();
    std::fs::write(&journal, cut.to_string()).unwrap();
    let progress = ok(bridge::reply(bridge::progress_of(
        archive.to_str().unwrap(),
    )));
    assert_eq!(progress["saved"], true);
    std::fs::write(&journal, before).unwrap();
    let opened = ok(bridge::reply(bridge::open(
        archive.to_str().unwrap(),
        None,
        0,
    )));
    assert_eq!(opened["state"], "resume");
    assert_eq!(Path::new(opened["output"].as_str().unwrap()), out);
    let plan = ok(bridge::reply(bridge::plan(
        opened["handle"].as_i64().unwrap(),
        out.to_str().unwrap(),
        false,
        0,
    )));
    assert_eq!(plan["either"], false);
    bridge::close(opened["handle"].as_i64().unwrap());

    // The app resumes with no output: the journal says where.
    let resume = serde_json::json!({
        "type": "extract", "archive": archive, "output": null, "keepFree": 0,
    })
    .to_string();
    let mut rec = Recorder::default();
    run(&resume, &mut rec);
    assert_eq!(
        rec.types().last().unwrap(),
        "extracted",
        "{:?}",
        rec.updates
    );
    assert_extracted(&out, &files);
    assert!(!archive.exists());
    assert_eq!(
        ok(bridge::reply(bridge::progress_of(
            archive.to_str().unwrap()
        ))),
        Value::Null
    );
}

#[test]
fn a_paused_run_can_be_restored_and_tested() {
    let dir = tempfile::tempdir().unwrap();
    let (archive, _) = make_zip(dir.path(), "game.zip", None);
    let mut rec = Recorder::default();
    run(
        &serde_json::json!({"type": "test", "archive": archive, "password": null}).to_string(),
        &mut rec,
    );
    assert_eq!(rec.types(), ["checking", "verifying", "tested"]);
    assert_eq!(rec.updates[2]["entries"], 14);

    let out = dir.path().join("out");
    let request = bridge::parse_request(&extract_request(&archive, &out, false, None)).unwrap();
    let (id, state) = bridge::task_new();
    bridge::task_stop(id);
    bridge::task_run(&request, &state, &mut Recorder::default());
    let mut rec = Recorder::default();
    run(
        &serde_json::json!({"type": "restore", "archive": archive}).to_string(),
        &mut rec,
    );
    assert_eq!(rec.types().last().unwrap(), "restored", "{:?}", rec.updates);
    assert_eq!(
        ok(bridge::reply(bridge::progress_of(
            archive.to_str().unwrap()
        ))),
        Value::Null
    );
}

#[test]
fn bad_requests_and_stale_ids_are_errors_not_crashes() {
    assert!(bridge::parse_request("{}").is_err());
    assert!(bridge::parse_request(r#"{"type":"explode"}"#).is_err());
    assert_eq!(bridge::reads_get(-5), [0, 0]);
    bridge::task_stop(-5);
    bridge::task_free(-5);
    bridge::close(-5);
    assert_eq!(
        error_kind(bridge::reply(bridge::plan(-5, "/tmp", false, 0))),
        "failed"
    );
    assert_eq!(
        error_kind(bridge::reply(bridge::open("/no/such/archive.zip", None, 0))),
        "failed"
    );
    assert!(bridge::replace_answer("not json").is_none());
}
