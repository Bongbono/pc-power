using System;
using System.Collections.Generic;
using System.Drawing;
using System.Linq;
using System.Text;
using System.Windows.Forms;
using static PcPower.Words;

namespace PcPower
{
    /// 앱과 같은 모양의 작은 창
    class Dialog : Form
    {
        protected Dialog(Font font, Icon icon, int width, int height)
        {
            Text = AppName; Font = font; Icon = icon; BackColor = Ui.Back; ForeColor = Ui.Ink; ClientSize = new Size(width, height);
            FormBorderStyle = FormBorderStyle.FixedDialog; MaximizeBox = false; MinimizeBox = false; StartPosition = FormStartPosition.CenterScreen;
            AutoScaleMode = AutoScaleMode.None;
        }

        protected override void OnHandleCreated(EventArgs e) { base.OnHandleCreated(e); Ui.TitleBar(this); }

        /// 닫기 버튼이 없는 창은 X나 Esc로 닫는다.
        protected override bool ProcessDialogKey(Keys key)
        {
            if (key != Keys.Escape || CancelButton != null || !ControlBox) return base.ProcessDialogKey(key);
            Close();
            return true;
        }

        /// 부품을 다 넣은 뒤 화면 배율에 맞춘다.
        protected void Fit() => Ui.Fit(this, ClientSize.Width, ClientSize.Height);

        protected T Put<T>(T c, int x, int y, int w, int h) where T : Control { c.SetBounds(x, y, w, h); Controls.Add(c); return c; }
        protected Label Say(string text, int x, int y, int w, int h, bool quiet = true) => Put(new Label { Text = text, ForeColor = quiet ? Ui.Sub : Ui.Ink }, x, y, w, h);
        protected Label Head(string text, int x, int y, int w, int h) =>
            Put(new Label { Text = text, Font = Ui.Font(14f, true), AutoEllipsis = true }, x, y, w, h);
        /// 가운데에 맞춘 제목과 그 아래의 설명. 다음 부품을 놓을 높이를 돌려준다.
        protected int Intro(string head, string about, int lines = 1)
        {
            int w = ClientSize.Width - 48;
            Head(head, 24, 22, w, 32).TextAlign = ContentAlignment.MiddleCenter;
            if (about != "") Middle(about, 60, lines * 20 + 2);
            return about == "" ? 72 : 60 + lines * 20 + 18;
        }
        protected Label Middle(string text, int y, int h, bool quiet = true) { var l = Say(text, 24, y, ClientSize.Width - 48, h, quiet); l.TextAlign = ContentAlignment.TopCenter; return l; }
        protected MenuList Rows(int y) { var m = new MenuList(Font, ClientSize.Width - 48) { Left = 24, Top = y }; Controls.Add(m); return m; }
        /// 폭 전체를 쓰는 버튼. 화면마다 강조 버튼은 하나이고 나머지는 연하다.
        protected RoundButton Wide(string text, Action click, int y, bool primary = false) { var b = Button(text, primary, click, 24, y, ClientSize.Width - 48, 42); b.Quiet = !primary; return b; }
        protected TextBox Box(string text, int x, int y, int w) => Put(new TextBox { Text = text, MaxLength = 40, BackColor = Ui.Paper, ForeColor = Ui.Ink, BorderStyle = BorderStyle.FixedSingle }, x, y, w, 26);
        protected RoundButton Button(string text, bool primary, Action click, int x, int y, int w, int h)
        {
            var b = new RoundButton { Text = text, Primary = primary, Font = Font };
            b.Click += (s, e) => click?.Invoke();
            return Put(b, x, y, w, h);
        }
    }

    /// 화면 모드를 따르는 알림 창과 확인 창
    class Ask : Dialog
    {
        bool yes;

        Ask(string text, string yesText, string noText) : base(Ui.Font(9.75f), Ui.Icon, 420, 100)
        {
            int height = Math.Max(24, (int)Math.Ceiling(Ui.HeightOf(text, Font, (int)(372 * Ui.K)) / Ui.K) + 4);
            Say(text, 24, 24, 372, height, false);
            ClientSize = new Size(420, height + 110);
            if (noText != null)
            {
                Button(yesText, true, () => { yes = true; Close(); }, 104, height + 46, 142, 42);
                CancelButton = Button(noText, false, Close, 254, height + 46, 142, 42);
            }
            else CancelButton = Button(yesText, true, Close, 254, height + 46, 142, 42);
            Fit();
        }

        static bool Show(Form owner, string text, string yesText, string noText)
        {
            using (var a = new Ask(text, yesText, noText))
            {
                bool over = owner != null && owner.Visible;
                a.StartPosition = over ? FormStartPosition.CenterParent : FormStartPosition.CenterScreen;
                if (over) a.ShowDialog(owner); else a.ShowDialog();
                return a.yes;
            }
        }

        public static void Tell(Form owner, string text) => Show(owner, text, L("확인"), null);
        public static bool Confirm(Form owner, string text, string yesText, string noText = null) => Show(owner, text, yesText, noText ?? L("취소"));
    }

    /// 폰이 연결을 요청했을 때 묻는 창. 애칭도 여기서 정한다.
    class PairDialog : Dialog
    {
        public bool Allowed;
        public readonly TextBox Nick, Place;

        public PairDialog(Font font, Icon icon, Server.PairRequest r, PairedPhone[] replace, string place) : base(font, icon, 380, r.Role == "home" ? 376 : 314)
        {
            TopMost = true;
            bool home = r.Role == "home";
            Head(home ? L("집에 두는 폰으로 연결할까요?") : L("들고 다니는 폰으로 연결할까요?"), 24, 20, 332, 32);
            Say(replace.Length > 0 ? L("예전 폰({0})의 연결은 끊겨요.", string.Join(", ", replace.Select(p => p.Name))) : L("이 폰으로 PC를 켜고 끌 수 있게 돼요."), 24, 56, 332, 40);
            Middle(L("폰에도 이 숫자가 보이면 허용하세요"), 96, 22, false);
            var number = Put(new Label { Text = r.Number, Font = Ui.Font(24f, true), ForeColor = Ui.Accent, TextAlign = ContentAlignment.MiddleCenter }, 24, 118, 332, 44);
            number.AccessibleName = string.Join(" ", r.Number.ToCharArray());
            Say(L("폰 이름"), 24, 172, 332, 20);
            Nick = Box(r.Name, 24, 194, 332);
            if (home)
            {
                Say(L("장소 이름"), 24, 234, 332, 20);
                Place = Box(place, 24, 256, 332);
            }
            int y = ClientSize.Height - 68;
            Button(L("허용"), true, () => { Allowed = true; Close(); }, 24, y, 160, 44);
            // 작업 중에 뜬 창을 엔터나 스페이스로 실수로 허용하지 않게, 처음에는 거절에 맞춰 둔다.
            ActiveControl = Button(L("거절"), false, Close, 196, y, 160, 44);
            Fit();
            var t = new Timer { Interval = 115000 };
            t.Tick += (a, b) => Close();
            FormClosed += (a, b) => t.Dispose();
            t.Start();
        }
    }

    /// 카메라 없이 앱을 설치하는 두 가지 방법
    class InstallDialog : Dialog
    {
        public InstallDialog(Font font, Icon icon) : base(font, icon, 420, 372)
        {
            int y = Intro(L("카메라 없이 설치하기"), L("설치한 뒤 앱을 열면 이 PC를 자동으로 찾아요."));
            Middle(L("방법 1. 폰의 인터넷 주소창에 입력하세요"), y, 22, false);
            Middle(L("PC와 같은 와이파이에 연결돼 있어야 해요."), y + 22, 22);
            var address = Server.Addresses().FirstOrDefault();
            Put(new TextBox { Text = address == null ? L("인터넷에 연결해 주세요") : address + ":" + Server.Port, ReadOnly = true, TextAlign = HorizontalAlignment.Center, BackColor = Ui.Paper, ForeColor = Ui.Ink, BorderStyle = BorderStyle.FixedSingle, Font = Ui.Font(17f, true) }, 24, y + 50, 372, 40);
            Middle(L("방법 2. 파일을 저장해 폰으로 보내세요"), y + 118, 22, false);
            Middle(L("카카오톡이나 USB로 보내면 돼요."), y + 140, 22);
            ActiveControl = Wide(L("설치 파일 저장"), Save, y + 172, true);
            Fit();
        }

        void Save()
        {
            using (var d = new SaveFileDialog { FileName = "WakeRidge-v" + Program.Version + ".apk", Filter = L("안드로이드 앱 (*.apk)|*.apk"), InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory) })
            {
                if (d.ShowDialog(this) != DialogResult.OK) return;
                try { System.IO.File.WriteAllBytes(d.FileName, Program.Resource("app.apk")); }
                catch (Exception e) when (e is System.IO.IOException || e is UnauthorizedAccessException) { Ask.Tell(this, L("저장하지 못했어요.") + "\n" + e.Message); return; }
                Ask.Tell(this, L("저장했어요. 이 파일을 폰으로 보내서 열어 주세요."));
            }
        }
    }

    /// 언어, 화면 모드, 자동 실행처럼 가끔 바꾸는 것들
    class SettingsDialog : Dialog
    {
        /// 창을 닫은 뒤 프로그램을 다시 켜야 하면 참
        public bool LanguageChanged;
        /// 프로그램 삭제를 눌렀으면 참
        public bool RemoveAsked;
        /// 정상 작동 테스트를 눌렀으면 참
        public bool TestAsked;
        /// 업데이트를 눌렀으면 참
        public bool UpdateAsked;
        /// 애칭 바꾸기와 처음 안내 다시 보기를 눌렀으면 참
        public bool NamesAsked, GuideAsked;
        /// PC 더 연결하기를 눌렀으면 참
        public bool MoreAsked;
        public event Action ThemePicked;

        public SettingsDialog(Font font, Icon icon, Config config) : base(font, icon, 500, (Updater.Enabled ? 700 : 618) - (Tested(config) == "" ? 28 : 0))
        {
            var tested = Tested(config);
            int up = ClientSize.Height - (tested == "" ? 222 : 250); // 아래쪽 버튼들이 시작하는 높이
            Head(L("설정"), 24, 18, 260, 32);
            Say("v" + Program.Version + (Setup.IsPortable ? " · " + L("포터블") : ""), 296, 24, 180, 24).TextAlign = ContentAlignment.TopRight;
            var language = config.Language;
            Choices(L("언어"), 62, Words.Languages, Words.LanguageLabel, language, l => { config.Language = l; config.Save(); LanguageChanged = l != language; });
            Choices(L("화면 모드"), 146, Ui.Themes, Ui.ThemeLabel, config.Theme, t => { config.Theme = t; config.Save(); ThemePicked?.Invoke(); });

            var auto = new Switch { Text = L("윈도우 시작 시 자동 실행"), Checked = Setup.AutoStart };
            var hide = new Switch { Text = L("시작할 때 창 숨기기"), Checked = config.StartHidden };
            var force = new Switch { Text = L("저장하지 않은 작업이 있어도 강제로 끄기"), Checked = config.ForceClose };
            auto.CheckedChanged += (a, b) => Setup.AutoStart = auto.Checked;
            hide.CheckedChanged += (a, b) => { config.StartHidden = hide.Checked; config.Save(); };
            force.CheckedChanged += (a, b) => { config.ForceClose = force.Checked; config.Save(); };
            Put(auto, 24, 236, 452, 26);
            Put(hide, 24, 266, 452, 26);
            Put(force, 24, 296, 452, 26);
            var others = new Switch { Text = L("다른 PC에서 이 PC를 켜고 끄기"), Checked = !config.Alone };
            others.CheckedChanged += (a, b) => { config.Alone = !others.Checked; config.Save(); };
            Put(others, 24, 326, 452, 26);
            Button(L("바뀐 점"), false, () => { using (var d = new ChangesDialog(font, icon)) d.ShowDialog(this); }, 24, ClientSize.Height - 114, 144, 42);
            Button(L("이름 바꾸기"), false, () => { NamesAsked = true; Close(); }, 24, up, 221, 42);
            Button(L("처음 안내 다시 보기"), false, () => { GuideAsked = true; Close(); }, 255, up, 221, 42);
            Button(L("정상 작동 테스트"), false, () => { TestAsked = true; Close(); }, 24, up + 52, 221, 42);
            Button(L("PC 더 연결하기"), false, () => { MoreAsked = true; Close(); }, 255, up + 52, 221, 42);
            if (tested != "") Say(tested, 24, up + 98, 452, 24);
            Button(L("오픈소스 정보"), false, () => { using (var d = new NoticesDialog(font, icon)) d.ShowDialog(this); }, 332, ClientSize.Height - 114, 144, 42);
            Button(L("문의하기"), false, () => { using (var d = new ContactDialog(font, icon)) d.ShowDialog(this); }, 24, ClientSize.Height - 62, 221, 42);
            Button(L("개인정보 처리방침"), false, () => { using (var d = new PrivacyDialog(font, icon, false)) d.ShowDialog(this); }, 178, ClientSize.Height - 114, 144, 42);
            Button(L("프로그램 삭제"), false, () => { RemoveAsked = true; Close(); }, 255, ClientSize.Height - 62, 221, 42);
            if (Updater.Enabled)
            {
                var update = new Switch { Text = L("자동 업데이트"), Checked = config.AutoUpdate };
                update.CheckedChanged += (a, b) => { config.AutoUpdate = update.Checked; config.Save(); };
                Put(update, 24, 360, 176, 26);
                // 얼마마다 새 버전을 확인할지
                var every = new RoundButton[Updater.Periods.Length];
                for (int i = 0; i < every.Length; i++)
                {
                    int days = Updater.Periods[i], me = i;
                    every[i] = Button(Updater.PeriodLabel(days), false, () => { config.UpdateDays = days; config.Save(); foreach (var b in every) b.Chosen = b == every[me]; }, 206 + i * 92, 358, 86, 30);
                    every[i].Chosen = days == config.UpdateDays;
                }
                var note = Say(Updater.Status(), 24, 402, 300, 42);
                var check = Button("", false, () =>
                {
                    if (Updater.Ready != null) { UpdateAsked = true; Close(); }
                    else System.Threading.ThreadPool.QueueUserWorkItem(_ => Updater.Check(true));
                }, 334, 396, 142, 38);
                // 새 버전을 받아 두었으면 같은 버튼이 업데이트로 바뀐다.
                void Draw()
                {
                    bool ready = Updater.Ready != null;
                    note.Text = Updater.Status();
                    check.Text = ready ? L("업데이트") : L("지금 확인");
                    check.Primary = ready;
                }
                Draw();
                void Changed() { if (IsHandleCreated && !IsDisposed) BeginInvoke((Action)Draw); }
                Updater.Changed += Changed;
                FormClosed += (a, b) => Updater.Changed -= Changed;
            }
            Fit();
        }

        /// 정상 작동 테스트의 마지막 결과. 아직 하지 않았으면 빈 글자
        static string Tested(Config c) => c.WakeFailed ? L("지난 테스트에서 켜지지 않았어요.") : c.WakeOk != null ? L("{0}에 폰으로 켜기에 성공했어요.", c.WakeOk) : "";

        void Choices(string title, int y, string[] all, Func<string, string> label, string now, Action<string> pick)
        {
            Say(title, 24, y, 452, 22, false);
            var row = new RoundButton[all.Length];
            for (int i = 0; i < all.Length; i++)
            {
                int me = i;
                row[i] = Button(label(all[i]), false, () => { foreach (var b in row) b.Chosen = b == row[me]; pick(all[me]); }, 24 + i * 154, y + 26, 144, 38);
                row[i].Chosen = all[i] == now;
            }
        }
    }

    class ContactDialog : Dialog
    {
        const string Mail = "bongbono.dev@gmail.com", Issues = "https://github.com/Bongbono/wakeridge/issues";

        public ContactDialog(Font font, Icon icon) : base(font, icon, 420, 330)
        {
            StartPosition = FormStartPosition.CenterParent;
            int y = Intro(L("문의하기"), L("안 되는 점이나 바라는 점을 알려 주세요."));
            Wide(L("메일 보내기"), Write, y, true);
            // 메일 앱이 없는 PC에서는 주소를 복사해 쓴다.
            var address = Say(Mail, 24, y + 52, 262, 30); address.TextAlign = ContentAlignment.MiddleRight;
            RoundButton copy = null;
            copy = Button(L("복사"), false, () => { if (Ai.Copy(Mail)) copy.Text = L("복사했어요"); }, 296, y + 52, 100, 30);
            Wide(L("GitHub에 글 남기기"), () => Open(Issues), y + 104);
            Middle(L("누구나 볼 수 있어요. GitHub 계정이 필요해요."), y + 154, 22);
            Middle(L("보안 문제는 메일로 알려 주세요."), y + 198, 22);
            Fit();
        }

        /// 프로그램과 윈도우의 버전만 미리 적어 둔다. 보내는 것은 사용자가 메일 앱에서 한다.
        void Write()
        {
            var v = Environment.OSVersion.Version;
            var body = "\r\n\r\n\r\n" + AppName + " v" + Program.Version + ", Windows " + (v.Build >= 22000 ? "11" : v.Major.ToString()) + " (" + v.Build + ")";
            if (!Open("mailto:" + Mail + "?subject=" + Uri.EscapeDataString(L("WakeRidge 문의")) + "&body=" + Uri.EscapeDataString(body))) Ask.Tell(this, L("메일 앱을 열지 못했어요. 주소를 복사해서 보내 주세요."));
        }

        static bool Open(string what)
        {
            try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(what) { UseShellExecute = true }); return true; }
            catch (Exception e) when (e is System.ComponentModel.Win32Exception || e is System.IO.FileNotFoundException) { Util.Log("열지 못함: " + e.Message); return false; }
        }
    }

    /// 업데이트를 바꿔 넣는 몇 초 동안 보이는 창
    class ApplyingDialog : Dialog
    {
        public ApplyingDialog(Font font, Icon icon) : base(font, icon, 400, 124)
        {
            ControlBox = false;
            Head(L("업데이트하고 있어요"), 24, 24, 352, 32);
            Say(L("몇 초 뒤 새 버전으로 다시 열려요."), 24, 64, 352, 24);
            Fit();
        }
    }

    /// 내용이 길어 가운데를 넘겨 보는 창
    class ScrollDialog : Dialog
    {
        protected readonly Scroller View = new Scroller();
        protected ScrollDialog(Font font, Icon icon, int width, int height) : base(font, icon, width, height) { }

        protected override bool ProcessCmdKey(ref Message m, Keys key)
        {
            int step = key == Keys.Down ? 40 : key == Keys.Up ? -40 : key == Keys.PageDown ? 270 : key == Keys.PageUp ? -270 : 0;
            if (step == 0) return base.ProcessCmdKey(ref m, key);
            View.Turn((int)(step * Ui.K));
            return true;
        }

        protected override void OnMouseWheel(MouseEventArgs e) { View.Turn((int)(-e.Delta / 120f * 60 * Ui.K)); base.OnMouseWheel(e); }
    }

    /// 긴 글을 보여 주는 창
    class TextDialog : ScrollDialog
    {
        protected readonly RoundButton Done;

        public TextDialog(Font font, Icon icon, string title, string text) : base(font, icon, 500, 440)
        {
            Head(title, 24, 18, 452, 32);
            View.BackColor = Ui.Paper; View.Font = font; View.Words = text;
            Put(View, 24, 60, 452, 300);
            ActiveControl = Done = Button(L("확인"), true, Close, 334, 378, 142, 42);
            Fit();
        }
    }

    /// 개인정보 처리방침. asking이면 읽고 동의를 받는다.
    class PrivacyDialog : TextDialog
    {
        public bool Agreed;

        public PrivacyDialog(Font font, Icon icon, bool asking) : base(font, icon, asking ? L("개인정보 처리방침에 동의해 주세요") : L("개인정보 처리방침"), (asking ? Guide.Duty + "\n\n" : "") + Read())
        {
            if (!asking) return;
            Done.Text = L("동의");
            Done.Click += (s, e) => Agreed = true;
        }

        /// 문서의 제목 표시를 빼고 읽기 좋은 글로 바꾼다.
        static string Read() => string.Join("\n", Encoding.UTF8.GetString(Program.Resource("privacy." + Words.Now + ".md")).Replace("\r", "").Trim().Split('\n').Skip(2)
            .Select(l => l.StartsWith("## ") ? l.Substring(3) : l.StartsWith("- ") ? "• " + l.Substring(2) : l));
    }

    /// 이번 버전에서 바뀐 점. 글은 빈 줄로 나뉘고, 나뉜 곳의 첫 줄이 작은 제목이다.
    class ChangesDialog : Dialog
    {
        public ChangesDialog(Font font, Icon icon) : base(font, icon, 420, 100)
        {
            BackColor = Ui.Paper;
            StartPosition = FormStartPosition.CenterParent;
            var text = Encoding.UTF8.GetString(Program.Resource("changes." + Words.Now + ".txt")).Replace("\r", "").Trim();
            int next = text.IndexOf("\n\nv", StringComparison.Ordinal);
            var parts = (next > 0 ? text.Substring(0, next) : text).Split(new[] { "\n\n" }, StringSplitOptions.None);
            Say(L("바뀐 점"), 24, 20, 372, 22);
            Put(new Label { Text = parts[0], Font = Ui.Font(20f, true) }, 24, 42, 372, 40);
            int y = 100;
            for (int i = 1; i < parts.Length; i++)
            {
                if (i > 1) { Put(new Panel { BackColor = Ui.Line }, 24, y + 8, 372, 1); y += 27; }
                var lines = parts[i].Split('\n');
                Put(new Label { Text = lines[0], Font = Ui.Font(9.75f, true), ForeColor = Ui.Accent }, 24, y, 372, 22);
                y += 30;
                foreach (var line in lines.Skip(1))
                {
                    int h = (int)Math.Ceiling(Ui.HeightOf(line, font, (int)(372 * Ui.K)) / Ui.K) + 2;
                    Say(line, 24, y, 372, h, false);
                    y += h + 8;
                }
            }
            ClientSize = new Size(420, y + 78);
            ActiveControl = Wide(L("확인"), Close, y + 12, true);
            Fit();
        }
    }

    /// 이 프로그램과 앱에 들어 있는 다른 사람의 프로그램과 글꼴. 누르면 저작권 글을 보여 준다.
    class NoticesDialog : ScrollDialog
    {
        public NoticesDialog(Font font, Icon icon) : base(font, icon, 500, 500)
        {
            Head(L("오픈소스 정보"), 24, 18, 452, 32);
            Say(L("이 프로그램과 폰 앱이 함께 쓰는 프로그램과 글꼴이에요. 누르면 저작권 글이 나와요."), 24, 52, 452, 40);
            var list = new MenuList(font, 440);
            foreach (var part in Encoding.UTF8.GetString(Program.Resource("licenses.txt")).Replace("\r", "").Split(new[] { "\n=====" }, StringSplitOptions.RemoveEmptyEntries))
            {
                var text = part.TrimStart('=');
                int end = text.IndexOf('\n');
                var head = text.Substring(0, end).Trim().Split(new[] { " | " }, StringSplitOptions.None);
                list.Add(head[0], () => { using (var d = new TextDialog(font, icon, head[0], text.Substring(end).Trim())) d.ShowDialog(this); }, head[1]);
            }
            View.Body.Controls.Add(list);
            View.Body.SetBounds(0, 0, 440, list.Height);
            Put(View, 24, 100, 452, 376);
            Fit();
        }
    }

    /// PC, 장소, 연결된 폰의 애칭을 한 번에 바꾸는 창
    class NamesDialog : Dialog
    {
        public NamesDialog(Font font, Icon icon, Config config) : base(font, icon, 420, 100)
        {
            Head(L("이름 바꾸기"), 24, 18, 372, 32);
            Say(L("바꾼 이름은 연결된 폰에도 보여요."), 24, 52, 372, 22);
            // 폰이 많으면 가운데만 넘겨 본다.
            var list = new Scroller();
            var save = new List<Action>();
            int y = 0;
            void Row(string label, string value, Action<string> rename)
            {
                var l = new Label { Text = label, ForeColor = Ui.Sub, AutoEllipsis = true };
                l.SetBounds(0, y, 350, 20);
                var box = new TextBox { Text = value, MaxLength = 40, BackColor = Ui.Paper, ForeColor = Ui.Ink, BorderStyle = BorderStyle.FixedSingle };
                box.SetBounds(0, y + 22, 350, 26);
                box.Enter += (a, b) => list.Reveal(box);
                list.Body.Controls.Add(l); list.Body.Controls.Add(box);
                save.Add(() => { if (box.Text.Trim() != value) rename(box.Text); });
                y += 60;
            }
            Row(L("이 PC"), config.Name, n => config.Rename("pc", null, n, Config.After(config.NameAt)));
            Row(L("장소"), config.Place, n => config.Rename("place", null, n, Config.After(config.PlaceAt)));
            foreach (var p in config.List().OrderBy(p => p.Role == "home" ? 0 : 1))
                Row(p.Role == "home" ? L("집에 두는 폰") : L("들고 다니는 폰"), p.Name, n => config.Rename("phone", p, n, Config.After(p.NameAt)));
            int height = Math.Min(y, 360);
            Put(list, 24, 86, 372, height);
            list.Body.SetBounds(0, 0, 354, y);
            Button(L("저장"), true, () => { foreach (var one in save) one(); Close(); }, 24, 98 + height, 180, 44);
            Button(L("취소"), false, Close, 216, 98 + height, 180, 44);
            ClientSize = new Size(420, 162 + height);
            Fit();
        }
    }

    /// 폰에서 끄라고 했을 때, PC 앞에 있는 사람이 취소할 수 있게 10초를 준다.
    class Countdown : Dialog
    {
        int left = 10;
        bool cancel;
        /// 참이면 취소, 거짓이면 실행
        public event Action<bool> Done;

        public Countdown(Font font, Icon icon, string action, By who) : base(font, icon, 400, 178)
        {
            TopMost = true;
            string Title() => action == "shutdown" ? L("{0}초 뒤 PC를 꺼요", left) : action == "restart" ? L("{0}초 뒤 다시 시작해요", left) : L("{0}초 뒤 {1}에 들어가요", left, Power.Label(action));
            var title = Head(Title(), 24, 22, 352, 34);
            Say(L("{0}에서 요청했어요.", who.Name), 24, 62, 352, 24);
            // 작업 중에 엔터나 스페이스를 눌러도 꺼지지 않게 취소에 맞춰 둔다.
            ActiveControl = Button(L("취소"), true, () => { cancel = true; Close(); }, 24, 110, 170, 44);
            var t = new Timer { Interval = 1000 };
            Button(L("지금 하기"), false, Close, 206, 110, 170, 44);
            Fit();
            t.Tick += (a, b) => { left--; title.Text = Title(); if (left <= 0) Close(); };
            FormClosing += (a, b) => { if (closedByX || b.CloseReason != CloseReason.UserClosing) cancel = true; };
            FormClosed += (a, b) => { t.Dispose(); Done?.Invoke(cancel); };
            t.Start();
        }

        bool closedByX;
        protected override void WndProc(ref Message m)
        {
            const int SysCommand = 0x112, CloseCommand = 0xF060;
            if (m.Msg == SysCommand && ((int)(m.WParam.ToInt64() & 0xFFF0)) == CloseCommand) closedByX = true; // 창의 X와 Alt+F4는 취소로 본다.
            base.WndProc(ref m);
        }
    }

    /// 폰으로 켤 수 있게 준비하는 창
    class WakeDialog : Dialog
    {
        readonly Config config;
        const int Short = 246, Long = 632;
        readonly Label card = new Label(), windows = new Label(), fast = new Label(), test = new Label(), board = new Label(), guide = new Label();
        readonly RoundButton fix, fastOff, start, search, more, close, ask;
        readonly List<Control> details = new List<Control>();
        WakeState state;
        bool busy, open;
        /// 켜기 시험을 시작한다. 끄기 방식대로 PC를 끈다.
        public event Action TestAsked;

        /// 시험 버튼 하나를 크게 보여 주고, 랜카드나 메인보드 같은 자세한 점검은 문제가 있을 때만 펼친다.
        public WakeDialog(Font font, Icon icon, Config c) : base(font, icon, 620, Long)
        {
            config = c;
            Head(L("정상 작동 테스트"), 24, 18, 572, 32);
            Say(c.Mode == "shutdown" ? L("PC를 끈 다음, 폰의 켜기 버튼으로 정말 켜지는지 봐요.") : L("PC를 {0} 상태로 만든 다음, 폰의 켜기 버튼으로 정말 켜지는지 봐요.", Power.Label(c.Mode)), 24, 54, 572, 40);
            start = Button(L("테스트 시작"), true, Start, 24, 96, 572, 50);
            Put(test, 24, 152, 572, 24);
            int before = Controls.Count;
            Row(L("랜선"), card, 190);
            Row(L("폰으로 켜기 설정"), windows, 251);
            fix = Button(L("자동으로 맞추기"), false, Fix, 446, 255, 150, 40);
            Row(L("빠른 시작"), fast, 312);
            fastOff = Button(L("빠른 시작 끄기"), false, FastOff, 446, 316, 150, 40);
            Row(L("그래도 안 켜지면 PC 시작 설정(BIOS)"), board, 376);
            search = Button(L("웹에서 찾기"), false, () => System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(BiosGuide.SearchUrl(state.Maker, state.Board)) { UseShellExecute = true }), 446, 380, 150, 40);
            guide.ForeColor = Ui.Ink;
            Put(guide, 24, 438, 572, 130);
            for (int i = before; i < Controls.Count; i++) details.Add(Controls[i]);
            more = Button("", false, () => { open = !open; Arrange(); }, 24, 0, 200, 40);
            close = Button(L("닫기"), false, Close, 446, 0, 150, 40);
            ask = Button(L("AI에게 물어보기"), false, null, 234, 0, 202, 40);
            ask.Click += (a, b) => { if (Ai.Copy(Ai.WakeQuestion(state, config))) Ask.Tell(this, L("복사했어요. 쓰는 AI의 대화창에 붙여넣어 주세요.\n\nBIOS에 들어가면 이 화면을 볼 수 없으니 폰의 AI에게 물어보면 편해요. 폰의 WakeRidge 앱에서도 같은 글을 복사할 수 있어요.")); };
            Fit();
            Show(null);
        }

        void Arrange()
        {
            foreach (var c in details) c.Visible = open;
            if (open && state != null)
            {
                fix.Visible = state.Card != null && state.Supported && !state.Armed;
                fastOff.Visible = state.FastStartup;
                search.Visible = state.Board != "";
            }
            else fix.Visible = fastOff.Visible = search.Visible = false;
            more.Text = open ? L("자세한 점검 접기") : L("자세한 점검 보기");
            int height = open ? Long : Short;
            // 점검에서 문제가 나왔거나 테스트가 실패했을 때만 보인다.
            ask.Visible = state != null && (config.WakeFailed || state.Trouble);
            more.Top = close.Top = ask.Top = (int)Math.Round((height - 56) * Ui.K);
            ClientSize = new Size(ClientSize.Width, (int)Math.Round(height * Ui.K));
            var area = Screen.FromControl(this).WorkingArea;
            if (Bottom > area.Bottom) Top = Math.Max(area.Top, area.Bottom - Height);
        }

        void Row(string title, Label detail, int y)
        {
            Put(new Label { Text = title, Font = Ui.Font(9.75f, true) }, 24, y, 400, 21);
            Put(detail, 24, y + 21, 410, 40);
        }

        protected override void OnShown(EventArgs e) { base.OnShown(e); Check(); }

        void Work(Func<WakeState> job)
        {
            if (busy) return;
            busy = true;
            foreach (var b in new[] { fix, fastOff, start }) b.Enabled = false;
            System.Threading.ThreadPool.QueueUserWorkItem(_ =>
            {
                WakeState s = null;
                try { s = job(); } catch (Exception x) { Util.Log("켜기 준비를 확인하지 못함: " + x.Message); }
                try { BeginInvoke((Action)(() => { busy = false; foreach (var b in new[] { fix, fastOff, start }) b.Enabled = true; Show(s ?? new WakeState()); })); }
                catch (InvalidOperationException) { } // 그 사이에 창을 닫았다.
            });
        }

        void Check() => Work(WakeState.Read);

        public void Show(WakeState s)
        {
            state = s;
            void Set(Label l, string text, bool? good) { l.Text = text; l.ForeColor = good == null ? Ui.Sub : good.Value ? Ui.Accent : Ui.Warn; }
            if (s == null) { foreach (var l in new[] { card, windows, fast }) Set(l, L("확인하는 중"), null); board.Text = guide.Text = ""; ShowTest(); open |= config.WakeFailed; Arrange(); return; }
            Set(card, s.Card == null ? L("랜선이 없어요. 와이파이만으로는 대부분 켤 수 없으니 공유기와 랜선으로 연결해 주세요.") : s.Card + "\n" + (s.Connected ? L("연결되어 있어요.") : L("랜선이 꽂혀 있지 않아요.")), s.Card != null && s.Connected);
            Set(windows, s.Card == null ? L("랜선을 연결한 뒤 확인해요.") : s.Armed ? L("폰으로 켤 준비가 됐어요.") : s.Supported ? L("폰으로 켤 수 있게 바꿔야 해요. 바꾸는 동안 인터넷이 몇 초 끊겨요.") : L("폰으로 켜지는지 아직 알 수 없어요. 테스트해 보세요."), s.Card == null ? (bool?)null : s.Armed);
            Set(fast, s.FastStartup ? L("켜져 있으면 폰으로 못 켤 수 있어요. 끄면 PC가 조금 천천히 켜져요.") : L("문제가 없어요."), !s.FastStartup);
            Set(board, s.Board == "" ? L("PC 모델을 알 수 없어요.") : L("이 PC: {0}", s.Maker + " " + s.Board), null);
            guide.Text = BiosGuide.For(s.Maker) + "\n" + L("모델마다 메뉴 이름이 조금 다를 수 있어요.");
            ShowTest();
            open |= config.WakeFailed || !s.Connected || s.Supported && !s.Armed || s.FastStartup && config.Mode == "shutdown";
            Arrange();
        }

        void ShowTest()
        {
            bool ok = config.WakeOk != null;
            test.Text = config.WakeFailed ? L("지난 테스트에서는 켜지지 않았어요. 아래를 차례로 맞춘 뒤 다시 테스트해 주세요.") : ok ? L("{0}에 폰으로 켜기에 성공했어요.", config.WakeOk) : L("하던 작업을 먼저 저장하세요. 2분쯤 걸려요.");
            test.ForeColor = config.WakeFailed ? Ui.Warn : ok ? Ui.Accent : Ui.Sub;
        }

        void Fix() => Work(() =>
        {
            state.Fix();
            System.Threading.Thread.Sleep(4000); // 랜카드가 다시 켜질 때까지 기다린다.
            return WakeState.Read();
        });

        void FastOff()
        {
            if (Ask.Confirm(this, L("빠른 시작을 끌까요?\n\nPC가 조금 천천히 켜지지만, 폰으로는 더 잘 켜져요."), L("빠른 시작 끄기")))
                Work(() => { WakeState.FastStartupOff(); return WakeState.Read(); });
        }

        void Start()
        {
            if (config.List().Length == 0) { Ask.Tell(this, L("먼저 폰을 연결해 주세요.")); return; }
            TestAsked?.Invoke();
        }
    }
}
