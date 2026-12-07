use std::{collections::BTreeSet, fmt::Write as _, fs, path::Path};

use anyhow::{Context, Result, ensure};
use serde_json::json;

use crate::{
    catalog::Manifest,
    config::{self, Config},
    generate::publish,
};

const CHUNK_SIZE: usize = 128;

pub fn export(root: &Path, include_private: bool, packs: &[String], pixel: bool) -> Result<()> {
    let root = root.canonicalize()?;
    let config = Config::read(&root)?;
    let public = (!pixel || !include_private)
        .then(|| Manifest::read(&root, &config, false))
        .transpose()?;
    let private = include_private
        .then(|| Manifest::read(&root, &config, true))
        .transpose()?;
    let visible = public
        .iter()
        .flat_map(|manifest| &manifest.icons)
        .chain(private.iter().flat_map(|manifest| &manifest.icons));
    let icons = visible
        .filter(|icon| {
            (!pixel || (icon.pack == "custom") == include_private)
                && (packs.is_empty() || packs.contains(&icon.pack))
        })
        .collect::<Vec<_>>();
    for pack in packs {
        ensure!(
            icons.iter().any(|icon| &icon.pack == pack),
            "Unavailable sample pack {pack}"
        );
    }
    let registry = config::relative(&config.global.registry_output)?;
    let mut components = registry.components();
    let mut output = components
        .by_ref()
        .take_while(|component| component.as_os_str() != "kotlin")
        .collect::<std::path::PathBuf>();
    ensure!(
        output.starts_with("sample/build/") && components.count() > 0,
        "Invalid sample registry output"
    );
    let package = if pixel {
        "com.iconkit.regression"
    } else {
        "com.iconkit.sample"
    };
    if pixel {
        output = if include_private {
            "regression/pixel-diff/build/generated/iconkit/internal".into()
        } else {
            "regression/pixel-diff/build/generated/iconkit/public".into()
        };
    }
    let destination = root.join(output);
    let parent = destination.parent().context("Missing registry parent")?;
    fs::create_dir_all(parent)?;
    ensure!(
        parent.canonicalize()?.starts_with(&root),
        "Registry output outside repository"
    );
    let stage = tempfile::tempdir_in(parent)?;
    let sources = stage.path().join("kotlin").join(package.replace('.', "/"));
    let assets = stage.path().join("assets");
    fs::create_dir_all(&sources)?;
    fs::create_dir_all(&assets)?;
    let mut entries = Vec::new();
    let mut dispatcher =
        format!("package {package}\n\nimport androidx.compose.ui.graphics.vector.ImageVector\n\n");
    dispatcher.push_str("internal fun findVector(index: Int, stroke: Float? = null): ImageVector? = when (index / 128) {\n");
    for (chunk, icons) in icons.chunks(CHUNK_SIZE).enumerate() {
        writeln!(
            dispatcher,
            "    {chunk} -> renderGroup{chunk}(index, stroke)"
        )
        .unwrap();
        let mut rules = String::new();
        let mut imports = BTreeSet::new();
        for (offset, icon) in icons.iter().enumerate() {
            let index = chunk * CHUNK_SIZE + offset;
            let mut components = icon
                .kotlin_reference
                .split('.')
                .map(str::to_owned)
                .collect::<Vec<_>>();
            for (level, component) in components.iter_mut().enumerate() {
                if level == 0 {
                    imports.insert(format!(
                        "import {}.{}",
                        config.global.core_package, config.global.root_object
                    ));
                    continue;
                }
                if let Some(path) = icon
                    .imports
                    .iter()
                    .find(|path| path.rsplit('.').next() == Some(component))
                {
                    let alias = format!("icon{index}part{level}");
                    imports.insert(format!("import {path} as {alias}"));
                    *component = alias;
                }
            }
            let reference = components.join(".");
            if icon.dynamic_stroke {
                writeln!(
                    rules,
                    "    {index} -> if (stroke == null) {reference} else {reference}(stroke)"
                )
                .unwrap();
            } else {
                writeln!(rules, "    {index} -> {reference}").unwrap();
            }
            let mut value = serde_json::to_value(icon)?;
            let library = icon
                .source
                .strip_prefix("assets/upstream/")
                .and_then(|rest| rest.split('/').next());
            value["index"] = json!(index);
            value["upstreamVersion"] = library
                .and_then(|library| public.as_ref()?.upstream.get(library)?.get("tag"))
                .cloned()
                .unwrap_or_default();
            entries.push(value);
        }
        let mut code = format!(
            "package {package}\n\nimport androidx.compose.ui.graphics.vector.ImageVector\n"
        );
        for import in imports {
            writeln!(code, "{import}").unwrap();
        }
        writeln!(code, "\ninternal fun renderGroup{chunk}(index: Int, stroke: Float?): ImageVector? = when (index) {{\n{rules}    else -> null\n}}").unwrap();
        fs::write(sources.join(format!("IconGroup{chunk}.kt")), code)?;
    }
    dispatcher.push_str("    else -> null\n}\n");
    fs::write(sources.join("IconRegistry.kt"), dispatcher)?;
    fs::write(
        assets.join("iconkit-index.json"),
        serde_json::to_vec(&entries)?,
    )?;
    publish(parent, &[(destination.clone(), Some(stage.path()))])
}
