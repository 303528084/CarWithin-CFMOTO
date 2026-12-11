#!/usr/bin/env python3
"""把三张手机截图拼成 README 用的展示板（浅色「晨雾」主题）。

用法：
    python assets/readme/compose_showcase.py

输出 assets/readme/showcase.png。
源图来自模拟器截图目录（仓库外）：裁掉顶部状态栏，等比缩放到统一宽度后并排。
"""

import os
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))                    # assets/readme
REPO = os.path.dirname(os.path.dirname(HERE))                        # 仓库根
SHOTS = os.path.normpath(os.path.join(REPO, "..", "_out", "design", "v4", "shots"))
OUT = os.path.join(HERE, "showcase.png")

# (文件名, 面板标题, 一句话说明)
PANELS = [
    ("device-home-final.png", "首页", "仪表屏 + 待机环，只留一颗主按钮"),
    ("device-settings2.png", "设置", "音频 / 车辆 / 外观，白卡分组"),
    ("device-diagnostics.png", "诊断与实验", "解码自测、诊断报告、导出日志"),
]

# 设计令牌，与 ui/theme/Theme.kt 的晨雾配色一致
BG = (243, 245, 243)
INK = (0x12, 0x21, 0x1C)
MUTED = (0x6B, 0x7A, 0x72)
ACCENT = (0x00, 0xA8, 0x7E)

CANVAS_W = 1200
PANEL_W = 330
GAP = 26
CROP_TOP = 120                        # 去掉状态栏
CROP_BOTTOM = 96                      # 只去掉底部导航条，保留完整内容区
RADIUS = 26
MARGIN_X = 56
HEADER_H = 132                        # 顶部标题区
LABEL_H = 84                          # 底部标签区

FONT_REG = r"C:\Windows\Fonts\msyh.ttc"
FONT_BOLD = r"C:\Windows\Fonts\msyhbd.ttc"


def font(path: str, size: int) -> ImageFont.FreeTypeFont:
    return ImageFont.truetype(path, size)


def rounded(img: Image.Image, radius: int) -> Image.Image:
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, img.size[0] - 1, img.size[1] - 1], radius=radius, fill=255
    )
    out = img.convert("RGBA")
    out.putalpha(mask)
    return out


def main() -> None:
    # 先算高度：三张同宽缩放后的高度一致，取第一张为准
    probe = Image.open(os.path.join(SHOTS, PANELS[0][0]))
    scale = PANEL_W / probe.width
    panel_h = int((probe.height - CROP_TOP - CROP_BOTTOM) * scale)
    probe.close()

    canvas_h = HEADER_H + panel_h + LABEL_H
    canvas = Image.new("RGB", (CANVAS_W, canvas_h), BG)
    draw = ImageDraw.Draw(canvas)

    # 顶部标题：强调色竖线 + 标题 + 说明
    draw.rectangle([MARGIN_X, HEADER_H - 96, MARGIN_X + 5, HEADER_H - 34], fill=ACCENT)
    draw.text((MARGIN_X + 20, HEADER_H - 100), "手机端界面", fill=INK, font=font(FONT_BOLD, 40))
    draw.text(
        (MARGIN_X + 20, HEADER_H - 46),
        "浅色「晨雾」主题 · Pixel 6 模拟器截图（非实车）",
        fill=MUTED,
        font=font(FONT_REG, 21),
    )

    total_w = len(PANELS) * PANEL_W + (len(PANELS) - 1) * GAP
    x_start = (CANVAS_W - total_w) // 2
    y = HEADER_H

    for i, (name, title, caption) in enumerate(PANELS):
        img = Image.open(os.path.join(SHOTS, name)).convert("RGB")
        img = img.crop((0, CROP_TOP, img.width, img.height - CROP_BOTTOM))
        img = img.resize((PANEL_W, panel_h), Image.LANCZOS)
        card = rounded(img, RADIUS)

        x = x_start + i * (PANEL_W + GAP)

        # 极浅落影：只用来把截图从底色上分离，不抢内容
        shadow = Image.new("RGBA", card.size, (0, 0, 0, 0))
        ImageDraw.Draw(shadow).rounded_rectangle(
            [0, 0, card.size[0] - 1, card.size[1] - 1], radius=RADIUS, fill=(16, 24, 40, 30)
        )
        canvas.paste(Image.new("RGB", card.size, BG), (x + 3, y + 5), shadow)
        canvas.paste(card, (x, y), card)

        label_y = y + panel_h + 16
        draw.text((x + 2, label_y), title, fill=INK, font=font(FONT_BOLD, 28))
        draw.text((x + 2, label_y + 40), caption, fill=MUTED, font=font(FONT_REG, 19))

    canvas.save(OUT, optimize=True)
    print("wrote", OUT, canvas.size)


if __name__ == "__main__":
    main()