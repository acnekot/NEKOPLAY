# 用 peek_cat.py 生成各平台图标：python3 build_assets.py（在 design/icon 下运行，只需要 Pillow 和 numpy）
import subprocess, os
from PIL import Image
R = "../.."; SC, ANG, CHIN, TOP = "2.38", "0", "4.5", ".32"
# 投影浓度、透视收窄比例：都不要，完全平面，猫两边竖直
SHADOW, PERSP = "0", "0"
# 猫和眼睛整体右移 12 像素（按 1024 图算，视觉上才居中）；LaunchSplash.kt 开屏动画里的猫用同样的偏移，改这里时一起改
DX = "12"
# pad：四周多留的比例；安卓自适应前景用 .25，启动器只显示中间 72/108，这样看到的构图和桌面图标一样，耳尖离圆形遮罩还有余量
run = lambda pad="0": subprocess.run(["python3", "peek_cat.py", SC, ANG, pad, CHIN, TOP, SHADOW, PERSP, DX], check=True)
BG = (232, 229, 221, 255)

# 1) 完整图标（圆角）+ 无圆角方图
run(); full = Image.open("full.png").convert("RGBA"); fg = Image.open("fg.png").convert("RGBA")
square = Image.alpha_composite(Image.new("RGBA", (1024, 1024), BG), fg)
icon_nobg = fg.copy(); icon_nobg.save("icon_nobg.png")

# 桌面：四周留白（macOS 风格）
pad = Image.new("RGBA", (1024, 1024), (0, 0, 0, 0)); pad.alpha_composite(full.resize((900, 900), Image.LANCZOS), (62, 62))
pad.save(f"{R}/desktop/icons/icon.png"); pad.resize((256, 256), Image.LANCZOS).save(f"{R}/desktop/src/main/resources/icon.png")
pad.save(f"{R}/desktop/icons/icon.ico", sizes=[(s, s) for s in (16, 24, 32, 48, 64, 128, 256)])
pad.save(f"{R}/desktop/icons/icon.icns")
# Windows 商店（MSIX）磁贴和 README 里用的图
A = f"{R}/desktop/msix/Assets"
for name, (w, h, n) in {"Square150x150Logo": (150, 150, 150), "Wide310x150Logo": (310, 150, 150), "StoreLogo": (50, 50, 50),
                         "Square44x44Logo": (44, 44, 44), "Square44x44Logo.targetsize-44_altform-unplated": (44, 44, 44)}.items():
    t = Image.new("RGBA", (w, h), (0, 0, 0, 0)); t.alpha_composite(pad.resize((n, n), Image.LANCZOS), ((w - n) // 2, (h - n) // 2)); t.save(f"{A}/{name}.png")
full.save(f"{R}/docs/demo/icon.png")
# iOS：不带圆角、不透明的方图（系统自己切圆角）
square.convert("RGB").save(f"{R}/ios/iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/icon-1024.png")

# 2) 安卓自适应图标：前景多留一点边
run(".25"); afg = Image.open("fg.png").convert("RGBA"); shape = Image.open("shape.png").convert("RGBA")
# 单色图标：只要黑色部分（眼睛留空）
a = shape.split()[3]; dark = shape.convert("L").point(lambda v: 255 if v < 128 else 0)
from PIL import ImageChops
mono = Image.new("RGBA", shape.size, (255, 255, 255, 0)); mono.putalpha(ImageChops.multiply(a, dark))
for d, k in {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}.items():
    o = f"{R}/app/src/main/res/mipmap-{d}"; n = int(108 * k); L = int(48 * k)
    afg.resize((n, n), Image.LANCZOS).save(f"{o}/ic_launcher_fg.png")
    mono.resize((n, n), Image.LANCZOS).save(f"{o}/ic_launcher_mono.png")
    Image.new("RGBA", (n, n), BG).save(f"{o}/ic_launcher_bg.png")
    full.resize((L, L), Image.LANCZOS).save(f"{o}/ic_launcher.png")

# 最后把 full.png / fg.png 恢复成正常版本（不带自适应留边）
run()
for f in ("peek.svg", "peek_raw.png", "shape.png"):
    if os.path.exists(f): os.remove(f)
print("ok")
