using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Text;
using System.Linq;
using System.Windows.Forms;

namespace PcPower
{
    /// 글을 재고 그린다. 윈도우의 보통 방식(TextRenderer)은 작은 글자의 획을 화면 칸에 맞춰 깎아 가늘고 헐거워 보인다.
    /// 여기서는 폰의 앱처럼 글꼴의 모양과 자간을 그대로 두고 가장자리만 부드럽게 그린다. 재는 것과 그리는 것이 같아 잘리지 않는다.
    static partial class Ui
    {
        static readonly StringFormat flat = new StringFormat(StringFormat.GenericTypographic) { FormatFlags = StringFormatFlags.MeasureTrailingSpaces | StringFormatFlags.NoWrap | StringFormatFlags.NoClip };
        static readonly Graphics ruler = Soft(Graphics.FromImage(new Bitmap(1, 1)));
        static readonly Dictionary<string, float> widths = new Dictionary<string, float>();

        static Graphics Soft(Graphics g) { g.TextRenderingHint = TextRenderingHint.AntiAlias; return g; }

        static float Wide(string s, Font f)
        {
            if (s == "") return 0;
            var key = f.FontFamily.Name + f.Size + f.Style + "\n" + s;
            if (widths.TryGetValue(key, out var w)) return w;
            if (widths.Count > 4000) widths.Clear();
            return widths[key] = ruler.MeasureString(s, f, int.MaxValue, flat).Width;
        }

        /// 글자의 높이와, 여러 줄일 때 줄 사이의 거리
        static float Tall(Font f) => f.Size * f.FontFamily.GetLineSpacing(f.Style) / f.FontFamily.GetEmHeight(f.Style);
        static int Step(Font f) => (int)Math.Round(f.Size * 1.36f);

        /// 띄어쓰기에서만 줄을 바꾼다. 한 낱말이 폭보다 길 때만 글자 사이에서 바꾼다.
        public static List<string> Lines(string text, Font f, int width)
        {
            var all = new List<string>();
            foreach (var part in text.Replace("\r", "").Split('\n'))
            {
                var line = "";
                foreach (var word in part.Split(' '))
                {
                    var longer = line == "" ? word : line + " " + word;
                    if (Wide(longer, f) <= width) { line = longer; continue; }
                    if (line != "") all.Add(line);
                    line = word;
                    while (Wide(line, f) > width && line.Length > 1)
                    {
                        int n = 1;
                        while (n < line.Length - 1 && Wide(line.Substring(0, n + 1), f) <= width) n++;
                        all.Add(line.Substring(0, n)); line = line.Substring(n);
                    }
                }
                all.Add(line);
            }
            return all;
        }

        public static int WidthOf(string text, Font f) => (int)Math.Ceiling(text.Split('\n').Max(l => Wide(l, f)));
        public static int HeightOf(string text, Font f, int width) => HeightOf(Lines(text, f, width).Count, f);
        static int HeightOf(int lines, Font f) => (int)Math.Ceiling(Tall(f)) + (lines - 1) * Step(f);

        static string Shorten(string line, Font f, int width)
        {
            if (Wide(line, f) <= width) return line;
            while (line.Length > 1 && Wide(line + "…", f) > width) line = line.Substring(0, line.Length - 1);
            return line.TrimEnd() + "…";
        }

        /// one이면 한 줄로 그리고, 넘치면 줄임표로 줄인다.
        public static void Write(Graphics g, string text, Font f, Rectangle r, Color color, ContentAlignment at = ContentAlignment.MiddleLeft, bool one = true)
        {
            if (string.IsNullOrEmpty(text) || r.Width < 1) return;
            var lines = one ? new List<string> { Shorten(text, f, r.Width) } : Lines(text, f, r.Width);
            bool middle = at == ContentAlignment.MiddleLeft || at == ContentAlignment.MiddleCenter || at == ContentAlignment.MiddleRight;
            float y = r.Y + (middle ? Math.Max(0, (r.Height - HeightOf(lines.Count, f)) / 2f) : 0);
            using (var b = new SolidBrush(color)) foreach (var line in lines)
            {
                Row(g, line, f, b, r, (int)Math.Round(y), at);
                y += Step(f);
            }
        }

        static void Row(Graphics g, string line, Font f, Brush b, Rectangle r, int y, ContentAlignment at)
        {
            bool center = at == ContentAlignment.MiddleCenter || at == ContentAlignment.TopCenter, right = at == ContentAlignment.MiddleRight || at == ContentAlignment.TopRight;
            float space = r.Width - Wide(line, f);
            Soft(g).DrawString(line, f, b, new PointF(r.X + (int)(center ? space / 2 : right ? space : 0), y), flat);
        }

        /// 긴 글에서 지금 보이는 줄만 그린다. top은 첫 줄이 놓일 높이
        public static void WritePage(Graphics g, List<string> lines, Font f, Rectangle r, int top, Color color)
        {
            int step = Step(f);
            using (var b = new SolidBrush(color))
                for (int i = Math.Max(0, (r.Top - top) / step - 1); i < lines.Count && top + i * step < r.Bottom; i++) Row(g, lines[i], f, b, r, top + i * step, ContentAlignment.TopLeft);
        }
        public static int PageHeight(List<string> lines, Font f) => HeightOf(lines.Count, f);
    }

    /// 앱과 같은 느낌으로 글을 그리는 글 칸
    class Label : System.Windows.Forms.Label
    {
        public Label() { SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true); }
        protected override void OnPaint(PaintEventArgs e) => Ui.Write(e.Graphics, Text, Font, ClientRectangle, ForeColor, TextAlign, AutoEllipsis);
    }
}
