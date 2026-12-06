use std::{collections::BTreeMap, fs, path::Path};

use anyhow::{Context, Result};
use serde::Deserialize;
use serde_json::{Value, json};

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Manifest {
    icons: Vec<Icon>,
    #[serde(default)]
    upstream: BTreeMap<String, Value>,
    #[serde(default)]
    licenses: BTreeMap<String, String>,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Icon {
    icon_id: String,
    source_sha: String,
}

pub fn report(before: &Path, after: &Path) -> Result<()> {
    let read = |path: &Path| -> Result<Manifest> {
        serde_json::from_slice(&fs::read(path)?)
            .with_context(|| format!("Read icon manifest {}", path.display()))
    };
    let before = read(before)?;
    let after = read(after)?;
    let by_id = |manifest: Manifest| {
        manifest
            .icons
            .into_iter()
            .map(|icon| (icon.icon_id, icon.source_sha))
            .collect::<BTreeMap<_, _>>()
    };
    let changed_locks = changed_keys(&before.upstream, &after.upstream);
    let changed_licenses = changed_keys(&before.licenses, &after.licenses);
    let old_icons = by_id(before);
    let new_icons = by_id(after);
    let new = new_icons
        .keys()
        .filter(|key| !old_icons.contains_key(*key))
        .cloned()
        .collect::<Vec<_>>();
    let deleted = old_icons
        .keys()
        .filter(|key| !new_icons.contains_key(*key))
        .cloned()
        .collect::<Vec<_>>();
    let modified = new_icons
        .iter()
        .filter(|(key, hash)| old_icons.get(*key).is_some_and(|old| old != *hash))
        .map(|(key, _)| key.clone())
        .collect::<Vec<_>>();
    let renamed = new
        .iter()
        .filter_map(|name| {
            let matches = deleted
                .iter()
                .filter(|old| {
                    let same_pack =
                        old.rsplit_once('/').map(|p| p.0) == name.rsplit_once('/').map(|p| p.0);
                    same_pack && old_icons.get(*old) == new_icons.get(name)
                })
                .collect::<Vec<_>>();
            if let [old] = matches.as_slice() {
                let copies = new
                    .iter()
                    .filter(|other| new_icons.get(*other) == old_icons.get(*old))
                    .count();
                if copies == 1 {
                    return Some(json!({ "from": old, "to": name }));
                }
            }
            None
        })
        .collect::<Vec<_>>();
    let result = json!({
        "added": new,
        "modified": modified,
        "removed": deleted,
        "renamed": renamed,
        "changedLicenses": changed_licenses,
        "changedUpstream": changed_locks,
    });
    println!("{}", serde_json::to_string_pretty(&result)?);
    Ok(())
}

fn changed_keys<T: PartialEq>(
    before: &BTreeMap<String, T>,
    after: &BTreeMap<String, T>,
) -> Vec<String> {
    before
        .keys()
        .chain(after.keys())
        .filter(|key| before.get(*key) != after.get(*key))
        .cloned()
        .collect::<std::collections::BTreeSet<_>>()
        .into_iter()
        .collect()
}
