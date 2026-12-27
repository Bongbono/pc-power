using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Windows.Forms;

namespace PcPower
{
    /// 창의 맨 위. 폰의 첫 화면과 같은 능선 위에 이름과 지금 상태를 보여 준다. 정상이면 맑은 해, 문제가 있으면 구름,
    /// 확인하거나 연결하는 중이면 해가 능선에 반쯤 걸린다. 밝은 화면과 어두운 화면에서 같다.
    class SkyHead : Control
    {
        public enum Kind { Wait, Good, Warn }
        Kind kind;
        string title = "", detail = "", name = "", place = "";
        readonly SkyButton fix, update;
        Action act;
        Bitmap drawn;
        const int Left_ = 28, Room = 490; // 글이 해와 능선에 닿지 않는 폭

        public SkyHead(Font font, Action settings, Action swap)
        {
            SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
            SetStyle(ControlStyles.Selectable, false);
            Font = font; Size = new Size(760, 178);
            Add(new SkyButton { Gear = true, AccessibleName = Words.L("설정") }, settings).SetBounds(708, 8, 44, 44);
            fix = Add(new SkyButton { Bright = true, Visible = false }, () => act?.Invoke());
            update = Add(new SkyButton { Visible = false }, swap);
        }

        SkyButton Add(SkyButton b, Action click) { b.Font = Font; b.Click += (s, e) => click(); Controls.Add(b); return b; }
        static int S(double v) => (int)Math.Round(v * Ui.K);

        public void Names(string pc, string at) { if (name == pc && place == at) return; name = pc; place = at; Invalidate(); }

        /// 새 버전이 준비됐으면 그 버튼의 글. 없으면 빈 글자
        public string Update_ { set { update.Text = value; Arrange(); } }

        /// button이 비어 있으면 PC에서 누를 것이 없다.
        public void Set(Kind k, string head, string about, string button = "", Action click = null)
        {
            act = click;
            if (kind == k && title == head && detail == about && fix.Text == button) return;
            if (kind != k) { drawn?.Dispose(); drawn = null; }
            kind = k; title = head; detail = about; fix.Text = button;
            Arrange(); Invalidate(true);
        }

        /// 긴 제목은 잘리지 않게 글자를 조금 줄인다.
        Font Big()
        {
            for (float size = 19; ; size -= 1) { var f = Ui.Font(size, true); if (size <= 12 || Ui.WidthOf(title, f) <= S(Room)) return f; f.Dispose(); }
        }

        int AboutTop => S(97);
        void Arrange()
        {
            int y = AboutTop + Ui.HeightOf(detail == "" ? " " : detail, Font, S(Room - 20)) + S(10), x = S(Left_);
            foreach (var b in new[] { fix, update })
            {
                b.Visible = b.Text != "";
                if (!b.Visible) continue;
                b.SetBounds(x, Math.Min(y, Height - S(42)), Ui.WidthOf(b.Text, b.Font) + S(36), S(34));
                x = b.Right + S(10);
            }
        }
        protected override void OnSizeChanged(EventArgs e) { drawn?.Dispose(); drawn = null; base.OnSizeChanged(e); if (fix != null && update != null) Arrange(); }
        protected override void Dispose(bool all) { if (all) drawn?.Dispose(); base.Dispose(all); }

        static Color C(int v, float a = 1) => Color.FromArgb((int)(a * 255), v >> 16, v >> 8 & 255, v & 255);
        static LinearGradientBrush Fall(float top, float bottom, int a, int b) => new LinearGradientBrush(new PointF(0, top - 1), new PointF(0, bottom + 1), C(a), C(b));
        static PointF[] P(params float[] v) { var p = new PointF[v.Length / 2]; for (int i = 0; i < p.Length; i++) p[i] = new PointF(v[2 * i], v[2 * i + 1]); return p; }

        /// 글을 뺀 배경. 버튼도 자기 자리의 배경을 여기서 가져간다.
        public Bitmap Scene
        {
            get
            {
                if (drawn != null) return drawn;
                drawn = new Bitmap(Math.Max(1, Width), Math.Max(1, Height));
                using (var g = Graphics.FromImage(drawn))
                {
                    g.SmoothingMode = SmoothingMode.AntiAlias; g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                    using (var sky = Fall(0, Height, 0, 0))
                    {
                        sky.InterpolationColors = kind == Kind.Good ? new ColorBlend { Colors = new[] { C(0x28277A), C(0x8A4C93), C(0xFF9A6C) }, Positions = new[] { 0, .5f, 1 } }
                            : kind == Kind.Warn ? new ColorBlend { Colors = new[] { C(0x34355C), C(0x8D7F9C) }, Positions = new[] { 0f, 1 } }
                            : new ColorBlend { Colors = new[] { C(0x191A46), C(0x4A3672), C(0xA8627A) }, Positions = new[] { 0, .55f, 1 } };
                        g.FillRectangle(sky, 0, 0, Width, Height);
                    }
                    // 그림의 좌표는 아이콘과 같고, W의 가운데가 150이다.
                    float k = .55f * Ui.K, x = 520 * Ui.K, y = -64 * Ui.K, sun = kind == Kind.Wait ? 300 : 212;
                    using (var glow = Glow((int)(120 * k), kind == Kind.Warn ? .18f : .6f)) g.DrawImage(glow, new Rectangle((int)(x + 150 * k) - glow.Width / 2, (int)(y + sun * k) - glow.Height / 2, glow.Width, glow.Height));
                    g.TranslateTransform(x, y); g.ScaleTransform(k, k);
                    using (var b = Fall(sun - 54, sun + 54, 0xFFF3C4, 0xFFD27A)) g.FillEllipse(b, 96, sun - 54, 108, 108);
                    if (kind == Kind.Warn) using (var b = new SolidBrush(C(0xE4E2F0)))
                    {
                        g.FillEllipse(b, 54, 203, 60, 60); g.FillEllipse(b, 83, 163, 88, 88); g.FillEllipse(b, 145, 180, 76, 76); g.FillEllipse(b, 192, 219, 44, 44);
                        g.FillRectangle(b, 84, 215, 130, 48);
                    }
                    using (var b = new SolidBrush(C(0x211B52))) g.FillPolygon(b, P(-1000, 402, -840, 362, -740, 396, -640, 420, -520, 372, -400, 410, -250, 350, -120, 408, -10, 392, 48, 290, 99, 377, 150, 311, 201, 377, 252, 290, 320, 420, 372, 398, 500, 418, 500, 480, -1000, 480));
                    using (var b = Fall(290, 440, 0xFFCF9F, 0xF58F78)) { g.FillPolygon(b, P(252, 290, 201, 377, 201, 440, 271, 329)); g.FillPolygon(b, P(150, 311, 99, 377, 99, 440, 150, 374)); }
                    using (var b = new SolidBrush(C(0xFFFAF3))) { g.FillPolygon(b, P(48, 290, 99, 377, 99, 440, 29, 329)); g.FillPolygon(b, P(150, 311, 201, 377, 201, 440, 150, 374)); }
                }
                return drawn;
            }
        }

        /// 해의 둘레로 갈수록 옅어지는 빛
        static Bitmap Glow(int r, float strong)
        {
            var b = new Bitmap(2 * r, 2 * r, PixelFormat.Format32bppArgb);
            var all = new int[4 * r * r];
            for (int i = 0; i < all.Length; i++)
            {
                double x = i % (2 * r) - r + .5, y = i / (2 * r) - r + .5, t = Math.Max(0, Math.Min(1, (Math.Sqrt(x * x + y * y) / r - .45) / .55));
                all[i] = C(0xFFDF9A, (float)(strong * (1 - t))).ToArgb();
            }
            var d = b.LockBits(new Rectangle(0, 0, 2 * r, 2 * r), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            System.Runtime.InteropServices.Marshal.Copy(all, 0, d.Scan0, all.Length);
            b.UnlockBits(d);
            return b;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.DrawImageUnscaled(Scene, 0, 0);
            Color white = Color.White, soft = Color.FromArgb(235, 255, 255, 255);
            int x = S(Left_), wide;
            using (var f = Ui.Font(13.5f, true)) { wide = Math.Min(S(330), Ui.WidthOf(name, f) + 1); Ui.Write(g, name, f, new Rectangle(x, S(16), wide, S(34)), white); }
            Ui.Write(g, place, Font, new Rectangle(x + wide + S(9), S(18), S(560) - x - wide, S(34)), soft);
            using (var f = Big()) Ui.Write(g, title, f, new Rectangle(x, S(56), S(Room) + 2, S(38)), white);
            // 작은 불: 초록은 정상, 주황은 문제, 흰색은 확인하거나 기다리는 중
            var light = kind == Kind.Good ? C(0x7DF0B2) : kind == Kind.Warn ? C(0xFFB45C) : C(0xD9D4F5);
            g.SmoothingMode = SmoothingMode.AntiAlias;
            float d = 9 * Ui.K, y = AboutTop + (Font.Size * 1.2f - d) / 2;
            using (var b = new SolidBrush(Color.FromArgb(60, light))) g.FillEllipse(b, x - d * .4f, y - d * .4f, d * 1.8f, d * 1.8f);
            using (var b = new SolidBrush(light)) g.FillEllipse(b, x, y, d, d);
            Ui.Write(g, detail, Font, new Rectangle(x + S(18), AboutTop, S(Room - 18), Height - AboutTop), soft, ContentAlignment.TopLeft, false);
        }
    }

    /// 하늘 위에 놓는 둥근 버튼. Bright면 지금 눌러야 할 것이다.
    class SkyButton : Button
    {
        public bool Bright;
        /// 글 대신 톱니바퀴를 그린다. 바탕 없이 아이콘만 있고, 마우스를 올리면 밝아진다.
        public bool Gear;
        bool over;
        public SkyButton() { SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true); Cursor = Cursors.Hand; }
        protected override void OnMouseEnter(EventArgs e) { over = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { over = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics;
            g.DrawImage(((SkyHead)Parent).Scene, ClientRectangle, Bounds, GraphicsUnit.Pixel);
            if (Gear) { Wheel(g); return; }
            var fill = Bright ? (over ? Color.FromArgb(0xEC, 0xE8, 0xF7) : Color.White) : Color.FromArgb(over ? 105 : 70, 255, 255, 255);
            Ui.Box(g, ClientRectangle, (Height - 1) / 2f, fill, Focused && ShowFocusCues ? Color.White : Color.Transparent);
            Ui.Write(g, Text, Font, ClientRectangle, Bright ? Color.FromArgb(0x21, 0x1B, 0x3D) : Color.White, ContentAlignment.MiddleCenter);
        }

        void Wheel(Graphics g)
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            bool focus = Focused && ShowFocusCues;
            if (focus) using (var ring = new Pen(Color.White, 1.5f * Ui.K)) g.DrawEllipse(ring, 5 * Ui.K, 5 * Ui.K, Width - 10 * Ui.K, Height - 10 * Ui.K);
            float k = 22 / 24f * Ui.K;
            g.TranslateTransform(Width / 2f - 12 * k, Height / 2f - 12 * k); g.ScaleTransform(k, k);
            using (var p = new GraphicsPath(FillMode.Alternate)) using (var b = new SolidBrush(Color.FromArgb(over ? 255 : 225, 255, 255, 255))) using (var pen = new Pen(b.Color, 1) { LineJoin = LineJoin.Round })
            {
                // 이가 여덟 개인 톱니바퀴의 한 이를 돌려 가며 잇는다.
                var all = new PointF[32];
                PointF[] tooth = { new PointF(-1.95f, -7.34f), new PointF(-1.76f, -10.25f), new PointF(1.76f, -10.25f), new PointF(1.95f, -7.34f) };
                for (int i = 0; i < 32; i++)
                {
                    double turn = Math.PI / 4 * (i / 4), c = Math.Cos(turn), s = Math.Sin(turn); var t = tooth[i % 4];
                    all[i] = new PointF((float)(12 + t.X * c - t.Y * s), (float)(12 + t.X * s + t.Y * c));
                }
                p.AddPolygon(all); p.AddEllipse(8.3f, 8.3f, 7.4f, 7.4f);
                g.FillPath(b, p); g.DrawPath(pen, p);
            }
        }
    }
}
