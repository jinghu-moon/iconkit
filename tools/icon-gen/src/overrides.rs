use std::{collections::BTreeSet, fs, path::Path};

use anyhow::{Context, Result, ensure};
use serde::{Deserialize, Serialize};

use crate::{
    config::{self, Config, Pack, Style},
    generate::{Input, discover, normalize_name},
};

#[derive(Clone, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
struct Overrides {
    overrides: Vec<Override>,
}

#[derive(Clone, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct Override {
    pub target_pack: String,
    pub target_icon_id: String,
    pub source: String,
    pub style: Style,
}

pub fn apply(root: &Path, all: &Config, pack: &Pack, inputs: &mut Vec<Input>) -> Result<()> {
    let Some(base) = &pack.overrides_dir else {
        return Ok(());
    };
    let path = root.join(base).join("overrides.toml");
    let mut upstream = BTreeSet::new();
    for (id, candidate) in &all.packs {
        if candidate.enabled && !candidate.is_private() {
            for input in discover(root, candidate)? {
                upstream.insert((id.as_str(), input.style.name(), input.name));
            }
        }
    }
    let mut targets = BTreeSet::new();
    let mut approved = BTreeSet::new();
    if path.is_file() {
        let resolved = config::existing(root, &format!("{base}/overrides.toml"))?;
        let mapping: Overrides = toml::from_str(&fs::read_to_string(&resolved)?)
            .with_context(|| format!("Invalid {}", resolved.display()))?;
        for item in mapping.overrides {
            let target = all
                .packs
                .get(&item.target_pack)
                .context("Unknown override target pack")?;
            ensure!(
                !target.is_private(),
                "Override target must be an upstream pack"
            );
            let (_, target_name) = item
                .target_icon_id
                .rsplit_once('/')
                .context("Expected full target iconId")?;
            let key = (
                item.target_pack.as_str(),
                target.style.name(),
                target_name.to_string(),
            );
            ensure!(
                item.target_icon_id
                    == format!("{}/{}/{target_name}", item.target_pack, target.style.name()),
                "Invalid override target iconId {}",
                item.target_icon_id
            );
            ensure!(
                upstream.contains(&key),
                "Unknown override target {}",
                item.target_icon_id
            );
            ensure!(
                matches!(item.style, Style::Outline | Style::Filled),
                "Invalid Custom override style"
            );
            ensure!(
                target.style == item.style,
                "Custom override style differs from target style"
            );
            ensure!(
                targets.insert(item.target_icon_id.clone()),
                "Duplicate override for {}",
                item.target_icon_id
            );
            let resolved = config::existing(root, &item.source)?;
            ensure!(
                resolved.is_file()
                    && resolved
                        .extension()
                        .is_some_and(|ext| ext.eq_ignore_ascii_case("svg")),
                "Override source is not an SVG: {}",
                item.source
            );
            if let Some(existing) = inputs
                .iter_mut()
                .find(|input| input.relative_path == item.source)
            {
                ensure!(
                    existing.style == item.style && existing.override_target.is_none(),
                    "Duplicate or mismatched override SVG {}",
                    item.source
                );
                approved.insert((item.style.name(), existing.name.clone()));
                existing.override_target = Some(item.target_icon_id);
            } else {
                let base_path = config::existing(root, base)?;
                ensure!(
                    resolved.starts_with(&base_path),
                    "Override SVG must be in the Custom asset directories"
                );
                let name = normalize_name(
                    resolved
                        .file_stem()
                        .and_then(|name| name.to_str())
                        .context("Invalid override filename")?,
                )?;
                approved.insert((item.style.name(), name.clone()));
                inputs.push(Input {
                    relative_path: item.source,
                    path: resolved,
                    name,
                    style: item.style,
                    override_target: Some(item.target_icon_id),
                });
            }
        }
    }
    for input in inputs {
        ensure!(
            approved.contains(&(input.style.name(), input.name.clone()))
                || !upstream
                    .iter()
                    .any(|(_, style, name)| *style == input.style.name() && *name == input.name),
            "Custom SVG {} matches an upstream icon and requires an explicit override",
            input.relative_path
        );
    }
    Ok(())
}
