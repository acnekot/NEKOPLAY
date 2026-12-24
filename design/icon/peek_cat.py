import numpy as np, sys
# 从画面底边正中探出来的猫（左右居中，身子连到底边，轮廓像字母 M）
# 用法：python3 peek_cat.py [缩放] [旋转角度] [四周多留比例] [下巴高度] [耳尖高度] [投影浓度] [透视] [右移像素]
#   下巴高度按头宽 s 的倍数；大于 2 时身子一直连到画面外，这时用耳尖高度（耳尖离上边占画面的比例）定上下位置
#   下巴高度不大于 2 时是完整猫头，按外框放在正中间
#   安卓自适应前景把第 3 个参数调大，让耳尖落在圆形遮罩里
#   右移像素按 1024 的完整图标算，猫身、耳朵、眼睛一起动；自适应前景按同一比例缩，启动器里看到的偏移和完整图标一样
# 输出：shape.png（只有剪影）、fg.png（剪影+软阴影，透明底）、full.png（圆角整图）、icon.svg（不带透视和阴影的平面矢量稿）
from PIL import Image, ImageDraw, ImageFilter
W=1024; S=2048; BG=(232,229,221,255); INK=(18,19,23,255)
sc=float(sys.argv[1]) if len(sys.argv)>1 else 2.2
ang=float(sys.argv[2]) if len(sys.argv)>2 else 0.0
P=float(sys.argv[3]) if len(sys.argv)>3 else 0.0     # 四周多留的比例（自适应图标用）
chin=float(sys.argv[4]) if len(sys.argv)>4 else 4.5  # 下巴到耳尖的高度，按头宽 s 的倍数
top=float(sys.argv[5]) if len(sys.argv)>5 else .36   # 身子连到底边时，耳尖离上边占画面的比例
shadow=float(sys.argv[6]) if len(sys.argv)>6 else .36  # 投影浓度，0 = 不要投影
k=float(sys.argv[7]) if len(sys.argv)>7 else .04      # 透视：上边收窄的比例，0 = 不要透视
dx=float(sys.argv[8]) if len(sys.argv)>8 else 0.0     # 猫整体右移多少像素（1024 图），0 = 正中间

# 猫头矢量（和原来一样的方头、尖耳、方眼，只是下面封口成完整的头）
# 猫放在矢量画布正中间（hx 让猫左右居中），透视按画布中线收窄，左右两边才对称
s=260; hx,hy=(1024-260)/2,560
head=[(hx,hy),(hx+s*.34,hy+s*.32),(hx+s*.66,hy+s*.32),(hx+s,hy),(hx+s,hy+s*chin),(hx,hy+s*chin)]
eyes=[(x,hy+s*.55,s*.12,s*.155) for x in (hx+s*.22,hx+s*.66)]
# 先按 2 倍画（等同原来 rsvg-convert -z 2），再 2 倍超采样抗锯齿
Z=2; SS=2; w,h=1024*Z,2000*Z
im=Image.new("RGBA",(w*SS,h*SS),(0,0,0,0)); d=ImageDraw.Draw(im)
d.polygon([(x*Z*SS,y*Z*SS) for x,y in head],fill=INK)
for x,y,ew,eh in eyes: d.rectangle([x*Z*SS,y*Z*SS,(x+ew)*Z*SS-1,(y+eh)*Z*SS-1],fill=(255,255,255,255))
im=im.resize((w,h),Image.LANCZOS)

# 轻微透视：收窄上边（和原来一致）
dst=[(w*k,0),(w*(1-k),0),(w,h),(0,h)]; src=[(0,0),(w,0),(w,h),(0,h)]
m=[]
for (x,y),(X,Y) in zip(dst,src): m+=[[x,y,1,0,0,0,-X*x,-X*y],[0,0,0,x,y,1,-Y*x,-Y*y]]
c=np.linalg.solve(np.array(m,float),np.array(src,float).reshape(8)).tolist()
im=im.transform(im.size,Image.PERSPECTIVE,c,Image.BICUBIC)
im=im.resize((int(w*sc),int(h*sc)),Image.LANCZOS)

# 以眼睛中心为锚点旋转
ex=(hx+s*.5)*Z*sc; ey=(hy+s*.62)*Z*sc
big=Image.new("RGBA",(S*3,S*3),(0,0,0,0)); big.alpha_composite(im,(int(S*1.5-ex),int(S*1.5-ey)))
big=big.rotate(-ang,Image.BICUBIC,center=(S*1.5,S*1.5))
# 左右按剪影外框居中（只量画面里看得到的那一段，耳尖往下一个画面高）；身子连到底边时上下按耳尖高度放，完整猫头时上下也居中
x0,y0,x1,y1=big.split()[3].point(lambda v:255 if v>128 else 0).getbbox()
x0,_,x1,_=big.crop((0,y0,big.width,min(big.height,y0+S))).split()[3].point(lambda v:255 if v>128 else 0).getbbox()
cx=(x0+x1)/2; cy=y0-top*S+S/2 if chin>2 else (y0+y1)/2; SZ=int(S*(1+2*P))
L=int(round(cx-SZ/2-dx*S/W)); T=int(round(cy-SZ/2))
layer=big.crop((L,T,L+SZ,T+SZ)).resize((S,S),Image.LANCZOS)
layer.save("shape.png")
a=layer.split()[3].filter(ImageFilter.GaussianBlur(48)); sh=Image.new("RGBA",(S,S),(0,0,0,0)); sh.putalpha(a.point(lambda v:int(v*shadow)))
# 投影只往下错开、左右对称，猫看起来才是正中间（原来往右下错开会把视觉重心拉向左边）
out=Image.new("RGBA",(S,S),(0,0,0,0)); out.alpha_composite(sh,(0,60)); out.alpha_composite(layer)
fgl=out.resize((W,W),Image.LANCZOS); fgl.save("fg.png")
full=Image.alpha_composite(Image.new("RGBA",(W,W),BG),fgl)
mk=Image.new("L",(W*4,W*4),0); ImageDraw.Draw(mk).rounded_rectangle([0,0,W*4-1,W*4-1],int(W*4*.225),fill=255)
r=Image.new("RGBA",(W,W),(0,0,0,0)); r.paste(full,(0,0),mk.resize((W,W),Image.LANCZOS)); r.save("full.png")

# 平面矢量稿（没有透视和阴影，只用来看造型、改设计；出图以上面的 png 为准）
if P==0:
    k2=Z*sc*W/S   # 1 个矢量单位在 1024 图里的大小
    ox=W/2-(hx+s/2)*k2+dx; oy=top*W-hy*k2 if chin>2 else W/2-(hy+s*chin/2)*k2
    f=lambda x,y:f"{ox+x*k2:.1f},{oy+y*k2:.1f}"
    e="".join(f'<rect x="{ox+x*k2:.1f}" y="{oy+y*k2:.1f}" width="{ew*k2:.1f}" height="{eh*k2:.1f}" fill="#FFFFFF"/>' for x,y,ew,eh in eyes)
    open("icon.svg","w").write(f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{W}"><rect width="{W}" height="{W}" rx="{W*.225:.0f}" fill="#E8E5DD"/>'
        f'<polygon points="{" ".join(f(x,y) for x,y in head)}" fill="#121317"/>{e}</svg>\n')
