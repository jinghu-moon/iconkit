use std::{fs, path::Path, process::Command};

use serde_json::{Value, json};

fn write(path: &Path, value: Value) {
    fs::write(path, serde_json::to_vec(&value).unwrap()).unwrap();
}

#[test]
fn matches_quality_by_pack_hash_and_render_contract() {
    let workspace = tempfile::tempdir().unwrap();
    let base = workspace.path();
    let manifest = base.join("manifest.json");
    let output = base.join("quality-manifest.json");
    let reports = base.join("reports");
    fs::create_dir(&reports).unwrap();
    let icon = |pack: &str| {
        json!({
            "iconId": format!("{pack}/flat/Same"),
            "pack": pack,
            "sourceSha": "source",
            "source": format!("assets/upstream/{pack}/same.svg"),
        })
    };
    write(
        &manifest,
        json!({"schemaVersion":1, "icons": [
            icon("first"), icon("second"), icon("third"), icon("fourth")
        ]}),
    );
    let row = |pack: &str, status: &str, hash: &str| {
        json!({
            "iconId": format!("{pack}/flat/Same"),
            "sourceSha": hash, "status":status,
        })
    };
    let shard =
        |rows: Vec<Value>| json!({"schemaVersion":1, "contract":"test-v1", "results": rows});
    write(
        &reports.join("a.json"),
        shard(vec![
            row("first", "pass", "source"),
            row("second", "pass", "old"),
            row("third", "error", "source"),
        ]),
    );
    let run = |strict| {
        let mut command = Command::new(env!("CARGO_BIN_EXE_icon-gen"));
        command
            .arg("merge-quality")
            .args([&manifest, &reports, &output])
            .args(["--contract", "test-v1"]);
        if strict {
            command.arg("--strict");
        }
        command.output().unwrap()
    };
    let result = run(false);
    assert!(
        result.status.success(),
        "{}",
        String::from_utf8_lossy(&result.stderr)
    );
    let result: Value = serde_json::from_slice(&fs::read(&output).unwrap()).unwrap();
    let statuses: Vec<_> = result["icons"]
        .as_array()
        .unwrap()
        .iter()
        .map(|icon| icon["quality"]["status"].as_str().unwrap())
        .collect();
    assert_eq!(statuses, ["pass", "outdated", "error", "missing"]);
    assert!(!run(true).status.success());
    write(
        &reports.join("b.json"),
        shard(vec![row("first", "pass", "source")]),
    );
    let result = run(false);
    assert!(String::from_utf8_lossy(&result.stderr).contains("Duplicate pixel result"));
    write(
        &reports.join("b.json"),
        shard(vec![row("custom", "pass", "source")]),
    );
    let result = run(false);
    assert!(String::from_utf8_lossy(&result.stderr).contains("Unexpected pixel result"));
    write(
        &reports.join("a.json"),
        shard(vec![
            row("first", "pass", "source"),
            row("second", "warn", "source"),
            row("third", "pass", "source"),
            row("fourth", "pass", "source"),
        ]),
    );
    fs::remove_file(reports.join("b.json")).unwrap();
    assert!(run(true).status.success());
}
