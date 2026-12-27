using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Linq;
using System.Threading;
using System.Windows.Forms;
using static PcPower.Words;
using Timer = System.Windows.Forms.Timer;

namespace PcPower
{
    /// 폰을 연결하기 전에 이 PC 혼자 확인할 수 있는 것
    public class PcCheck
    {
        /// 참이면 준비됨, 거짓이면 사람이 볼 것이 있음, null이면 아직 알 수 없음
        public bool? Internet, Cable, Card, Door;
        public string InternetText, CableText, CardText, DoorText;
        /// 프로그램이 대신 맞출 수 있는 것이 있으면 참
        public bool Fixable;
        public WakeState State = new WakeState();
        /// 사람이 고치고 다시 확인해 볼 것이 있으면 참. 랜카드의 켜기 기능은 못 찾아도 켜기 시험으로 알 수 있다.
        public bool Again => Internet != true || Cable != true;
        public bool Good => Internet == true && Cable == true && Card == true && Door == true;

        /// 몇 초 걸릴 수 있어 화면 스레드에서 부르지 않는다.
        public static PcCheck Read(bool door)
        {
            bool network = Server.Addresses().Length > 0;
            return From(network, network && Online(), WakeState.Read(), door);
        }

        public static PcCheck From(bool network, bool online, WakeState w, bool door) => new PcCheck
        {
            State = w,
            Internet = online,
            InternetText = online ? L("공유기와 인터넷에 연결돼 있어요.") : network ? L("공유기에는 연결됐지만 인터넷이 안 돼요.") : L("공유기에 연결돼 있지 않아요."),
            Cable = w.Card != null && w.Connected,
            CableText = w.Card != null && w.Connected ? L("랜선으로 연결돼 있어요.") : L("와이파이로는 꺼진 PC를 대부분 켤 수 없어요. 공유기와 랜선으로 연결해 주세요."),
            Card = w.Card == null ? (bool?)null : w.Armed,
            CardText = w.Card == null ? L("랜선을 연결한 뒤 확인해요.") : w.Armed ? L("폰으로 켤 준비가 됐어요.") : w.Supported ? L("폰으로 켤 수 있게 바꿔야 해요. 인터넷이 몇 초 끊겨요.") : L("아직 알 수 없어요. 마지막에 테스트해 봐요."),
            Door = door,
            DoorText = door ? L("폰이 이 PC에 연결할 수 있어요.") : L("윈도우가 폰의 연결을 막을 수 있어요."),
            Fixable = !door || w.Card != null && w.Supported && !w.Armed
        };

        /// 윈도우가 인터넷 연결을 확인할 때 쓰는 주소로 본다.
        static bool Online()
        {
            try
            {
                var r = (System.Net.HttpWebRequest)System.Net.WebRequest.Create("http://www.msftconnecttest.com/connecttest.txt");
                r.Timeout = r.ReadWriteTimeout = 6000;
                using (var a = r.GetResponse()) using (var t = new System.IO.StreamReader(a.GetResponseStream())) return t.ReadToEnd().StartsWith("Microsoft");
            }
            catch (Exception e) when (e is System.Net.WebException || e is System.IO.IOException) { return false; }
        }
    }

    /// 처음 켰을 때 인사부터 준비 완료까지 한 화면에 한 가지씩 안내한다. 창 전체를 덮는다.
    class Guide : Panel
    {
        public const int Hello = 0, Check = 1, Carry = 2, Home = 3, Test = 4, Done = 5;
        const int TitleTop = 52, AboutTop = 100;
        readonly Config config;
        readonly Dots dots = new Dots();
        readonly Mark mark = new Mark();
        readonly Label title = new Label { TextAlign = ContentAlignment.MiddleCenter }, about = new Label { TextAlign = ContentAlignment.TopCenter, ForeColor = Ui.Sub };
        readonly RoundButton main, other, back, leave, trouble, ask;
        readonly CheckRow[] rows = new CheckRow[4];
        readonly Card list = new Card(), code = new Card();
        readonly QrBox qr = new QrBox();
        readonly Label[] lines = new Label[3];
        readonly Label scan = new Label { TextAlign = ContentAlignment.TopCenter }, already = new Label { TextAlign = ContentAlignment.TopCenter, ForeColor = Ui.Sub };
        readonly Spinner spin = new Spinner();
        /// 인사 화면의 책임 안내. 동의 버튼 바로 위에 둔다.
        readonly Label duty = new Label { TextAlign = ContentAlignment.TopCenter, ForeColor = Ui.Sub };
        readonly NetPicture net = new NetPicture();
        /// 시작을 누르고 준비가 끝나기를 기다리는 중
        bool preparing;
        readonly Timer reveal = new Timer { Interval = 350 };
        PcCheck found;
        int shown;
        bool looking;
        string url, problem = "";
        Func<string, string> link = role => null;
        PairedPhone[] phones = new PairedPhone[0];

        public int Step { get; private set; }
        /// 폰이 앱을 내려받을 수 있어야 하는 화면이면 참
        public bool Inviting => (Step == Home || Step == Carry) && !Connected;
        bool Connected => phones.Any(p => (p.Role == "home") == (Step == Home));

        /// 시작을 눌렀을 때 화면 밖에서 할 일. 관리자 확인과 서버 시작처럼 오래 걸릴 수 있다. 문제가 있으면 안내를 돌려준다.
        public Func<string> Prepare = () => null;
        /// 준비할 때 윈도우가 확인 창을 띄우면 참
        public Func<bool> Asking = () => false;
        public Func<bool> DoorOpen = () => true;
        /// PC와 집에 두는 폰의 네트워크가 다르면 참. 켜기 시험 전에 랜선을 옮겨 꽂으라고 알려 준다.
        public Func<bool> Apart = () => false;
        bool moved;
        /// 방화벽과 랜카드 설정을 맞춘다.
        public Action Repair = () => { };
        public event Action TestAsked, NoPhone, Trouble, Changed, Finished;

        public Guide(Font font, Config c)
        {
            config = c; Font = font; BackColor = Ui.Back; ForeColor = Ui.Ink;
            title.Font = Ui.Font(22f, true); about.Font = Ui.Font(11f);
            Put(dots, 280, 25, 200, 12);
            Put(mark, 340, 130, 80, 80);
            Put(title, 40, TitleTop, 680, 46);
            Put(about, 90, AboutTop, 580, 54);
            back = Make(L("이전"), Back); back.Quiet = true;
            Put(back, 28, 16, 100, 30);
            leave = Make(L("건너뛰기"), () => Finish()); leave.Quiet = true;
            Put(leave, 632, 16, 100, 30);

            Put(list, 110, 156, 540, 288);
            string[] names = { L("인터넷"), L("랜선"), L("폰으로 켜기"), L("폰 연결 허용") };
            for (int i = 0; i < 4; i++) { rows[i] = new CheckRow(font, names[i]); rows[i].SetBounds(16, 8 + i * 68, 508, 68); list.Controls.Add(rows[i]); }

            Put(code, 268, 152, 224, 224);
            qr.SetBounds(12, 12, 200, 200); code.Controls.Add(qr);
            scan.Text = L("폰 카메라로 QR을 찍으세요"); scan.Font = Ui.Font(11f, true);
            Put(scan, 140, 388, 480, 24);
            already.Text = L("이미 설치했다면 앱을 열기만 하면 돼요.") + "\n" + L("안드로이드 10 이상");
            Put(already, 140, 414, 480, 42);
            trouble = Make(L("연결이 안 되나요?"), () => Trouble?.Invoke()); trouble.Quiet = true;
            Put(trouble, 240, 472, 280, 40);
            Put(spin, 362, 469, 36, 36);

            for (int i = 0; i < 3; i++) Put(lines[i] = new Label { Font = Ui.Font(11f), TextAlign = ContentAlignment.MiddleCenter }, 90, 176 + i * 76, 580, 60);

            Put(net, 60, 158, 640, 290);
            duty.Text = Duty;
            Put(duty, 90, 400, 580, 44);
            main = Make("", Main); main.Primary = true; main.Font = Ui.Font(12f, true);
            Put(main, 240, 464, 280, 46);
            other = Make("", Other); other.Quiet = true;
            Put(other, 240, 524, 280, 40);
            ask = Make(L("AI에게 물어보기"), () => { if (found != null && Ai.Copy(Ai.WakeQuestion(found.State, config))) Ask.Tell(FindForm(), L("복사했어요. 쓰는 AI의 대화창에 붙여넣어 주세요.")); });
            Put(ask, 385, 524, 135, 40);
            reveal.Tick += (a, b) => Uncover();
            Disposed += (a, b) => reveal.Dispose();
            // 켜기 테스트로 PC가 꺼졌다 켜진 것이면 결과를 볼 수 있게 그 화면에서 잇고, 아니면 늘 인사부터 한다.
            Step = config.WakeTest != null ? Test : Hello;
            Draw();
        }

        public static string Duty => L("보안에 신경 썼지만 완벽하게 보장할 수는 없어요.\n쓰다가 생긴 손해는 법이 허용하는 범위에서 책임지지 않아요.");

        void Put(Control c, int x, int y, int w, int h) { c.SetBounds(x, y, w, h); Controls.Add(c); }
        RoundButton Make(string text, Action click) { var b = new RoundButton { Text = text, Font = Font }; b.Click += (s, e) => click(); return b; }

        public void Go(int step)
        {
            reveal.Stop();
            Step = Math.Min(Done, step);
            config.GuideStep = Step;
            config.Save();
            Draw();
            if (Step == Check && found == null && !looking) Look();
            Changed?.Invoke();
        }

        /// 다음에 할 단계. 폰의 앱에서 먼저 연결했거나 집 안에서만 쓰기로 했으면 그 단계는 건너뛴다.
        int Next(int after)
        {
            int to = after + 1;
            if (to == Carry && phones.Any(p => p.Role != "home")) to++;
            if (to == Home && phones.Any(p => p.Role == "home")) to++;
            if (to == Test && config.WakeOk != null) to++;
            return to;
        }

        /// 한 단계 앞으로 돌아간다. 연결한 폰과 확인한 결과는 그대로 둔다.
        void Back() { if (Step <= Check) Restart(); else Go(Step - 1); }

        void Finish() { reveal.Stop(); config.Guided = true; config.Save(); Finished?.Invoke(); }

        /// 닫았던 창을 다시 열 때 부른다. 인사부터 다시 한다.
        public void Restart() { reveal.Stop(); found = null; Step = Hello; Draw(); Changed?.Invoke(); }

        /// 연결된 폰이나 주소가 바뀌었을 때 부른다.
        public void Set(PairedPhone[] all, string relayProblem, Func<string, string> address) { phones = all; problem = relayProblem; link = address; Draw(); }

        bool Moving => Step == Test && config.WakeOk == null && !moved && Apart();

        void Main()
        {
            if (Step == Hello) Begin();
            else if (Step == Check) { if (found != null && found.Fixable) Look(Repair); else if (found != null && !found.Again) Go(Next(Check)); else Look(); }
            else if (Step == Home || Step == Carry) Go(Next(Step));
            else if (Step == Test) { if (Moving) { moved = true; Draw(); } else if (config.WakeOk != null) Go(Done); else TestAsked?.Invoke(); }
            else Finish();
        }

        void Other()
        {
            if (Step == Hello) using (var d = new PrivacyDialog(Font, Ui.Icon, false)) d.ShowDialog(FindForm());
            else if (Step == Check) Go(Next(Check)); else if (Step == Test) Go(Done);
            else if (Step == Home) { NoPhone?.Invoke(); if (config.NoHomePhone) Go(Next(Home)); }
        }

        void Work(Action job, Action then)
        {
            ThreadPool.QueueUserWorkItem(_ =>
            {
                try { job(); } catch (Exception e) { Util.Log("처음 안내: " + e.Message); }
                try { BeginInvoke(then); } catch (InvalidOperationException) { } // 그 사이에 창을 닫았다.
            });
        }

        void Begin()
        {
            if (preparing) return;
            if (!config.Agreed) { config.Agreed = true; config.Save(); }
            string bad = null;
            if (Asking())
            {
                preparing = true;
                Fill();
                about.Text = L("확인 창이 나오면 '예'를 눌러 주세요.\n폰이 이 PC에 연결할 수 있게 해요.");
                // '예'를 누른 뒤에도 몇 초 걸리므로, 눌렀다는 것과 기다리면 된다는 것을 알려 준다.
                Program.Accepted = () => { try { BeginInvoke((Action)(() => { if (preparing) about.Text = L("준비하고 있어요.\n잠시만 기다려 주세요."); })); } catch (InvalidOperationException) { } };
            }
            Work(() => bad = Prepare(), () =>
            {
                preparing = false; Program.Accepted = null;
                if (bad == null) { Go(Check); return; }
                Draw();
                Ask.Tell(FindForm(), bad);
            });
        }

        void Look(Action first = null)
        {
            found = null; shown = 0; looking = true;
            Draw();
            PcCheck c = null;
            Work(() => { first?.Invoke(); if (first != null) Thread.Sleep(Power.DryRun ? 0 : 4000); /* 랜카드가 다시 켜질 때까지 */ c = PcCheck.Read(DoorOpen()); }, () =>
            {
                looking = false;
                if (Step == Check) Show(c ?? PcCheck.From(false, false, new WakeState(), true));
            });
        }

        public void Show(PcCheck c) { found = c; shown = 0; Uncover(); reveal.Start(); }

        /// 확인한 것을 하나씩 보여 준다. 다 보여 주면 "다음"을 누를 수 있다.
        void Uncover()
        {
            if (Step != Check || found == null) { reveal.Stop(); return; }
            shown++;
            Draw();
            if (shown == 4) reveal.Stop();
        }

        /// 저절로 넘어가지 않고, 이 단계가 끝나면 "다음"이 켜진다.
        void Ready(bool yes)
        {
            if (main.Enabled == yes) return;
            // 꺼지는 버튼의 초점이 "건너뛰기"로 옮겨 가 엔터로 눌리지 않게 한다.
            if (!yes && main.Focused && FindForm() is Form f) f.ActiveControl = null;
            main.Enabled = yes;
            if (yes && Visible) main.Focus();
        }

        string scene;
        /// 단계가 바뀌거나 폰이 연결돼 모습이 크게 달라질 때만 부드럽게 바꾼다.
        void Draw()
        {
            var now = Step + "," + Connected + "," + (config.WakeOk != null) + "," + Moving;
            bool change = scene != null && scene != now;
            scene = now;
            if (change) Fade.Run(this, Fill); else Fill();
        }

        void Fill()
        {
            bool checking = Step == Check && (found == null || shown < 4), phone = Step == Home || Step == Carry, tested = config.WakeOk != null;
            dots.Now = Step - 1; dots.Visible = Step > Hello && Step < Done;
            back.Visible = Step > Hello;
            leave.Visible = Step > Hello && Step < Done;
            list.Visible = Step == Check;
            code.Visible = scan.Visible = already.Visible = trouble.Visible = phone && !Connected;
            mark.Visible = Step == Hello || Step == Done || phone && Connected || Step == Test && tested;
            mark.Hello = Step == Hello; mark.Invalidate();
            foreach (var l in lines) l.Visible = Step == Test && !tested && !Moving;
            net.Visible = Moving;
            duty.Visible = Step == Hello && !preparing;
            title.Top = (int)Math.Round((mark.Visible ? 230 : TitleTop) * scale); about.Top = (int)Math.Round((mark.Visible ? 290 : AboutTop) * scale);
            other.Text = "";
            var name = phones.Where(p => (p.Role == "home") == (Step == Home)).Select(p => p.Name).LastOrDefault();
            switch (Step)
            {
                case Hello:
                    title.Text = L("안녕하세요!");
                    about.Text = L("이제 폰으로 PC를 켜고 끌 수 있어요.\n몇 가지만 차례로 준비할게요.");
                    main.Text = config.Agreed ? L("시작") : L("동의하고 시작");
                    if (!config.Agreed) other.Text = L("개인정보 처리방침");
                    break;
                case Check:
                    title.Text = L("PC를 확인할게요");
                    about.Text = checking ? L("잠시만 기다려 주세요.") : found.Good ? L("모두 준비됐어요.") : found.Fixable ? L("아래 버튼을 누르면 프로그램이 대신 맞춰요.") : !found.Again ? L("이대로 계속해도 돼요.") : L("표시된 것을 고친 뒤 다시 확인해 주세요.");
                    var all = found == null ? null : new[] { (found.Internet, found.InternetText), (found.Cable, found.CableText), (found.Card, found.CardText), (found.Door, found.DoorText) };
                    for (int i = 0; i < 4; i++) rows[i].Set(all != null && i < shown, all == null ? null : all[i].Item1, all == null || i >= shown ? "" : all[i].Item2);
                    main.Text = checking || !found.Fixable && !found.Again ? L("다음") : found.Fixable ? L("자동으로 맞추기") : L("다시 확인");
                    if (!checking && (found.Fixable || found.Again)) other.Text = L("그대로 계속하기");
                    break;
                case Home:
                case Carry:
                    bool home = Step == Home;
                    title.Text = Connected ? L("연결했어요!") : home ? L("집에 두는 폰을 연결하세요") : L("들고 다니는 폰을 연결하세요");
                    about.Text = Connected ? (home ? phones.Any(p => p.Role == "home" && p.Shared) ? L("이 집에 두는 {0}도 저절로 연결됐어요.", name) : L("{0}의 화면에서 Tailscale에 로그인해 주세요.\n그 폰은 충전기에 꽂아 두세요.", name) : L("이제 {0}에서 PC를 켜고 끌 수 있어요.", name))
                        : url == null && link(home ? "home" : "carry") == null ? L("인터넷에 연결하면 QR이 나와요.")
                        : ConnectDialog.About(home);
                    main.Text = L("다음");
                    if (!Connected && home) other.Text = L("집에 둘 폰이 아직 없어요");
                    var to = link(home ? "home" : "carry");
                    if (to != null && to != url) qr.Show(to);
                    url = to; qr.Visible = scan.Visible = !Connected && url != null;
                    break;
                case Test when Moving:
                    title.Text = L("PC 랜선을 옮겨 꽂아 주세요");
                    about.Text = L("PC와 집폰이 서로 다른 곳에 있어서 켜기 신호가 PC까지 못 가요.") + "\n" + L("PC 선을 공유기 뒤, 모뎀 선이 꽂힌 곳 옆의 빈 구멍에 꽂아요.");
                    main.Text = L("옮겨 꽂았어요");
                    other.Text = L("나중에 하기");
                    break;
                case Test:
                    title.Text = tested ? L("폰으로 켜졌어요!") : L("폰으로 켜 볼까요?");
                    about.Text = tested ? L("테스트에 성공했어요.") : config.Mode == "shutdown" ? L("PC가 완전히 꺼져요.") : L("PC가 {0}에 들어가요.", Power.Label(config.Mode));
                    lines[0].Text = L("1. 하던 작업을 저장하고 '테스트 시작'을 누르세요.");
                    lines[1].Text = L("2. 화면이 꺼지고 30초쯤 뒤에 폰에서 켜기를 누르세요.");
                    lines[2].Text = L("3. 1분이 지나도 안 켜지면 PC의 전원 단추로 켜세요.\n해결 방법을 알려 드려요.");
                    main.Text = tested ? L("다음") : L("테스트 시작");
                    if (!tested) other.Text = L("나중에 하기");
                    break;
                default:
                    title.Text = L("준비됐어요!");
                    about.Text = L("이 창을 닫아도 뒤에서 계속 작동해요.") + "\n" + (config.NoHomePhone && phones.All(p => p.Role != "home") ? L("지금은 집 안에서 쓸 수 있어요.") : problem != "" ? problem : L("집 안과 밖에서 쓸 수 있어요."));
                    main.Text = L("완료");
                    break;
            }
            // 누를 수 없는 버튼은 회색으로 두지 않고 숨긴다. 기다리는 동안에는 돌아가는 표시를 보여 준다.
            spin.Visible = preparing || checking;
            main.Visible = !spin.Visible && (!phone || Connected);
            Ready(main.Visible);
            other.Visible = other.Text != "";
            // 켜는 데 걸리는 문제가 있을 때만 보이고, 두 버튼을 합한 폭이 위의 버튼과 같다.
            ask.Visible = Step == Check && !checking && found.State.Trouble;
            other.Width = (int)Math.Round((ask.Visible ? 135 : 280) * scale);
        }

        float scale = 1;
        protected override void ScaleControl(SizeF factor, BoundsSpecified specified) { base.ScaleControl(factor, specified); scale = factor.Height; Draw(); }

        /// 지금 몇 번째 단계인지 보여 주는 점
        class Dots : Control
        {
            int now;
            public int Now { set { now = value; Invalidate(); } }
            public Dots() { DoubleBuffered = true; }
            protected override void OnPaint(PaintEventArgs e)
            {
                e.Graphics.Clear(Ui.Back); e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
                float d = Height - 2, gap = d * 1.4f, wide = d * 2.4f, x = (Width - (3 * d + wide + 3 * gap)) / 2;
                for (int i = 0; i < 4; i++)
                {
                    float w = i == now ? wide : d;
                    using (var p = Ui.Round(new RectangleF(x, 1, w, d), d)) using (var b = new SolidBrush(i <= now ? Ui.Accent : Ui.Thumb)) e.Graphics.FillPath(b, p);
                    x += w + gap;
                }
            }
        }

        /// 가운데의 큰 표시. 이 프로그램의 아이콘이나 체크
        class Mark : Control
        {
            public bool Hello;
            public Mark() { DoubleBuffered = true; }
            protected override void OnPaint(PaintEventArgs e)
            {
                var g = e.Graphics; g.Clear(Ui.Back); g.SmoothingMode = SmoothingMode.AntiAlias;
                float s = Width - 2;
                if (Hello) { g.InterpolationMode = InterpolationMode.HighQualityBicubic; g.DrawImage(Ui.Picture, 0, 0, Width, Height); return; }
                using (var b = new SolidBrush(Ui.Accent)) g.FillEllipse(b, 1, 1, s, s);
                using (var pen = new Pen(Ui.OnAccent, s * .08f) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round })
                    g.DrawLines(pen, new[] { new PointF(1 + s * .3f, 1 + s * .52f), new PointF(1 + s * .45f, 1 + s * .66f), new PointF(1 + s * .71f, 1 + s * .37f) });
            }
        }

        class CheckRow : Card
        {
            readonly Label text = new Label { BackColor = Ui.Paper, ForeColor = Ui.Sub };
            bool known; bool? good;
            public CheckRow(Font font, string name)
            {
                Font = font; Bare = true;
                var head = new Label { Text = name, Font = Ui.Font(10.5f, true), BackColor = Ui.Paper, ForeColor = Ui.Ink };
                head.SetBounds(48, 5, 450, 23); Controls.Add(head);
                text.SetBounds(48, 28, 450, 40); Controls.Add(text);
            }
            public void Set(bool known, bool? good, string detail)
            {
                this.known = known; this.good = good;
                text.Text = known ? detail : L("확인하는 중"); text.ForeColor = known && good == false ? Ui.Warn : Ui.Sub;
                Invalidate();
            }
            protected override void OnPaint(PaintEventArgs e)
            {
                base.OnPaint(e);
                var g = e.Graphics; g.SmoothingMode = SmoothingMode.AntiAlias;
                float d = 24 * Ui.K, x = 8 * Ui.K, y = 8 * Ui.K;
                using (var pen = new Pen(!known || good == null ? Ui.Thumb : good.Value ? Ui.Accent : Ui.Warn, 2.4f * Ui.K) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round })
                {
                    g.DrawEllipse(pen, x, y, d, d);
                    if (!known || good == null) return;
                    if (good.Value) g.DrawLines(pen, new[] { new PointF(x + d * .28f, y + d * .52f), new PointF(x + d * .45f, y + d * .68f), new PointF(x + d * .73f, y + d * .35f) });
                    else { g.DrawLine(pen, x + d * .5f, y + d * .26f, x + d * .5f, y + d * .56f); g.DrawLine(pen, x + d * .5f, y + d * .74f, x + d * .5f, y + d * .75f); }
                }
            }
        }
    }
}
