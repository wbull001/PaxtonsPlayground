"""Builds Paxton's Playground icon, banner and logo resources from the two source images."""
import os
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

SRC_ICON_BANNER = "branding/source/icon-and-banner.png"   # icon (left) + banner (right)
SRC_LOGO = "branding/source/full-logo.png"          # full logo on black, 16:9
OUT = "branding/res"

DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}

# Colour variants used by the app's icon picker and themes: (start hue, end hue, saturation x, value x)
VARIANTS = {
    "": None,
    "arctic_blue": (178, 208, 0.70, 1.05),
    "emerald": (125, 165, 0.90, 1.0),
    "rose_gold": (345, 385, 0.50, 1.0),
    "copper": (12, 32, 0.85, 1.0),
    "graphite": None,  # handled as near-grey
    "gold": (36, 50, 0.85, 1.05),
    "jade": (145, 172, 0.75, 1.0),
}
SRC_HUE_START, SRC_HUE_END = 175.0, 285.0


def rgb_to_hsv(rgb):
    r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    mx = rgb.max(axis=-1)
    mn = rgb.min(axis=-1)
    d = mx - mn
    h = np.zeros_like(mx)
    nz = d > 1e-6
    rm = nz & (mx == r)
    gm = nz & (mx == g) & ~rm
    bm = nz & ~rm & ~gm
    h[rm] = ((g - b)[rm] / d[rm]) % 6
    h[gm] = (b - r)[gm] / d[gm] + 2
    h[bm] = (r - g)[bm] / d[bm] + 4
    h = h * 60.0
    s = np.where(mx > 1e-6, d / np.maximum(mx, 1e-6), 0)
    return h, s, mx


def hsv_to_rgb(h, s, v):
    h = (h % 360) / 60.0
    i = np.floor(h).astype(int) % 6
    f = h - np.floor(h)
    p = v * (1 - s)
    q = v * (1 - s * f)
    t = v * (1 - s * (1 - f))
    out = np.zeros(h.shape + (3,))
    for idx, (a, b, c) in enumerate([(v, t, p), (q, v, p), (p, v, t), (p, q, v), (t, p, v), (v, p, q)]):
        m = i == idx
        out[m, 0] = a[m]
        out[m, 1] = b[m]
        out[m, 2] = c[m]
    return out


def recolor(img, variant):
    """Shifts the cyan-to-purple gradient to another colour family. Keeps alpha and greys."""
    if not variant:
        return img
    arr = np.asarray(img).astype(float) / 255.0
    rgb = arr[..., :3]
    h, s, v = rgb_to_hsv(rgb)
    if variant == "graphite":
        s = s * 0.10
        v = np.clip(v * 0.95, 0, 1)
    else:
        start, end, sat_mul, val_mul = VARIANTS[variant]
        t = np.clip((h - SRC_HUE_START) / (SRC_HUE_END - SRC_HUE_START), 0, 1)
        h = start + t * (end - start)
        s = np.clip(s * sat_mul, 0, 1)
        v = np.clip(v * val_mul, 0, 1)
    new = hsv_to_rgb(h, s, v)
    out = arr.copy()
    out[..., :3] = new
    return Image.fromarray((np.clip(out, 0, 1) * 255 + 0.5).astype(np.uint8), img.mode)


def unscreen(img, gain=1.35, floor=6):
    """Art on black -> transparent PNG that looks the same over black and dark screens."""
    rgb = np.asarray(img.convert("RGB")).astype(float)
    mx = rgb.max(axis=-1)
    alpha = np.clip((mx - floor) / (255.0 - floor) * gain, 0, 1)
    safe = np.maximum(alpha, 1e-4)[..., None]
    color = np.clip(rgb / safe, 0, 255)
    color[alpha <= 0] = 0
    rgba = np.dstack([color, alpha * 255]).astype(np.uint8)
    return Image.fromarray(rgba, "RGBA")


def trim(img, pad_ratio=0.04, alpha_min=8):
    a = np.asarray(img)[..., 3]
    ys, xs = np.where(a > alpha_min)
    box = (xs.min(), ys.min(), xs.max() + 1, ys.max() + 1)
    img = img.crop(box)
    pad = int(round(max(img.size) * pad_ratio))
    canvas = Image.new("RGBA", (img.width + 2 * pad, img.height + 2 * pad), (0, 0, 0, 0))
    canvas.paste(img, (pad, pad))
    return canvas


def save(img, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, optimize=False)


# ---------- launcher icon ----------
def build_icon():
    src = Image.open(SRC_ICON_BANNER).convert("RGB")
    # rounded square measured from the art: outer edge x 31..518, y 230..703, corner radius ~110
    crop_box = (14, 213, 536, 721)
    art = src.crop(crop_box)
    glow = unscreen(art, gain=1.0, floor=4)
    mask = Image.new("L", art.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        (31 - crop_box[0] + 2, 230 - crop_box[1] + 2, 518 - crop_box[0] - 2, 703 - crop_box[1] - 2),
        radius=106, fill=255)
    mask = mask.filter(ImageFilter.GaussianBlur(1.2))
    solid = art.convert("RGBA")
    out = Image.composite(solid, glow, mask)
    side = max(out.size)
    return out.resize((side, side), Image.LANCZOS)


# ---------- TV banner (16:9) ----------
def build_banner():
    src = Image.open(SRC_ICON_BANNER).convert("RGB")
    x0, x1, y0, y1 = 608, 1608, 225, 705      # banner art, sides trimmed a little
    art = src.crop((x0, y0, x1, y1))
    h = round(art.width * 9 / 16)
    canvas = Image.new("RGB", (art.width, h), (0, 0, 0))
    canvas.paste(art, (0, (h - art.height) // 2))
    return canvas


# ---------- in-app logos ----------
def build_logo_full():
    src = Image.open(SRC_LOGO).convert("RGB")
    return trim(unscreen(src.crop((150, 100, 1522, 780))), pad_ratio=0.03)


def build_logo_text():
    src = Image.open(SRC_LOGO).convert("RGB")
    return trim(unscreen(src.crop((150, 555, 1522, 770))), pad_ratio=0.03)


def build_splash_mark(size=768):
    src = Image.open(SRC_LOGO).convert("RGB")
    mark = trim(unscreen(src.crop((430, 105, 1240, 555))), pad_ratio=0.0)
    # Android 12+ splash icons are cut to a circle 2/3 of the box: keep the mark inside it.
    circle = size * 2 / 3 * 0.94
    scale = circle / (mark.width ** 2 + mark.height ** 2) ** 0.5
    mark = mark.resize((round(mark.width * scale), round(mark.height * scale)), Image.LANCZOS)
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.paste(mark, ((size - mark.width) // 2, (size - mark.height) // 2), mark)
    return canvas


def main():
    icon = build_icon()
    banner = build_banner()
    launcher_variants = ["", "arctic_blue", "emerald", "rose_gold", "copper", "graphite"]
    for variant in launcher_variants:
        suffix = f"_{variant}" if variant else ""
        icon_v = recolor(icon, variant)
        banner_v = recolor(banner.convert("RGBA"), variant).convert("RGB")
        for dens, mult in DENSITIES.items():
            save(icon_v.resize((round(48 * mult),) * 2, Image.LANCZOS), f"{OUT}/mipmap-{dens}/ic_launcher{suffix}.png")
            save(banner_v.resize((round(160 * mult), round(90 * mult)), Image.LANCZOS), f"{OUT}/mipmap-{dens}/banner{suffix}.png")

    logo = build_logo_full()
    save(logo, f"{OUT}/drawable-nodpi/app_logo_wordmark.png")
    for variant in ["arctic_blue", "gold", "graphite", "jade", "rose_gold"]:
        save(recolor(logo, variant), f"{OUT}/drawable-nodpi/app_logo_wordmark_{variant}.png")
    save(build_splash_mark(), f"{OUT}/drawable-nodpi/app_logo_mark.png")
    save(banner.resize((1280, 720), Image.LANCZOS), f"{OUT}/drawable-nodpi/tv_banner.png")
    save(banner.resize((320, 180), Image.LANCZOS), f"{OUT}/drawable/tv_banner.png")
    save(icon.resize((192, 192), Image.LANCZOS), f"{OUT}/drawable/ic_launcher.png")
    save(build_logo_text(), f"{OUT}/drawable/nuvio_text.png")
    # full-size masters for the user
    save(icon, "branding/masters/icon_master.png")
    save(banner, "branding/masters/banner_master.png")
    save(logo, "branding/masters/logo_transparent_master.png")



def build_horizontal_wordmark():
    """P mark on the left, PAXTON'S / PLAYGROUND on the right: reads well at the 36-72 dp heights the app uses."""
    src = Image.open(SRC_LOGO).convert("RGB")
    mark = trim(unscreen(src.crop((430, 105, 1240, 555))), pad_ratio=0.0)
    text = trim(unscreen(src.crop((150, 555, 1522, 770))), pad_ratio=0.0)
    H = 600
    mark = mark.resize((round(mark.width * H / mark.height), H), Image.LANCZOS)
    th = round(H * 0.60)
    text = text.resize((round(text.width * th / text.height), th), Image.LANCZOS)
    gap = round(H * 0.10)
    canvas = Image.new("RGBA", (mark.width + gap + text.width, H), (0, 0, 0, 0))
    canvas.paste(mark, (0, 0), mark)
    canvas.alpha_composite(text, (mark.width + gap, (H - th) // 2))
    out = trim(canvas, pad_ratio=0.02)
    # keep the file a sensible size for a logo drawn at most ~72 dp tall
    target_h = 360
    return out.resize((round(out.width * target_h / out.height), target_h), Image.LANCZOS)


def main_v2():
    word = build_horizontal_wordmark()
    save(word, f"{OUT}/drawable-nodpi/app_logo_wordmark.png")
    for variant in ["arctic_blue", "gold", "graphite", "jade", "rose_gold"]:
        save(recolor(word, variant), f"{OUT}/drawable-nodpi/app_logo_wordmark_{variant}.png")
    icon = build_icon()
    save(icon.resize((512, 512), Image.LANCZOS), f"{OUT}/drawable/ic_launcher.png")
    banner = build_banner()
    save(banner.resize((1920, 1080), Image.LANCZOS), f"{OUT}/drawable-nodpi/tv_banner.png")
    save(banner.resize((1280, 720), Image.LANCZOS), f"{OUT}/drawable/tv_banner.png")


if __name__ == "__main__":
    # Run from the project folder: python3 branding/make_assets.py
    main()
    main_v2()
