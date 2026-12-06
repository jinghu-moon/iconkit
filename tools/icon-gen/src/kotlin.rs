use std::fmt::Write as _;

use tiny_skia_path::{PathSegment, Point};
use usvg::{LineCap, LineJoin};

use crate::{
    config::{Global, Pack, Style},
    gradient::Position,
    svg::{Brush, Icon, Path, Stroke},
};

pub fn receiver(namespace: &str) -> String {
    format!("{}Icons", namespace.replace('.', ""))
}

pub fn namespace_source(global: &Global, pack: &Pack) -> String {
    let mut out = format!(
        "package {}\n\nimport {}.{}\n\n",
        pack.package, global.core_package, global.root_object
    );
    let base = &global.root_object;
    let mut previous = base.to_string();
    let mut joined = String::new();
    let segments: Vec<_> = pack.namespace.split('.').collect();
    for (index, segment) in segments.iter().enumerate() {
        joined.push_str(segment);
        if index == 0 && matches!(*segment, "Tabler" | "Custom" | "Phosphor" | "Flags") {
            previous = format!("{base}.{segment}");
            if index == segments.len() - 1 {
                writeln!(out, "typealias {joined}Icons = {previous}").unwrap();
            }
            continue;
        }
        let target = if index == segments.len() - 1 {
            receiver(&pack.namespace)
        } else {
            format!("{joined}Namespace")
        };
        writeln!(out, "object {target}").unwrap();
        writeln!(out, "val {previous}.{segment}: {target} get() = {target}\n").unwrap();
        previous = target;
    }
    if pack.filled_source.is_some() {
        for style in ["Outline", "Filled"] {
            writeln!(out, "object Custom{style}Icons").unwrap();
            writeln!(
                out,
                "val {previous}.{style}: Custom{style}Icons get() = Custom{style}Icons\n"
            )
            .unwrap();
        }
    }
    out
}

pub fn icon_source(global: &Global, pack: &Pack, style: Style, name: &str, icon: &Icon) -> String {
    let namespace = if pack.filled_source.is_some() {
        format!(
            "{}.{}",
            pack.namespace,
            if style == Style::Filled {
                "Filled"
            } else {
                "Outline"
            }
        )
    } else {
        pack.namespace.clone()
    };
    let target = receiver(&namespace);
    let mut out = format!(
        "package {}\n\nimport androidx.compose.ui.graphics.Brush\nimport androidx.compose.ui.graphics.Color\nimport androidx.compose.ui.graphics.PathFillType\nimport androidx.compose.ui.graphics.SolidColor\nimport androidx.compose.ui.graphics.StrokeCap\nimport androidx.compose.ui.graphics.StrokeJoin\nimport androidx.compose.ui.graphics.vector.ImageVector\nimport androidx.compose.ui.graphics.vector.PathBuilder\nimport androidx.compose.ui.graphics.vector.path\nimport androidx.compose.ui.unit.dp\n\n",
        pack.package
    );
    let dynamic = pack.allow_dynamic_stroke
        && style == Style::Outline
        && icon.paths.iter().any(|p| p.stroke.is_some());
    if icon.paths.iter().any(|path| {
        path.fill
            .as_ref()
            .is_some_and(|paint| paint.gradient.is_some())
            || path
                .stroke
                .as_ref()
                .is_some_and(|stroke| stroke.brush.gradient.is_some())
    }) {
        let imports = out
            .find("import androidx.compose.ui.graphics.Brush")
            .unwrap();
        out.insert_str(imports, "import androidx.compose.ui.geometry.Offset\nimport androidx.compose.ui.graphics.TileMode\n");
    }
    let cache = format!("_{}", lower_first(name));
    writeln!(
        out,
        "val {target}.{name}: ImageVector\n    get() = {cache} ?: build{name}("
    )
    .unwrap();
    if dynamic {
        writeln!(
            out,
            "        {},",
            number(pack.default_stroke_width.unwrap_or(2.0), global)
        )
        .unwrap();
    }
    writeln!(out, "    ).also {{ {cache} = it }}\n").unwrap();
    if dynamic {
        writeln!(
            out,
            "fun {target}.{name}(strokeWidth: Float): ImageVector {{"
        )
        .unwrap();
        writeln!(
            out,
            "    require(strokeWidth.isFinite() && strokeWidth > 0f)"
        )
        .unwrap();
        writeln!(out, "    return build{name}(strokeWidth)\n}}\n").unwrap();
    }
    writeln!(out, "private var {cache}: ImageVector? = null\n").unwrap();
    let args = if dynamic { "strokeWidth: Float" } else { "" };
    let stroke_arg = if dynamic { "strokeWidth" } else { "" };
    let dp = |size| number(size, global).trim_end_matches('f').to_string();
    writeln!(
        out,
        "private fun build{name}({args}): ImageVector = ImageVector.Builder("
    )
    .unwrap();
    writeln!(out, "    name = \"{name}\",").unwrap();
    writeln!(out, "    defaultWidth = {}.dp,", dp(icon.default_width)).unwrap();
    writeln!(out, "    defaultHeight = {}.dp,", dp(icon.default_height)).unwrap();
    writeln!(out, "    viewportWidth = {},", number(icon.width, global)).unwrap();
    writeln!(out, "    viewportHeight = {},", number(icon.height, global)).unwrap();
    writeln!(out, ").apply {{").unwrap();
    let max = global.max_commands_per_method;
    let mut output_paths = Vec::new();
    let mut commands = String::new();
    let mut clips = icon.clips.iter().enumerate().peekable();
    let mut clip_helpers = String::new();
    let mut emit_clips = |index, output: &mut Vec<(String, usize)>, commands: &mut String| {
        while let Some((id, (_, clip))) = clips.next_if(|(_, (at, _))| *at == index) {
            if let Some(clip) = clip {
                output.push((
                    format!("    addGroup(clipPathData = buildClip{id}())\n"),
                    10,
                ));
                writeln!(
                    commands,
                    "\nprivate fun buildClip{id}() = PathBuilder().apply {{"
                )
                .unwrap();
                let mut current = Point::zero();
                let mut start = current;
                for (part, chunk) in clip.chunks(max).enumerate() {
                    writeln!(commands, "    appendClip{id}Part{part}()").unwrap();
                    let mut helper =
                        format!("\nprivate fun PathBuilder.appendClip{id}Part{part}() {{\n");
                    for segment in chunk {
                        writeln!(
                            helper,
                            "    {}",
                            format_segment(segment, &mut current, &mut start, global)
                        )
                        .unwrap();
                    }
                    helper.push_str("}\n");
                    clip_helpers.push_str(&helper);
                }
                commands.push_str("}.nodes\n");
            } else {
                output.push(("    clearGroup()\n".to_string(), 10));
            }
        }
    };
    for (index, path) in icon.paths.iter().enumerate() {
        emit_clips(index, &mut output_paths, &mut commands);
        let body = kotlin_path(global, pack, dynamic, index, path, &mut commands);
        output_paths.push((body, path.commands.len().min(max) + 10));
    }
    emit_clips(icon.paths.len(), &mut output_paths, &mut commands);
    commands.push_str(&clip_helpers);
    let mut group = String::new();
    let mut cost = 0;
    let mut helpers = String::new();
    let mut index = 0;
    for (body, weight) in output_paths {
        if !group.is_empty() && cost + weight > max {
            finish_group(&mut out, &mut helpers, &mut group, index, args, stroke_arg);
            index += 1;
            cost = 0;
        }
        cost += weight;
        group.push_str(&body);
    }
    if index == 0 {
        out.push_str(&group);
    } else {
        finish_group(&mut out, &mut helpers, &mut group, index, args, stroke_arg);
    }
    out.push_str("}.build()\n");
    out.push_str(&helpers);
    out.push_str(&commands);
    out
}

fn finish_group(
    out: &mut String,
    helpers: &mut String,
    group: &mut String,
    index: usize,
    typed: &str,
    argument: &str,
) {
    writeln!(out, "    addPaths{index}({argument})").unwrap();
    writeln!(
        helpers,
        "\nprivate fun ImageVector.Builder.addPaths{index}({typed}) {{"
    )
    .unwrap();
    helpers.push_str(group);
    helpers.push_str("}\n");
    group.clear();
}

fn kotlin_path(
    global: &Global,
    pack: &Pack,
    dynamic: bool,
    index: usize,
    path: &Path,
    helpers: &mut String,
) -> String {
    let mut out = String::new();
    out.push_str("    path(\n");
    if path.even_odd {
        out.push_str("        pathFillType = PathFillType.EvenOdd,\n");
    }
    if let Some(brush) = &path.fill {
        writeln!(out, "        fill = {},", brush_source(brush, global)).unwrap();
        if brush.alpha != 1.0 {
            writeln!(out, "        fillAlpha = {},", number(brush.alpha, global)).unwrap();
        }
    }
    if let Some(stroke) = &path.stroke {
        stroke_args(&mut out, stroke, global, pack, dynamic);
    }
    out.push_str("    ) {\n");
    let mut current = Point::zero();
    let mut start = current;
    let max = global.max_commands_per_method;
    let split = path.commands.len() > max;
    for (part, chunk) in path.commands.chunks(max).enumerate() {
        let target = if split {
            writeln!(out, "        append{index}Part{part}()").unwrap();
            writeln!(
                helpers,
                "\nprivate fun PathBuilder.append{index}Part{part}() {{"
            )
            .unwrap();
            &mut *helpers
        } else {
            &mut out
        };
        for segment in chunk {
            let indent = if split { "    " } else { "        " };
            let instruction = format_segment(segment, &mut current, &mut start, global);
            writeln!(target, "{indent}{instruction}").unwrap();
        }
        if split {
            helpers.push_str("}\n");
        }
    }
    out.push_str("    }\n");
    out
}

fn stroke_args(out: &mut String, stroke: &Stroke, global: &Global, pack: &Pack, dynamic: bool) {
    writeln!(
        out,
        "        stroke = {},",
        brush_source(&stroke.brush, global)
    )
    .unwrap();
    if stroke.brush.alpha != 1.0 {
        writeln!(
            out,
            "        strokeAlpha = {},",
            number(stroke.brush.alpha, global)
        )
        .unwrap();
    }
    let width = if dynamic {
        let ratio = number(
            stroke.width / pack.default_stroke_width.unwrap_or(2.0),
            global,
        );
        if ratio == "1f" {
            "strokeWidth".to_string()
        } else {
            format!("strokeWidth * {ratio}")
        }
    } else {
        number(stroke.width, global)
    };
    writeln!(out, "        strokeLineWidth = {width},").unwrap();
    let cap = match stroke.cap {
        LineCap::Butt => "Butt",
        LineCap::Round => "Round",
        LineCap::Square => "Square",
    };
    let join = match stroke.join {
        LineJoin::Miter | LineJoin::MiterClip => "Miter",
        LineJoin::Round => "Round",
        LineJoin::Bevel => "Bevel",
    };
    writeln!(out, "        strokeLineCap = StrokeCap.{cap},").unwrap();
    writeln!(out, "        strokeLineJoin = StrokeJoin.{join},").unwrap();
    writeln!(
        out,
        "        strokeLineMiter = {},",
        number(stroke.miter, global)
    )
    .unwrap();
}

fn brush_source(brush: &Brush, global: &Global) -> String {
    if let Some(gradient) = &brush.gradient {
        let point = |p: Point| format!("Offset({}, {})", number(p.x, global), number(p.y, global));
        let (kind, geometry) = match gradient.position {
            Position::Linear { start, end } => (
                "linear",
                format!("start = {}, end = {}", point(start), point(end)),
            ),
            Position::Radial {
                center,
                radius,
                matrix: None,
            } => (
                "radial",
                format!(
                    "center = {}, radius = {}",
                    point(center),
                    number(radius, global)
                ),
            ),
            Position::Radial {
                center,
                radius,
                matrix: Some(matrix),
            } => {
                let tile = match gradient.spread {
                    usvg::SpreadMethod::Pad => "CLAMP",
                    usvg::SpreadMethod::Repeat => "REPEAT",
                    usvg::SpreadMethod::Reflect => "MIRROR",
                };
                let colors = gradient
                    .stops
                    .iter()
                    .map(|stop| {
                        let [r, g, b] = stop.color;
                        let a = (stop.alpha * 255.0).round() as u8;
                        format!("0x{a:02X}{r:02X}{g:02X}{b:02X}.toInt()")
                    })
                    .collect::<Vec<_>>()
                    .join(", ");
                let stops = gradient
                    .stops
                    .iter()
                    .map(|stop| format!("{:?}f", stop.offset))
                    .collect::<Vec<_>>()
                    .join(", ");
                let values = [
                    matrix.sx, matrix.kx, matrix.tx, matrix.ky, matrix.sy, matrix.ty, 0.0, 0.0, 1.0,
                ]
                .iter()
                .map(|v| format!("{v:?}f"))
                .collect::<Vec<_>>()
                .join(", ");
                return format!(
                    "androidx.compose.ui.graphics.ShaderBrush(android.graphics.RadialGradient({:?}f, {:?}f, {radius:?}f,\n            intArrayOf({colors}), floatArrayOf({stops}), android.graphics.Shader.TileMode.{tile}\n        ).apply {{ setLocalMatrix(android.graphics.Matrix().apply {{ setValues(floatArrayOf({values})) }}) }})",
                    center.x, center.y
                );
            }
        };
        let tile = match gradient.spread {
            usvg::SpreadMethod::Pad => "Clamp",
            usvg::SpreadMethod::Repeat => "Repeated",
            usvg::SpreadMethod::Reflect => "Mirror",
        };
        let mut out = format!("Brush.{kind}Gradient(\n");
        for stop in &gradient.stops {
            let [r, g, b] = stop.color;
            let alpha = (stop.alpha * 255.0).round() as u8;
            writeln!(
                out,
                "            {:?}f to Color(0x{alpha:02X}{r:02X}{g:02X}{b:02X}),",
                stop.offset
            )
            .unwrap();
        }
        writeln!(out, "            {geometry}, tileMode = TileMode.{tile},").unwrap();
        out.push_str("        )");
        return out;
    }
    let [r, g, b] = brush.color;
    format!("SolidColor(Color(0xFF{r:02X}{g:02X}{b:02X}))")
}

fn format_segment(
    segment: &PathSegment,
    current: &mut Point,
    start: &mut Point,
    global: &Global,
) -> String {
    let point = |p: Point| format!("{}, {}", number(p.x, global), number(p.y, global));
    let result = match *segment {
        PathSegment::MoveTo(p) => {
            *start = p;
            *current = p;
            format!("moveTo({})", point(p))
        }
        PathSegment::LineTo(p) => {
            let instruction =
                if global.compact_paths && number(p.y, global) == number(current.y, global) {
                    format!("horizontalLineTo({})", number(p.x, global))
                } else if global.compact_paths && number(p.x, global) == number(current.x, global) {
                    format!("verticalLineTo({})", number(p.y, global))
                } else {
                    format!("lineTo({})", point(p))
                };
            *current = p;
            instruction
        }
        PathSegment::QuadTo(control, end) => {
            *current = end;
            format!("quadTo({}, {})", point(control), point(end))
        }
        PathSegment::CubicTo(a, b, end) => {
            *current = end;
            format!("curveTo({}, {}, {})", point(a), point(b), point(end))
        }
        PathSegment::Close => {
            *current = *start;
            "close()".into()
        }
    };
    result
}

fn number(value: f32, global: &Global) -> String {
    let rounded = format!("{value:.*}", global.float_precision);
    if !global.compact_paths {
        return format!("{rounded}f");
    }
    let digits = rounded.trim_end_matches('0').trim_end_matches('.');
    format!("{}f", if digits == "-0" { "0" } else { digits })
}

fn lower_first(name: &str) -> String {
    let mut bytes = name.as_bytes().to_vec();
    bytes[0].make_ascii_lowercase();
    String::from_utf8(bytes).expect("Validated Kotlin identifier")
}
