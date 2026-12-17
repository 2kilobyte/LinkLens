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

    /// Copy of the (even-aligned) rectangle x, y, w, h.
    pub fn crop(&self, x: usize, y: usize, w: usize, h: usize) -> Frame {
        let (x, y) = (x & !1, y & !1);
        let w = (w & !1).min(self.w - x).max(2);
        let h = (h & !1).min(self.h - y).max(2);
        if x == 0 && y == 0 && w == self.w && h == self.h {
            return self.clone();
        }
        let mut out = Frame::new(w, h);
        let (sy, su, sv) = self.planes();
        let (dy, du, dv) = out.planes_mut();
        for r in 0..h {
            let s = (y + r) * self.w + x;
            dy[r * w..r * w + w].copy_from_slice(&sy[s..s + w]);
        }
        let (cw, sw2) = (w / 2, self.w / 2);
        for r in 0..h / 2 {
            let s = (y / 2 + r) * sw2 + x / 2;
            du[r * cw..r * cw + cw].copy_from_slice(&su[s..s + cw]);
            dv[r * cw..r * cw + cw].copy_from_slice(&sv[s..s + cw]);
        }
        out
    }

    /// Stretch to exactly (tw, th).
    pub fn resize(&self, tw: usize, th: usize) -> Frame {
        let mut out = Frame::new(tw, th);
        if (out.w, out.h) == (self.w, self.h) {
            return self.clone();
        }
        let (tw, th) = (out.w, out.h);
        let (sy, su, sv) = self.planes();
        let (sw, sh) = (self.w, self.h);
        let (dy, du, dv) = out.planes_mut();
        scale_plane(sy, sw, sh, dy, tw, 0, 0, tw, th);
        scale_plane(su, sw / 2, sh / 2, du, tw / 2, 0, 0, tw / 2, th / 2);
        scale_plane(sv, sw / 2, sh / 2, dv, tw / 2, 0, 0, tw / 2, th / 2);
        out
    }

    /// Center-crop to the aspect of (tw, th) and scale to fill it: no bars.
    pub fn fill_into(&self, tw: usize, th: usize) -> Frame {
        let (tw, th) = (tw & !1, th & !1);
        if self.w * th == self.h * tw {
            return self.resize(tw, th);
        }
        let (cw, ch) = if self.w * th > self.h * tw { (self.h * tw / th, self.h) } else { (self.w, self.w * th / tw) };
        self.crop((self.w - cw) / 2, (self.h - ch) / 2, cw, ch).resize(tw, th)
    }

    /// The whole picture fitted inside (tw, th), with a blurred, darkened copy of it
    /// filling the space around it instead of black bars.
    pub fn fit_blur_into(&self, tw: usize, th: usize) -> Frame {
        let (tw, th) = (tw & !1, th & !1);
        if self.w * th == self.h * tw {
            return self.resize(tw, th);
        }
        // Background: tiny filled copy, blurred, darkened, scaled up smoothly.
        let (bw, bh) = (((tw / 40).max(8)) & !1, ((th / 40).max(8)) & !1);
        let mut small = self.fill_into(bw, bh);
        {
            let (y, u, v) = small.planes_mut();
            box_blur(y, bw, bh, 3);
            box_blur(u, bw / 2, bh / 2, 2);
            box_blur(v, bw / 2, bh / 2, 2);
            for p in y.iter_mut() {
                *p = (16 + (*p as u32 - (*p).min(16) as u32) * 11 / 20) as u8;
            }
        }
        let mut out = Frame::new(tw, th);
        {
            let (sy, su, sv) = small.planes();
            let (dy, du, dv) = out.planes_mut();
            upscale_bilinear(sy, bw, bh, dy, tw, th);
            upscale_bilinear(su, bw / 2, bh / 2, du, tw / 2, th / 2);
            upscale_bilinear(sv, bw / 2, bh / 2, dv, tw / 2, th / 2);
        }
        // Foreground
        let scale = (tw as f64 / self.w as f64).min(th as f64 / self.h as f64);
        let dw = ((self.w as f64 * scale) as usize).clamp(2, tw) & !1;
        let dh = ((self.h as f64 * scale) as usize).clamp(2, th) & !1;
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
    let map = move |dx: usize, dy: usize| -> usize {
        // apply mirror/flip in destination space first
        let mx = if mirror { dw - 1 - dx } else { dx };
        let my = if flip { dh - 1 - dy } else { dy };
        let (sx, sy) = match rot {
            90 => (my, h - 1 - mx),
            180 => (w - 1 - mx, h - 1 - my),
            270 => (w - 1 - my, mx),
            _ => (mx, my),
        };
        sy * w + sx
    };
    if rot == 90 || rot == 270 {
        // Rotations read the source column-wise: work in 32x32 tiles so reads stay in cache.
        const T: usize = 32;
        dst.par_chunks_mut(dw * T).enumerate().for_each(|(band, rows)| {
            let y0 = band * T;
            let nrows = rows.len() / dw;
            for bx in (0..dw).step_by(T) {
                let bx1 = (bx + T).min(dw);
                for r in 0..nrows {
                    let line = &mut rows[r * dw..r * dw + dw];
                    for dx in bx..bx1 {
                        line[dx] = src[map(dx, y0 + r)];
                    }
                }
            }
        });
    } else {
        dst.par_chunks_mut(dw).enumerate().for_each(|(dy, line)| {
            for (dx, d) in line.iter_mut().enumerate() {
                *d = src[map(dx, dy)];
            }
        });
    }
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

/// 16:9 output size for a picture: the long side of the picture (max 3840) as width.
pub fn wide_size(w: usize, h: usize) -> (usize, usize) {
    let tw = (w.max(h).clamp(640, 3840) / 32) * 32;
    (tw, tw * 9 / 16)
}

fn box_blur(p: &mut [u8], w: usize, h: usize, passes: usize) {
    let mut tmp = vec![0u8; p.len()];
    for _ in 0..passes {
        for y in 0..h {
            for x in 0..w {
                let (x0, x1) = (x.saturating_sub(1), (x + 1).min(w - 1));
                let s: u32 = (x0..=x1).map(|i| p[y * w + i] as u32).sum();
                tmp[y * w + x] = (s / (x1 - x0 + 1) as u32) as u8;
            }
        }
        for y in 0..h {
            for x in 0..w {
                let (y0, y1) = (y.saturating_sub(1), (y + 1).min(h - 1));
                let s: u32 = (y0..=y1).map(|j| tmp[j * w + x] as u32).sum();
                p[y * w + x] = (s / (y1 - y0 + 1) as u32) as u8;
            }
        }
    }
}

fn upscale_bilinear(src: &[u8], sw: usize, sh: usize, dst: &mut [u8], dw: usize, dh: usize) {
    dst.par_chunks_mut(dw).enumerate().for_each(|(y, line)| {
        let fy = ((y as f32 + 0.5) * sh as f32 / dh as f32 - 0.5).clamp(0.0, (sh - 1) as f32);
        let y0 = fy as usize;
        let y1 = (y0 + 1).min(sh - 1);
        let wy = fy - y0 as f32;
        for (x, d) in line.iter_mut().enumerate() {
            let fx = ((x as f32 + 0.5) * sw as f32 / dw as f32 - 0.5).clamp(0.0, (sw - 1) as f32);
            let x0 = fx as usize;
            let x1 = (x0 + 1).min(sw - 1);
            let wx = fx - x0 as f32;
            let a = src[y0 * sw + x0] as f32 * (1.0 - wx) + src[y0 * sw + x1] as f32 * wx;
            let b = src[y1 * sw + x0] as f32 * (1.0 - wx) + src[y1 * sw + x1] as f32 * wx;
            *d = (a * (1.0 - wy) + b * wy + 0.5) as u8;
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
    fn always_wide() {
        assert_eq!(wide_size(720, 1280), (1280, 720));
        assert_eq!(wide_size(1920, 1080), (1920, 1080));
        let portrait = Frame::standby(720, 1280);
        let (tw, th) = wide_size(portrait.w, portrait.h);
        let f = portrait.fill_into(tw, th);
        assert_eq!((f.w, f.h), (1280, 720));
        let g = portrait.fit_blur_into(tw, th);
        assert_eq!((g.w, g.h), (1280, 720));
        assert_eq!(g.data.len(), 1280 * 720 * 3 / 2);
        // no pure-black bars at the left edge
        assert!(g.data[360 * 1280] > 16);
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
#[cfg(test)]
mod viz { #[test] #[ignore] fn dump() {
    let mut f = super::Frame::new(720, 1280);
    let (y,u,v) = f.planes_mut();
    for r in 0..1280 { for c in 0..720 { y[r*720+c] = (40 + (c*180/720) as u32 + if (r/80+c/80)%2==0 {30} else {0}) as u8; } }
    for i in 0..u.len() { let r = i/360; u[i] = (90 + r*80/640) as u8; v[i] = (170 - (i%360)*60/360) as u8; }
    let g = f.fit_blur_into(1280,720); std::fs::write("/tmp/blur.jpg", g.preview_jpeg(1280, 85).unwrap()).unwrap();
    let h = f.fill_into(1280,720); std::fs::write("/tmp/fill.jpg", h.preview_jpeg(1280, 85).unwrap()).unwrap();
}}
