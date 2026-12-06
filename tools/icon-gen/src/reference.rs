use std::{fs, path::Path};

use anyhow::{Context, Result, ensure};
use resvg::tiny_skia::{Pixmap, Transform};
use usvg::Tree;

pub fn render(source: &Path, output: &Path, width: u32, height: u32) -> Result<()> {
    ensure!(
        (1..=4096).contains(&width) && (1..=4096).contains(&height),
        "Invalid PNG canvas"
    );
    let bytes = fs::read(source).with_context(|| format!("Read {}", source.display()))?;
    let tree = Tree::from_data(&bytes, &usvg::Options::default()).context("Parse reference SVG")?;
    let size = tree.size();
    let scale = width as f32 / size.width();
    ensure!(
        (scale - height as f32 / size.height()).abs() < 0.001,
        "Reference and output canvas ratios differ"
    );
    let mut image = Pixmap::new(width, height).context("Allocate reference canvas")?;
    resvg::render(
        &tree,
        Transform::from_scale(scale, scale),
        &mut image.as_mut(),
    );
    if let Some(parent) = output.parent().filter(|path| !path.as_os_str().is_empty()) {
        fs::create_dir_all(parent)?;
    }
    image.save_png(output).context("Write reference PNG")
}
