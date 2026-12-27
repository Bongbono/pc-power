using System;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace PcPower
{
    /// 화면을 바꿀 때 앞의 모습에서 새 모습으로 짧게 이어 준다. 그동안은 누를 수 없어 두 번 눌러도 건너뛰지 않는다.
    class Fade : Control
    {
        const int Ms = 260;
        /// 창을 그림으로 저장하는 검사에서 끈다.
        public static bool Off = false;
        Bitmap from, to;
        readonly Stopwatch clock = new Stopwatch();
        readonly Timer timer = new Timer { Interval = 15 };

        Fade() { SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer, true); SetStyle(ControlStyles.Selectable, false); }

        /// change가 host의 모습을 바꾼다. 윈도우에서 애니메이션을 껐으면 바로 바꾼다.
        public static void Run(Control host, Action change)
        {
            foreach (var old in host.Controls.OfType<Fade>().ToArray()) old.Dispose();
            if (Off || !host.Visible || !host.IsHandleCreated || host.Width < 1 || host.Height < 1 || !Wanted()) { change(); return; }
            var f = new Fade { Bounds = host.ClientRectangle, from = Shot(host) };
            host.Controls.Add(f);
            f.BringToFront();
            f.Update();
            try { change(); } catch { f.Dispose(); throw; }
            if (f.IsDisposed) return;
            f.BringToFront();
            f.to = Shot(host);
            f.timer.Tick += (a, b) => { if (f.clock.ElapsedMilliseconds >= Ms) f.Dispose(); else f.Invalidate(); };
            f.clock.Start();
            f.timer.Start();
        }

        static Bitmap Shot(Control host)
        {
            var all = new Bitmap(host.ClientSize.Width, host.ClientSize.Height, PixelFormat.Format32bppPArgb);
            using (var g = Graphics.FromImage(all))
            {
                g.Clear(host.BackColor);
                foreach (var c in host.Controls.Cast<Control>().Reverse())
                    if (c.Visible && !(c is Fade) && c.Width > 0 && c.Height > 0)
                        using (var one = new Bitmap(c.Width, c.Height)) { c.DrawToBitmap(one, new Rectangle(Point.Empty, c.Size)); g.DrawImageUnscaled(one, c.Left, c.Top); }
            }
            return all;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            e.Graphics.DrawImageUnscaled(from, 0, 0);
            if (to == null) return;
            float t = Math.Min(1f, clock.ElapsedMilliseconds / (float)Ms);
            using (var look = new ImageAttributes())
            {
                look.SetColorMatrix(new ColorMatrix { Matrix33 = t * t * (3 - 2 * t) });
                e.Graphics.DrawImage(to, new Rectangle(0, 0, to.Width, to.Height), 0, 0, to.Width, to.Height, GraphicsUnit.Pixel, look);
            }
        }

        protected override void Dispose(bool all)
        {
            if (all) { timer.Dispose(); Parent?.Controls.Remove(this); }
            base.Dispose(all);
            if (all) { from?.Dispose(); to?.Dispose(); }
        }

        static bool Wanted()
        {
            try { return !SystemParametersInfo(0x1042, 0, out int on, 0) || on != 0; } // SPI_GETCLIENTAREAANIMATION
            catch (Exception e) when (e is DllNotFoundException || e is EntryPointNotFoundException) { return true; }
        }
        [DllImport("user32.dll")]
        static extern bool SystemParametersInfo(uint what, uint x, out int value, uint y);
    }
}
