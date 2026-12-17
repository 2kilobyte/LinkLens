//! I420 frame helpers: copy from decoder, transform, scale, convert.

use rayon::prelude::*;

/// A tightly packed I420 (YUV 4:2:0 planar) frame. Width and height are even.
#[derive(Clone)]
pub struct Frame {
    pub w: usize,
    pub h: usize,
    pub data: Vec<u8>,
}

impl Frame {
    pub fn new(w: usize, h: usize) -> Self {
        let w = w & !1;
        let h = h & !1;
        Self { w, h, data: vec![0u8; w * h * 3 / 2] }
    }

    /// A dark "standby" frame shown while no phone is connected.
    pub fn standby(w: usize, h: usize) -> Self {
        let mut f = Self::new(w, h);
        let ysz = f.w * f.h;
        // Dark slate blue-ish background
        f.data[..ysz].fill(28);
        f.data[ysz..ysz + ysz / 4].fill(136);
        f.data[ysz + ysz / 4..].fill(124);
        // A simple centered ring as a "lens" mark
        let (cx, cy) = (f.w as f32 / 2.0, f.h as f32 / 2.0);
        let r = (f.h.min(f.w) as f32) * 0.12;
        for y in 0..f.h {
            for x in 0..f.w {
                let d = ((x as f32 - cx).powi(2) + (y as f32 - cy).powi(2)).sqrt();
                if (d - r).abs() < r * 0.12 {
                    f.data[y * f.w + x] = 150;
                } else if d < r * 0.35 {
                    f.data[y * f.w + x] = 110;
                }
            }
        }
        f
    }

    pub fn y_size(&self) -> usize {
        self.w * self.h
    }

    pub fn planes(&self) -> (&[u8], &[u8], &[u8]) {
        let ys = self.y_size();
        let cs = ys / 4;
        (&self.data[..ys], &self.data[ys..ys + cs], &self.data[ys + cs..])
    }

    pub fn planes_mut(&mut self) -> (&mut [u8], &mut [u8], &mut [u8]) {
        let ys = self.y_size();
        let cs = ys / 4;
        let (y, rest) = self.data.split_at_mut(ys);
        let (u, v) = rest.split_at_mut(cs);
        (y, u, v)
    }

    /// Copy from strided planes (e.g. a decoder output).
    pub fn from_strided(
        w: usize,
        h: usize,
        y: &[u8],
        u: &[u8],
        v: &[u8],
        ys: usize,
        us: usize,
        vs: usize,
    ) -> Self {
        let mut f = Frame::new(w, h);
        let (w, h) = (f.w, f.h);
        let (dy, du, dv) = f.planes_mut();
        for row in 0..h {
            dy[row * w..row * w + w].copy_from_slice(&y[row * ys..row * ys + w]);
        }
        let (cw, ch) = (w / 2, h / 2);
        for row in 0..ch {
            du[row * cw..row * cw + cw].copy_from_slice(&u[row * us..row * us + cw]);
            dv[row * cw..row * cw + cw].copy_from_slice(&v[row * vs..row * vs + cw]);
        }
        f
    }

    /// Apply rotation (0/90/180/270, clockwise) and mirroring.
    pub fn transform(self, rotation: u32, mirror: bool, flip: bool) -> Frame {
        let rotation = rotation % 360;
        if rotation == 0 && !mirror && !flip {
            return self;
        }
        let (nw, nh) = if rotation == 90 || rotation == 270 { (self.h, self.w) } else { (self.w, self.h) };
        let mut out = Frame::new(nw, nh);
        {
            let (sy, su, sv) = self.planes();
            let (dy, du, dv) = out.planes_mut();
            transform_plane(sy, self.w, self.h, dy, rotation, mirror, flip);
            transform_plane(su, self.w / 2, self.h / 2, du, rotation, mirror, flip);
            transform_plane(sv, self.w / 2, self.h / 2, dv, rotation, mirror, flip);
        }
        out
    }

    /// Scale to fit inside (tw, th) keeping aspect ratio, letterboxed with black.
    pub fn fit_into(&self, tw: usize, th: usize) -> Frame {
        if self.w == tw && self.h == th {
            return self.clone();
        }
        let mut out = Frame::new(tw, th);
        let (tw, th) = (out.w, out.h);
        let ys = tw * th;
        out.data[..ys].fill(16);
        out.data[ys..].fill(128);
        let scale = (tw as f64 / self.w as f64).min(th as f64 / self.h as f64);
        let dw = ((self.w as f64 * scale) as usize).max(2) & !1;
        let dh = ((self.h as f64 * scale) as usize).max(2) & !1;
        let ox = ((tw - dw) / 2) & !1;
        let oy = ((th - dh) / 2) & !1;
        let (sy, su, sv) = self.planes();
        let (sw, sh) = (self.w, self.h);
        let (dy, du, dv) = out.planes_mut();
        scale_plane(sy, sw, sh, dy, tw, ox, oy, dw, dh);
        scale_plane(su, sw / 2, sh / 2, du, tw / 2, ox / 2, oy / 2, dw / 2, dh / 2);
        scale_plane(sv, sw / 2, sh / 2, dv, tw / 2, ox / 2, oy / 2, dw / 2, dh / 2);
        out
    }

    /// Convert to packed 24-bit BGR, top-down (BT.601 limited range).
    pub fn to_bgr24(&self, out: &mut Vec<u8>) {
        self.to_packed(out, true);
    }

    /// Convert to packed 24-bit RGB, top-down (BT.601 limited range).
    pub fn to_rgb24(&self, out: &mut Vec<u8>) {
        self.to_packed(out, false);
    }

    fn to_packed(&self, out: &mut Vec<u8>, bgr: bool) {
        let (w, h) = (self.w, self.h);
        out.resize(w * h * 3, 0);
        let (yp, up, vp) = self.planes();
        out.par_chunks_mut(w * 3).enumerate().for_each(|(row, line)| {
            let yrow = &yp[row * w..row * w + w];
            let crow = row / 2;
            let urow = &up[crow * (w / 2)..crow * (w / 2) + w / 2];
            let vrow = &vp[crow * (w / 2)..crow * (w / 2) + w / 2];
            for x in 0..w {
                let c = (yrow[x] as i32 - 16).max(0) * 298;
                let d = urow[x / 2] as i32 - 128;
                let e = vrow[x / 2] as i32 - 128;
                let r = clamp((c + 409 * e + 128) >> 8);
                let g = clamp((c - 100 * d - 208 * e + 128) >> 8);
                let b = clamp((c + 516 * d + 128) >> 8);
                let o = x * 3;
                if bgr {
                    line[o] = b;
                    line[o + 1] = g;
                    line[o + 2] = r;
                } else {
                    line[o] = r;
                    line[o + 1] = g;
                    line[o + 2] = b;
                }
            }
        });
    }

    /// Small JPEG for the UI preview (max width `max_w`).
    pub fn preview_jpeg(&self, max_w: usize, quality: u8) -> Option<Vec<u8>> {
        let small = if self.w > max_w {
            let th = (self.h * max_w / self.w) & !1;
            self.fit_into(max_w, th.max(2))
        } else {
            self.clone()
        };
        let mut rgb = Vec::new();
        small.to_rgb24(&mut rgb);
        let mut buf = Vec::with_capacity(64 * 1024);
        let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(&mut buf, quality);
        enc.encode(&rgb, small.w as u32, small.h as u32, image::ExtendedColorType::Rgb8).ok()?;
        Some(buf)
    }
}

#[inline]
fn clamp(v: i32) -> u8 {
    v.clamp(0, 255) as u8
}

fn transform_plane(src: &[u8], w: usize, h: usize, dst: &mut [u8], rot: u32, mirror: bool, flip: bool) {
    let (dw, dh) = if rot == 90 || rot == 270 { (h, w) } else { (w, h) };
    dst.par_chunks_mut(dw).enumerate().for_each(|(dy, line)| {
        for dx in 0..dw {
            // apply mirror/flip in destination space first
            let mx = if mirror { dw - 1 - dx } else { dx };
            let my = if flip { dh - 1 - dy } else { dy };
            let (sx, sy) = match rot {
                90 => (my, h - 1 - mx),
                180 => (w - 1 - mx, h - 1 - my),
                270 => (w - 1 - my, mx),
                _ => (mx, my),
            };
            line[dx] = src[sy * w + sx];
        }
    });
}

#[allow(clippy::too_many_arguments)]
fn scale_plane(src: &[u8], sw: usize, sh: usize, dst: &mut [u8], dstride: usize, ox: usize, oy: usize, dw: usize, dh: usize) {
    if dw == 0 || dh == 0 {
        return;
    }
    let xmap: Vec<usize> = (0..dw).map(|x| (x * sw / dw).min(sw - 1)).collect();
    dst.par_chunks_mut(dstride).enumerate().for_each(|(row, line)| {
        if row < oy || row >= oy + dh {
            return;
        }
        let sy = ((row - oy) * sh / dh).min(sh - 1);
        let srow = &src[sy * sw..sy * sw + sw];
        for (x, &sx) in xmap.iter().enumerate() {
            line[ox + x] = srow[sx];
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rotate_dims() {
        let f = Frame::new(64, 32);
        let r = f.transform(90, false, false);
        assert_eq!((r.w, r.h), (32, 64));
        assert_eq!(r.data.len(), 32 * 64 * 3 / 2);
    }

    #[test]
    fn rotate_roundtrip() {
        let mut f = Frame::new(8, 4);
        for (i, b) in f.data.iter_mut().enumerate() {
            *b = (i % 251) as u8;
        }
        let orig = f.data.clone();
        let r = f.transform(90, false, false).transform(270, false, false);
        assert_eq!(r.data, orig);
        let m = r.transform(0, true, false).transform(0, true, false);
        assert_eq!(m.data, orig);
    }

    #[test]
    fn fit_and_convert() {
        let f = Frame::standby(640, 360);
        let g = f.fit_into(1280, 720);
        assert_eq!((g.w, g.h), (1280, 720));
        let mut bgr = Vec::new();
        g.to_bgr24(&mut bgr);
        assert_eq!(bgr.len(), 1280 * 720 * 3);
        assert!(g.preview_jpeg(320, 70).is_some());
    }
}
