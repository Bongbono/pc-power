using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;
using static PcPower.Words;

namespace PcPower
{
    /// PC가 모뎀에 바로 꽂혀 있어 켜기 신호가 닿지 않는 집에 보여 줄 그림. 왼쪽은 지금, 오른쪽은 랜선을 옮겨 꽂은 모습이다.
    class NetPicture : Control
    {
        const float Wide = 744, High = 336, Next = 384; // 그림 한 장은 360이고 사이를 24 띄운다.
        Graphics g;
        float k;

        public NetPicture()
        {
            SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
            SetStyle(ControlStyles.Selectable, false);
            AccessibleName = L("PC와 집폰이 서로 다른 곳에 있어서 켜기 신호가 PC까지 못 가요.");
        }

        static Color C(int v, int a = 255) => Color.FromArgb(a, v >> 16, v >> 8 & 255, v & 255);
        static readonly Color Wire = C(0x8D86A8), Red = C(0xD6453D);
        static Color Pick(int light, int dark) => C(Ui.Dark ? dark : light);
        static Color Blue => Pick(0x2F6FB3, 0x86B9EE);
        static Color Orange => Pick(0xB5661C, 0xF0A35E);
        static Color Green => Pick(0x1B8F55, 0x5CCB92);
        static Color Violet => Pick(0x6A4BC4, 0x8F75E0);

        protected override void OnPaint(PaintEventArgs e)
        {
            g = e.Graphics; g.Clear(Ui.Back); g.SmoothingMode = SmoothingMode.AntiAlias;
            k = Math.Min(Width / Wide, Height / High);
            Before(); After(Next);
        }

        void Before()
        {
            Zone(18, 144, Blue, L("PC가 쓰는 인터넷")); Zone(196, 152, Orange, L("집폰이 쓰는 와이파이"));
            Line(Wire, 3, false, 206, 73, 206, 100, 270, 100, 270, 130);
            Line(Blue, 3, false, 154, 73, 154, 100, 90, 100, 90, 244);
            Line(Wire, 2, true, 270, 176, 270, 244);
            Boxes(0);
            Arrow(Red, 268, 244, 268, 212, 204, 212);
            Signal(268, 212, Red);
            Line(Red, 3, true, 179, 112, 179, 306);
            Line(Red, 4, false, 171, 202, 187, 218); Line(Red, 4, false, 187, 202, 171, 218);
        }

        void After(float x)
        {
            Zone(x + 18, 330, Green, L("같은 공유기로 이어짐"));
            Line(Wire, 3, false, x + 206, 73, x + 206, 88, x + 300, 88, x + 300, 130);
            Line(Wire, 2, true, x + 270, 176, x + 270, 244);
            Line(C(0xC4BFD4), 2.5f, true, x + 154, 84, x + 154, 97);
            Line(Green, 5, false, x + 258, 130, x + 258, 106, x + 90, 106, x + 90, 244);
            Boxes(x);
            Arrow(Violet, x + 244, 244, x + 244, 212, x + 120, 212, x + 120, 241);
            Port(x + 154, 72, C(0xC4BFD4)); Port(x + 206, 72, Wire); Port(x + 258, 120, Green); Port(x + 300, 120, Wire);
            Letter(L("① 여기서 빼서"), x + 10, 74, 130, 24, 13, Ui.Sub, ContentAlignment.MiddleRight);
            Letter(L("② 여기에 꽂기"), x + 92, 124, 110, 24, 13, Green, ContentAlignment.MiddleRight);
            Signal(x + 244, 212, Violet);
        }

        void Boxes(float x) { Box(x + 180, 50, 104, L("모뎀")); Box(x + 270, 153, 128, L("WiFi 공유기")); Box(x + 90, 267, 104, "PC"); Box(x + 270, 267, 104, L("집폰")); }

        RectangleF R(float x, float y, float w, float h) => new RectangleF(x * k, y * k, w * k, h * k);
        void Letter(string s, float x, float y, float w, float h, float size, Color c, ContentAlignment at = ContentAlignment.MiddleCenter)
        {
            // 영어처럼 긴 말은 칸에 맞게 줄인다.
            for (; ; size -= .5f)
                using (var f = Ui.Font(size * .75f * k / Ui.K, true))
                    if (size <= 8 || Ui.WidthOf(s, f) <= w * k) { Ui.Write(g, s, f, Rectangle.Round(R(x, y, w, h)), c, at); return; }
        }
        void Fill(RectangleF r, float round, Color fill) { using (var p = Ui.Round(r, 2 * round * k)) using (var b = new SolidBrush(fill)) g.FillPath(b, p); }
        void Zone(float x, float w, Color c, string name) { Fill(R(x, 112, w, 194), 16, Color.FromArgb(Ui.Dark ? 46 : 34, c)); Letter(name, x - 10, 310, w + 20, 22, 14, c); }
        void Box(float x, float y, float w, string name)
        {
            var r = R(x - w / 2, y - 23, w, 46);
            Fill(r, 12, Ui.Paper);
            using (var p = Ui.Round(r, 24 * k)) using (var pen = new Pen(Wire, 2 * k)) g.DrawPath(pen, p);
            Letter(name, x - w / 2 + 4, y - 23, w - 8, 46, 16, Ui.Ink);
        }
        void Signal(float x, float y, Color c) { Fill(R(x - 43, y - 14, 86, 28), 14, c); Letter(L("켜기 신호"), x - 39, y - 14, 78, 28, 14, Color.White); }
        void Port(float x, float y, Color c) => Fill(R(x - 9, y, 18, 11), 3, c);
        void Line(Color c, float w, bool dots, params float[] at) { using (var pen = new Pen(c, w * k) { LineJoin = LineJoin.Round }) { if (dots) pen.DashStyle = DashStyle.Dash; Draw(pen, at); } }
        void Arrow(Color c, params float[] at) { using (var pen = new Pen(c, 4 * k) { LineJoin = LineJoin.Round }) using (var cap = new AdjustableArrowCap(3.4f, 3.2f)) { pen.CustomEndCap = cap; Draw(pen, at); } }
        void Draw(Pen pen, float[] at)
        {
            var p = new PointF[at.Length / 2];
            for (int i = 0; i < p.Length; i++) p[i] = new PointF(at[2 * i] * k, at[2 * i + 1] * k);
            g.DrawLines(pen, p);
        }
    }

    /// PC의 랜선을 모뎀에서 공유기로 옮겨 꽂으라고 알려 주는 창
    class MoveDialog : Dialog
    {
        public MoveDialog(Font font, Icon icon) : base(font, icon, 740, 520)
        {
            Head(L("PC 랜선을 옮겨 꽂아 주세요"), 24, 22, 692, 32).TextAlign = ContentAlignment.MiddleCenter;
            void Side(string head, string about, int x)
            {
                var h = Say(head, x, 68, 334, 24, false); h.Font = Ui.Font(11.25f, true); h.TextAlign = ContentAlignment.MiddleCenter;
                Say(about, x, 94, 334, 42).TextAlign = ContentAlignment.TopCenter;
            }
            Side(L("지금"), L("PC와 집폰이 서로 다른 곳에 있어서 켜기 신호가 PC까지 못 가요."), 24);
            Side(L("옮겨 꽂기"), L("PC 선을 공유기 뒤, 모뎀 선이 꽂힌 곳 옆의 빈 구멍에 꽂아요."), 382);
            Put(new NetPicture(), 24, 140, 692, 312);
            CancelButton = Button(L("확인"), true, Close, 270, 460, 200, 42);
            Fit();
        }
    }

    /// 다른 PC를 더 연결하는 방법
    class MoreDialog : Dialog
    {
        public MoreDialog(Font font, Icon icon) : base(font, icon, 420, 432)
        {
            int y = Intro(L("PC 더 연결하기"), "");
            void Part(string head, string about, params string[] steps)
            {
                Say(head, 28, y, 364, 24, false).Font = Ui.Font(11.25f, true); y += 24;
                if (about != "") { Say(about, 28, y, 364, 20); y += 22; }
                y += 6;
                for (int i = 0; i < steps.Length; i++, y += 28) { Say(i + 1 + ".", 32, y, 20, 22); Say(steps[i], 54, y, 340, 22, false); }
                y += 22;
            }
            Part(L("같은 집에 있는 PC"), "", L("그 PC에 WakeRidge 설치"), L("내 폰으로 QR 찍기"));
            Part(L("다른 곳에 있는 PC"), L("사무실, 부모님 댁"), L("그 PC에 WakeRidge 설치"), L("내 폰으로 QR 찍기"), L("그곳에 둘 안 쓰는 폰 한 대 연결하기"));
            CancelButton = Wide(L("확인"), Close, 370, true);
            Fit();
        }
    }

    /// 들고 다니는 폰의 연결을 끊는 창. 잃어버린 폰은 다른 PC에서도 한 번에 끊는다.
    class CutDialog : Dialog
    {
        /// all이면 모든 PC에서, here면 이 PC에서만. 그냥 닫으면 빈 글자
        public string Asked = "";

        public CutDialog(Font font, Icon icon, string name) : base(font, icon, 380, 308)
        {
            int y = Intro(L("연결을 끊을까요?"), name);
            Middle(L("잃어버린 폰이면 모든 PC에서 끊어 주세요. 꺼져 있는 PC는 켜지면 끊어져요."), y - 6, 42); y += 46;
            Wide(L("모든 PC에서 끊기"), () => { Asked = "all"; Close(); }, y, true);
            Wide(L("이 PC에서만 끊기"), () => { Asked = "here"; Close(); }, y + 50);
            var no = Wide(L("취소"), Close, y + 100); CancelButton = no; ActiveControl = no;
            Fit();
        }
    }
}
