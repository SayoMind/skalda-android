//! Deterministic 3-stop L0 Ambient Aura palette resolver matching Skalda Android B5 canonical spec.

use serde::{Deserialize, Serialize};

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct AuraPalette {
    pub a: [u8; 3],
    pub b: [u8; 3],
    pub c: [u8; 3],
}

fn cover_aura(slug: &str) -> Option<AuraPalette> {
    let clean = slug.strip_prefix("cover:").unwrap_or(slug);
    match clean {
        "fjord-mist" | "misty-peaks" | "ladoga-dusk" | "night-slate" | "ridge" => Some(AuraPalette {
            a: [62, 108, 146],
            b: [104, 150, 184],
            c: [76, 104, 128],
        }),
        "aurora-whisper" | "pine-ridge" | "pine-canopy" | "tundra-moss" | "sage-meadow" | "aurora" => {
            Some(AuraPalette {
                a: [52, 124, 112],
                b: [94, 168, 146],
                c: [48, 98, 94],
            })
        }
        "karelia-autumn" | "ochre-dunes" | "rowan-ember" | "cedar-bark" | "arch-terracotta" | "dunes" => {
            Some(AuraPalette {
                a: [172, 106, 68],
                b: [204, 148, 98],
                c: [132, 76, 54],
            })
        }
        "cranberry-sunset" | "rosehip-tea" | "damson-twilight" => Some(AuraPalette {
            a: [176, 102, 114],
            b: [198, 134, 142],
            c: [132, 74, 86],
        }),
        "nordic-paper" | "cotton-linen" | "parchment-light" | "oat-ceramic" | "sand-horizon" => {
            Some(AuraPalette {
                a: [158, 140, 118],
                b: [186, 170, 148],
                c: [128, 112, 96],
            })
        }
        "espresso-velvet" | "white-nights" | "limestone-arch" => Some(AuraPalette {
            a: [104, 96, 88],
            b: [134, 126, 118],
            c: [82, 76, 70],
        }),
        _ => None,
    }
}

fn parse_hex(hex: &str) -> Option<[u8; 3]> {
    let h = hex.trim().strip_prefix('#').unwrap_or(hex.trim());
    if h.len() != 6 {
        return None;
    }
    let r = u8::from_str_radix(&h[0..2], 16).ok()?;
    let g = u8::from_str_radix(&h[2..4], 16).ok()?;
    let b = u8::from_str_radix(&h[4..6], 16).ok()?;
    Some([r, g, b])
}

fn shift(rgb: [u8; 3], factor: f32) -> [u8; 3] {
    [
        ((rgb[0] as f32) * factor).clamp(0.0, 255.0).round() as u8,
        ((rgb[1] as f32) * factor).clamp(0.0, 255.0).round() as u8,
        ((rgb[2] as f32) * factor).clamp(0.0, 255.0).round() as u8,
    ]
}

pub fn resolve_aura(mode: &str, cover_spec: &str, accent_hex: &str) -> AuraPalette {
    let m = mode.trim().to_ascii_lowercase();
    if m == "neutral" {
        return AuraPalette {
            a: [0, 0, 0],
            b: [0, 0, 0],
            c: [0, 0, 0],
        };
    }
    if m == "cover" {
        if let Some(p) = cover_aura(cover_spec) {
            return p;
        }
    }
    let base = parse_hex(accent_hex).unwrap_or([66, 120, 178]);
    AuraPalette {
        a: base,
        b: shift(base, 1.18),
        c: shift(base, 0.80),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolves_cover_accent_and_neutral_auras() {
        let cov = resolve_aura("cover", "cover:fjord-mist", "#B3434E");
        assert_eq!(cov.a, [62, 108, 146]);

        let acc = resolve_aura("accent", "cover:fjord-mist", "#356CA6");
        assert_eq!(acc.a, [53, 108, 166]);

        let neu = resolve_aura("neutral", "cover:fjord-mist", "#356CA6");
        assert_eq!(neu.a, [0, 0, 0]);
    }
}
