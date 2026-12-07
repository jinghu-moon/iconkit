use anyhow::{Context, Result, bail, ensure};
use tiny_skia_path::{Point, Transform};
use usvg::{BaseGradient, Paint, SpreadMethod};

pub struct Gradient {
    pub position: Position,
    pub spread: SpreadMethod,
    pub stops: Vec<Stop>,
}

pub enum Position {
    Linear {
        start: Point,
        end: Point,
    },
    Radial {
        center: Point,
        radius: f32,
        matrix: Option<Transform>,
    },
}

pub struct Stop {
    pub offset: f32,
    pub color: [u8; 3],
    pub alpha: f32,
}

impl Gradient {
    pub fn from_paint(paint: &Paint, node: Transform, scale: f32) -> Result<Self> {
        let (base, position): (&BaseGradient, _) = match paint {
            Paint::LinearGradient(gradient) => {
                let transform = node.pre_concat(gradient.transform());
                let start = Point::from_xy(gradient.x1(), gradient.y1());
                let dx = gradient.x2() - start.x;
                let dy = gradient.y2() - start.y;
                let inverse = transform
                    .invert()
                    .context("Singular linear gradient transform")?;
                let projected_x = inverse.sx * dx + inverse.ky * dy;
                let projected_y = inverse.kx * dx + inverse.sy * dy;
                let norm = projected_x * projected_x + projected_y * projected_y;
                ensure!(
                    norm > 0.0 && norm.is_finite(),
                    "Invalid linear gradient axis"
                );
                // A gradient is a scalar field. Under an affine map its axis transforms
                // by the inverse transpose, so skewed and stretched bounds retain their stops.
                let distance = (dx * dx + dy * dy) / norm;
                let start = map(start, transform, scale);
                let end = Point::from_xy(
                    start.x + projected_x * distance * scale,
                    start.y + projected_y * distance * scale,
                );
                (&**gradient, Position::Linear { start, end })
            }
            Paint::RadialGradient(gradient) => {
                ensure!(
                    (gradient.fx() - gradient.cx()).abs() < 0.001
                        && (gradient.fy() - gradient.cy()).abs() < 0.001
                        && gradient.fr().get().abs() < 0.001,
                    "Unsupported focal radial gradient"
                );
                let transform = node.pre_concat(gradient.transform());
                let x = transform.sx.hypot(transform.ky);
                let y = transform.kx.hypot(transform.sy);
                let dot = transform.sx * transform.kx + transform.ky * transform.sy;
                let center = Point::from_xy(gradient.cx(), gradient.cy());
                let radius = gradient.r().get();
                let uniform = (x - y).abs() <= 1e-5 * x.max(y) && dot.abs() <= 1e-5 * x * y;
                ensure!(
                    transform.invert().is_some(),
                    "Singular radial gradient transform"
                );
                let (center, radius, matrix) = if uniform {
                    (map(center, transform, scale), radius * x * scale, None)
                } else {
                    (
                        center,
                        radius,
                        Some(Transform::from_scale(scale, scale).pre_concat(transform)),
                    )
                };
                (
                    &**gradient,
                    Position::Radial {
                        center,
                        radius,
                        matrix,
                    },
                )
            }
            _ => bail!("Unsupported SVG pattern"),
        };
        let stops: Vec<_> = base
            .stops()
            .iter()
            .map(|stop| {
                let color = stop.color();
                Stop {
                    offset: stop.offset().get(),
                    color: [color.red, color.green, color.blue],
                    alpha: stop.opacity().get(),
                }
            })
            .collect();
        let mut sampled = Vec::new();
        for pair in stops.windows(2) {
            let [left, right] = pair else { unreachable!() };
            sampled.push(Stop {
                offset: left.offset,
                color: left.color,
                alpha: left.alpha,
            });
            if left.offset == right.offset || left.alpha == right.alpha || left.color == right.color
            {
                continue;
            }
            // Sample SVG's straight-alpha interpolation before passing stops to Android.
            // This bounds the color error when the platform interpolates premultiplied stops.
            for step in 1..8 {
                let fraction = step as f32 / 8.0;
                let interpolate = |a: f32, b: f32| a + (b - a) * fraction;
                sampled.push(Stop {
                    offset: interpolate(left.offset, right.offset),
                    color: std::array::from_fn(|channel| {
                        interpolate(left.color[channel] as f32, right.color[channel] as f32).round()
                            as u8
                    }),
                    alpha: interpolate(left.alpha, right.alpha),
                });
            }
        }
        sampled.extend(stops.into_iter().last());
        Ok(Self {
            position,
            spread: base.spread_method(),
            stops: sampled,
        })
    }
}

fn map(mut point: Point, transform: Transform, scale: f32) -> Point {
    transform.map_point(&mut point);
    Point::from_xy(point.x * scale, point.y * scale)
}
