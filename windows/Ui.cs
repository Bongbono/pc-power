using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using static PcPower.Words;

namespace PcPower
{
    /// 앱과 같은 색과 모양을 쓰는 작은 부품들.
    static partial class Ui
    {
        /// 화면 배율. 배치는 배율 100%를 기준으로 적고, 글자와 칸을 똑같이 이만큼 키운다.
        /// 큰 배율에서도 창이 화면을 벗어나지 않게, 작업 표시줄을 뺀 화면 크기를 넘지 않는다.
        public static readonly float K = Measure();
        static float Measure()
        {
            var area = Screen.PrimaryScreen.WorkingArea;
            using (var g = Graphics.FromHwnd(IntPtr.Zero))
                return Math.Max(0.75f, Math.Min(g.DpiX / 96, Math.Min(area.Height / 722f, area.Width / 780f)));
        }

        static Icon icon;
        public static Icon Icon
        {
            get
            {
                if (icon == null) using (var st = new System.IO.MemoryStream(Program.Resource("app.ico"))) icon = new Icon(st);
                return icon;
            }
        }

        static Bitmap picture;
        /// 크게 보여 줄 때 쓰는 아이콘 그림
        public static Bitmap Picture
        {
            get
            {
                if (picture == null) using (var st = new MemoryStream(Program.Resource("app.ico"))) using (var big = new Icon(st, 256, 256)) picture = big.ToBitmap();
                return picture;
            }
        }

        static readonly List<PrivateFontCollection> fonts = new List<PrivateFontCollection>();
        static readonly FontFamily[] faces = Faces();

        /// 앱(APK)에 든 Pretendard를 함께 쓴다. 폰보다 화면 칸이 성겨서, 보통 글은 한 단계 굵은 Medium이라야 폰의 앱과 같은 굵기로 보인다.
        /// 설치하지 않고 이 프로그램 안에서만 쓰며, 쓸 수 없으면 맑은 고딕을 쓴다. 차례대로 보통 글과 제목
        static FontFamily[] Faces()
        {
            try { return new[] { Face(Program.Resource("medium.ttf")), Face(FontFiles(Program.Resource("app.apk")).First(f => Weight(f) >= 600)) }; }
            catch (Exception e) when (!(e is OutOfMemoryException))
            {
                Util.Log("글꼴을 읽지 못함: " + e.Message);
                try { return new[] { new FontFamily("Pretendard Medium"), new FontFamily("Pretendard") }; } catch (ArgumentException) { var plain = new FontFamily("Malgun Gothic"); return new[] { plain, plain }; }
            }
        }

        /// 글꼴 파일 하나를 읽는다. 윈도우의 언어에 따라 글꼴의 이름이 다르게 나오므로, 이름으로 찾지 않고 파일마다 따로 담아 하나뿐인 것을 쓴다.
        static FontFamily Face(byte[] file)
        {
            var at = Marshal.AllocCoTaskMem(file.Length); // 글꼴을 쓰는 동안 그대로 두어야 한다.
            Marshal.Copy(file, 0, at, file.Length);
            AddFontMemResourceEx(at, (uint)file.Length, IntPtr.Zero, out _); // 글을 적는 칸(GDI)
            var one = new PrivateFontCollection(); // 나머지(GDI+)
            fonts.Add(one);
            one.AddMemoryFont(at, file.Length);
            if (one.Families.Length == 0)
            {
                var path = Path.Combine(Path.GetTempPath(), "WakeRidge-" + Weight(file) + ".ttf");
                try { File.WriteAllBytes(path, file); } catch (IOException) { } // 먼저 켜진 프로그램이 쓰고 있다.
                one.AddFontFile(path);
            }
            if (one.Families.Length == 0) throw new InvalidOperationException("글꼴이 비어 있음");
            return one.Families[0];
        }

        /// 글꼴의 굵기. 보통은 400, 굵은 것은 700
        static int Weight(byte[] ttf)
        {
            int U2(int i) => ttf[i] << 8 | ttf[i + 1];
            for (int i = 12, left = U2(4); left > 0; left--, i += 16)
                if (System.Text.Encoding.ASCII.GetString(ttf, i, 4) == "OS/2") return U2((U2(i + 8) << 16 | U2(i + 10)) + 4);
            return 0;
        }

        /// APK(ZIP) 안의 글꼴 파일들. 윈도우마다 버전이 다른 System.IO.Compression.dll 없이 읽는다.
        static IEnumerable<byte[]> FontFiles(byte[] zip)
        {
            int U2(int i) => BitConverter.ToUInt16(zip, i);
            int U4(int i) => BitConverter.ToInt32(zip, i);
            int end = zip.Length - 22;
            while (U4(end) != 0x06054b50) end--; // 목록의 끝
            for (int i = U4(end + 16), left = U2(end + 10); left > 0; left--, i += 46 + U2(i + 28) + U2(i + 30) + U2(i + 32))
            {
                if (!System.Text.Encoding.ASCII.GetString(zip, i + 46, U2(i + 28)).EndsWith(".ttf", StringComparison.Ordinal)) continue;
                int at = U4(i + 42), size = U4(i + 20);
                Stream from = new MemoryStream(zip, at + 30 + U2(at + 26) + U2(at + 28), size);
                if (U2(i + 10) == 8) from = new DeflateStream(from, CompressionMode.Decompress);
                using (from) using (var to = new MemoryStream()) { from.CopyTo(to); yield return to.ToArray(); }
            }
        }

        [DllImport("gdi32.dll")]
        static extern IntPtr AddFontMemResourceEx(IntPtr font, uint size, IntPtr reserved, out uint count);

        public static Font Font(float points, bool bold = false)
        {
            var face = faces[bold ? 1 : 0];
            var style = bold ? FontStyle.Bold : FontStyle.Regular;
            if (!face.IsStyleAvailable(style)) style = bold ? FontStyle.Regular : FontStyle.Bold;
            return new Font(face, points * 96 / 72 * K, style, GraphicsUnit.Pixel);
        }

        /// 창을 다 만든 뒤에 부른다. 윈도우의 자동 맞춤은 나중에 넣은 부품을 키우지 않아서 직접 한다.
        public static void Fit(Form f, int width, int height)
        {
            f.ClientSize = new Size(width, height);
            f.Scale(new SizeF(K, K));
            f.ClientSize = new Size((int)Math.Round(width * K), (int)Math.Round(height * K));
        }

        public static GraphicsPath Round(RectangleF r, float d)
        {
            var p = new GraphicsPath();
            p.AddArc(r.X, r.Y, d, d, 180, 90);
            p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }

        public static void Box(Graphics g, Rectangle r, float radius, Color fill, Color line)
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            using (var p = Round(new RectangleF(r.X + .5f, r.Y + .5f, r.Width - 1, r.Height - 1), radius * 2))
            using (var b = new SolidBrush(fill)) using (var pen = new Pen(line)) { g.FillPath(b, p); g.DrawPath(pen, p); }
        }
    }

    class Card : Panel
    {
        /// 테두리 없이 바탕만
        public bool Bare;
        public Card() { DoubleBuffered = true; BackColor = Ui.Paper; }
        protected override void OnPaintBackground(PaintEventArgs e)
        {
            e.Graphics.Clear(Bare ? Ui.Paper : Ui.Back);
            if (!Bare) Ui.Box(e.Graphics, ClientRectangle, 12 * Ui.K, Ui.Paper, Ui.Line);
        }
    }

    class RoundButton : Button
    {
        bool primary, over, chosen;
        /// 여러 개 중에 고른 것
        public bool Chosen { get => chosen; set { chosen = value; Invalidate(); } }
        public bool Primary { get => primary; set { primary = value; Invalidate(); } }
        /// 다른 버튼보다 덜 중요해서 연하게 그리는 버튼
        public bool Quiet;
        /// 목록에 하나 더 넣는 버튼. 글을 강조색으로 쓴다.
        public bool Plus;
        public RoundButton() { SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true); Cursor = Cursors.Hand; }
        protected override void OnMouseEnter(EventArgs e) { over = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { over = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.Clear(Parent is Card ? Ui.Paper : Ui.Back);
            bool off = primary && !Enabled;
            var fill = off ? Ui.Line : primary ? (over ? Ui.AccentOver : Ui.Accent) : chosen ? Ui.Chosen : (over ? Ui.Over : Ui.Paper);
            Ui.Box(e.Graphics, ClientRectangle, 8 * Ui.K, fill, Focused && ShowFocusCues ? Ui.Ink : primary ? fill : chosen ? Ui.Accent : Ui.Edge);
            Ui.Write(e.Graphics, Text, Font, ClientRectangle, off ? Ui.Sub : primary ? Ui.OnAccent : chosen ? Ui.ChosenInk : Plus ? Ui.Accent : Quiet && !over ? Ui.Sub : Ui.Ink, ContentAlignment.MiddleCenter);
        }
    }

    /// 누르면 다음 화면으로 가는 한 줄. 왼쪽에 할 일, 오른쪽에 지금 값
    class MenuRow : Button
    {
        public string Small = "", Value = "";
        public bool Danger;
        /// 맨 아래 줄이 아니면 참. 밑에 줄을 긋는다.
        public bool More;
        bool over;
        public MenuRow() { SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true); Cursor = Cursors.Hand; }
        protected override void OnMouseEnter(EventArgs e) { over = true; Invalidate(); base.OnMouseEnter(e); }
        protected override void OnMouseLeave(EventArgs e) { over = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.Clear(Ui.Paper);
            int pad = (int)(16 * Ui.K), inset = (int)(4 * Ui.K);
            bool focus = Focused && ShowFocusCues;
            if (over || focus) Ui.Box(g, Rectangle.Inflate(ClientRectangle, -inset, -inset), 8 * Ui.K, over ? Ui.Over : Ui.Paper, focus ? Ui.Ink : Ui.Over);
            else if (More) using (var pen = new Pen(Ui.Line)) g.DrawLine(pen, pad, Height - 1, Width - pad, Height - 1);
            int right = Width - pad, name = Ui.WidthOf(Text, Font) + (int)(12 * Ui.K);
            if (!Danger)
            {
                Ui.Write(g, "›", Font, new Rectangle(right - pad, 0, pad, Height), Ui.Sub, ContentAlignment.MiddleRight);
                right -= (int)(18 * Ui.K);
            }
            if (Value != "") Ui.Write(g, Value, Font, new Rectangle(pad + name, 0, right - pad - name, Height), Ui.Sub, ContentAlignment.MiddleRight);
            int half = Small == "" ? Height : Height / 2 + (int)(3 * Ui.K);
            Ui.Write(g, Text, Font, new Rectangle(pad, Small == "" ? 0 : inset, right - pad, half - (Small == "" ? 0 : inset)), Danger ? Ui.Bad : Ui.Ink);
            if (Small != "") Ui.Write(g, Small, Font, new Rectangle(pad, half - inset, right - pad, Height - half), Ui.Sub);
        }
    }

    /// MenuRow를 위에서부터 쌓은 칸. 배율 100%로 만들고 창이 함께 키운다.
    class MenuList : Card
    {
        public MenuList(Font font, int width) { Font = font; Size = new Size(width, 2); }
        public MenuRow Add(string text, Action click, string right = "", string small = "", bool danger = false)
        {
            foreach (MenuRow r in Controls) r.More = true;
            var row = new MenuRow { Text = text, Value = right, Small = small, Danger = danger, Font = Font };
            row.Click += (a, b) => click();
            int tall = small == "" ? 48 : 60;
            row.SetBounds(1, Height - 1, Width - 2, tall);
            Height += tall;
            Controls.Add(row);
            return row;
        }
    }

    /// 기다리는 동안 돌아가는 표시
    class Spinner : Control
    {
        readonly Timer timer = new Timer { Interval = 30 };
        readonly System.Diagnostics.Stopwatch clock = System.Diagnostics.Stopwatch.StartNew();
        public Spinner()
        {
            SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true); SetStyle(ControlStyles.Selectable, false);
            timer.Tick += (a, b) => Invalidate();
        }
        protected override void OnVisibleChanged(EventArgs e) { timer.Enabled = Visible; base.OnVisibleChanged(e); }
        protected override void Dispose(bool all) { if (all) timer.Dispose(); base.Dispose(all); }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics; g.Clear(Ui.Back); g.SmoothingMode = SmoothingMode.AntiAlias;
            float w = Width * .1f, d = Width - w - 1;
            using (var pen = new Pen(Ui.Line, w)) g.DrawEllipse(pen, w / 2, w / 2, d, d);
            using (var pen = new Pen(Ui.Accent, w) { StartCap = LineCap.Round, EndCap = LineCap.Round }) g.DrawArc(pen, w / 2, w / 2, d, d, clock.ElapsedMilliseconds * .36f % 360, 90);
        }
    }

    /// 켜고 끄는 스위치
    class Switch : CheckBox
    {
        public Switch() { SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true); Cursor = Cursors.Hand; }
        protected override void OnPaint(PaintEventArgs e)
        {
            var g = e.Graphics;
            g.Clear(Ui.Back);
            int h = (int)(18 * Ui.K), w = (int)(34 * Ui.K), y = (Height - h) / 2, dot = h - (int)(6 * Ui.K);
            var fill = Checked ? Ui.Accent : Ui.Thumb;
            Ui.Box(g, new Rectangle(0, y, w, h), h / 2f, fill, Focused && ShowFocusCues ? Ui.Ink : fill);
            using (var b = new SolidBrush(Checked ? Ui.OnAccent : Ui.Paper)) g.FillEllipse(b, Checked ? w - dot - (h - dot) / 2f : (h - dot) / 2f, y + (h - dot) / 2f, dot, dot);
            var text = new Rectangle(w + (int)(10 * Ui.K), 0, Width - w - (int)(10 * Ui.K), Height);
            Ui.Write(g, Text, Font, text, Ui.Ink);
        }
    }

    /// 내용이 넘칠 때만 화면 모드에 맞는 색의 얇은 막대가 보이는 칸. 윈도우 기본 스크롤바는 어두운 화면에서도 희다.
    class Scroller : Control
    {
        /// 여기에 부품을 넣는다. 높이가 이 칸보다 크면 넘겨 볼 수 있다.
        public readonly Panel Body = new Panel();
        /// 부품 대신 긴 글을 보여 줄 때. 보이는 줄만 한 번에 그려서 넘겨도 화면이 갈라지지 않는다.
        string words;
        List<string> lines;
        int at, goal; // 지금 내려온 만큼과, 부드럽게 옮겨 갈 자리
        readonly Timer glide = new Timer { Interval = 15 };
        int grabbed = -1; // 막대를 끄는 동안, 막대 위쪽 끝에서 잡은 곳까지의 거리
        bool over;

        public Scroller()
        {
            SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
            SetStyle(ControlStyles.Selectable, false);
            Controls.Add(Body);
            glide.Tick += (a, b) => { int left = goal - at; Place(Math.Abs(left) < 3 ? goal : at + (int)Math.Round(left * .3)); };
        }

        /// 안에 든 부품들까지 한꺼번에 그려서 화면에 옮긴다(WS_EX_COMPOSITED).
        protected override CreateParams CreateParams { get { var p = base.CreateParams; p.ExStyle |= 0x02000000; return p; } }
        protected override void Dispose(bool all) { if (all) glide.Dispose(); base.Dispose(all); }

        public string Words { set { words = value; lines = null; Body.Visible = false; Invalidate(); } }
        int Pad => (int)(14 * Ui.K);
        List<string> Page => lines ?? (lines = Ui.Lines(words, Font, Width - 2 * Pad - (int)(8 * Ui.K)));
        protected override void OnSizeChanged(EventArgs e) { lines = null; base.OnSizeChanged(e); }

        int Whole => words == null ? Body.Height : Ui.PageHeight(Page, Font) + 2 * Pad;
        int Hidden => Math.Max(0, Whole - Height);
        Rectangle Thumb
        {
            get
            {
                int w = (int)Math.Round(6 * Ui.K), h = Math.Max((int)(32 * Ui.K), (int)((long)Height * Height / Math.Max(1, Whole)));
                return new Rectangle(Width - w - 2, Hidden == 0 ? 0 : (int)((long)(Height - h) * at / Hidden), w, h);
            }
        }

        /// y만큼 부드럽게 내린다. 음수면 올린다.
        public void Turn(int y)
        {
            goal = Math.Max(0, Math.Min(Hidden, goal + y));
            if (at > Hidden) Place(Hidden); else if (goal != at) glide.Start();
        }

        void Jump(int to) { goal = Math.Max(0, Math.Min(Hidden, to)); Place(goal); }
        void Place(int to)
        {
            if (to == goal) glide.Stop();
            if (to == at) return;
            at = to;
            if (words == null) Body.Top = -at;
            Invalidate();
        }

        public void Reveal(Control c)
        {
            int top = c.Top + Body.Top, bottom = c.Bottom + Body.Top;
            if (top < 0) Turn(top); else if (bottom > Height) Turn(bottom - Height);
        }

        protected override void OnMouseWheel(MouseEventArgs e) { Turn((int)(-e.Delta / 120f * 60 * Ui.K)); if (e is HandledMouseEventArgs h) h.Handled = true; }
        protected override void OnMouseDown(MouseEventArgs e)
        {
            var t = Thumb;
            if (Hidden > 0 && e.Button == MouseButtons.Left && e.X >= t.X - 6 * Ui.K)
            {
                if (e.Y >= t.Top && e.Y < t.Bottom) grabbed = e.Y - t.Top; else Turn(e.Y < t.Top ? -Height : Height);
            }
            base.OnMouseDown(e);
        }
        protected override void OnMouseMove(MouseEventArgs e)
        {
            var t = Thumb;
            if (grabbed >= 0) Jump((int)((long)(e.Y - grabbed) * Hidden / Math.Max(1, Height - t.Height)));
            bool now = Hidden > 0 && e.X >= t.X - 6 * Ui.K;
            if (now != over) { over = now; Invalidate(); }
            base.OnMouseMove(e);
        }
        protected override void OnMouseUp(MouseEventArgs e) { grabbed = -1; Invalidate(); base.OnMouseUp(e); }
        protected override void OnMouseLeave(EventArgs e) { over = false; Invalidate(); base.OnMouseLeave(e); }
        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.Clear(BackColor);
            if (words != null) Ui.WritePage(e.Graphics, Page, Font, new Rectangle(Pad, 0, Width - 2 * Pad, Height), Pad - at, Ui.Ink);
            if (Hidden == 0) return;
            var color = over || grabbed >= 0 ? Ui.Sub : Ui.Thumb;
            Ui.Box(e.Graphics, Thumb, Thumb.Width / 2f, color, color);
        }
    }

    class QrBox : Control
    {
        QRCoder.QRCodeData data;
        public QrBox() { DoubleBuffered = true; BackColor = Color.White; }
        public void Show(string text)
        {
            using (var g = new QRCoder.QRCodeGenerator()) data = g.CreateQrCode(text, QRCoder.QRCodeGenerator.ECCLevel.M);
            Invalidate();
        }
        protected override void OnPaint(PaintEventArgs e)
        {
            if (data == null) return;
            var m = data.ModuleMatrix; // 바깥 여백 4칸이 들어 있다.
            int cell = Math.Min(Width, Height) / m.Count, off = (Math.Min(Width, Height) - cell * m.Count) / 2;
            for (int y = 0; y < m.Count; y++)
                for (int x = 0; x < m.Count; x++)
                    if (m[y][x]) e.Graphics.FillRectangle(Brushes.Black, off + x * cell, off + y * cell, cell, cell);
        }
    }
}
