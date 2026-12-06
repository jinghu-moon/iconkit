use std::{
    collections::BTreeMap,
    fs,
    path::{Component, Path, PathBuf},
};

use anyhow::{Context, Result, ensure};
use serde::{Deserialize, Serialize};

#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Config {
    pub global: Global,
    pub packs: BTreeMap<String, Pack>,
}

#[derive(Deserialize, Serialize)]
#[serde(default, deny_unknown_fields)]
pub struct Global {
    pub root_object: String,
    pub core_package: String,
    pub float_precision: usize,
    pub compact_paths: bool,
    pub max_commands_per_method: usize,
    pub manifest_output: String,
    pub registry_output: String,
}

impl Default for Global {
    fn default() -> Self {
        Self {
            root_object: "KitIcons".into(),
            core_package: "com.iconkit.core".into(),
            float_precision: 3,
            compact_paths: true,
            max_commands_per_method: 400,
            manifest_output: "build/generated/iconkit/manifest.json".into(),
            registry_output:
                "sample/build/generated/iconkit/kotlin/com/iconkit/sample/IconRegistry.kt".into(),
        }
    }
}

#[derive(Clone, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct Pack {
    pub enabled: bool,
    pub batch: u8,
    pub source: String,
    pub package: String,
    pub namespace: String,
    pub color_mode: ColorMode,
    pub license: String,
    #[serde(default)]
    pub style: Style,
    pub output_module: Option<String>,
    pub upstream: Option<String>,
    pub notice: Option<String>,
    pub asset_license: Option<AssetLicense>,
    pub filled_source: Option<String>,
    pub overrides_dir: Option<String>,
    #[serde(default)]
    pub visibility: Visibility,
    pub default_stroke_width: Option<f32>,
    pub default_height_dp: Option<f32>,
    pub name_suffix: Option<String>,
    #[serde(default)]
    pub names: BTreeMap<String, String>,
    pub weight: Option<String>,
    #[serde(default)]
    pub lucide_metadata: bool,
    #[serde(default)]
    pub allow_dynamic_stroke: bool,
    #[serde(default)]
    pub strict_stroke_lint: bool,
    #[serde(default)]
    pub allow_clip_path: bool,
    #[serde(default)]
    pub allow_gradients: bool,
    #[serde(default)]
    pub allow_path_alpha: bool,
    #[serde(default)]
    pub allow_non_square: bool,
    #[serde(default)]
    pub strip_empty_bounds: bool,
    #[serde(default)]
    pub include_glob: Vec<String>,
    #[serde(default)]
    pub exclude_glob: Vec<String>,
    #[serde(default)]
    pub exclusions: BTreeMap<String, String>,
}

#[derive(Clone, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct AssetLicense {
    pub version: String,
    pub commit: String,
    pub notice_path: String,
    pub notice_sha256: String,
    pub files: BTreeMap<String, ApprovedAsset>,
}

#[derive(Clone, Deserialize, Serialize)]
#[serde(deny_unknown_fields)]
pub struct ApprovedAsset {
    pub license: String,
    pub copyright: String,
    pub origin: String,
    pub sha256: String,
}

#[derive(Clone, Copy, Debug, Default, Deserialize, Eq, PartialEq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Style {
    #[default]
    Flat,
    Outline,
    Filled,
    Duotone,
}

impl Style {
    pub fn name(self) -> &'static str {
        match self {
            Self::Flat => "flat",
            Self::Outline => "outline",
            Self::Filled => "filled",
            Self::Duotone => "duotone",
        }
    }
}

#[derive(Clone, Copy, Default, Deserialize, Eq, PartialEq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum Visibility {
    #[default]
    Public,
    Private,
}

#[derive(Clone, Copy, Deserialize, Eq, PartialEq, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum ColorMode {
    Monochrome,
    Multicolor,
}

impl Config {
    pub fn read(root: &Path) -> Result<Self> {
        let path = root.join("icons.toml");
        let contents =
            fs::read_to_string(&path).with_context(|| format!("Read {}", path.display()))?;
        let config: Self = toml::from_str(&contents).context("Invalid icons.toml")?;
        let global = &config.global;
        ensure!(
            identifier(&global.root_object),
            "Invalid Kotlin root object"
        );
        ensure!(
            qualified(&global.core_package),
            "Invalid Kotlin core package"
        );
        ensure!(
            (3..=7).contains(&global.float_precision),
            "float_precision must be 3–7"
        );
        ensure!(
            global.max_commands_per_method > 0,
            "max_commands_per_method must be positive"
        );
        relative(&global.manifest_output)?;
        relative(&global.registry_output)?;
        for (id, pack) in &config.packs {
            ensure!(
                !id.is_empty()
                    && id
                        .bytes()
                        .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == b'-'),
                "Invalid pack ID {id}"
            );
            pack.validate()
                .with_context(|| format!("Invalid pack {id}"))?;
        }
        Ok(config)
    }
}

impl Pack {
    fn validate(&self) -> Result<()> {
        ensure!(self.batch > 0, "batch must be positive");
        ensure!(
            qualified(&self.package),
            "Invalid Kotlin package {}",
            self.package
        );
        ensure!(
            qualified(&self.namespace),
            "Invalid Kotlin namespace {}",
            self.namespace
        );
        ensure!(!self.license.trim().is_empty(), "Missing license metadata");
        for path in std::iter::once(&self.source)
            .chain(&self.filled_source)
            .chain(&self.overrides_dir)
            .chain(&self.output_module)
        {
            relative(path)?;
        }
        for value in self
            .default_height_dp
            .into_iter()
            .chain(self.default_stroke_width)
        {
            ensure!(
                value.is_finite() && value > 0.0,
                "Dimensions and strokes must be finite and positive"
            );
        }
        if let Some(suffix) = &self.name_suffix {
            ensure!(
                suffix.starts_with('-')
                    && suffix.len() > 1
                    && suffix[1..].bytes().all(|b| b.is_ascii_lowercase()),
                "Invalid required name suffix {suffix}"
            );
        }
        for (source, name) in &self.names {
            relative(source)?;
            ensure!(
                identifier(name) && name.as_bytes()[0].is_ascii_uppercase(),
                "Invalid Kotlin icon name {name} for {source}"
            );
        }
        for (source, reason) in &self.exclusions {
            relative(source)?;
            ensure!(
                !reason.trim().is_empty(),
                "Missing reason for exclusion {source}"
            );
        }
        if self.license == "per-asset" {
            ensure!(
                self.asset_license.is_some(),
                "Per-asset license requires an allowlist"
            );
        }
        if let Some(review) = &self.asset_license {
            relative(&review.notice_path)?;
            ensure!(!review.files.is_empty(), "Empty asset license allowlist");
            for (path, asset) in &review.files {
                relative(path)?;
                ensure!(
                    matches!(asset.license.as_str(), "MIT" | "Apache-2.0" | "CC0-1.0"),
                    "Unsupported redistribution license {} for {path}",
                    asset.license
                );
                ensure!(
                    !asset.copyright.trim().is_empty() && asset.origin.starts_with("https://"),
                    "Missing attribution or origin for {path}"
                );
            }
        }
        Ok(())
    }

    pub fn is_private(&self) -> bool {
        self.visibility == Visibility::Private
    }
}

pub fn relative(value: &str) -> Result<&Path> {
    let path = Path::new(value);
    ensure!(
        !value.is_empty()
            && !value.contains(['\\', ':'])
            && path
                .components()
                .all(|part| matches!(part, Component::Normal(_))),
        "Path outside the repository or not portable: {value}"
    );
    Ok(path)
}

pub fn existing(root: &Path, relative_path: &str) -> Result<PathBuf> {
    let path = root.join(relative(relative_path)?);
    let resolved = path
        .canonicalize()
        .with_context(|| format!("Missing {relative_path}"))?;
    ensure!(
        resolved.starts_with(root),
        "Path outside the repository: {relative_path}"
    );
    Ok(resolved)
}

fn qualified(value: &str) -> bool {
    value.split('.').all(identifier)
}

fn identifier(value: &str) -> bool {
    let mut chars = value.bytes();
    chars
        .next()
        .is_some_and(|c| c.is_ascii_alphabetic() || c == b'_')
        && chars.all(|c| c.is_ascii_alphanumeric() || c == b'_')
}
