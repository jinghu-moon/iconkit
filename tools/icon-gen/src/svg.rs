use anyhow::{Context, Result, bail, ensure};
use roxmltree::{Document, Node};
use tiny_skia_path::{PathSegment, Point, Transform};
use usvg::{BlendMode, Group, LineCap, LineJoin, Paint, PaintOrder, Tree};

use crate::{
    config::{ColorMode, Pack, Style},
    gradient::Gradient,
};

pub struct Icon {
    pub width: f32,
    pub height: f32,
    pub default_width: f32,
    pub default_height: f32,
    pub paths: Vec<Path>,
    pub clips: Vec<(usize, Option<Vec<PathSegment>>)>,
    pub warnings: Vec<&'static str>,
}

impl Icon {
    pub fn color_mode(&self) -> &'static str {
        let mut paints = self.paths.iter().flat_map(|path| {
            path.fill
                .iter()
                .chain(path.stroke.iter().map(|stroke| &stroke.brush))
        });
        let Some(first) = paints.next() else {
            return "monochrome";
        };
        if first.gradient.is_some()
            || paints.any(|paint| paint.gradient.is_some() || paint.color != first.color)
        {
            "multicolor"
        } else {
            "monochrome"
        }
    }
}

pub struct Path {
    pub commands: Vec<PathSegment>,
    pub fill: Option<Brush>,
    pub stroke: Option<Stroke>,
    pub even_odd: bool,
}

pub struct Brush {
    pub color: [u8; 3],
    pub alpha: f32,
    pub gradient: Option<Gradient>,
}

pub struct Stroke {
    pub brush: Brush,
    pub width: f32,
    pub cap: LineCap,
    pub join: LineJoin,
    pub miter: f32,
}

pub fn parse(source: &str, pack: &Pack, style: Style) -> Result<Icon> {
    let document = Document::parse(source).context("Invalid SVG XML")?;
    let root = document.root_element();
    ensure!(root.has_tag_name("svg"), "Expected an SVG document");
    inspect(&document)?;
    let view_box = root.attribute("viewBox").map(view_box).transpose()?;
    let tree = Tree::from_str(source, &usvg::Options::default()).context("Cannot parse SVG")?;
    let (raw_width, raw_height) = (tree.size().width(), tree.size().height());
    let (width, height) = if pack.is_private() {
        let (width, height) = view_box.context("Custom SVG requires a viewBox")?;
        ensure!(
            close(raw_width / raw_height, width / height),
            "Canvas {raw_width}×{raw_height} conflicts with viewBox {width}×{height}"
        );
        (width, height)
    } else {
        (raw_width, raw_height)
    };
    ensure!(
        pack.allow_non_square || close(width, height),
        "Non-square SVG canvas {width}×{height}"
    );
    let scale = width / raw_width;
    let mut paths = Vec::new();
    let mut clips = Vec::new();
    collect(tree.root(), scale, 1.0, pack, &mut paths, &mut clips)?;
    ensure!(!paths.is_empty(), "SVG has no visible paths");
    if pack.strict_stroke_lint || pack.is_private() && style == Style::Filled {
        lint_custom(root, &paths, pack, style)?;
    }
    if pack.color_mode == ColorMode::Monochrome {
        for path in &mut paths {
            if let Some(fill) = &mut path.fill {
                fill.color = [0; 3];
            }
            if let Some(stroke) = &mut path.stroke {
                stroke.brush.color = [0; 3];
            }
        }
    }
    let mut warnings = Vec::new();
    if paths
        .iter()
        .any(|path| near_canvas_edge(path, width, height))
    {
        warnings.push("Stroke extends beyond canvas");
    }
    let default_height = pack.default_height_dp.unwrap_or(height);
    Ok(Icon {
        width,
        height,
        default_width: default_height * width / height,
        default_height,
        paths,
        clips,
        warnings,
    })
}

fn view_box(value: &str) -> Result<(f32, f32)> {
    let numbers = value
        .split(|c: char| c == ',' || c.is_ascii_whitespace())
        .filter(|part| !part.is_empty())
        .map(str::parse::<f32>)
        .collect::<Result<Vec<_>, _>>()
        .context("Invalid SVG viewBox")?;
    let [x, y, width, height] = numbers.as_slice() else {
        bail!("Invalid SVG viewBox")
    };
    ensure!(*x == 0.0 && *y == 0.0, "SVG viewBox origin must be (0, 0)");
    ensure!(
        width.is_finite() && height.is_finite() && *width > 0.0 && *height > 0.0,
        "Invalid SVG viewBox dimensions"
    );
    Ok((*width, *height))
}

fn inspect(document: &Document<'_>) -> Result<()> {
    ensure!(
        !document
            .descendants()
            .any(|node| node.pi().is_some_and(|pi| pi.target == "xml-stylesheet")),
        "External SVG stylesheets are unsupported"
    );
    for node in document.descendants().filter(Node::is_element) {
        let name = node.tag_name().name();
        match name {
            "animate" | "animateMotion" | "animateTransform" | "set" | "discard" | "text"
            | "textPath" | "image" | "filter" | "mask" | "foreignObject" => {
                bail!("Unsupported SVG element {name}");
            }
            "style" => check_css(node.text().unwrap_or_default())?,
            _ => {}
        }
        for attribute in node.attributes() {
            let value = attribute.value().trim();
            match attribute.name() {
                "style" => check_css(value)?,
                "filter" | "mask" | "stroke-dasharray" if value != "none" => {
                    bail!("Unsupported SVG attribute {}", attribute.name());
                }
                "href" if !value.starts_with('#') => bail!("External SVG reference {value}"),
                _ => check_urls(value)?,
            }
        }
    }
    Ok(())
}

fn check_css(css: &str) -> Result<()> {
    let lower = css.to_ascii_lowercase();
    for feature in [
        "@import",
        "@keyframes",
        "animation:",
        "animation-",
        "mix-blend-mode:",
    ] {
        ensure!(
            !lower.contains(feature),
            "Unsupported SVG CSS feature {feature}"
        );
    }
    for declaration in lower.split([';', '{', '}']) {
        if let Some((property, value)) = declaration.split_once(':') {
            ensure!(
                !matches!(property.trim(), "filter" | "mask" | "stroke-dasharray")
                    || value.trim() == "none",
                "Unsupported SVG CSS property {}",
                property.trim()
            );
        }
    }
    check_urls(css)
}

fn check_urls(value: &str) -> Result<()> {
    for url in value.split("url(").skip(1) {
        let href = url
            .split(')')
            .next()
            .unwrap_or("")
            .trim()
            .trim_matches(['\'', '"'])
            .trim();
        ensure!(href.starts_with('#'), "External SVG URL {href}");
    }
    Ok(())
}

fn collect(
    group: &Group,
    scale: f32,
    parent_alpha: f32,
    pack: &Pack,
    output: &mut Vec<Path>,
    clips: &mut Vec<(usize, Option<Vec<PathSegment>>)>,
) -> Result<()> {
    ensure!(
        group.mask().is_none() && group.filters().is_empty(),
        "Unsupported SVG composition"
    );
    ensure!(
        pack.allow_clip_path || group.clip_path().is_none(),
        "Unsupported SVG clipPath"
    );
    ensure!(
        group.blend_mode() == BlendMode::Normal,
        "Unsupported SVG blending"
    );
    let alpha = group.opacity().get() * parent_alpha;
    if alpha == 0.0 {
        return Ok(());
    }
    let start = output.len();
    let mut clip_count = 0;
    let mut clip = group.clip_path();
    while let Some(path) = clip {
        let transform = group.abs_transform().pre_concat(path.transform());
        let mut shapes = Vec::new();
        clip_shapes(path.root(), transform, scale, &mut shapes)?;
        ensure!(
            shapes.len() == 1,
            "Unsupported clipPath with multiple shapes"
        );
        clips.push((start, shapes.pop()));
        clip_count += 1;
        clip = path.clip_path();
    }
    for node in group.children() {
        match node {
            usvg::Node::Group(child) => collect(child, scale, alpha, pack, output, clips)?,
            usvg::Node::Path(path) if path.is_visible() => {
                convert_path(path, scale, alpha, pack, output)?;
            }
            usvg::Node::Path(_) => {}
            _ => bail!("Unsupported SVG drawing node"),
        }
    }
    if group.opacity().get() < 1.0 {
        let paths = &output[start..];
        ensure!(
            paths.len() <= 1 && paths.iter().all(|p| p.fill.is_none() || p.stroke.is_none()),
            "Unsupported group opacity across overlapping paint operations"
        );
    }
    clips.extend((0..clip_count).map(|_| (output.len(), None)));
    Ok(())
}

fn clip_shapes(
    group: &Group,
    transform: Transform,
    scale: f32,
    output: &mut Vec<Vec<PathSegment>>,
) -> Result<()> {
    ensure!(
        group.clip_path().is_none(),
        "Unsupported clipPath on a clip child"
    );
    for node in group.children() {
        match node {
            usvg::Node::Group(child) => clip_shapes(
                child,
                transform.pre_concat(child.transform()),
                scale,
                output,
            )?,
            usvg::Node::Path(path) if path.is_visible() => {
                let Some(fill) = path.fill() else { continue };
                ensure!(
                    fill.rule() == usvg::FillRule::NonZero,
                    "Unsupported EvenOdd clipPath"
                );
                output.push(
                    path.data()
                        .segments()
                        .map(|segment| map_segment(segment, transform, scale))
                        .collect(),
                );
            }
            usvg::Node::Path(_) => {}
            _ => bail!("Unsupported clipPath drawing node"),
        }
    }
    Ok(())
}

fn convert_path(
    path: &usvg::Path,
    scale: f32,
    alpha: f32,
    pack: &Pack,
    output: &mut Vec<Path>,
) -> Result<()> {
    let fill = path.fill().filter(|fill| fill.opacity().get() != 0.0);
    let stroke = path.stroke().filter(|stroke| stroke.opacity().get() != 0.0);
    if fill.is_none() && stroke.is_none() {
        return Ok(());
    }
    ensure!(
        path.paint_order() == PaintOrder::FillAndStroke || fill.is_none() || stroke.is_none(),
        "Unsupported SVG paint-order"
    );
    let transform = path.abs_transform();
    let x_scale = transform.sx.hypot(transform.ky);
    let y_scale = transform.kx.hypot(transform.sy);
    let dot = transform.sx * transform.kx + transform.ky * transform.sy;
    let uniform = close(x_scale, y_scale) && close(dot, 0.0);
    let mut stroke_outline = None;
    let stroke = stroke
        .map(|stroke| -> Result<Option<Stroke>> {
            ensure!(
                stroke.dasharray().is_none(),
                "Unsupported SVG stroke-dasharray"
            );
            let paint = brush(
                stroke.paint(),
                stroke.opacity().get() * alpha,
                transform,
                scale,
                pack,
            )?;
            if !uniform {
                ensure!(
                    pack.color_mode == ColorMode::Multicolor && !pack.allow_dynamic_stroke,
                    "Non-uniform stroke transform in SVG"
                );
                let outline = path
                    .data()
                    .stroke(
                        &stroke.to_tiny_skia(),
                        (x_scale.max(y_scale) * scale * 8.0).max(1.0),
                    )
                    .context("Cannot outline SVG stroke")?;
                stroke_outline = Some(Path {
                    commands: outline
                        .segments()
                        .map(|segment| map_segment(segment, transform, scale))
                        .collect(),
                    fill: Some(paint),
                    stroke: None,
                    even_odd: false,
                });
                return Ok(None);
            }
            Ok(Some(Stroke {
                brush: paint,
                width: stroke.width().get() * x_scale * scale,
                cap: stroke.linecap(),
                join: stroke.linejoin(),
                miter: stroke.miterlimit().get(),
            }))
        })
        .transpose()?
        .flatten();
    let commands = path
        .data()
        .segments()
        .map(|segment| map_segment(segment, transform, scale))
        .collect();
    if fill.is_some() || stroke.is_some() {
        output.push(Path {
            commands,
            fill: fill
                .map(|fill| {
                    brush(
                        fill.paint(),
                        fill.opacity().get() * alpha,
                        transform,
                        scale,
                        pack,
                    )
                })
                .transpose()?,
            stroke,
            even_odd: fill.is_some_and(|fill| fill.rule() == usvg::FillRule::EvenOdd),
        });
    }
    output.extend(stroke_outline);
    Ok(())
}

fn brush(
    paint: &Paint,
    alpha: f32,
    transform: Transform,
    scale: f32,
    pack: &Pack,
) -> Result<Brush> {
    match paint {
        Paint::Color(color) => Ok(Brush {
            color: [color.red, color.green, color.blue],
            alpha,
            gradient: None,
        }),
        Paint::LinearGradient(_) | Paint::RadialGradient(_) => {
            ensure!(
                pack.allow_gradients && pack.color_mode == ColorMode::Multicolor,
                "SVG gradient requires a multicolor pack with allow_gradients"
            );
            Ok(Brush {
                color: [0; 3],
                alpha,
                gradient: Some(Gradient::from_paint(paint, transform, scale)?),
            })
        }
        Paint::Pattern(_) => bail!("Unsupported SVG pattern"),
    }
}

fn map_segment(segment: PathSegment, transform: Transform, scale: f32) -> PathSegment {
    let map = |mut point: Point| {
        transform.map_point(&mut point);
        Point::from_xy(point.x * scale, point.y * scale)
    };
    match segment {
        PathSegment::MoveTo(end) => PathSegment::MoveTo(map(end)),
        PathSegment::LineTo(end) => PathSegment::LineTo(map(end)),
        PathSegment::QuadTo(control, end) => PathSegment::QuadTo(map(control), map(end)),
        PathSegment::CubicTo(first, second, end) => {
            PathSegment::CubicTo(map(first), map(second), map(end))
        }
        PathSegment::Close => PathSegment::Close,
    }
}

fn lint_custom(root: Node<'_, '_>, paths: &[Path], pack: &Pack, style: Style) -> Result<()> {
    let geometry = root.descendants().filter(|node| {
        matches!(
            node.tag_name().name(),
            "path" | "rect" | "line" | "polyline" | "polygon" | "circle" | "ellipse"
        )
    });
    match style {
        Style::Outline if pack.strict_stroke_lint => {
            let expected = pack.default_stroke_width.unwrap_or(2.0);
            let painted = paths
                .iter()
                .filter_map(|path| path.stroke.as_ref())
                .collect::<Vec<_>>();
            ensure!(!painted.is_empty(), "Custom outline needs a visible stroke");
            ensure!(
                painted.iter().all(|stroke| {
                    close(stroke.width, expected)
                        && stroke.cap == LineCap::Round
                        && stroke.join == LineJoin::Round
                }),
                "Custom outline stroke must be {expected} with round cap/join"
            );
            for node in geometry.clone() {
                let stroke = inherited(node, "stroke", "none");
                ensure!(
                    matches!(stroke, "none" | "currentColor"),
                    "Custom outline stroke must use currentColor"
                );
            }
        }
        Style::Filled => {
            ensure!(
                paths.iter().any(|path| path.fill.is_some()),
                "Custom filled icon needs visible fill"
            );
            for node in geometry {
                ensure!(
                    matches!(inherited(node, "fill", "black"), "none" | "currentColor"),
                    "Custom filled icon must use currentColor for visible fill"
                );
            }
        }
        _ => {}
    }
    Ok(())
}

fn inherited<'a, 'input: 'a>(node: Node<'a, 'input>, property: &str, default: &'a str) -> &'a str {
    for ancestor in node.ancestors().filter(Node::is_element) {
        let inline = ancestor.attribute("style").and_then(|style| {
            style
                .split(';')
                .rev()
                .filter_map(|pair| pair.split_once(':'))
                .find_map(|(key, value)| (key.trim() == property).then(|| value.trim()))
        });
        if let Some(value) = inline.or_else(|| ancestor.attribute(property)) {
            if value != "inherit" {
                return value;
            }
        }
    }
    default
}

fn near_canvas_edge(path: &Path, width: f32, height: f32) -> bool {
    let Some(stroke) = &path.stroke else {
        return false;
    };
    let inset = stroke.width * 0.5;
    let near_edge =
        |p: Point| p.x < inset || p.y < inset || p.x > width - inset || p.y > height - inset;
    path.commands.iter().any(|command| match command {
        PathSegment::MoveTo(p)
        | PathSegment::LineTo(p)
        | PathSegment::QuadTo(_, p)
        | PathSegment::CubicTo(_, _, p) => near_edge(*p),
        PathSegment::Close => false,
    })
}

fn close(a: f32, b: f32) -> bool {
    (a - b).abs() < 0.001
}
