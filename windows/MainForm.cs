using System;
using System.Drawing;
using System.Linq;
using System.Windows.Forms;
using static PcPower.Words;

namespace PcPower
{
    public class MainForm : Form
    {
        readonly Config config;
        readonly Server server;
        readonly NotifyIcon tray;
        readonly RoundButton[] modes = new RoundButton[3];
        static readonly string[] ModeNames = { "sleep", "hibernate", "shutdown" };
        readonly SkyHead status;
        readonly Scroller view;
        readonly Label pcsTitle, phonesTitle, aisTitle;
        readonly RowList pcs, phones, ais;
        /// 켜고 끌 수 있는 다른 PC들
        readonly PeerBook book;
        ConnectDialog connecting;
        /// 이 PC를 폰으로 켤 수 있는지 마지막으로 살펴본 결과. 창이 열려 있는 동안 1분마다 다시 본다.
        WakeState wake;
        long lookedAt;
        readonly Timer clock = new Timer { Interval = 5000 }, idle = new Timer { Interval = 5000 };
        bool startHidden, quitting;
        Countdown leaving;
        WakeDialog waking;
        /// 옛 앱이라는 안내가 떠 있으면 참
        bool oldTold;
        /// 처음 안내. 마치면 null
        Guide guide;

        public MainForm(Config c, Server s, bool hidden, bool updated = false)
        {
            config = c; server = s; startHidden = hidden; book = new PeerBook(c);
            Text = AppName + " v" + Program.Version;
            Font = Ui.Font(9.75f);
            AutoScaleMode = AutoScaleMode.None;
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Ui.Back; ForeColor = Ui.Ink;
            Icon = Ui.Icon;

            status = new SkyHead(Font, OpenSettings, Swap);
            Put(this, status, 0, 0, 760, 178);

            // 폰과 AI가 많으면 가운데만 넘겨 본다.
            view = new Scroller { BackColor = Ui.Back };
            Put(this, view, 28, 186, 718, 344);
            Put(view.Body, pcsTitle = new Label { Text = L("다른 PC"), ForeColor = Ui.Sub }, 4, 4, 400, 22);
            Put(view.Body, phonesTitle = new Label { Text = L("연결된 폰"), ForeColor = Ui.Sub }, 4, 0, 400, 22);
            Put(view.Body, aisTitle = new Label { Text = L("연결된 AI"), ForeColor = Ui.Sub }, 4, 0, 400, 22);
            Put(view.Body, phones = new RowList(Font), 0, 0, 704, 10);
            Put(view.Body, pcs = new RowList(Font), 0, 28, 704, 10);
            Put(view.Body, ais = new RowList(Font), 0, 0, 704, 10);
            view.Body.Width = 704;

            Put(this, new Label { Text = L("폰에서 '끄기'를 누르면"), ForeColor = Ui.Sub }, 32, 536, 500, 22);
            for (int i = 0; i < 3; i++)
            {
                var name = ModeNames[i];
                modes[i] = MakeButton(Power.Label(name), false, () => ChooseMode(name));
                Put(this, modes[i], 28 + i * 238, 560, 228, 44);
            }

            // 이미 폰을 연결해 쓰던 사람에게는 안내가 필요 없다.
            if (!config.Guided && config.GuideStep == 0 && config.List().Length > 0) { config.Guided = true; config.Save(); }
            if (!config.Guided) OpenGuide();

            Ui.Fit(this, 760, 628);

            var menu = new ContextMenuStrip();
            menu.Items.Add(L("열기"), null, (a, b) => Open());
            menu.Items.Add(L("프로그램 종료"), null, (a, b) => Quit());
            Ui.Dress(menu);
            tray = new NotifyIcon { Icon = Icon, Text = Text, ContextMenuStrip = menu, Visible = true };
            tray.MouseClick += (a, b) => { if (b.Button == MouseButtons.Left) Open(); };

            var handle = Handle; // 창을 숨긴 채 시작해도 다른 스레드의 요청을 받을 수 있게 미리 만든다.
            server.ShowRequested += () => BeginInvoke((Action)Open);
            server.QuitRequested += () => BeginInvoke((Action)Quit);
            server.WindowReady.Set();
            server.PairAsked += r => BeginInvoke((Action)(() => AskUser(r)));
            server.OldAppAsked += () => BeginInvoke((Action)(() => { if (oldTold) return; oldTold = true; Ask.Tell((Form)connecting ?? this, L("폰의 WakeRidge가 옛 버전이에요.\n폰 카메라로 QR을 찍어 새 앱을 받아 주세요.")); oldTold = false; }));
            server.Paired += p => BeginInvoke((Action)(() => { connecting?.Close(); Sync(); }));
            server.SettingsChanged += () => BeginInvoke((Action)Sync);
            server.ErrandAdded += book.DeliverNow;
            book.Changed += () => { try { BeginInvoke((Action)Sync); } catch (InvalidOperationException) { } };
            book.Start();
            server.ActionRequested += (action, who) => BeginInvoke((Action)(() => Later(action, who)));

            // 윈도우의 밝기 설정이 바뀌면 따라간다.
            Microsoft.Win32.SystemEvents.UserPreferenceChanged += Preference;
            clock.Tick += (a, b) => { LookAtWake(); book.Look(); Sync(); };
            Power.Suspended += Slept;
            Microsoft.Win32.SystemEvents.PowerModeChanged += PowerMode;
            Microsoft.Win32.SystemEvents.SessionEnding += Ending;
            // 끄기로 시험했으면 윈도우가 다시 시작한 뒤에 결과를 묻는다.
            if (config.WakeTest != null) After(5000, TestResult);
            Sync();
            // 처음 설치했으면 바뀐 점을 보여 줄 것이 없다.
            if (config.SeenVersion == null && config.List().Length == 0) { config.SeenVersion = Program.Version; config.Save(); }
            if (updated && hidden) tray.ShowBalloonTip(5000, AppName, L("v{0}으로 업데이트했어요. 누르면 바뀐 점을 볼 수 있어요.", Program.Version), ToolTipIcon.Info);
            tray.BalloonTipClicked += (a, b) => Open();
            idle.Tick += (a, b) => { UpdateQuietly(); if (!Visible && (wake == null || Doubt)) LookAtWake(); };
            // 창을 열지 않아도 폰에 이 PC의 정보와 랜선 상태를 알려 준다. 막 켜진 PC는 랜카드가 연결될 때까지 기다린다.
            if (hidden) { wokeAt = Server.NowMs(); LookAtWake(); }
            System.Net.NetworkInformation.NetworkChange.NetworkAddressChanged += Network;
            idle.Start();
            Updater.Changed += () => { if (Updater.Ready != null && IsHandleCreated && !IsDisposed) BeginInvoke((Action)(() => { ShowUpdate(); UpdateQuietly(); })); };
            Updater.Start(config);
        }

        // ---- 처음 안내 ----

        void OpenGuide()
        {
            guide = new Guide(Font, config)
            {
                Prepare = () => Program.Prepare(config, server),
                Asking = () => !server.Started && !config.AskedFor(Setup.Me),
                Apart = () => server.Apart,
                DoorOpen = () => !config.FirewallRefused,
                Repair = () => Program.AllowFirewall(config, true, true)
            };
            guide.TestAsked += TestWake;
            guide.NoPhone += AskNoPhone;
            guide.Trouble += () => Trouble(this, 330);
            guide.Changed += Sync;
            guide.Finished += () => Fade.Run(this, () =>
            {
                Controls.Remove(guide);
                guide.Dispose();
                guide = null;
                foreach (Control c in Controls) c.Enabled = true;
                Sync();
            });
            foreach (Control c in Controls) c.Enabled = false; // 가려진 버튼이 탭 키로 눌리지 않게 한다.
            Put(this, guide, 0, 0, 760, 628);
            guide.BringToFront();
        }

        // ---- 업데이트 ----

        void ShowUpdate()
        {
            if (!Visible) return; // 창을 열 때 다시 부른다.
            status.Update_ = Updater.Ready == null ? "" : L("v{0} 업데이트", Updater.Ready);
        }

        /// 아무 창도 열려 있지 않을 때 스스로 업데이트한다.
        void UpdateQuietly()
        {
            if (Updater.Ready != null && config.AutoUpdate && !Visible && leaving == null && config.WakeTest == null && !Application.OpenForms.Cast<Form>().Any(f => f.Visible)) Swap();
        }

        void Swap() { Program.Update = Updater.Ready; Program.Hidden = !Visible; Quit(); }

        /// 업데이트한 뒤 창을 처음 열 때 바뀐 점을 한 번 보여 준다.
        void TellChanges()
        {
            if (!Visible || guide != null) return;
            if (config.Lost) { config.Lost = false; Ask.Tell(this, L("저장된 폰 연결을 열지 못했어요.\n폰을 다시 연결해 주세요.")); }
            if (config.Bare && !config.BareTold)
            {
                config.BareTold = true; config.Save();
                Ask.Tell(this, L("윈도우가 폰 연결 정보를 잠가 주지 않았어요.\n쓰는 데는 문제가 없지만, 이 PC에 로그인할 수 있는 다른 사람이 연결 정보를 볼 수 있어요.\nPC를 다시 시작하면 다시 잠가 볼게요."));
            }
            // 처리방침이 생기기 전부터 쓰던 사람에게 묻는다. 동의하지 않고 닫으면 다음에 다시 묻는다.
            if (!config.Agreed)
                using (var d = new PrivacyDialog(Font, Icon, true)) { d.ShowDialog(this); if (d.Agreed) { config.Agreed = true; config.Save(); } }
            if (config.SeenVersion == Program.Version || !Visible) return;
            config.SeenVersion = Program.Version;
            config.Save();
            using (var d = new ChangesDialog(Font, Icon)) d.ShowDialog(this);
        }

        protected override void SetVisibleCore(bool value)
        {
            if (startHidden) { startHidden = false; value = false; TellTray(); }
            base.SetVisibleCore(value);
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (!quitting && e.CloseReason == CloseReason.UserClosing)
            {
                if (!server.Started) { Quit(); return; } // 아직 시작을 누르지 않았다.
                e.Cancel = true;
                Hide();
                TellTray();
                return;
            }
            tray.Visible = false;
            Power.Suspended -= Slept;
            Microsoft.Win32.SystemEvents.PowerModeChanged -= PowerMode;
            Microsoft.Win32.SystemEvents.SessionEnding -= Ending;
            System.Net.NetworkInformation.NetworkChange.NetworkAddressChanged -= Network;
            Microsoft.Win32.SystemEvents.UserPreferenceChanged -= Preference;
            base.OnFormClosing(e);
        }

        /// 창이 처음 트레이로 들어갈 때 한 번만 알린다.
        void TellTray()
        {
            if (config.TrayTold) return;
            config.TrayTold = true;
            config.Save();
            tray.ShowBalloonTip(3000, AppName, L("여기서 계속 작동 중이에요. 누르면 창이 다시 열려요."), ToolTipIcon.Info);
        }

        protected override void OnHandleCreated(EventArgs e) { base.OnHandleCreated(e); Ui.TitleBar(this); }

        void Preference(object sender, Microsoft.Win32.UserPreferenceChangedEventArgs e) { if (IsHandleCreated) BeginInvoke((Action)Paint); }

        void OpenSettings()
        {
            using (var d = new SettingsDialog(Font, Icon, config))
            {
                d.ThemePicked += Paint;
                d.ShowDialog(this);
                ShowUpdate();
                if (d.UpdateAsked && Updater.Ready != null) { Swap(); return; }
                if (d.TestAsked) { OpenWake(); return; }
                if (d.MoreAsked) { using (var m = new MoreDialog(Font, Icon) { StartPosition = FormStartPosition.CenterParent }) m.ShowDialog(this); return; }
                if (d.NamesAsked) { using (var n = new NamesDialog(Font, Icon, config)) n.ShowDialog(this); Sync(); return; }
                // 연결한 폰과 설정은 그대로 두고 안내만 처음부터 보여 준다.
                if (d.GuideAsked) { if (guide == null) { OpenGuide(); guide.Scale(new SizeF(Ui.K, Ui.K)); } guide.Restart(); return; }
                if (d.RemoveAsked) { System.Diagnostics.Process.Start(Setup.Me, "--uninstall"); return; }
                if (!d.LanguageChanged) return;
            }
            Program.Again = true;
            Quit();
        }

        /// 고른 화면 모드대로 모든 창을 칠한다.
        new void Paint()
        {
            Ui.UseTheme(config.Theme);
            Ui.Repaint(this); // 트레이에 숨어 있어도 바꿔 둔다.
        }

        /// 열려 있는 작은 창이 있으면 먼저 닫는다. 그대로 두면 본 창이 닫히지 않는다.
        void Quit()
        {
            quitting = true;
            var open = Application.OpenForms.Cast<Form>().Where(f => f != this && f.Visible).ToArray();
            foreach (var f in open) { if (f.Modal) f.DialogResult = DialogResult.Cancel; else f.Close(); }
            if (open.Length > 0) After(300, End); else End();
        }

        void End() { Close(); Application.Exit(); }
        /// 사용자가 창을 연다. 안내를 마치지 않고 닫았으면 인사부터 다시 보여 준다.
        void Open() { if (!Visible && guide != null && config.WakeTest == null) guide.Restart(); Reveal(); }
        void Reveal() { Show(); WindowState = FormWindowState.Normal; Activate(); Front.Bring(Handle); }

        static void After(int ms, Action run)
        {
            var t = new System.Windows.Forms.Timer { Interval = ms };
            t.Tick += (a, b) => { t.Dispose(); run(); };
            t.Start();
        }

        /// 폰에서 온 요청. PC 앞에 있는 사람이 취소할 수 있게 10초를 센 뒤 실행한다.
        void Later(string action, By who)
        {
            Util.Log((who.Name == "" ? who.Kind : who.Name) + "에서 요청: " + action);
            if (leaving != null || going) return; // 이미 세고 있다.
            server.Canceled(false); server.StayedAwake(false);
            leaving = new Countdown(Font, Icon, action, who);
            server.Leaving(10);
            leaving.Done += cancel =>
            {
                leaving = null;
                if (!cancel) { server.Diary.Add(action, who); TurnOff(action); return; }
                server.Leaving(-1);
                Util.Log("PC에서 취소: " + action);
                server.Canceled(true);
                server.Diary.Add(action, who, "canceled");
            };
            leaving.Show();
        }

        bool going;
        /// 폰이 꺼진 것을 바로 알 수 있게, 이제 꺼진다는 것을 폰이 듣고 나서 끈다. 폰이 물어보지 않으면 2.5초만 기다린다.
        void TurnOff(string action)
        {
            going = true;
            server.Leaving(0);
            var since = Server.NowMs();
            var t = new Timer { Interval = 100 };
            t.Tick += (a, b) =>
            {
                if (!server.Told && Server.NowMs() - since < 2500) return;
                t.Dispose();
                going = false;
                Power.Run(action, config.ForceClose);
            };
            t.Start();
        }

        /// QR이 안 열릴 때. 대부분 윈도우 방화벽이 폰을 막아서이다. 정말 허용됐을 때만 해결했다고 한다.
        void Unblock()
        {
            var blocks = Firewall.Blocks();
            bool go = blocks == false
                ? Ask.Confirm(this, L("윈도우는 폰을 막고 있지 않아요.") + "\n\n" + L("폰이 이 PC와 같은 와이파이에 연결돼 있는지 확인하고 QR을 다시 찍어 보세요."), L("다시 허용하기"), L("닫기"))
                : Ask.Confirm(this, (blocks == true ? L("윈도우가 폰의 연결을 막고 있어요.") : L("윈도우가 폰의 연결을 막고 있을 수 있어요.")) + "\n\n" + L("아래 버튼을 누르고, 윈도우가 물어보면 '예'를 누르세요."), L("연결 허용하기"));
            if (!go) return;
            Ask.Tell(this, Program.AllowFirewall(config) && Firewall.Blocks() != true
                ? L("해결했어요. 폰으로 QR을 다시 찍어 보세요.\n\n폰이 집 와이파이에 연결돼 있어야 해요.")
                : L("아직 해결하지 못했어요. 다시 누르고, 윈도우가 물어보면 '예'를 눌러 주세요."));
            Sync();
        }

        // ---- 정상 작동 테스트 ----

        void OpenWake()
        {
            if (waking != null) { waking.Activate(); return; }
            waking = new WakeDialog(Font, Icon, config);
            waking.FormClosed += (a, b) => { waking = null; lookedAt = 0; if (Visible) LookAtWake(); };
            waking.TestAsked += TestWake;
            waking.Show();
        }

        void TestWake()
        {
            var how = config.Mode == "shutdown" ? L("PC가 완전히 꺼져요.") : L("PC가 {0}에 들어가요.", Power.Label(config.Mode));
            // 처음 안내에는 같은 설명이 화면에 있다.
            var from = (Form)waking ?? this;
            if ((waking != null || guide == null) && !Ask.Confirm(from, how + " " + L("화면이 꺼지고 30초쯤 뒤에 폰에서 켜기를 눌러 주세요.\n\n1분이 지나도 안 켜지면 PC의 전원 단추로 켜세요. 다시 켜지면 결과와 해결 방법을 알려 드려요."), L("테스트 시작"))) return;
            config.WakeTest = config.Mode;
            config.WakeOk = null;
            config.Save();
            Power.Run(config.Mode, false); // 들어가지 못하면 Slept에서 알린다.
        }

        /// 절전에 들어갔다가 깨어났거나, 끝내 들어가지 못했다.
        void Slept(bool yes)
        {
            try
            {
                BeginInvoke((Action)(() =>
                {
                    awake = !yes;
                    if (yes) server.Diary.Resumes(); else server.Diary.Stayed();
                    server.Leaving(-1);
                    if (yes) Woke();
                    server.StayedAwake(!yes);
                    // 랜카드가 다시 연결될 시간을 준다.
                    if (yes) { if (config.WakeTest != null) After(5000, TestResult); Sync(); return; }
                    bool testing = config.WakeTest != null;
                    if (testing) { config.WakeTest = null; config.Save(); }
                    Sync();
                    if (Visible || testing) { Reveal(); FixSleep(); }
                    else tray.ShowBalloonTip(5000, L("PC가 절전에 들어가지 못했어요"), L("다른 프로그램이 막고 있어요. 여기를 눌러 해결하세요."), ToolTipIcon.Warning);
                }));
            }
            catch (InvalidOperationException) { } // 그 사이에 프로그램을 끝냈다.
        }

        /// 윈도우를 끄거나 다시 시작한다. 로그아웃은 적지 않는다.
        void Ending(object sender, Microsoft.Win32.SessionEndingEventArgs e) { if (e.Reason == Microsoft.Win32.SessionEndReasons.SystemShutdown) server.Diary.Leaves("shutdown"); }

        void PowerMode(object sender, Microsoft.Win32.PowerModeChangedEventArgs e) { if (e.Mode == Microsoft.Win32.PowerModes.Suspend) server.Diary.Leaves("sleep"); if (e.Mode == Microsoft.Win32.PowerModes.Resume) server.Diary.Resumes(); if (e.Mode == Microsoft.Win32.PowerModes.Resume && IsHandleCreated) try { BeginInvoke((Action)Woke); } catch (InvalidOperationException) { } }

        /// 깨어난 시각과, 랜선이 빠진 것으로 보이기 시작한 시각. 꽂혀 있으면 0
        long wokeAt, lostAt;
        void Woke() { wokeAt = Server.NowMs(); lookedAt = 0; Sync(); LookAtWake(); }
        /// 랜선을 꽂거나 뺐을 수 있다.
        void Network(object sender, EventArgs e) { if (IsHandleCreated) try { BeginInvoke((Action)(() => { if (Server.NowMs() - lookedAt > 3000) lookedAt = 0; LookAtWake(); })); } catch (InvalidOperationException) { } }
        /// 깨어난 직후에는 랜카드가 다시 연결되느라 랜선이 빠진 것처럼 보인다. 그렇게 보이는 것이 이어질 때만 알린다.
        /// 랜선이 없는 것 같지만 아직 폰에 알리지 않았다.
        bool Doubt => lostAt != 0 && !server.NoCable;
        bool Unsure => lostAt != 0 && (Server.NowMs() - lostAt < 20000 || Server.NowMs() - wokeAt < 40000);

        bool awake;
        /// 다른 프로그램이 막아서 절전에 들어가지 못했을 때
        void FixSleep()
        {
            if (!Ask.Confirm((Form)waking ?? this, L("PC가 절전에 들어가지 못했어요") + "\n\n" + L("켜져 있는 다른 프로그램이 절전을 막고 있어요. 아래 버튼을 누르고, 윈도우가 물어보면 '예'를 누르세요. 그 프로그램은 그대로 써도 돼요."), L("해결하기"), L("닫기"))) return;
            bool ok = Power.AwayModeOff();
            if (ok) { Power.KeepAwayOff = true; awake = false; Sync(); }
            Ask.Tell((Form)waking ?? this, ok ? L("설정을 바꿨어요. 폰에서 절전을 다시 눌러 확인해 주세요.") : L("설정을 바꾸지 못했어요. 다시 누르고, 윈도우가 물어보면 '예'를 눌러 주세요."));
        }

        void TestResult()
        {
            if (config.WakeTest == null) return;
            bool slept = config.WakeTest != "shutdown";
            config.WakeTest = null;
            config.Save();
            System.Threading.ThreadPool.QueueUserWorkItem(_ =>
            {
                bool sure = false;
                try { sure = slept && WakeState.WokenBy(WakeState.Read().Card); } catch (Exception x) { Util.Log("깨어난 이유를 읽지 못함: " + x.Message); }
                BeginInvoke((Action)(() =>
                {
                    Reveal();
                    if (sure || Ask.Confirm(this, L("방금 PC가 폰의 켜기 버튼으로 켜졌나요?\n\n전원 단추나 키보드로 켰으면 '아니요'를 눌러 주세요."), L("예"), L("아니요")))
                    {
                        config.WakeFailed = false;
                        config.WakeOk = DateTime.Now.ToString("yyyy-MM-dd");
                        config.Save();
                        if (guide != null) { Sync(); return; }
                        Ask.Tell(this, L("테스트에 성공했어요. 이제 폰으로 켤 수 있어요."));
                        return;
                    }
                    config.WakeFailed = true;
                    config.Save();
                    Sync();
                    waking?.Close();
                    OpenWake(); // 무엇을 맞추면 되는지 펼쳐서 보여 준다.
                }));
            });
        }

        void AskNoPhone()
        {
            if (!Ask.Confirm(this, L("지금은 집 안에서만 쓸까요?\n\n밖에서는 켤 수 없어요. 집에 둘 폰이 생기면 여기서 언제든 연결하세요."), L("집 안에서만 쓰기"))) return;
            config.NoHomePhone = true;
            config.Save();
            Sync();
        }

        void ChooseMode(string mode)
        {
            if (mode == "hibernate" && !Power.CanHibernate)
            {
                var ok = Ask.Confirm(this, L("이 PC는 최대 절전이 꺼져 있어요. 켤까요?"), L("켜기")) && Power.EnableHibernate();
                if (!ok) return;
            }
            config.Mode = mode;
            config.Save();
            Sync();
        }

        /// 화면을 저장된 설정에 맞춘다. 폰에서 바꾼 설정도 이렇게 반영된다.
        void Sync()
        {
            status.Names(config.Name, config.Place);
            for (int i = 0; i < 3; i++) modes[i].Chosen = config.Mode == ModeNames[i];
            var all = config.List();
            var address = Server.Addresses().FirstOrDefault();
            qrAddress = role => address == null ? null : "http://" + address + ":" + Server.Port + "/app?" + role;
            var atHome = all.Where(p => p.Role == "home").ToArray();
            var others = all.Where(p => p.Role != "home").ToArray();
            var problem = L(server.RelayProblem());
            ListPcs();
            ListPhones(atHome, others);
            ListAis();
            Arrange();
            connecting?.Renew();
            ShowStatus(atHome.Length > 0, others.Length > 0, problem);
            guide?.Set(all, problem, qrAddress);
            Invite();
        }

        Func<string, string> qrAddress = role => null;

        string Seen(PairedPhone p)
        {
            var ago = server.SecondsSince(p);
            return ago == null ? "" : ago < 90 ? L("지금 연결됨") : ago < 3600 ? L("{0}분 전", ago / 60) : L("{0}시간 전", ago / 3600);
        }

        void ListPcs()
        {
            var all = book.List();
            if (all.Length == 0) { pcs.Set(new ListRow { Title = L("다른 PC도 여기서 켤 수 있어요."), Small = L("그 PC에 WakeRidge를 설치하고 내 폰으로 QR을 찍으면 돼요.") }); clock.Interval = 5000; return; }
            // 켜거나 끄는 중에는 남은 초가 보이도록 자주 묻는다.
            clock.Interval = all.Any(v => v.Goal != null) ? 1000 : 5000;
            var places = config.ByPlace(all);
            var rows = new System.Collections.Generic.List<ListRow>();
            foreach (var at in places.Where(p => p.Value.Count > 0))
            {
                if (places.Count > 1) rows.Add(new ListRow { Head = at.Key });
                rows.AddRange(at.Value.OrderBy(v => v.Pc.Name).Select(Row));
            }
            pcs.Set(rows.ToArray());

            ListRow Row(PeerView v)
            {
                string now = v.Goal == true ? L("켜는 중") : v.Goal == false ? (v.Left > 0 ? L("{0}초 뒤 꺼져요", v.Left) : L("끄는 중")) : book.Say(v.Note);
                bool bad = v.Goal == null && now != "";
                if (now == "") now = v.On == true ? L("켜져 있어요#목록") : v.On == false ? L("꺼져 있어요#목록") : L("확인할 수 없어요");
                return new ListRow { Title = v.Pc.Name, Small = now, Bad = bad, Pc = true, On = v.On == true, Button = v.Goal != null ? "" : v.On == true ? L("끄기#동작") : L("켜기"), Primary = v.On != true, Click = () => Turn(v) };
            }
        }

        void Turn(PeerView v)
        {
            bool on = v.On != true;
            book.Turn(v, on);
            Sync();
            if (!on) return;
            // 켜기 신호는 그대로 보내고, 켜지지 않을 까닭이 있으면 알려 준다.
            if (v.Pc.Cable == "apart") using (var d = new MoveDialog(Font, Icon) { StartPosition = FormStartPosition.CenterParent }) d.ShowDialog(this);
            else if (v.Pc.Cable == "none") Ask.Tell(this, L("{0}에는 랜선이 꽂혀 있지 않아요.", v.Pc.Name) + "\n\n" + L("켜기 신호는 보냈지만 켜지지 않을 수 있어요. 그 PC를 공유기와 랜선으로 연결해 주세요."));
        }

        void ListPhones(PairedPhone[] atHome, PairedPhone[] others)
        {
            ListRow Row(PairedPhone p) => new ListRow
            {
                Title = p.Name, Small = (p.Role == "home" ? L("집에 두는 폰") : L("들고 다니는 폰")) + (server.AppIsOld(p) ? " · " + L("새 앱이 있어요") : "") + (p.Role == "home" && server.LowBattery ? " · " + L("배터리 {0}%. 충전기에 꽂아 주세요", server.Battery) : ""), Bad = p.Role == "home" && server.LowBattery,
                Right = Seen(p), Good = server.SecondsSince(p) < 90, Button = L("관리"), Click = () => Manage(p)
            };
            // 설명은 아직 연결하지 않았을 때만 보여 준다.
            ListRow Empty(string role, string name, string about, bool primary) => new ListRow { Title = name, Small = about, Button = L("연결하기"), Primary = primary, Click = () => Connect(role, null, false) };
            var rows = atHome.Select(Row).Concat(others.Select(Row)).ToList();
            if (others.Length == 0) rows.Add(Empty("carry", L("들고 다니는 폰"), L("평소 쓰는 안드로이드 폰(10 이상)이에요. 버튼으로 PC를 켜고 꺼요."), true));
            if (atHome.Length == 0) rows.Insert(others.Length > 0 ? 0 : rows.Count, Empty("home", L("집에 두는 폰"), config.NoHomePhone ? L("지금은 집 안에서만 쓰고 있어요. 집에 둘 폰이 생기면 연결하세요.") : L("안 쓰는 안드로이드 폰(10 이상)을 충전기에 꽂아 두세요. 밖에서도 켤 수 있어요."), others.Length > 0 && !config.NoHomePhone));
            if (others.Length > 0) rows.Add(new ListRow { Button = "+ " + L("폰 추가"), Click = () => Connect("carry", null, false) });
            phones.Set(rows.ToArray());
        }

        void ListAis() => ais.Set(config.ListAis().Select(a => new ListRow { Title = a.Name, Small = a.Old ? L("새 주소를 넣어 주세요") : Ai.Last(a), Button = L("관리"), Click = () => ManageAi(a) })
            .Concat(new[] { new ListRow { Button = "+ " + L("AI 연결"), Click = ConnectAi } }).ToArray());

        void Arrange()
        {
            phonesTitle.Top = pcs.Bottom + (int)(14 * Ui.K);
            phones.Top = phonesTitle.Bottom + (int)(2 * Ui.K);
            aisTitle.Top = phones.Bottom + (int)(14 * Ui.K);
            ais.Top = aisTitle.Bottom + (int)(2 * Ui.K);
            view.Body.Height = ais.Bottom + 2;
            view.Turn(0);
            view.Invalidate();
        }

        protected override void OnMouseWheel(MouseEventArgs e) { if (guide == null) view.Turn((int)(-e.Delta / 120f * 60 * Ui.K)); base.OnMouseWheel(e); }

        // ---- 폰과 AI의 연결과 관리 ----

        void Connect(string role, PairedPhone old, bool updateApp)
        {
            connecting?.Close();
            var d = connecting = new ConnectDialog(Font, Icon, role, old, updateApp, r => qrAddress(r));
            d.NoPhone += () => { AskNoPhone(); if (config.NoHomePhone) d.Close(); };
            d.Trouble += () => Trouble(d, (int)Math.Round(d.ClientSize.Height / Ui.K));
            d.FormClosed += (a, b) => { if (connecting == d) connecting = null; Invite(); };
            d.StartPosition = FormStartPosition.Manual;
            d.Location = new Point(Left + (Width - d.Width) / 2, Math.Max(0, Top + (Height - d.Height) / 2));
            d.Show(this);
            Invite();
        }

        /// "연결이 안 되나요?"를 눌렀을 때. 고르면 해결하고 QR 화면으로 돌아온다.
        void Trouble(Form over, int height)
        {
            string asked;
            using (var d = new TroubleDialog(Font, Icon, height) { StartPosition = FormStartPosition.CenterParent }) { d.ShowDialog(over); asked = d.Asked; }
            if (asked == "camera") using (var i = new InstallDialog(Font, Icon) { StartPosition = FormStartPosition.CenterParent }) i.ShowDialog(over);
            else if (asked == "blocked") Unblock();
        }

        void Manage(PairedPhone p)
        {
            string asked;
            using (var d = new PhoneDialog(Font, Icon, p, Seen(p), server.AppIsOld(p)) { StartPosition = FormStartPosition.CenterParent }) { d.ShowDialog(this); asked = d.Asked; }
            var role = p.Role == "home" ? "home" : "carry";
            if (asked == "name") { var n = RenameDialog.Ask(this, Font, p.Name); if (n != null) config.Rename("phone", p, n, Config.After(p.NameAt)); }
            else if (asked == "swap") Connect(role, p, false);
            else if (asked == "update") Connect(role, null, true);
            else if (asked == "remove") RemovePhone(p);
            Sync();
        }

        void ManageAi(AiInfo a)
        {
            string asked;
            using (var d = new AiDialog(Font, Icon, a) { StartPosition = FormStartPosition.CenterParent }) { d.ShowDialog(this); asked = d.Asked; }
            if (asked == "name") { var n = RenameDialog.Ask(this, Font, a.Name); if (n != null) config.Order(a.Id, n); }
            else if (asked == "cut")
            {
                if (Ask.Confirm(this, L("{0}: 연결을 끊을까요?", a.Name), L("연결 끊기"))) config.Order(a.Id, null);
            }
            server.Poke();
            Sync();
        }

        void ConnectAi()
        {
            if (config.HomePhone == null) { Ask.Tell(this, L("집에 두는 폰을 먼저 연결해 주세요. AI는 그 폰을 거쳐 PC를 켜고 꺼요.")); return; }
            if (config.AiUrl == "")
            {
                Ask.Tell(this, server.KnowsAi || server.SecondsSince(config.HomePhone) == null ? L("집에 두는 폰이 아직 준비되지 않았어요. 그 폰의 앱에서 밖에서 쓸 준비를 먼저 마쳐 주세요.") : L("집에 두는 폰의 앱을 먼저 업데이트해 주세요."));
                return;
            }
            server.OpenAi();
            using (var d = new AiConnectDialog(Font, Icon, config.AiUrl)) d.ShowDialog(this);
        }

        /// 실제로 점검한 결과가 모두 괜찮을 때만 정상이라고 한다. 새 앱이 있는 것은 문제가 아니다.
        void ShowStatus(bool atHome, bool others, string problem)
        {
            bool inside = !atHome && config.NoHomePhone;
            var broken = WakeProblem();
            if (!others || !atHome && !inside)
                status.Set(SkyHead.Kind.Wait, atHome ? L("들고 다니는 폰을 연결하세요") : others ? L("집에 두는 폰을 연결하세요") : L("폰 두 대를 연결하세요"), L("아래에서 '연결하기'를 누르세요."));
            else if (config.FirewallRefused)
                status.Set(SkyHead.Kind.Warn, L("폰이 연결하지 못할 수 있어요"), L("윈도우가 폰의 연결을 막을 수 있어요."), L("해결하기"), Unblock);
            else if (!inside && server.Waiting || wake == null)
                status.Set(SkyHead.Kind.Wait, L("확인하고 있어요"), !inside && server.Waiting ? L("집에 두는 폰을 확인하고 있어요. 1분쯤 걸려요.") : L("잠시만 기다려 주세요."));
            else if (!inside && problem != "")
                status.Set(SkyHead.Kind.Warn, L("지금은 밖에서 쓸 수 없어요"), problem);
            else if (!inside && server.Apart && config.WakeOk == null)
                status.Set(SkyHead.Kind.Warn, L("켜기 신호가 PC까지 못 가요"), L("PC 랜선을 옮겨 꽂으면 돼요."), L("해결하기"), () => { using (var d = new MoveDialog(Font, Icon) { StartPosition = FormStartPosition.CenterParent }) d.ShowDialog(this); });
            else if (awake)
                status.Set(SkyHead.Kind.Warn, L("PC가 절전에 들어가지 못했어요"), L("다른 프로그램이 막고 있어요."), L("해결하기"), FixSleep);
            else if (broken == null && Unsure)
                status.Set(SkyHead.Kind.Wait, L("연결을 확인하고 있어요"), L("잠시만 기다려 주세요."));
            else if (broken != null)
                status.Set(SkyHead.Kind.Warn, broken.Split('\n')[0], broken.Split('\n')[1], L("해결하기"), OpenWake);
            else
                status.Set(SkyHead.Kind.Good, L("폰으로 켤 준비가 됐어요"), L("정상 작동 중") + (inside ? " · " + L("집 안에서만 쓸 수 있어요") : ""));
        }

        /// 폰으로 켜는 데 걸리는 것. 첫 줄은 무엇인지, 둘째 줄은 그래서 어떤지. 이미 켜 본 적이 있으면 그때와 달라진 것만 본다.
        string WakeProblem()
        {
            if (wake == null) return null;
            if (config.WakeFailed) return L("지난 테스트에서 켜지지 않았어요") + "\n" + L("폰으로 켜지지 않을 수 있어요");
            if (Unsure) return null;
            if (wake.Card == null) return config.WakeOk != null ? null : L("랜선으로 연결돼 있지 않아요") + "\n" + L("와이파이로는 대부분 켤 수 없어요");
            if (!wake.Connected) return L("랜선이 빠져 있어요") + "\n" + L("지금은 폰으로 켤 수 없어요");
            return wake.Supported && !wake.Armed ? L("설정 하나를 바꿔야 해요") + "\n" + L("그래야 폰으로 켤 수 있어요") : null;
        }

        void LookAtWake()
        {
            if (Server.NowMs() - lookedAt < (Unsure || Doubt ? 4000 : 60000)) return;
            lookedAt = Server.NowMs();
            System.Threading.ThreadPool.QueueUserWorkItem(_ =>
            {
                WakeState w = null;
                try { w = WakeState.Read(); } catch (Exception x) { Util.Log("켜기 준비를 확인하지 못함: " + x.Message); }
                try { BeginInvoke((Action)(() => { if (w != null) { wake = w; lostAt = w.Card != null && w.Connected ? 0 : lostAt != 0 ? lostAt : Server.NowMs(); if (lostAt == 0) server.NoCable = false; else if (Server.NowMs() - wokeAt >= 40000) server.NoCable = true; server.Facts = Ai.Facts(w); server.Stuck = WakeProblem() != null; } Sync(); })); } catch (InvalidOperationException) { } // 그 사이에 창을 닫았다.
            });
        }

        /// QR이 보이는 동안에만 폰이 앱을 내려받을 수 있다.
        void Invite() => server.Inviting = Visible && (guide != null ? guide.Inviting : connecting != null);

        protected override void OnVisibleChanged(EventArgs e)
        {
            base.OnVisibleChanged(e);
            clock.Enabled = Visible;
            if (Visible) { LookAtWake(); book.Look(true); Sync(); ShowUpdate(); BeginInvoke((Action)TellChanges); } else { connecting?.Close(); Invite(); }
        }

        void AskUser(Server.PairRequest r)
        {
            // 집에 두는 폰은 한 대만 쓴다. 들고 다니는 폰은 '폰 바꾸기'를 눌렀을 때만 예전 폰을 끊는다.
            var replace = (r.Role == "home" ? config.List().Where(p => p.Role == "home") : config.List().Where(p => p.Id == connecting?.Old?.Id)).Where(p => p.Phone != r.Phone).ToArray();
            var f = new PairDialog(Font, Icon, r, replace, r.Place != "" ? r.Place : config.Place);
            f.FormClosed += (a, b) => { server.Answer(r, f.Allowed, replace, f.Nick.Text, f.Place?.Text ?? ""); f.Dispose(); };
            f.Show();
            f.Activate();
        }

        void RemovePhone(PairedPhone p)
        {
            if (p.Role != "home" && config.PeersOf(p.Id).Length > 0)
            {
                string asked;
                using (var d = new CutDialog(Font, Icon, p.Name) { StartPosition = FormStartPosition.CenterParent }) { d.ShowDialog(this); asked = d.Asked; }
                if (asked == "all") { config.CutEverywhere(p); book.DeliverNow(); } else if (asked == "here") config.Remove(p.Id);
                Sync();
                return;
            }
            if (!Ask.Confirm(this, L("{0}의 연결을 끊을까요?\n\n이 폰은 바로 쓸 수 없게 돼요. 남은 폰은 집 와이파이에서 앱을 한 번 열면 밖에서도 다시 쓸 수 있어요.", p.Name), L("연결 끊기"))) return;
            config.Remove(p.Id);
            Sync();
        }

        RoundButton MakeButton(string text, bool primary, Action click)
        {
            var b = new RoundButton { Text = text, Primary = primary, Font = Font };
            b.Click += (s, e) => click();
            return b;
        }

        static void Put(Control parent, Control c, int x, int y, int w, int h) { c.SetBounds(x, y, w, h); parent.Controls.Add(c); }
    }
}
