use std::{fs, path::Path};

use anyhow::{Context, Result, ensure};
use resvg::tiny_skia::{Pixmap, Transform};
use usvg::Tree;

pub fn thumbnail(svg: &[u8], output: &Path) -> Result<()> {
    let tree = Tree::from_data(svg, &usvg::Options::default()).context("Parse thumbnail SVG")?;
    let size = tree.size();
    let scale = 72.0 / size.width().max(size.height());
    let width = (size.width() * scale).round().max(1.0) as u32;
    let height = (size.height() * scale).round().max(1.0) as u32;
    save(&tree, output, width, height, scale)
}

pub fn render(source: &Path, output: &Path, width: u32, height: u32) -> Result<()> {
    ensure!(
        (1..=4096).contains(&width) && (1..=4096).contains(&height),
        "Invalid PNG canvas"
    );
    let bytes = fs::read(source).with_context(|| format!("Read {}", source.display()))?;
    let tree = Tree::from_data(&bytes, &usvg::Options::default()).context("Parse reference SVG")?;
    let size = tree.size();
    let width_scale = width as f32 / size.width();
    let height_scale = height as f32 / size.height();
    let scale = width_scale.min(height_scale);
    ensure!(
        (width as f32 - size.width() * scale).max(height as f32 - size.height() * scale) <= 1.5,
        "Reference and output canvas ratios differ"
    );
    save(&tree, output, width, height, scale)
}

fn save(tree: &Tree, output: &Path, width: u32, height: u32, scale: f32) -> Result<()> {
    let mut image = Pixmap::new(width, height).context("Allocate reference canvas")?;
    resvg::render(
        tree,
        Transform::from_scale(scale, scale),
        &mut image.as_mut(),
    );
    if let Some(parent) = output.parent().filter(|path| !path.as_os_str().is_empty()) {
        fs::create_dir_all(parent)?;
    }
    image.save_png(output).context("Write reference PNG")
}
