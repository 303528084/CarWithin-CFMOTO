# -*- coding: utf-8 -*-
"""把 source/ 里的三张实机截图拼成 README 用的证据板。

用法（在本目录下）：python compose_showcase.py
输出：../showcase.png（2400 × 1700，GitHub 按 1200 逻辑宽度显示）

依赖：Pillow。字体用 Windows 自带的微软雅黑与等宽字体，不引入外部资源。
"""
import os
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "showcase.png")

# 冻结的视觉参数（与 hero.svg / chain.svg 同一套）
BG = (6, 12, 15)          # #060C0F
FG = (237, 244, 244)      # #EDF4F4
MUTED = (126, 145, 149)   # #7E9195
PRIMARY = (70, 235, 223)  # #46EBDF
EDGE = (38, 53, 58)       # #26353A

S = 2                      # 2x 超采样：先按两倍画，最后按目标尺寸存
W, H = 1200 * S, 1700

FONT_DIR = r"C:\Windows\Fonts"
REG = os.path.join(FONT_DIR, "msyh.ttc")      # 微软雅黑
BOLD = os.path.join(FONT_DIR, "msyhbd.ttc")   # 微软雅黑 Bold

SCREENS = [
    ("home.png", "首页", "启动本机 CarLife · 输出 春风 6.2 寸"),
    ("settings.png", "设置", "当前输出、画面帧率、检查更新"),
    ("diagnostics.png", "诊断与实验", "本机自测解码延迟 · 导出日志"),
]


def font(path, size):
    return ImageFont.truetype(path, size)


def rounded_mask(size, radius):
    m = Image.new("L", size, 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, size[0] - 1, size[1] - 1], radius=radius, fill=255)
    return m


def main():
    board = Image.new("RGB", (W, H), BG)
    d = ImageDraw.Draw(board)

    # 顶部说明：项目自己的 1 行元信息，左侧一根 turquoise 竖条做节奏锚点
    d.rectangle([120, 84, 124, 132], fill=PRIMARY)
    d.text((152, 88), "手机端界面 · 实机截图", font=font(REG, 42), fill=MUTED)

    margin, gap = 120, 90
    pw = (W - 2 * margin - 2 * gap) // 3
    top = 190

    for i, (name, title, sub) in enumerate(SCREENS):
        src = Image.open(os.path.join(HERE, name)).convert("RGB")
        ph = round(src.height * pw / src.width)
        shot = src.resize((pw, ph), Image.LANCZOS)

        mask = rounded_mask((pw, ph), 54)
        x = margin + i * (pw + gap)
        board.paste(shot, (x, top), mask)

        # 1px 描边：让浅色界面在深色板上仍有边界
        d.rounded_rectangle([x, top, x + pw - 1, top + ph - 1], radius=54, outline=EDGE, width=3)

        d.text((x + 6, top + ph + 44), title, font=font(BOLD, 46), fill=FG)
        d.text((x + 6, top + ph + 108), sub, font=font(REG, 34), fill=MUTED)

    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    board.resize((W // S, H // S), Image.LANCZOS).save(OUT, optimize=True)
    print("wrote", os.path.abspath(OUT), os.path.getsize(OUT) // 1024, "KB")


if __name__ == "__main__":
    main()
