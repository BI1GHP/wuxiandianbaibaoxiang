from PIL import Image, ImageDraw, ImageFont, ImageFilter

W, H = 1080, 1920
SERIF = "/usr/share/fonts/opentype/noto-cjk-otf/NotoSerifCJKsc-Bold.otf"

def font(size):
    return ImageFont.truetype(SERIF, size)

def center_text(draw, y, text, f, fill, stroke=0, stroke_fill=None, shadow=None):
    bbox = draw.textbbox((0, 0), text, font=f, stroke_width=stroke)
    w = bbox[2] - bbox[0]
    x = (W - w) / 2 - bbox[0]
    if shadow:
        draw.text((x + shadow[0], y + shadow[1]), text, font=f, fill=shadow[2],
                  stroke_width=stroke, stroke_fill=shadow[2])
    draw.text((x, y), text, font=f, fill=fill, stroke_width=stroke, stroke_fill=stroke_fill)
    return bbox[3] - bbox[1]

def card_base(box, fill, border, radius=26, shadow=True):
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    x, y, w, h = box
    if shadow:
        sh = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        ImageDraw.Draw(sh).rounded_rectangle([x + 4, y + 10, x + w + 4, y + h + 10],
                                             radius=radius, fill=(0, 0, 0, 110))
        sh = sh.filter(ImageFilter.GaussianBlur(14))
        img.alpha_composite(sh)
    d.rounded_rectangle([x, y, x + w, y + h], radius=radius, fill=fill,
                        outline=border, width=4)
    return img, d

# 1. 谜面卡
img, d = card_base((80, 1408, 920, 384), (247, 238, 222, 238), (184, 130, 63, 255))
center_text(d, 1440, "一边绿，一边红", font(58), (58, 42, 26))
center_text(d, 1530, "一边喜雨，一边喜风", font(58), (58, 42, 26))
d.line([(360, 1636), (720, 1636)], fill=(184, 130, 63, 210), width=2)
center_text(d, 1652, "打 一 字", font(36), (138, 90, 42))
img.save("/workspace/miqi-teahouse/ep01/card_riddle.png")

# 2. 留钩大字
img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
f = font(84)
text = "本集先不揭晓！"
bbox = d.textbbox((0, 0), text, font=f, stroke_width=10)
w = bbox[2] - bbox[0]
x = (W - w) / 2 - bbox[0]
y = 1440
# 柔和暗影
sh = Image.new("RGBA", (W, H), (0, 0, 0, 0))
ImageDraw.Draw(sh).text((x + 6, y + 8), text, font=f, fill=(20, 10, 4, 190),
                        stroke_width=10, stroke_fill=(20, 10, 4, 190))
sh = sh.filter(ImageFilter.GaussianBlur(10))
img.alpha_composite(sh)
d.text((x, y), text, font=f, fill=(255, 250, 236, 255), stroke_width=10,
       stroke_fill=(96, 52, 16, 255))
d.rounded_rectangle([(W - 300) / 2, 1580, (W + 300) / 2, 1586], radius=3,
                    fill=(255, 205, 120, 235))
img.save("/workspace/miqi-teahouse/ep01/card_hook.png")

# 3. 下集线索卡
img, d = card_base((50, 1350, 980, 300), (32, 19, 10, 208), (217, 168, 92, 255))
center_text(d, 1372, "下 集 揭 晓", font(38), (255, 210, 132))
d.line([(420, 1424), (660, 1424)], fill=(217, 168, 92, 150), width=2)
center_text(d, 1440, "红皮球，裂嘴巴，", font(48), (255, 243, 220))
center_text(d, 1508, "肚里藏着白麻子", font(48), (255, 243, 220))
img.save("/workspace/miqi-teahouse/ep01/card_clue.png")

print("done")
