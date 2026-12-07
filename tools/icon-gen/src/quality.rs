use std::{
    collections::{BTreeMap, BTreeSet},
    fs,
    io::Write,
    path::Path,
};

use anyhow::{Context, Result, ensure};
use serde::Deserialize;
use serde_json::{Value, json};

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Report {
    schema_version: u32,
    contract: String,
    results: Vec<PixelResult>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct PixelResult {
    icon_id: String,
    source_sha: String,
    status: String,
    diff_ratio: Option<f64>,
    detail: Option<String>,
}

pub fn merge(
    manifest: &Path,
    reports: &Path,
    output: &Path,
    contract: &str,
    internal: bool,
    strict: bool,
) -> Result<()> {
    let mut manifest: Value = serde_json::from_slice(&fs::read(manifest)?)?;
    ensure!(
        manifest["schemaVersion"] == 1,
        "Unsupported manifest schema"
    );
    let icons = manifest["icons"]
        .as_array_mut()
        .context("Missing icon list")?;
    let mut expected = BTreeSet::new();
    for icon in icons.iter() {
        let id = icon["iconId"].as_str().context("Missing icon ID")?;
        let pack = icon["pack"].as_str().context("Missing pack")?;
        ensure!(
            id.split('/').next() == Some(pack)
                && (pack == "custom") == internal
                && icon["source"].as_str().is_some_and(|source| {
                    source.starts_with(if internal {
                        "assets/custom/"
                    } else {
                        "assets/upstream/"
                    })
                }),
            "Mismatched visibility or pack for {id}"
        );
        ensure!(expected.insert(id.to_owned()), "Duplicate icon ID {id}");
    }

    let mut paths = fs::read_dir(reports)?.collect::<std::io::Result<Vec<_>>>()?;
    paths.sort_by_key(|entry| entry.file_name());
    let mut by_id = BTreeMap::new();
    for entry in paths {
        let path = entry.path();
        if !entry.file_type()?.is_file() || path.extension().is_none_or(|ext| ext != "json") {
            continue;
        }
        let report: Report = serde_json::from_slice(&fs::read(&path)?)
            .with_context(|| format!("Read pixel shard {}", path.display()))?;
        ensure!(
            report.schema_version == 1,
            "Unsupported pixel report schema"
        );
        let current = report.contract == contract;
        for row in report.results {
            let id = row.icon_id.clone();
            ensure!(expected.contains(&id), "Unexpected pixel result {id}");
            ensure!(
                matches!(row.status.as_str(), "pass" | "warn" | "fail" | "error"),
                "Unknown pixel status for {id}"
            );
            ensure!(
                by_id.insert(id.clone(), (row, current)).is_none(),
                "Duplicate pixel result {id}"
            );
        }
    }

    let mut counts = BTreeMap::<String, usize>::new();
    for icon in icons.iter_mut() {
        let id = icon["iconId"].as_str().context("Missing icon ID")?;
        let quality = match by_id.remove(id) {
            None => json!({"status": "missing"}),
            Some((row, current)) if !current || icon["sourceSha"] != row.source_sha => {
                json!({"status": "outdated"})
            }
            Some((row, _)) => json!({
                "status": row.status,
                "diffRatio": row.diff_ratio,
                "detail": row.detail,
            }),
        };
        *counts
            .entry(quality["status"].as_str().unwrap().to_owned())
            .or_default() += 1;
        icon["quality"] = quality;
    }
    manifest["pixelQuality"] = json!({"contract": contract, "counts": counts});
    let parent = output
        .parent()
        .filter(|path| !path.as_os_str().is_empty())
        .unwrap_or(Path::new("."));
    fs::create_dir_all(parent)?;
    let mut temporary = tempfile::NamedTempFile::new_in(parent)?;
    serde_json::to_writer_pretty(&mut temporary, &manifest)?;
    writeln!(temporary)?;
    temporary.persist(output)?;
    println!("{}", serde_json::to_string(&counts)?);
    ensure!(
        !strict
            || counts
                .keys()
                .all(|status| matches!(status.as_str(), "pass" | "warn")),
        "Pixel quality gate failed"
    );
    Ok(())
}
