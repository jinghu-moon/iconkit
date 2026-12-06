use std::{fs, path::Path};

use anyhow::{Context, Result, ensure};
use sha2::{Digest, Sha256};

use crate::config::{self, AssetLicense, Pack};

pub fn validate(root: &Path, pack: &Pack, review: &AssetLicense) -> Result<()> {
    let library = pack
        .source
        .strip_prefix("assets/upstream/")
        .and_then(|source| source.split('/').next())
        .context("Expected an upstream asset pack")?;
    let locks: serde_json::Value = serde_json::from_slice(&fs::read(root.join("icons.lock"))?)?;
    let lock = &locks["libraries"][library];
    ensure!(
        lock["tag"].as_str() == Some(&review.version)
            && lock["commit"].as_str() == Some(&review.commit),
        "License review does not match locked version for {library}"
    );
    let notice = config::existing(root, &review.notice_path)?;
    let text = fs::read_to_string(&notice)?;
    verify_digest(&text, &review.notice_sha256, &review.notice_path)?;
    for (path, asset) in &review.files {
        ensure!(
            text.contains(&asset.copyright),
            "Notice omits attribution for {path}"
        );
        let source = config::existing(root, &format!("{}/{path}", pack.source))?;
        verify_digest(&fs::read_to_string(source)?, &asset.sha256, path)?;
    }
    Ok(())
}

fn verify_digest(text: &str, expected: &str, path: &str) -> Result<()> {
    let actual = format!(
        "{:x}",
        Sha256::digest(text.replace("\r\n", "\n").as_bytes())
    );
    ensure!(
        actual == expected,
        "Asset license review checksum changed for {path}"
    );
    Ok(())
}
