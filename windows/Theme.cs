using System;
using System.Drawing;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using Microsoft.Win32;
using static PcPower.Words;

namespace PcPower
{
    /// 화면 색. 밝은 화면과 어두운 화면을 실행 중에 바꿀 수 있다.
    static partial class Ui
    {
        class Palette { public Color Ink, Sub, Back, Paper, Accent, OnAccent, AccentOver, Chosen, ChosenInk, Over, Line, Edge, Thumb, Warn, Bad; }

        static Color Rgb(int v) => Color.FromArgb(v >> 16, v >> 8 & 255, v & 255);
        // Repaint가 색을 보고 바꾸므로, 두 벌에 같은 색이 있으면 안 된다.
        static readonly Palette Light = new Palette
        {
            Ink = Rgb(0x211B3D), Sub = Rgb(0x6D6787), Back = Rgb(0xF7F5FB), Paper = Rgb(0xFFFFFF), Accent = Rgb(0x6A4BC4), OnAccent = Rgb(0xFEFFFF),
            AccentOver = Rgb(0x573BA8), Chosen = Rgb(0xEFEAFB), ChosenInk = Rgb(0x6A4BC4), Edge = Rgb(0xDDD8EA), Over = Rgb(0xF1EEF8), Line = Rgb(0xDDD8EA), Thumb = Rgb(0xBAB4CE), Warn = Rgb(0xB05400), Bad = Rgb(0xC43D33)
        };
        static readonly Palette Night = new Palette
        {
            Ink = Rgb(0xF2F2F4), Sub = Rgb(0xA3A3AB), Back = Rgb(0x18181B), Paper = Rgb(0x232327), Accent = Rgb(0xFFB48A), OnAccent = Rgb(0x2B1A12),
            AccentOver = Rgb(0xFFC7A6), Chosen = Rgb(0x3A2C27), ChosenInk = Rgb(0xFFC9A8), Edge = Rgb(0x4A4A50), Over = Rgb(0x2E2E33), Line = Rgb(0x34343A), Thumb = Rgb(0x5C5C64), Warn = Rgb(0xF2C14E), Bad = Rgb(0xF08378)
        };
        static Palette now = Light;

        public static bool Dark => now == Night;
        public static Color Ink => now.Ink;
        public static Color Sub => now.Sub;
        public static Color Back => now.Back;
        public static Color Paper => now.Paper;
        public static Color Accent => now.Accent;
        public static Color OnAccent => now.OnAccent;
        public static Color AccentOver => now.AccentOver;
        public static Color Chosen => now.Chosen;
        public static Color ChosenInk => now.ChosenInk;
        /// 버튼의 테두리
        public static Color Edge => now.Edge;
        public static Color Over => now.Over;
        public static Color Line => now.Line;
        public static Color Thumb => now.Thumb;
        public static Color Warn => now.Warn;
        public static Color Bad => now.Bad;

        public static readonly string[] Themes = { "auto", "light", "dark" };
        public static string ThemeLabel(string t) => t == "light" ? L("밝게") : t == "dark" ? L("어둡게") : L("기기 설정 따르기");

        static bool WindowsIsDark()
        {
            using (var k = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"))
                return k?.GetValue("AppsUseLightTheme") as int? == 0;
        }

        /// theme: auto(기기 설정 따르기), light, dark. 열려 있는 창도 모두 바꾼다.
        public static void UseTheme(string theme)
        {
            var before = now;
            now = theme == "dark" || (theme != "light" && WindowsIsDark()) ? Night : Light;
            if (now == before) return;
            foreach (Form f in Application.OpenForms) Repaint(f, before);
        }

        /// 숨어 있는 창은 OpenForms에 없을 수 있어 따로 부른다.
        public static void Repaint(Form f) => Repaint(f, now == Night ? Light : Night);

        static void Repaint(Form f, Palette before)
        {
            Recolor(f, before);
            TitleBar(f);
            f.Invalidate(true);
        }

        static void Recolor(Control c, Palette before)
        {
            if (c is QrBox) return; // 어두운 화면에서도 흰 바탕이어야 카메라가 읽는다.
            c.BackColor = Swap(c.BackColor, before, true, c);
            c.ForeColor = Swap(c.ForeColor, before, false, c);
            foreach (Control child in c.Controls) Recolor(child, before);
        }

        static Color Swap(Color color, Palette old, bool back, Control c)
        {
            int v = color.ToArgb();
            // 부모의 색을 물려받은 부품은 부모가 먼저 바뀌어서 여기에 걸리지 않는다.
            if (back) return v == old.Back.ToArgb() ? now.Back : v == old.Paper.ToArgb() ? now.Paper : color;
            return v == old.Ink.ToArgb() ? now.Ink : v == old.Sub.ToArgb() ? now.Sub : v == old.Accent.ToArgb() ? now.Accent : v == old.Warn.ToArgb() ? now.Warn : color;
        }

        [DllImport("dwmapi.dll")]
        static extern int DwmSetWindowAttribute(IntPtr window, int attribute, ref int value, int size);

        /// 창 제목 줄도 같은 색으로 한다. 이 기능이 없는 예전 윈도우에서는 그대로 둔다.
        public static void TitleBar(Form f)
        {
            if (!f.IsHandleCreated) return;
            int on = Dark ? 1 : 0;
            try { if (DwmSetWindowAttribute(f.Handle, 20, ref on, 4) != 0) DwmSetWindowAttribute(f.Handle, 19, ref on, 4); }
            catch (DllNotFoundException) { }
            catch (EntryPointNotFoundException) { }
        }

        /// 오른쪽 클릭 메뉴와 고르기 메뉴의 색
        public static ContextMenuStrip Dress(ContextMenuStrip m)
        {
            void Paint()
            {
                m.Renderer = new ToolStripProfessionalRenderer(new MenuColors()) { RoundedEdges = false };
                m.BackColor = Paper;
                foreach (ToolStripItem i in m.Items) { i.ForeColor = Ink; i.BackColor = Paper; }
            }
            m.Font = Font(9.75f);
            m.Opening += (a, b) => Paint();
            Paint();
            return m;
        }

        class MenuColors : ProfessionalColorTable
        {
            public override Color ToolStripDropDownBackground => Paper;
            public override Color MenuBorder => Line;
            public override Color MenuItemBorder => Line;
            public override Color MenuItemSelected => Over;
            public override Color MenuItemSelectedGradientBegin => Over;
            public override Color MenuItemSelectedGradientEnd => Over;
            public override Color ImageMarginGradientBegin => Paper;
            public override Color ImageMarginGradientMiddle => Paper;
            public override Color ImageMarginGradientEnd => Paper;
            public override Color CheckBackground => Accent;
            public override Color CheckSelectedBackground => Accent;
            public override Color ButtonSelectedBorder => Line;
            public override Color SeparatorDark => Line;
            public override Color SeparatorLight => Paper;
        }
    }
}
