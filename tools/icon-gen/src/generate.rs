use std::{
    collections::{BTreeMap, BTreeSet},
    fs,
    path::{Path, PathBuf},
};

use anyhow::{Context, Result, bail, ensure};
use globset::{Glob, GlobSet, GlobSetBuilder};
use serde::{Deserialize, Serialize};
use walkdir::WalkDir;

use crate::{
    config::{self, Config, Global, Pack, Style},
    kotlin, svg,
};

const CACHE_SCHEMA: u32 = 1;

#[derive(Default, Deserialize, Serialize)]
struct State {
    schema: u32,
    entries: BTreeMap<String, Entry>,
}

#[derive(Clone, Deserialize, Serialize)]
struct Entry {
    key: String,
    kotlin_sha: String,
    icon: Metadata,
}

#[derive(Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Metadata {
    pub icon_id: String,
    pub pack: String,
    pub style: String,
    pub name: String,
    pub source: String,
    pub namespace: String,
    pub kotlin_reference: String,
    pub imports: Vec<String>,
    pub viewport: [f32; 2],
    pub default_size: [f32; 2],
    pub source_sha: String,
    pub dynamic_stroke: bool,
    pub override_target: Option<String>,
    pub color_mode: String,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub keywords: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub weight: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub asset_license: Option<config::ApprovedAsset>,
}

pub fn manifest_path(root: &Path, config: &Config, internal: bool) -> Result<PathBuf> {
    Ok(root.join(if internal {
        Path::new("build/generated/iconkit/internal/manifest.json")
    } else {
        config::relative(&config.global.manifest_output)?
    }))
}

pub struct Input {
    pub relative_path: String,
    pub path: PathBuf,
    pub name: String,
    pub style: Style,
    pub override_target: Option<String>,
}

pub fn run(root: &Path, selected: Option<&str>, include_private: bool) -> Result<()> {
    let root = root.canonicalize().context("Resolve project root")?;
    let config = Config::read(&root)?;
    let base = config::relative(if include_private {
        "build/generated/iconkit/internal"
    } else {
        "build/generated/iconkit"
    })?;
    let output = root.join(base);
    fs::create_dir_all(&output)?;
    let output = output.canonicalize()?;
    ensure!(
        output.starts_with(&root),
        "Generation output outside the repository"
    );
    let lock = fs::File::create(output.join(".generate.lock"))?;
    lock.lock()?;
    let candidates = config
        .packs
        .iter()
        .filter(|(id, _)| selected.is_none_or(|name| name == *id))
        .collect::<Vec<_>>();
    ensure!(
        selected.is_none() || !candidates.is_empty(),
        "Unknown pack {}",
        selected.unwrap_or_default()
    );
    let generator =
        blake3::hash(&fs::read(std::env::current_exe()?).context("Read generator binary")?);
    let mut converted = 0;
    let mut hit = 0;
    let mut deleted = 0;
    let mut outputs = Vec::new();
    let mut changes = Vec::new();
    for (id, pack) in candidates {
        let destination = output.join(id);
        if !pack.enabled && !(pack.is_private() && include_private) {
            if destination.join("state.json").is_file() {
                changes.push((destination, None));
            }
            continue;
        }
        if pack.is_private() && !include_private {
            if selected.is_some() {
                bail!("Private pack {id} requires --include-private");
            }
            continue;
        }
        let pending = prepare_pack(&root, &output, id, pack, &config, generator)
            .with_context(|| format!("Pack {id}"))?;
        converted += pending.converted;
        hit += pending.hit;
        deleted += pending.deleted;
        outputs.push(pending);
    }
    let (destination, manifest) =
        stage_manifest(&root, &output, &config, include_private, &outputs)?;
    for pending in &outputs {
        if pending.refresh {
            changes.push((pending.destination.clone(), Some(pending.stage.path())));
        }
    }
    let manifest = manifest.into_temp_path();
    changes.push((destination, Some(manifest.as_ref())));
    publish(&output, &changes)?;
    println!(
        "scanned={} converted={converted} cacheHit={hit} deleted={deleted}",
        converted + hit
    );
    Ok(())
}

struct PendingPack {
    destination: PathBuf,
    stage: tempfile::TempDir,
    converted: usize,
    hit: usize,
    deleted: usize,
    refresh: bool,
}

pub fn publish(base: &Path, changes: &[(PathBuf, Option<&Path>)]) -> Result<()> {
    let backup = tempfile::tempdir_in(base)?;
    let mut applied = Vec::new();
    for (index, (destination, staged)) in changes.iter().enumerate() {
        let previous = backup.path().join(index.to_string());
        let result = (|| -> Result<()> {
            let original = destination.try_exists()?;
            if original {
                fs::rename(destination, &previous)?;
            }
            applied.push((destination, previous, original, None));
            if let Some(staged) = staged {
                fs::rename(staged, destination)?;
                applied.last_mut().expect("Recorded destination").3 = Some(*staged);
            }
            Ok(())
        })();
        if let Err(error) = result {
            let mut failures = Vec::new();
            for (target, previous, original, staged) in applied.into_iter().rev() {
                let restore = (|| -> Result<()> {
                    if let Some(staged) = staged {
                        fs::rename(target, staged)?;
                    }
                    if original {
                        fs::rename(previous, target)?;
                    }
                    Ok(())
                })();
                if let Err(restore) = restore {
                    failures.push(format!("{}: {restore}", target.display()));
                }
            }
            if !failures.is_empty() {
                bail!(
                    "Publish failed: {error}; restore from {}: {}",
                    backup.keep().display(),
                    failures.join(", ")
                );
            }
            return Err(error).with_context(|| format!("Publish {}", destination.display()));
        }
    }
    Ok(())
}

fn prepare_pack(
    root: &Path,
    base: &Path,
    id: &str,
    pack: &Pack,
    config: &Config,
    generator: blake3::Hash,
) -> Result<PendingPack> {
    let license = license_path(root, pack)?;
    let global = &config.global;
    let (mut inputs, excluded) = scan(root, pack)?;
    if pack.is_private() {
        crate::overrides::apply(root, config, pack, &mut inputs)?;
    }
    ensure!(
        !inputs.is_empty(),
        "No SVG files matched the pack configuration"
    );
    let destination = base.join(id);
    let old = read_state(&destination);
    let keys = inputs
        .iter()
        .map(|input| input.relative_path.as_str())
        .collect::<BTreeSet<_>>();
    let deleted = old
        .entries
        .keys()
        .filter(|key| !keys.contains(key.as_str()))
        .count();
    let stage = tempfile::Builder::new()
        .prefix(".iconkit-")
        .tempdir_in(base)?;
    let exclusions = serde_json::to_vec_pretty(&excluded)?;
    fs::write(stage.path().join("exclusions.json"), &exclusions)?;
    let exclusions_changed =
        !fs::read(destination.join("exclusions.json")).is_ok_and(|previous| previous == exclusions);
    let package_path = PathBuf::from(pack.package.replace('.', "/"));
    let kotlin_out = Path::new("kotlin").join(package_path);
    fs::create_dir_all(stage.path().join(&kotlin_out))?;
    let namespace_file = kotlin_out.join("IconKitNamespaces.kt");
    let namespace = kotlin::namespace_source(global, pack);
    let namespace_changed = !fs::read(destination.join(&namespace_file))
        .is_ok_and(|bytes| bytes == namespace.as_bytes());
    fs::write(stage.path().join(namespace_file), namespace)?;
    let license_changed = if let Some(license) = license {
        let relative_license = format!("resources/META-INF/licenses/{id}.txt");
        let target = stage.path().join(&relative_license);
        let content = fs::read(license)?;
        fs::create_dir_all(target.parent().context("Missing license parent")?)?;
        fs::write(target, &content)?;
        let mut changed =
            !fs::read(destination.join(relative_license)).is_ok_and(|previous| previous == content);
        if pack.notice.is_some() || pack.asset_license.is_some() {
            let path = format!("resources/META-INF/licenses/{id}-notice.json");
            let notice = serde_json::to_vec_pretty(&serde_json::json!({
                "upstream": pack.upstream,
                "notice": pack.notice,
                "review": pack.asset_license,
            }))?;
            fs::write(stage.path().join(&path), &notice)?;
            changed |= !fs::read(destination.join(path)).is_ok_and(|previous| previous == notice);
        }
        changed
    } else {
        false
    };
    let mut effective_pack = serde_json::to_value(pack)?;
    if let Some(fields) = effective_pack.as_object_mut() {
        for name in [
            "license",
            "notice",
            "upstream",
            "batch",
            "enabled",
            "output_module",
            "lucide_metadata",
        ] {
            fields.remove(name);
        }
    }
    let fingerprint = serde_json::to_vec(&(effective_pack, global))?;
    let mut entries = BTreeMap::new();
    let mut names = BTreeMap::new();
    let mut converted = 0;
    let mut hit = 0;
    let mut conversion_errors = Vec::new();
    for input in inputs {
        let relative_path = &input.relative_path;
        let keywords = if pack.lucide_metadata {
            lucide_keywords(&input.path)?
        } else {
            Vec::new()
        };
        let prefix = if pack.filled_source.is_some() {
            format!("{}_", input.style.name())
        } else {
            String::new()
        };
        let output_file = kotlin_out.join(format!("{prefix}{}.kt", input.name));
        if let Some(previous) = names.insert(
            output_file.to_string_lossy().to_ascii_lowercase(),
            relative_path.clone(),
        ) {
            bail!("Kotlin name collision: {previous} and {relative_path}");
        }
        let svg_source =
            fs::read_to_string(&input.path).with_context(|| format!("Read {relative_path}"))?;
        let mut hash = blake3::Hasher::new();
        hash.update(&CACHE_SCHEMA.to_le_bytes());
        hash.update(generator.as_bytes());
        hash.update(&fingerprint);
        hash.update(input.style.name().as_bytes());
        if let Some(target) = &input.override_target {
            hash.update(target.as_bytes());
        }
        hash.update(svg_source.as_bytes());
        let key = hash.finalize().to_hex().to_string();
        let cached = old
            .entries
            .get(relative_path)
            .filter(|entry| entry.key == key)
            .and_then(|entry| {
                let bytes = fs::read(destination.join(&output_file)).ok()?;
                (blake3::hash(&bytes).to_hex().as_str() == entry.kotlin_sha)
                    .then_some((entry, bytes))
            });
        if let Some((cached, bytes)) = cached {
            fs::write(stage.path().join(&output_file), bytes)?;
            let mut cached = cached.clone();
            cached.icon.keywords = keywords;
            entries.insert(relative_path.clone(), cached);
            hit += 1;
        } else {
            let icon = match svg::parse(&svg_source, pack, input.style) {
                Ok(icon) => icon,
                Err(error) => {
                    conversion_errors.push(format!("SVG {relative_path}: {error:#}"));
                    continue;
                }
            };
            for warning in &icon.warnings {
                eprintln!("{id} {relative_path}: {warning}");
            }
            let code = kotlin::icon_source(global, pack, input.style, &input.name, &icon);
            fs::write(stage.path().join(&output_file), &code)?;
            let mut metadata = metadata(id, pack, global, &input, &icon, &svg_source);
            metadata.keywords = keywords;
            entries.insert(
                relative_path.clone(),
                Entry {
                    key,
                    kotlin_sha: blake3::hash(code.as_bytes()).to_hex().to_string(),
                    icon: metadata,
                },
            );
            converted += 1;
        }
    }
    ensure!(
        conversion_errors.is_empty(),
        "{}",
        conversion_errors.join("\n")
    );
    let state = State {
        schema: CACHE_SCHEMA,
        entries,
    };
    let state = serde_json::to_vec(&state)?;
    let state_changed =
        !fs::read(destination.join("state.json")).is_ok_and(|previous| previous == state);
    fs::write(stage.path().join("state.json"), state)?;
    Ok(PendingPack {
        destination,
        stage,
        converted,
        hit,
        deleted,
        refresh: namespace_changed
            || exclusions_changed
            || license_changed
            || state_changed
            || converted != 0
            || deleted != 0,
    })
}

pub fn discover(root: &Path, pack: &Pack) -> Result<Vec<Input>> {
    Ok(scan(root, pack)?.0)
}

fn scan(root: &Path, pack: &Pack) -> Result<(Vec<Input>, BTreeMap<String, String>)> {
    let sources = if let Some(filled) = &pack.filled_source {
        vec![
            (pack.source.as_str(), Style::Outline),
            (filled.as_str(), Style::Filled),
        ]
    } else {
        vec![(pack.source.as_str(), pack.style)]
    };
    let include = globs(&pack.include_glob)?;
    let exclude = globs(&pack.exclude_glob)?;
    let mut inputs = Vec::new();
    let mut excluded = BTreeMap::new();
    for (source, style) in sources {
        let directory = config::existing(root, source)?;
        ensure!(
            directory.is_dir(),
            "SVG source is not a directory: {source}"
        );
        for entry in WalkDir::new(&directory).min_depth(1).sort_by_file_name() {
            let entry = entry?;
            let path = entry.path();
            ensure!(
                !entry.path_is_symlink(),
                "Unexpected symlink {}",
                path.display()
            );
            if !entry.file_type().is_file()
                || !path
                    .extension()
                    .is_some_and(|ext| ext.eq_ignore_ascii_case("svg"))
            {
                continue;
            }
            let in_pack = path.strip_prefix(&directory)?;
            let key = in_pack
                .to_str()
                .context("Invalid SVG path encoding")?
                .replace('\\', "/");
            let reason = pack.exclusions.get(&key).map(String::as_str).or_else(|| {
                if pack
                    .asset_license
                    .as_ref()
                    .is_some_and(|review| !review.files.contains_key(&key))
                {
                    return Some("No verified redistribution license");
                }
                if exclude.is_match(in_pack) {
                    Some("Excluded variant")
                } else if !include.is_empty() && !include.is_match(in_pack) {
                    Some("Variant outside pack scope")
                } else {
                    None
                }
            });
            if let Some(reason) = reason {
                excluded.insert(format!("{source}/{key}"), reason.to_string());
                continue;
            }
            let stem = path
                .file_stem()
                .and_then(|s| s.to_str())
                .context("Invalid SVG filename encoding")?;
            let stem = match &pack.name_suffix {
                Some(suffix) => stem
                    .strip_suffix(suffix)
                    .with_context(|| format!("{} is missing suffix {suffix}", path.display()))?,
                None => stem,
            };
            let name = match pack.names.get(&key) {
                Some(name) => name.clone(),
                None => normalize_name(stem)?,
            };
            inputs.push(Input {
                relative_path: path
                    .strip_prefix(root)?
                    .to_str()
                    .context("Invalid source path encoding")?
                    .replace('\\', "/"),
                path: path.to_owned(),
                name,
                style,
                override_target: None,
            });
        }
    }
    Ok((inputs, excluded))
}

fn globs(patterns: &[String]) -> Result<GlobSet> {
    let mut builder = GlobSetBuilder::new();
    for pattern in patterns {
        builder.add(Glob::new(pattern)?);
    }
    Ok(builder.build()?)
}

pub fn license_path(root: &Path, pack: &Pack) -> Result<Option<PathBuf>> {
    if pack.is_private() {
        return Ok(None);
    }
    if let Some(review) = &pack.asset_license {
        crate::asset_license::validate(root, pack, review)?;
        return Ok(Some(config::existing(root, &review.notice_path)?));
    }
    let directory = config::existing(root, &pack.source)?;
    let boundary = if let Some(library) = pack
        .source
        .strip_prefix("assets/upstream/")
        .and_then(|rest| rest.split('/').next())
    {
        root.join("assets/upstream").join(library)
    } else {
        directory
            .parent()
            .context("No parent for source")?
            .to_path_buf()
    };
    ["LICENSE", "LICENSE.md", "LICENSE.txt"]
        .into_iter()
        .map(|name| boundary.join(name))
        .find(|path| path.is_file())
        .map(Some)
        .with_context(|| format!("Missing upstream LICENSE in {}", boundary.display()))
}

pub fn normalize_name(stem: &str) -> Result<String> {
    let mut name = String::new();
    for part in stem
        .split(|c: char| !c.is_ascii_alphanumeric())
        .filter(|part| !part.is_empty())
    {
        let mut chars = part.chars();
        name.push(
            chars
                .next()
                .context("Empty name segment")?
                .to_ascii_uppercase(),
        );
        name.extend(chars);
    }
    ensure!(!name.is_empty(), "Invalid Kotlin name for {stem}");
    if name.as_bytes()[0].is_ascii_digit() {
        name.insert_str(0, "Icon");
    }
    Ok(name)
}

fn metadata(
    id: &str,
    pack: &Pack,
    global: &Global,
    input: &Input,
    icon: &svg::Icon,
    source: &str,
) -> Metadata {
    let style = input.style.name();
    let namespace = if pack.filled_source.is_some() {
        format!(
            "{}.{}",
            pack.namespace,
            if input.style == Style::Filled {
                "Filled"
            } else {
                "Outline"
            }
        )
    } else {
        pack.namespace.clone()
    };
    let mut parts = namespace.split('.');
    let first = parts.next().unwrap_or_default();
    let mut imports = vec![format!("{}.{}", global.core_package, global.root_object)];
    if !matches!(first, "Tabler" | "Custom" | "Phosphor" | "Flags") {
        imports.push(format!("{}.{first}", pack.package));
    }
    imports.extend(parts.map(|part| format!("{}.{part}", pack.package)));
    imports.push(format!("{}.{}", pack.package, input.name));
    Metadata {
        icon_id: format!("{id}/{style}/{}", input.name),
        pack: id.to_owned(),
        style: style.into(),
        name: input.name.clone(),
        source: input.relative_path.clone(),
        kotlin_reference: format!("{}.{namespace}.{}", global.root_object, input.name),
        namespace,
        imports,
        viewport: [icon.width, icon.height],
        default_size: [icon.default_width, icon.default_height],
        source_sha: blake3::hash(source.as_bytes()).to_hex().to_string(),
        dynamic_stroke: pack.allow_dynamic_stroke
            && input.style == Style::Outline
            && icon.paths.iter().any(|p| p.stroke.is_some()),
        override_target: input.override_target.clone(),
        color_mode: icon.color_mode().into(),
        keywords: Vec::new(),
        weight: pack.weight.clone(),
        asset_license: pack.asset_license.as_ref().and_then(|review| {
            input
                .relative_path
                .strip_prefix(&pack.source)?
                .strip_prefix('/')
                .and_then(|path| review.files.get(path))
                .cloned()
        }),
    }
}

fn lucide_keywords(svg: &Path) -> Result<Vec<String>> {
    #[derive(Deserialize)]
    struct Metadata {
        #[serde(default)]
        tags: Vec<String>,
        #[serde(default)]
        categories: Vec<String>,
    }
    let metadata = svg.with_extension("json");
    let bytes = fs::read(&metadata)
        .with_context(|| format!("Read Lucide metadata {}", metadata.display()))?;
    let entry: Metadata = serde_json::from_slice(&bytes)
        .with_context(|| format!("Parse Lucide metadata {}", metadata.display()))?;
    Ok(entry
        .tags
        .into_iter()
        .chain(entry.categories)
        .collect::<BTreeSet<_>>()
        .into_iter()
        .collect())
}

fn read_state(directory: &Path) -> State {
    fs::read(directory.join("state.json"))
        .ok()
        .and_then(|bytes| serde_json::from_slice::<State>(&bytes).ok())
        .filter(|state| state.schema == CACHE_SCHEMA)
        .unwrap_or_default()
}

fn stage_manifest(
    root: &Path,
    base: &Path,
    config: &Config,
    include_private: bool,
    outputs: &[PendingPack],
) -> Result<(PathBuf, tempfile::NamedTempFile)> {
    let destination = manifest_path(root, config, include_private)?;
    let parent = destination
        .parent()
        .context("Manifest output has no parent")?;
    fs::create_dir_all(parent)?;
    ensure!(
        parent.canonicalize()?.starts_with(root),
        "Manifest output outside the repository"
    );
    ensure!(
        !destination.is_dir(),
        "Manifest path is a directory: {}",
        destination.display()
    );
    ensure!(
        !config
            .packs
            .keys()
            .any(|id| destination.starts_with(base.join(id))),
        "Manifest path overlaps managed pack output"
    );
    let mut temp = tempfile::NamedTempFile::new_in(parent)?;
    let lock_file = root.join("icons.lock");
    let locks = if lock_file.is_file() {
        serde_json::from_slice::<serde_json::Value>(&fs::read(lock_file)?)?["libraries"].clone()
    } else {
        serde_json::json!({})
    };
    let mut licenses = BTreeMap::new();
    let mut entries = Vec::new();
    for (id, pack) in &config.packs {
        if !(pack.enabled || include_private && pack.is_private())
            || pack.is_private() && !include_private
        {
            continue;
        }
        let pack_output = base.join(id);
        let state = outputs
            .iter()
            .find(|pending| pending.destination == pack_output)
            .map_or_else(
                || read_state(&pack_output),
                |pending| read_state(pending.stage.path()),
            );
        if !state.entries.is_empty()
            && let Some(path) = license_path(root, pack)?
        {
            licenses.insert(id, blake3::hash(&fs::read(path)?).to_hex().to_string());
        }
        entries.extend(state.entries.into_values().map(|entry| entry.icon));
    }
    serde_json::to_writer_pretty(
        temp.as_file_mut(),
        &serde_json::json!({ "schemaVersion": 1, "icons": entries, "upstream": locks, "licenses": licenses }),
    )?;
    Ok((destination, temp))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn restores_previous_batch_after_publish_failure() {
        let fixture = tempfile::tempdir().unwrap();
        let original = fixture.path().join("original");
        let staged = fixture.path().join("stage");
        fs::write(&original, "previous").unwrap();
        fs::write(&staged, "candidate").unwrap();
        let missing = fixture.path().join("missing-stage");
        let changes = [
            (original.clone(), Some(staged.as_path())),
            (fixture.path().join("manifest"), Some(missing.as_path())),
        ];
        assert!(publish(fixture.path(), &changes).is_err());
        assert_eq!(fs::read_to_string(original).unwrap(), "previous");
        assert_eq!(fs::read_to_string(staged).unwrap(), "candidate");
    }
}
