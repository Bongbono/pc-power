"""앱 아이콘 만들기. design/icon.svg(사용자가 고른 그림)로 windows/app.ico를, 같은 좌표로 안드로이드 아이콘을 만든다. rsvg-convert와 Pillow가 필요하다."""
import struct, io, os, subprocess
from PIL import Image
os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
pics = [Image.open(io.BytesIO(subprocess.run(["rsvg-convert", "-w", str(s), "-h", str(s), "design/icon.svg"], capture_output=True, check=True).stdout)).convert("RGBA") for s in sizes]

# 옛 도구도 읽을 수 있게 32비트 그림 뒤에 투명 마스크까지 붙인다. Pillow는 마스크를 빼고 적는다.
def frame(p):
    n = p.width; px = p.tobytes(); a = p.getchannel("A").tobytes(); row = (n + 31) // 32 * 4
    color = b"".join(bytes(v for x in range(n) for v in (px[(y * n + x) * 4 + 2], px[(y * n + x) * 4 + 1], px[(y * n + x) * 4], px[(y * n + x) * 4 + 3])) for y in reversed(range(n)))
    mask = b"".join(sum((a[y * n + x] == 0) << (row * 8 - 1 - x) for x in range(n)).to_bytes(row, "big") for y in reversed(range(n)))
    return struct.pack("<IiiHHIIiiII", 40, n, n * 2, 1, 32, 0, len(color) + len(mask), 0, 0, 0, 0) + color + mask
frames = [frame(p) for p in pics]; at = 6 + 16 * len(frames); head = struct.pack("<HHH", 0, 1, len(frames))
for s, f in zip(sizes, frames): head += struct.pack("<BBBBHHII", s % 256, s % 256, 0, 0, 1, 32, len(f), at); at += len(f)
open("windows/app.ico", "wb").write(head + b"".join(frames))

NS = 'xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"'
def linear(y1, y2, *stops): return f'<gradient android:type="linear" android:startX="0" android:startY="{y1}" android:endX="0" android:endY="{y2}">' + "".join(f'<item android:offset="{o}" android:color="{c}" />' for o, c in stops) + "</gradient>"
def path(d, fill):
    if fill[0] == "#": return f'<path android:pathData="{d}" android:fillColor="{fill}" />'
    return f'<path android:pathData="{d}"><aapt:attr name="android:fillColor">{fill}</aapt:attr></path>'
def circle(x, y, r): return f"M{x-r},{y}a{r},{r} 0 1,0 {2*r},0a{r},{r} 0 1,0 {-2*r},0z"
LIGHT = ["M16,34L33,63L33,84L10.04,44.83z", "M50,41L67,63L67,84L50,62z"]
SHADE = ["M84,34L67,63L67,84L89.96,44.83z", "M50,41L33,63L33,84L50,62z"]
def save(name, body):  # 보이는 곳(72dp)이 그림의 100이다.
    open(f"android/app/src/main/res/drawable/{name}.xml", "w").write(f'<vector {NS} android:width="108dp" android:height="108dp" android:viewportWidth="150" android:viewportHeight="150">\n    <group android:translateX="25" android:translateY="25">\n' + "".join(f"        {b}\n" for b in body) + "    </group>\n</vector>\n")
save("ic_launcher_sky", [path("M-25,-25H125V125H-25z", linear(0, 100, (0, "#28277A"), (.38, "#8A4C93"), (.68, "#FF9A6C"), (1, "#FF9A6C"))),
    path(circle(50, 32, 40), '<gradient android:type="radial" android:centerX="50" android:centerY="32" android:gradientRadius="40"><item android:offset="0" android:color="#99FFDF9A" /><item android:offset="0.45" android:color="#99FFDF9A" /><item android:offset="1" android:color="#00FFB27A" /></gradient>'),
    path(circle(50, 32, 20), linear(12, 52, (0, "#FFF3C4"), (1, "#FFD27A")))])
save("ic_launcher_ridge", [path("M-29,125V120L6,50L26,62L50,52L74,62L94,50L129,120V125z", "#8A4688"), path("M-31.3,125V120L16,34L33,65L50,43L67,65L84,34L131.3,120V125z", linear(34, 106, (0, "#2D2566"), (1, "#171240")))] +
    [path(d, linear(34, 84, (0, "#FFCF9F"), (1, "#F58F78"))) for d in SHADE] + [path(d, linear(34, 84, (0, "#FFFFFF"), (1, "#FFF3E6"))) for d in LIGHT])
save("ic_launcher_mono", [path(d, "#FFFFFF") for d in LIGHT] + [path(d, "#99FFFFFF") for d in SHADE] + [path(circle(50, 24, 11), "#FFFFFF")])
# 알림에 쓰는 작은 한 가지 색 그림
open("android/app/src/main/res/drawable/ic_note.xml", "w").write(f'<vector {NS} android:width="24dp" android:height="24dp" android:viewportWidth="100" android:viewportHeight="100">\n    ' + "\n    ".join([path(circle(50, 17, 13), "#FFFFFF")] + [path(d, "#FFFFFF") for d in ["M5,38L18,30L34,60L50,40L66,60L82,30L95,38L66,90L50,68L34,90z"]]) + "\n</vector>\n")
