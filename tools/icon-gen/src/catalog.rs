use std::{
    collections::{BTreeMap, BTreeSet},
    fs,
    path::Path,
};

use anyhow::{Context, Result, ensure};
use serde::Deserialize;
use serde_json::{Value, json};

use crate::{
    config::{self, Config},
    generate::{Metadata, license_path, manifest_path, publish},
    reference,
};

const GROUP: &str = "io.github.jinghu-moon";

#[derive(Deserialize)]
pub struct Manifest {
    #[serde(rename = "schemaVersion")]
    schema_version: u32,
    pub icons: Vec<Metadata>,
    pub upstream: Value,
    pub licenses: BTreeMap<String, String>,
}

impl Manifest {
    pub fn read(root: &Path, config: &Config, internal: bool) -> Result<Self> {
        let source = manifest_path(root, config, internal)?;
        let manifest: Manifest = serde_json::from_slice(
            &fs::read(&source).with_context(|| format!("Read {}", source.display()))?,
        )?;
        ensure!(manifest.schema_version == 1, "Unsupported manifest schema");
        let mut seen = BTreeSet::new();
        for icon in &manifest.icons {
            let pack = config
                .packs
                .get(&icon.pack)
                .context("Unknown manifest pack")?;
            ensure!(
                pack.is_private() == internal,
                "Mismatched manifest visibility for {}",
                icon.icon_id
            );
            ensure!(
                seen.insert(&icon.icon_id),
                "Duplicate icon ID {}",
                icon.icon_id
            );
        }
        Ok(manifest)
    }
}

pub fn export(root: &Path, version: &str, internal: bool) -> Result<()> {
    ensure!(
        version
            .as_bytes()
            .first()
            .is_some_and(u8::is_ascii_alphanumeric)
            && version
                .bytes()
                .all(|c| c.is_ascii_alphanumeric() || b"._+-".contains(&c)),
        "Invalid Maven version {version}"
    );
    let root = root.canonicalize()?;
    let config = Config::read(&root)?;
    let manifest = Manifest::read(&root, &config, internal)?;
    let directory = if internal {
        "build/generated/iconkit/internal"
    } else {
        "build/generated/iconkit"
    };
    let base = root.join(directory).join("catalog/v1").join(GROUP);
    fs::create_dir_all(&base)?;
    ensure!(
        base.canonicalize()?.starts_with(&root),
        "Catalog output outside repository"
    );
    let lock = fs::File::create(base.join(".catalog.lock"))?;
    lock.lock()?;
    let mut staged = Vec::new();
    let mut icons_by_pack: BTreeMap<_, Vec<_>> = BTreeMap::new();
    for icon in &manifest.icons {
        icons_by_pack.entry(&icon.pack).or_default().push(icon);
    }
    for (id, pack) in &config.packs {
        if pack.is_private() != internal {
            continue;
        }
        let artifact = format!("iconkit-{id}");
        let pack_directory = base.join(&artifact);
        let destination = pack_directory.join(version);
        if !pack.enabled && !internal {
            if destination.join("index.json").is_file() {
                staged.push((destination, None));
            }
            continue;
        }
        let icons = icons_by_pack
            .get(id)
            .with_context(|| format!("Missing generated pack {id}"))?;
        fs::create_dir_all(&pack_directory)?;
        ensure!(
            pack_directory.canonicalize()?.starts_with(&root),
            "Catalog pack outside repository"
        );
        let stage = tempfile::tempdir_in(&base)?;
        let mut entries = Vec::new();
        for icon in icons {
            let svg = config::existing(&root, &icon.source)?;
            let svg = fs::read(svg)?;
            ensure!(
                blake3::hash(&svg).to_hex().as_str() == icon.source_sha,
                "Source changed after generation: {}",
                icon.source
            );
            let thumb = format!("thumbs/{}_{}.png", icon.style, icon.name);
            reference::thumbnail(&svg, &stage.path().join(&thumb))
                .with_context(|| format!("Thumbnail {}", icon.icon_id))?;
            entries.push(json!({
                "iconId": icon.icon_id, "name": icon.name, "style": icon.style,
                "kotlinReference": icon.kotlin_reference, "imports": icon.imports,
                "thumbnail": thumb, "keywords": icon.keywords, "assetLicense": icon.asset_license,
                "colorMode": icon.color_mode, "sourceSha": icon.source_sha,
                "upstreamVersion": icon.source.strip_prefix("assets/upstream/")
                    .and_then(|rest| rest.split('/').next())
                    .and_then(|library| manifest.upstream.get(library)?.get("tag")),
            }));
        }
        if let Some(path) = license_path(&root, pack)? {
            let content = fs::read(path)?;
            ensure!(
                manifest
                    .licenses
                    .get(id)
                    .is_some_and(|hash| blake3::hash(&content).to_hex().as_str() == hash),
                "License changed after generation for {id}"
            );
            fs::write(stage.path().join("LICENSE"), content)?;
        }
        fs::write(
            stage.path().join("index.json"),
            serde_json::to_vec(&json!({
                "schemaVersion": 1, "group": GROUP, "artifact": artifact, "version": version,
                "license": pack.license, "notice": pack.notice, "licenseReview": pack.asset_license, "icons": entries,
            }))?,
        )?;
        staged.push((destination, Some(stage)));
    }
    let changes = staged
        .iter()
        .map(|(path, stage)| (path.clone(), stage.as_ref().map(|dir| dir.path())))
        .collect::<Vec<_>>();
    publish(&base, &changes)
}
