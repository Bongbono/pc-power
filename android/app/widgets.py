"""위젯의 배치와 움직임 파일을 만든다. 위젯은 움직임을 직접 시킬 수 없어서, 장면(rest, up, risen, down, set)마다 배치를 따로 두고
배치가 바뀔 때 layoutAnimation이 한 번 움직이게 한다. 같은 장면에서 글만 바뀌면 배치가 그대로라 다시 움직이지 않는다.
하늘을 둥글게 자르는 일은 안드로이드 12부터 되므로, 그 전에는 움직이지 않고 장면만 바뀐다(anim, drawable과 -v31).
고친 뒤에는 python3 widgets.py 를 돌린다."""
import os
os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), "src/main/res"))
NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'
NOTE = "<!-- widgets.py가 만든 파일 -->\n"

def write(path, text): open(path, "w", encoding="utf-8").write(NOTE + text + "\n")
def attrs(**a): return " ".join(f'android:{k}="{v}"' for k, v in a.items())
def tag(name, body="", **a): return f"<{name} {attrs(**a)}" + (f">\n{body}\n</{name}>" if body else " />")
def fill(**a): return dict(layout_width="match_parent", layout_height="match_parent", **a)

# ---- 움직임. 값은 시안(anim2)에서 옮겼다. 하늘은 2.3배로 늘인 그림이 위아래로 흐른다. ----
SKY = {"night": 0, "mid": -62.1, "day": -130}
def move(name, a, b, ms, wait=0, more=""):
    for folder, start in (("anim", b), ("anim-v31", a)):
        write(f"{folder}/{name}.xml", f'<translate {NS} android:fromYDelta="{start}%p" android:toYDelta="{b}%p" android:duration="{ms if folder != "anim" else 0}" android:startOffset="{wait if folder != "anim" else 0}" android:interpolator="@interpolator/ease" android:fillAfter="true"{more if folder != "anim" else ""} />')
        write(f"{folder}/{name}_go.xml", f'<layoutAnimation {NS} android:animation="@anim/{name}" android:delay="0" />')
def sky(name, a, b, ms):
    write(f"anim/{name}.xml", f'<translate {NS} android:duration="0" />')
    write(f"anim-v31/{name}.xml", f'''<set {NS} android:interpolator="@interpolator/ease" android:shareInterpolator="true" android:fillAfter="true" android:duration="{ms}">
    <scale android:fromXScale="1" android:toXScale="1" android:fromYScale="2.3" android:toYScale="2.3" android:pivotY="0%" />
    <translate android:fromYDelta="{SKY[a]}%" android:toYDelta="{SKY[b]}%" />
</set>''')
    write(f"anim/{name}_go.xml", f'<layoutAnimation {NS} android:animation="@anim/{name}" android:delay="0" />')
write("interpolator/ease.xml", f'<pathInterpolator {NS} android:controlX1=".45" android:controlY1="0" android:controlX2=".3" android:controlY2="1" />')
sky("w_sky_up", "night", "mid", 2100); sky("w_sky_risen", "mid", "day", 1700); sky("w_sky_down", "day", "mid", 1200); sky("w_sky_set", "mid", "night", 2100)
move("w_moon_down", 0, 100, 1200); move("w_moon_up", 100, 0, 1200, 900)
move("w_sun_half_up", 100, 10, 1200, 900); move("w_sun_half_down", 0, 10, 1200); move("w_sun_up", 10, 0, 1200); move("w_sun_down", 10, 100, 1200)
move("w_ridge_in", 90, 0, 800); move("w_ridge_out", 0, 100, 1100, 300); move("w_ridge_out_late", 0, 100, 1100, 1300)
move("w_bob", 0, -3, 1600, 2100, ' android:repeatCount="infinite" android:repeatMode="reverse"')

# ---- 그림 ----
def shape(name, start, mid, at, end): write(f"drawable/{name}.xml", f'<shape {NS}>\n    <gradient android:angle="270" android:startColor="{start}" android:centerColor="{mid}" android:centerY="{at}" android:endColor="{end}" />\n    <corners android:radius="24dp" />\n</shape>')
shape("w_night", "#0D0F33", "#24224F", ".5", "#3A3478"); shape("w_day", "#3A2F80", "#A05590", ".6", "#F0906E"); shape("w_mid", "#29265E", "#3A3479", ".5", "#714389")
stops = [(0, "#0D0F33"), (.435, "#3A3478"), (.565, "#3A2F80"), (.826, "#A05590"), (1, "#F0906E")]
tall = f'''<vector {NS} xmlns:aapt="http://schemas.android.com/aapt" android:width="100dp" android:height="230dp" android:viewportWidth="100" android:viewportHeight="230">
    <path android:pathData="M0,0H100V230H0Z"><aapt:attr name="android:fillColor">
        <gradient android:type="linear" android:startX="0" android:startY="0" android:endX="0" android:endY="230">
''' + "\n".join(f'            <item android:offset="{o}" android:color="{c}" />' for o, c in stops) + '''
        </gradient></aapt:attr></path>
</vector>'''
for n in ("night", "day", "mid"):
    write(f"drawable/w_move_{n}.xml", f'<inset {NS} android:drawable="@drawable/w_{n}" />'); write(f"drawable-v31/w_move_{n}.xml", tall)
write("drawable/w_ground.xml", f'<shape {NS}>\n    <solid android:color="#211B52" />\n    <corners android:bottomLeftRadius="24dp" android:bottomRightRadius="24dp" />\n</shape>')
write("drawable-v31/w_ground.xml", f'<shape {NS}>\n    <solid android:color="#211B52" />\n</shape>')
def ball(name, halo, a, body, b=1): write(f"drawable/{name}.xml", f'<vector {NS} android:width="42dp" android:height="42dp" android:viewportWidth="42" android:viewportHeight="42">\n    <path android:fillColor="{halo}" android:fillAlpha="{a}" android:pathData="M0,21a21,21 0 1 0 42,0a21,21 0 1 0 -42,0Z" />\n    <path android:fillColor="{body}" android:fillAlpha="{b}" android:pathData="M7,21a14,14 0 1 0 28,0a14,14 0 1 0 -28,0Z" />\n</vector>')
ball("w_moon", "#CFD4FF", ".22", "#E6E8FF"); ball("w_sun", "#FFDF9A", ".25", "#FFE39C"); ball("w_unknown", "#CFD4FF", ".12", "#E6E8FF", ".3")
def ridge(name, left, width):
    write(f"drawable/{name}.xml", f'''<vector {NS} android:width="{width}dp" android:height="59dp" android:viewportWidth="{width}" android:viewportHeight="59"><group android:translateX="{-left}" android:translateY="-21">
    <path android:fillColor="#211B52" android:pathData="M-700,82V78L-60,78L-8,68L10,46L22,60L34,50L46,60L58,46L76,67L130,74L200,64L300,76L1200,76V82Z" />
    <path android:fillColor="#F9A583" android:pathData="M58,46L46,60V69L62,52ZM34,50L22,60V69L34,59Z" />
    <path android:fillColor="#FFFAF3" android:pathData="M10,46L22,60V69L6,52ZM34,50L46,60V69L34,59Z" />
</group></vector>''')
ridge("w_ridge", -466, 1000); ridge("w_ridge_row", 0, 1100)

# ---- 배치 ----
SCENES = {  # 장면: 하늘, 하늘의 움직임, [(그림, 움직임, 살짝 오르내림)], 능선의 움직임
    "rest": ("w_day", None, [("w_sun", None, False)], None),
    "up": ("w_move_mid", "w_sky_up", [("w_moon", "w_moon_down", False), ("w_sun", "w_sun_half_up", True)], "w_ridge_in"),
    "risen": ("w_move_day", "w_sky_risen", [("w_sun", "w_sun_up", False)], "w_ridge_out"),
    "down": ("w_move_mid", "w_sky_down", [("w_sun", "w_sun_half_down", True)], "w_ridge_in"),
    "set": ("w_move_night", "w_sky_set", [("w_sun", "w_sun_down", False), ("w_moon", "w_moon_up", False)], "w_ridge_out_late"),
}
SMALL = {"": (60, 9, 20, 17, 14, 12), "_low": (36, 6, 15, 13, 11, 10), "_tiny": (26, 4, 14, 12, 10, 9)}  # 해의 칸, 그 아래 틈, 이름, 상태의 높이와 글자 크기
def image(src, scale, **a): return tag("ImageView", src=f"@drawable/{src}", scaleType=scale, importantForAccessibility="no", **a)
def empty(**a): return tag("FrameLayout", layout_width="match_parent", **a)
def words(id, text, h, size, bold, low=7, **a):
    return tag("TextView", id=f"@+id/{id}", text=text, layout_width="match_parent", layout_height=f"{h}dp", autoSizeTextType="uniform", autoSizeMinTextSize=f"{low}sp", autoSizeMaxTextSize=f"{size}sp", autoSizeStepGranularity="0.5sp",
        includeFontPadding="false", maxLines="1", ellipsize="end", textColor="#FFFFFF" if bold else "#EBFFFFFF", **({"textStyle": "bold"} if bold else {}), **a)

def scene(name, orb, land):
    """orb와 land는 해와 능선을 제자리에 놓은 것을 돌려준다."""
    back, flow, balls, hills = SCENES[name]
    out = [tag("FrameLayout", image(back, "fitXY", **fill(**({"id": "@+id/sky"} if not flow else {}))), **fill(**({"layoutAnimation": f"@anim/{flow}_go"} if flow else {})))]
    for src, how, bob in balls:
        b = orb(src, {} if how else {"id": "@+id/orb"})
        if bob: b = tag("FrameLayout", b, **fill(layoutAnimation="@anim/w_bob_go"))
        out.append(tag("FrameLayout", b, **fill(layoutAnimation=f"@anim/{how}_go")) if how else b)
    if hills: out.append(tag("FrameLayout", land(), **fill(layoutAnimation=f"@anim/{hills}_go")))
    return "\n".join(out)

def column(*body, **a): return tag("LinearLayout", "\n".join(body), **fill(orientation="vertical", **a))
def card(body, h="match_parent"): return tag("FrameLayout", body, layout_width="match_parent", layout_height=h, id="@android:id/background", background="@drawable/w_night", clipToOutline="true").replace("<FrameLayout ", f"<FrameLayout {NS} ", 1)

for s in SCENES:
    for size, (slot, space, name, state, big, small) in SMALL.items():
        texts = space + name + state; hill = round(slot * 59 / 42)
        orb = lambda src, more: column(image(src, "fitCenter", layout_width="match_parent", layout_height=f"{slot}dp", **more), empty(layout_height=f"{texts}dp"), gravity="center")
        land = lambda: column(empty(layout_height="0dp", layout_weight="1"), image("w_ridge", "centerCrop", layout_width="match_parent", layout_height=f"{hill}dp"),
            image("w_ground", "fitXY", layout_width="match_parent", layout_height=f"{texts - (hill - slot)}dp"), image("w_ground", "fitXY", layout_width="match_parent", layout_height="0dp", layout_weight="1")) 
        text = column(empty(layout_height=f"{slot}dp"), words("name", "@string/widget_pc", name, big, True, 8, gravity="center", layout_marginTop=f"{space}dp"), words("state", "@string/widget_state", state, small, False, gravity="center"), gravity="center", paddingStart="5dp", paddingEnd="5dp")
        write(f"layout/widget_small{size}_{s}.xml", card(scene(s, orb, land) + "\n" + text))
    orb = lambda src, more: image(src, "fitCenter", layout_width="42dp", layout_height="42dp", layout_gravity="center_vertical", layout_marginStart="13dp", **more)
    land = lambda: column(empty(layout_height="0dp", layout_weight="1"), image("w_ridge_row", "matrix", layout_width="match_parent", layout_height="59dp"), tag("FrameLayout", image("w_ground", "fitXY", layout_width="match_parent", layout_height="60dp", layout_gravity="top"), layout_width="match_parent", layout_height="0dp", layout_weight="1"), paddingTop="17dp")
    pill = tag("FrameLayout", words("pill_text", "@string/widget_turn_off", 34, 14, True, 8, gravity="center").replace("#FFFFFF", "#2D2566"), id="@+id/pill", layout_width="60dp", layout_height="34dp", layout_marginStart="8dp", paddingStart="6dp", paddingEnd="6dp", background="@drawable/w_pill")
    text = tag("LinearLayout", tag("LinearLayout", words("name", "@string/widget_pc", 23, 17, True, 9, gravity="center_vertical") + "\n" + words("state", "@string/widget_state", 19, 13, False, gravity="center_vertical"), orientation="vertical", layout_width="0dp", layout_height="wrap_content", layout_weight="1") + "\n" + pill, **fill(gravity="center_vertical", orientation="horizontal", paddingStart="68dp", paddingEnd="14dp"))
    # line은 모든 PC가 나오는 위젯의 한 줄
    write(f"layout/widget_row_{s}.xml", card(scene(s, orb, land) + "\n" + text)); write(f"layout/widget_line_{s}.xml", card(scene(s, orb, land) + "\n" + text, "74dp"))
write("drawable/w_pill.xml", f'<ripple {NS} android:color="#33000000">\n    <item><shape><solid android:color="#FFFFFF" /><corners android:radius="17dp" /></shape></item>\n</ripple>')
write("layout/widget_all.xml", tag("LinearLayout", tag("include", layout="x").replace('android:layout="x"', 'layout="@layout/widget_line_rest"'), id="@+id/list", **fill(orientation="vertical", gravity="center_vertical")).replace("<LinearLayout ", f"<LinearLayout {NS} ", 1))
write("layout/widget_more.xml", tag("TextView", id="@+id/name", layout_width="match_parent", layout_height="28dp", layout_marginTop="6dp", gravity="center", textSize="13sp", textColor="#FFFFFF", textStyle="bold", maxLines="1", background="@drawable/w_night").replace("<TextView ", f"<TextView {NS} ", 1))
write("layout/widget_gap.xml", tag("FrameLayout", layout_width="match_parent", layout_height="8dp").replace("<FrameLayout ", f"<FrameLayout {NS} ", 1))
