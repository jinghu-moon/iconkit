use std::{
    fs,
    path::{Path, PathBuf},
    process::{Command, Output},
    sync::atomic::{AtomicUsize, Ordering},
};

const VALID: &str = r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path fill="currentColor" d="M2 2L10 2Q22 2 22 10C22 22 10 22 2 22Z"/></svg>"#;
const CONFIG: &str = r#"
[global]
root_object = "KitIcons"
core_package = "com.iconkit.core"
float_precision = 3

[packs.fixture]
enabled = true
batch = 1
source = "assets/svg"
package = "com.iconkit.fixture"
namespace = "Fixture.Outline"
color_mode = "monochrome"
style = "outline"
license = "MIT"
"#;

struct Fixture(PathBuf);

impl Fixture {
    fn new() -> Self {
        static NEXT: AtomicUsize = AtomicUsize::new(0);
        let root = std::env::temp_dir().join(format!(
            "IconKit generator test {}-{}",
            std::process::id(),
            NEXT.fetch_add(1, Ordering::Relaxed)
        ));
        fs::create_dir_all(root.join("assets/svg")).unwrap();
        let fixture = Self(root);
        fixture.write("icons.toml", CONFIG);
        fixture.write("assets/LICENSE", "Test fixture MIT license");
        fixture.write("assets/svg/send.svg", VALID);
        fixture
    }

    fn write(&self, path: &str, contents: &str) {
        let destination = self.0.join(path);
        fs::create_dir_all(destination.parent().unwrap()).unwrap();
        fs::write(destination, contents).unwrap();
    }

    fn run(&self, additional: &[&str]) -> Output {
        self.command("generate", additional)
    }

    fn command(&self, command: &str, additional: &[&str]) -> Output {
        Command::new(env!("CARGO_BIN_EXE_icon-gen"))
            .arg(command)
            .arg("--project-root")
            .arg(&self.0)
            .args(additional)
            .output()
            .unwrap()
    }

    fn success(&self, additional: &[&str]) -> String {
        let output = self.run(additional);
        assert!(
            output.status.success(),
            "{}",
            String::from_utf8_lossy(&output.stderr)
        );
        String::from_utf8(output.stdout).unwrap()
    }

    fn failure(&self, additional: &[&str], expected: &str) {
        let output = self.run(additional);
        let stderr = String::from_utf8(output.stderr).unwrap();
        assert!(!output.status.success(), "expected failure for {expected}");
        assert!(stderr.contains(expected), "{stderr}");
    }

    fn output(&self) -> PathBuf {
        self.0.join("build/generated/iconkit/fixture")
    }

    fn generated(&self, name: &str) -> PathBuf {
        self.output().join("kotlin/com/iconkit/fixture").join(name)
    }
}

#[test]
fn splits_long_paths_and_many_paths_without_reordering_clip_groups() {
    let fixture = Fixture::new();
    fixture.write(
        "icons.toml",
        &CONFIG.replace(
            "color_mode = \"monochrome\"",
            "color_mode = \"multicolor\"\nallow_clip_path = true",
        ),
    );
    let mut svg = String::from(
        r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
        <defs><clipPath id="clip"><rect width="20" height="20"/></clipPath></defs>
        <g clip-path="url(#clip)"><path fill="#123456" fill-rule="evenodd" d="M0 0"##,
    );
    for i in 0..900 {
        svg.push_str(&format!(" L{} {}", i % 23, (i + 1) % 17));
    }
    svg.push_str(r#" Z"/>"#);
    for i in 0..900 {
        let fill = if i % 2 == 0 { "red" } else { "blue" };
        svg.push_str(&format!(
            r#"<rect x="{}" y="{}" width="1" height="1" fill="{fill}"/>"#,
            i % 23,
            i % 17
        ));
    }
    svg.push_str(r#"</g><rect width="1" height="1" fill="lime"/></svg>"#);
    fixture.write("assets/svg/complex.svg", &svg);
    fixture.success(&[]);
    let kotlin = read(fixture.generated("Complex.kt"));
    assert!(kotlin.contains("private fun PathBuilder.append0Part2()"));
    assert!(
        kotlin
            .matches("private fun ImageVector.Builder.addPaths")
            .count()
            > 20
    );
    assert!(kotlin.contains("pathFillType = PathFillType.EvenOdd"));
    let open = kotlin.find("addGroup(clipPathData").unwrap();
    let close = kotlin.find("clearGroup()").unwrap();
    let clipped = &kotlin[open..close];
    assert_eq!(clipped.matches("0xFFFF0000").count(), 450);
    assert_eq!(clipped.matches("0xFF0000FF").count(), 450);
    assert!(clipped.find("0xFFFF0000").unwrap() < clipped.find("0xFF0000FF").unwrap());
    assert!(kotlin[close..].contains("0xFF00FF00"));
}

#[test]
fn per_asset_review_fails_closed_and_removes_revoked_icons() {
    use sha2::{Digest, Sha256};

    let fixture = Fixture::new();
    let source = "assets/upstream/fixture/svg";
    let notice = "Fixture Author\nFixture notice, identified by its digest.\n";
    let sha256 = |value: &str| format!("{:x}", Sha256::digest(value.as_bytes()));
    let commit = "a".repeat(40);
    let lock = serde_json::json!({"libraries": {"fixture": {"tag": "v1.0.0", "commit": commit}}});
    fixture.write("icons.lock", &lock.to_string());
    let notice_path = "assets/upstream/fixture/NOTICE";
    fixture.write(notice_path, notice);
    for name in ["one", "two", "ui"] {
        fixture.write(&format!("{source}/{name}.svg"), VALID);
    }
    let config = CONFIG
        .replace("assets/svg", source)
        .replace("license = \"MIT\"", "license = \"per-asset\"");
    let review = |rows: &[(&str, &str)]| {
        let mut result = format!(
            "{config}\n[packs.fixture.asset_license]\nversion = \"v1.0.0\"\ncommit = \"{commit}\"\nnotice_path = \"{notice_path}\"\nnotice_sha256 = \"{}\"\n[packs.fixture.asset_license.files]\n",
            sha256(notice)
        );
        for (name, license) in rows {
            result.push_str(&format!(
                "\"{name}.svg\" = {{ license = \"{license}\", copyright = \"Fixture Author\", origin = \"https://example.invalid/{name}\", sha256 = \"{}\" }}\n",
                sha256(VALID)
            ));
        }
        result
    };
    for license in ["Fair Use", "Proprietary", "Unknown", "theSVG UI"] {
        fixture.write("icons.toml", &review(&[("one", license)]));
        fixture.failure(&[], "Unsupported redistribution license");
    }
    let approved = review(&[("one", "MIT"), ("two", "Apache-2.0")]);
    fixture.write("icons.toml", &approved);
    fixture.success(&[]);
    assert!(fixture.generated("One.kt").is_file());
    assert!(fixture.generated("Two.kt").is_file());
    assert!(!fixture.generated("Ui.kt").exists());
    fixture.write(
        &format!("{source}/one.svg"),
        &format!("{VALID}<!-- changed -->"),
    );
    fixture.failure(&[], "checksum changed for one.svg");
    fixture.write(&format!("{source}/one.svg"), VALID);
    fixture.write(
        "icons.lock",
        &lock.to_string().replace(&commit, &"b".repeat(40)),
    );
    fixture.failure(&[], "does not match locked version");
    fixture.write("icons.lock", &lock.to_string());
    fs::remove_file(fixture.0.join(notice_path)).unwrap();
    fixture.failure(&[], "Missing assets/upstream/fixture/NOTICE");
    fixture.write(notice_path, notice);
    fixture.write("icons.toml", &review(&[("one", "CC0-1.0")]));
    fixture.success(&[]);
    assert!(!fixture.generated("Two.kt").exists());
    let manifest = read(fixture.0.join("build/generated/iconkit/manifest.json"));
    assert!(manifest.contains("CC0-1.0"));
    assert!(!manifest.contains("two.svg"));
}

#[test]
fn catalogs_keep_exact_versions_and_independent_thumbnails() {
    let fixture = Fixture::new();
    fixture.write(
        "icons.toml",
        &CONFIG.replace(
            "license = \"MIT\"",
            "license = \"MIT\"\nallow_non_square = true",
        ),
    );
    fixture.write(
        "assets/svg/wide.svg",
        &VALID.replace("0 0 24 24", "0 0 48 24"),
    );
    fixture.success(&[]);
    let coordinate = fixture
        .0
        .join("build/generated/iconkit/catalog/v1/io.github.jinghu-moon/iconkit-fixture");
    let export = |version| {
        let result = fixture.command("catalog", &["--version", version]);
        assert!(
            result.status.success(),
            "{}",
            String::from_utf8_lossy(&result.stderr)
        );
    };
    export("1.0.0");
    let previous = read(coordinate.join("1.0.0/index.json"));
    assert!(previous.contains("fixture/outline/Send"));
    assert!(previous.contains("fixture/outline/Wide"));
    let png = fs::read(coordinate.join("1.0.0/thumbs/outline_Wide.png")).unwrap();
    assert_eq!(&png[16..24], &[0, 0, 0, 72, 0, 0, 0, 36]);
    let stale = fixture.command("catalog", &["--version", "../invalid"]);
    assert!(!stale.status.success());
    fs::remove_file(fixture.0.join("assets/svg/send.svg")).unwrap();
    let stale = fixture.command("catalog", &["--version", "1.0.0"]);
    assert!(!stale.status.success());
    assert_eq!(read(coordinate.join("1.0.0/index.json")), previous);
    fixture.success(&[]);
    export("1.0.1");
    assert_eq!(read(coordinate.join("1.0.0/index.json")), previous);
    let latest = read(coordinate.join("1.0.1/index.json"));
    assert!(!latest.contains("fixture/outline/Send"));
    let registry = fixture.command("registry", &[]);
    assert!(
        registry.status.success(),
        "{}",
        String::from_utf8_lossy(&registry.stderr)
    );
    let index = read(
        fixture
            .0
            .join("sample/build/generated/iconkit/assets/iconkit-index.json"),
    );
    assert!(index.contains("fixture/outline/Wide"));
    assert!(!index.contains("fixture/outline/Send"));
}

impl Drop for Fixture {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn read(path: impl AsRef<Path>) -> String {
    fs::read_to_string(path).unwrap()
}

#[test]
fn clip_groups_follow_paint_order_and_apply_transforms() {
    let fixture = Fixture::new();
    fixture.write(
        "assets/svg/send.svg",
        r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
          <defs>
            <clipPath id="inner"><rect x="3" y="4" width="6" height="7"/></clipPath>
            <clipPath id="outer" transform="translate(2 1)" clip-path="url(#inner)"><rect x="1" width="18" height="18"/></clipPath>
          </defs>
          <g transform="translate(2 3)" clip-path="url(#outer)"><rect width="24" height="24"/></g>
          <rect x="10" y="10" width="8" height="8"/>
        </svg>"##,
    );
    fixture.failure(&[], "clipPath");
    fixture.write("icons.toml", &format!("{CONFIG}\nallow_clip_path = true"));
    fixture.success(&[]);
    let code = read(fixture.generated("Send.kt"));
    assert_eq!(code.matches("addGroup(clipPathData").count(), 2);
    assert_eq!(code.matches("clearGroup()").count(), 2);
    assert!(code.contains("moveTo(5f, 4f)"), "{code}");
    let outside = code.find("moveTo(10f, 10f)").unwrap();
    assert!(code.rfind("clearGroup()").unwrap() < outside);
}

#[test]
fn rejects_clip_shapes_that_require_union_or_evenodd() {
    let fixture = Fixture::new();
    fixture.write("icons.toml", &format!("{CONFIG}\nallow_clip_path = true"));
    for (shapes, diagnostic) in [
        (
            r#"<rect width="20" height="20"/><circle cx="12" cy="12" r="6"/>"#,
            "multiple shapes",
        ),
        (
            r#"<path clip-rule="evenodd" d="M0 0H24V24H0Z M6 6H18V18H6Z"/>"#,
            "EvenOdd clipPath",
        ),
    ] {
        fixture.write(
            "assets/svg/send.svg",
            &format!(
                r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
            <defs><clipPath id="clip">{shapes}</clipPath></defs>
            <rect width="24" height="24" clip-path="url(#clip)"/></svg>"##
            ),
        );
        fixture.failure(&[], diagnostic);
    }
}

#[test]
fn generates_supported_gradients_only_in_opted_in_packs() {
    let fixture = Fixture::new();
    fixture.write(
        "assets/svg/send.svg",
        r##"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
          <defs>
            <linearGradient id="linear" x2="1" y2="1" gradientTransform="skewX(30)" spreadMethod="reflect">
              <stop offset="0" stop-color="#f00"/><stop offset=".4" stop-color="#0f0" stop-opacity=".5"/>
              <stop offset=".4" stop-color="#00f"/><stop offset="1" stop-color="#fff"/>
            </linearGradient>
            <radialGradient id="radial" gradientUnits="userSpaceOnUse" cx="12" cy="12" r="6">
              <stop offset="0" stop-color="#f00"/><stop offset="1" stop-color="#00f"/>
            </radialGradient>
          </defs>
          <path fill="url(#linear)" d="M0 0H24V8H0Z"/>
          <circle fill="url(#radial)" cx="12" cy="12" r="6"/>
        </svg>"##,
    );
    fixture.failure(&[], "SVG gradient");
    fixture.write(
        "icons.toml",
        &CONFIG.replace(
            "color_mode = \"monochrome\"",
            "color_mode = \"multicolor\"\nallow_gradients = true",
        ),
    );
    fixture.success(&[]);
    let output = read(fixture.generated("Send.kt"));
    assert!(output.contains("Brush.linearGradient("));
    assert!(output.contains("Brush.radialGradient("));
    assert!(output.contains("TileMode.Mirror"));
    assert!(
        output.contains("0.3999999f to Color(0x8000FF00)"),
        "{output}"
    );
    assert!(output.contains("0.4f to Color(0xFF0000FF)"));
}

#[test]
fn classifies_brand_icons_by_their_actual_paints() {
    let fixture = Fixture::new();
    fixture.write(
        "icons.toml",
        &CONFIG.replace("color_mode = \"monochrome\"", "color_mode = \"multicolor\""),
    );
    fixture.write(
        "assets/svg/send.svg",
        r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
          <path fill="red" fill-opacity=".5" d="M0 0H8V8Z"/>
          <path fill="red" d="M8 8H16V16Z"/>
        </svg>"#,
    );
    fixture.write(
        "assets/svg/mixed.svg",
        r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
          <path fill="red" d="M0 0H8V8Z"/><path fill="blue" d="M8 8H16V16Z"/>
        </svg>"#,
    );
    fixture.success(&[]);
    let data = read(fixture.0.join("build/generated/iconkit/manifest.json"));
    let manifest: serde_json::Value = serde_json::from_str(&data).unwrap();
    let icons = manifest["icons"].as_array().unwrap();
    assert_eq!(
        icons.iter().find(|i| i["name"] == "Send").unwrap()["colorMode"],
        "monochrome"
    );
    assert_eq!(
        icons.iter().find(|i| i["name"] == "Mixed").unwrap()["colorMode"],
        "multicolor"
    );
    assert!(read(fixture.generated("Send.kt")).contains("Color(0xFFFF0000)"));
}

#[test]
fn generates_a_reachable_kotlin_getter_and_caches_per_icon() {
    let fixture = Fixture::new();
    fixture.write("assets/svg/home.svg", VALID);
    assert!(fixture.success(&[]).contains("converted=2"));
    let send = fixture.generated("Send.kt");
    let home = fixture.generated("Home.kt");
    let expected = read(&send);
    for instruction in [
        "val FixtureOutlineIcons.Send",
        "moveTo",
        "horizontalLineTo",
        "quadTo",
        "curveTo",
        "close()",
    ] {
        assert!(expected.contains(instruction), "{expected}");
    }
    assert!(fixture.success(&[]).contains("converted=0"));
    assert_eq!(read(&send), expected);
    fixture.write("assets/svg/home.svg", &VALID.replace("M2 2", "M3 2"));
    assert!(fixture.success(&[]).contains("converted=1"));
    assert_eq!(read(&send), expected);
    fs::remove_file(fixture.0.join("assets/svg/home.svg")).unwrap();
    assert!(fixture.success(&[]).contains("deleted=1"));
    assert!(!home.exists());
}

#[test]
fn reports_bad_svg_and_preserves_last_good_output() {
    let fixture = Fixture::new();
    fixture.success(&[]);
    let send = fixture.generated("Send.kt");
    let previous = read(&send);
    for (svg, diagnostic) in [
        ("<svg><broken", "SVG"),
        (
            r#"<svg viewBox="0 0 24 24"><text>wordmark</text></svg>"#,
            "text",
        ),
        (
            r##"<svg viewBox="0 0 24 24"><path d="M1 1L2 2" stroke="#f00" stroke-dasharray="1 2"/></svg>"##,
            "stroke-dasharray",
        ),
        (
            r#"<svg viewBox="0 0 24 24"><g opacity=".4"><path d="M2 2H22V22Z"/><path d="M8 8H20V20Z"/></g></svg>"#,
            "group opacity",
        ),
        (
            r#"<svg viewBox="1 0 24 24"><path d="M8 8H20V20Z"/></svg>"#,
            "viewBox origin",
        ),
    ] {
        fixture.write("assets/svg/send.svg", svg);
        fixture.failure(&[], diagnostic);
        assert_eq!(read(&send), previous);
    }
}

#[test]
fn recognizes_internal_css_without_altering_source() {
    let fixture = Fixture::new();
    let styled = r#"<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><style>.glyph { fill-rule: evenodd; }</style><path class="glyph" d="M2 2H22V22H2Z M5 5H19V19H5Z"/></svg>"#;
    fixture.write("assets/svg/send.svg", styled);
    fixture.success(&["--pack", "fixture"]);
    assert_eq!(read(fixture.0.join("assets/svg/send.svg")), styled);
    assert!(read(fixture.generated("Send.kt")).contains("PathFillType.EvenOdd"));
}

#[test]
fn rejects_invalid_config_and_path_traversal() {
    let fixture = Fixture::new();
    fixture.write(
        "icons.toml",
        &CONFIG.replace("batch = 1", "batch = 1\nextra = 8"),
    );
    fixture.failure(&[], "unknown field");
    fixture.write("icons.toml", &CONFIG.replace("assets/svg", "../outside"));
    fixture.failure(&[], "outside");
    fixture.write("icons.toml", CONFIG);
    fixture.failure(&["--pack", "other"], "Unknown pack");
    fs::remove_file(fixture.0.join("assets/LICENSE")).unwrap();
    fixture.failure(&[], "LICENSE");
}

#[test]
fn detects_names_equal_across_directories_and_handles_numeric_names() {
    let fixture = Fixture::new();
    fixture.write("assets/svg/24x24/send.svg", VALID);
    fixture.failure(&[], "24x24/send.svg");
    fs::remove_file(fixture.0.join("assets/svg/24x24/send.svg")).unwrap();
    fixture.write("assets/svg/123.svg", VALID);
    fixture.success(&[]);
    assert!(fixture.generated("Icon123.kt").exists());
}

#[test]
fn custom_style_dimensions_and_overrides_remain_private() {
    let fixture = Fixture::new();
    let custom = r#"
[packs.custom]
enabled = false
batch = 1
source = "assets/custom/outline"
filled_source = "assets/custom/filled"
overrides_dir = "assets/custom/overrides"
package = "com.iconkit.custom"
namespace = "Custom"
color_mode = "monochrome"
visibility = "private"
allow_non_square = true
strict_stroke_lint = true
license = "Proprietary"
"#;
    fixture.write("icons.toml", &format!("{CONFIG}{custom}"));
    let outline = r#"<svg xmlns="http://www.w3.org/2000/svg" width="96" height="48" viewBox="0 0 48 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M2 4L24 4L36 20"/></svg>"#;
    let filled = r#"<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="currentColor"><path d="M2 2H22V22Z"/></svg>"#;
    fixture.write("assets/custom/outline/send.svg", outline);
    fixture.write("assets/custom/filled/send.svg", filled);
    fixture.success(&[]);
    let baseline = read(fixture.generated("Send.kt"));
    let private = ["--pack", "custom", "--include-private"];
    fixture.failure(&private, "requires an explicit override");
    let mapping = r#"
[[overrides]]
target_pack = "fixture"
target_icon_id = "fixture/outline/Send"
source = "assets/custom/outline/send.svg"
style = "outline"
"#;
    fixture.write("assets/custom/overrides/overrides.toml", mapping);
    fixture.success(&private);
    let custom_output = fixture
        .0
        .join("build/generated/iconkit/internal/custom/kotlin/com/iconkit/custom");
    let outline_kt = read(custom_output.join("outline_Send.kt"));
    let filled_kt = read(custom_output.join("filled_Send.kt"));
    assert!(outline_kt.contains("CustomOutlineIcons.Send"));
    assert!(outline_kt.contains("defaultWidth = 48.dp"));
    assert!(outline_kt.contains("viewportHeight = 24f"));
    assert!(filled_kt.contains("CustomFilledIcons.Send"));
    assert_eq!(baseline, read(fixture.generated("Send.kt")));
    fixture.write(
        "assets/custom/filled/send.svg",
        &filled.replace("currentColor", "red"),
    );
    fixture.failure(&private, "currentColor");
    fixture.write("assets/custom/filled/send.svg", filled);
    fixture.write(
        "assets/custom/outline/send.svg",
        &outline.replace("width=\"96\"", "width=\"48\""),
    );
    fixture.failure(&private, "conflicts with viewBox");
    fixture.write("assets/custom/outline/send.svg", outline);
    fixture.write("assets/custom/overrides/overrides.toml", &mapping.repeat(2));
    fixture.failure(&private, "Duplicate override");
    fixture.write(
        "assets/custom/overrides/overrides.toml",
        &mapping.replace("fixture/outline/Send", "fixture/filled/Send"),
    );
    fixture.failure(&private, "Invalid override target iconId");
}

#[test]
fn distinguishes_license_and_version_changes_from_svg_changes() {
    let fixture = Fixture::new();
    fixture.write("icons.lock", r#"{"libraries":{"fixture":{"tag":"1"}}}"#);
    fixture.success(&[]);
    let manifest = fixture.0.join("build/generated/iconkit/manifest.json");
    let old = fixture.0.join("previous.json");
    fs::copy(&manifest, &old).unwrap();
    fixture.write("assets/LICENSE", "Changed fixture license");
    fixture.write("icons.lock", r#"{"libraries":{"fixture":{"tag":"2"}}}"#);
    assert!(fixture.success(&[]).contains("converted=0"));
    let result = Command::new(env!("CARGO_BIN_EXE_icon-gen"))
        .arg("compare")
        .arg(&old)
        .arg(&manifest)
        .output()
        .unwrap();
    assert!(
        result.status.success(),
        "{}",
        String::from_utf8_lossy(&result.stderr)
    );
    let report: serde_json::Value = serde_json::from_slice(&result.stdout).unwrap();
    assert_eq!(report["changedLicenses"], serde_json::json!(["fixture"]));
    assert_eq!(report["changedUpstream"], serde_json::json!(["fixture"]));
    assert_eq!(report["modified"], serde_json::json!([]));
    fs::write(fixture.generated("Send.kt"), "bad cached bytes").unwrap();
    assert!(fixture.success(&[]).contains("converted=1"));
}

#[test]
fn partial_generation_keeps_other_packs_and_matches_fresh_output() {
    let fixture = Fixture::new();
    let second = CONFIG[CONFIG.find("[packs.fixture]").unwrap()..]
        .replace("packs.fixture", "packs.second")
        .replace("assets/svg", "assets/second")
        .replace("com.iconkit.fixture", "com.iconkit.second")
        .replace("Fixture.Outline", "Second.Outline");
    fixture.write("icons.toml", &format!("{CONFIG}{second}"));
    fixture.write("assets/second/search.svg", VALID);
    assert!(fixture.success(&[]).contains("converted=2"));
    let manifest = fixture.0.join("build/generated/iconkit/manifest.json");
    fs::rename(
        fixture.0.join("assets/svg/send.svg"),
        fixture.0.join("assets/svg/24-send.svg"),
    )
    .unwrap();
    let partial = fixture.success(&["--pack", "fixture"]);
    assert!(partial.contains("scanned=1 converted=1 cacheHit=0 deleted=1"));
    let incremental = read(&manifest);
    assert!(incremental.contains("second/outline/Search"));
    let code = read(fixture.generated("Icon24Send.kt"));
    fs::remove_dir_all(fixture.output()).unwrap();
    assert!(fixture.success(&[]).contains("converted=1 cacheHit=1"));
    assert_eq!(read(&manifest), incremental);
    assert_eq!(read(fixture.generated("Icon24Send.kt")), code);
    fixture.write(
        "icons.toml",
        &format!(
            "{CONFIG}{}",
            second.replace("enabled = true", "enabled = false")
        ),
    );
    fixture.success(&[]);
    assert!(!read(&manifest).contains("second/outline/Search"));
    assert!(read(&manifest).contains("fixture/outline/Icon24Send"));
    assert_eq!(read(fixture.generated("Icon24Send.kt")), code);
    assert!(!fixture.0.join("build/generated/iconkit/second").exists());
}

#[test]
fn extracts_weight_suffixes_and_preserves_separate_pack_receivers() {
    let fixture = Fixture::new();
    let pack = &CONFIG[CONFIG.find("[packs.fixture]").unwrap()..];
    let mut config = CONFIG[..CONFIG.find("[packs.fixture]").unwrap()].to_string();
    for (weight, receiver) in [("thin", "Thin"), ("duotone", "Duotone")] {
        config.push_str(
            &pack
                .replace("packs.fixture", &format!("packs.phosphor-{weight}"))
                .replace("assets/svg", &format!("assets/{weight}"))
                .replace(
                    "com.iconkit.fixture",
                    &format!("com.iconkit.phosphor.{weight}"),
                )
                .replace("Fixture.Outline", &format!("Phosphor.{receiver}"))
                .replace(
                    "style = \"outline\"",
                    &format!(
                        "style = \"filled\"\nweight = \"{weight}\"\nname_suffix = \"-{weight}\""
                    ),
                ),
        );
        fixture.write(&format!("assets/{weight}/heart-{weight}.svg"), VALID);
    }
    fixture.write("icons.toml", &config);
    fixture.success(&[]);
    let output = fixture.0.join("build/generated/iconkit");
    let thin = output.join("phosphor-thin/kotlin/com/iconkit/phosphor/thin/Heart.kt");
    let duotone = output.join("phosphor-duotone/kotlin/com/iconkit/phosphor/duotone/Heart.kt");
    let original = read(&thin);
    assert!(original.contains("val PhosphorThinIcons.Heart"));
    assert!(read(&duotone).contains("val PhosphorDuotoneIcons.Heart"));
    let manifest = output.join("manifest.json");
    assert!(read(&manifest).contains("phosphor-duotone/filled/Heart"));
    fixture.write(
        "icons.toml",
        &config.replace(
            "[packs.phosphor-duotone]\nenabled = true",
            "[packs.phosphor-duotone]\nenabled = false",
        ),
    );
    assert!(fixture.success(&[]).contains("converted=0 cacheHit=1"));
    assert_eq!(read(&thin), original);
    assert!(!duotone.exists());
    assert!(!read(&manifest).contains("phosphor-duotone/filled/Heart"));
}
