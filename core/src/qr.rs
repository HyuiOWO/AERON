//! QR code matrix generation for the "show QR of this page" dialog (v0.7.0).
//!
//! Rust builds the module matrix with the `qrcode` crate; Kotlin only draws
//! the returned modules on a Canvas (plus the quiet-zone border). Keeping
//! the encoder here means the drawing layer carries no QR logic.

/// One QR symbol as a row-major module matrix: `modules` has `size * size`
/// entries (1 = dark, 0 = light) WITHOUT the quiet zone — Kotlin adds the
/// border when drawing. `size` 0 means generation failed (empty input,
/// over-long input, or data the encoder rejected).
#[derive(Debug, Clone)]
pub struct QrMatrix {
    pub size: i32,
    pub modules: Vec<u8>,
}

fn empty() -> QrMatrix {
    QrMatrix {
        size: 0,
        modules: Vec::new(),
    }
}

/// Build the QR matrix for `text`. The input is trimmed and capped: page
/// URLs beyond the cap cannot be encoded reliably anyway, and an empty
/// result lets Kotlin show an "unavailable" label instead of a broken code.
pub fn qr_matrix(text: &str) -> QrMatrix {
    let data = text.trim();
    if data.is_empty() || data.len() > 2048 {
        return empty();
    }
    let code = match qrcode::QrCode::new(data.as_bytes()) {
        Ok(c) => c,
        Err(_) => return empty(),
    };
    let size = code.width();
    if size == 0 || size > 177 {
        return empty();
    }
    let mut modules = Vec::with_capacity(size * size);
    for y in 0..size {
        for x in 0..size {
            modules.push(if code[(x, y)] == qrcode::types::Color::Dark {
                1
            } else {
                0
            });
        }
    }
    QrMatrix {
        size: size as i32,
        modules,
    }
}
