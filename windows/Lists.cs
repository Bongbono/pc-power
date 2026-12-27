using System;
using System.Collections.Generic;
using System.Drawing;
using System.Linq;
using System.Windows.Forms;
using static PcPower.Words;

namespace PcPower
{
    /// 목록의 한 줄. Button이 비어 있으면 누를 것이 없다. Title이 비어 있으면 '+ 추가' 버튼만 있는 줄
    class ListRow
    {
        public string Title = "", Small = "", Right = "", Button = "";
        public bool Good, Primary;
        /// 장소 이름만 있는 줄이면 그 이름
        public string Head = "";
        /// 참이면 앞에 켜짐(해)이나 꺼짐(달) 그림을 넣는다.
        public bool Pc, On;
        /// Small이 살펴볼 문제면 참
        public bool Bad;
        public Action Click;
        public string Key => string.Join("\n", Head, Title, Small, Right, Button, Good, Primary, Pc, On, Bad);
    }

    /// 폰이나 AI를 한 줄에 하나씩 보여 주는 칸. 폭은 고정이고 높이는 줄 수에 맞춘다.
    class RowList : Card
    {
        const int Wide = 704;
        string drawn;
        ListRow[] rows = new ListRow[0];
        readonly List<int> cuts = new List<int>();
        readonly List<(int, bool)> skies = new List<(int, bool)>();

        public RowList(Font font) { Font = font; }

        static int S(double v) => (int)Math.Round(v * Ui.K);

        /// 모습이 달라졌을 때만 다시 만든다. 누르고 있던 버튼이 사라지지 않게 한다.
        public void Set(params ListRow[] all)
        {
            var key = string.Join("\n\n", all.Select(r => r.Key));
            rows = all;
            if (key == drawn) return;
            drawn = key;
            bool focused = ContainsFocus;
            SuspendLayout();
            foreach (var c in Controls.Cast<Control>().ToArray()) c.Dispose();
            cuts.Clear(); skies.Clear();
            int y = 0;
            for (int i = 0; i < all.Length; i++)
            {
                var r = all[i]; int me = i;
                if (i > 0) cuts.Add(y);
                if (r.Head != "") { Add(new Label { Text = r.Head, ForeColor = Ui.Sub, AutoEllipsis = true, TextAlign = ContentAlignment.MiddleLeft }, 18, y + 7, Wide - 36, 22); y += 34; continue; }
                if (r.Title == "") { Button(r, me, 14, y + 7, 150, 32).Plus = true; y += 46; continue; }
                int right = Wide - 14, x = 18;
                if (r.Pc) { x = 68; skies.Add((y, r.On)); }
                if (r.Button != "") { right -= 100; Button(r, me, right, y + 12, 100, 32); right -= 14; }
                if (r.Right != "") { right -= 130; Add(new Label { Text = r.Right, ForeColor = r.Good ? Ui.Accent : Ui.Sub, TextAlign = ContentAlignment.MiddleRight }, right, y + 12, 130, 32); right -= 10; }
                int tall = r.Small == "" ? 0 : (int)Math.Ceiling(Ui.HeightOf(r.Small, Font, S(right - x)) / Ui.K);
                Add(new Label { Text = r.Title, Font = Ui.Font(11.25f, true), ForeColor = Ui.Ink, AutoEllipsis = true, TextAlign = ContentAlignment.MiddleLeft }, x, y + (tall == 0 ? 15 : 7), right - x, 25);
                if (tall > 0) Add(new Label { Text = r.Small, ForeColor = r.Bad ? Ui.Warn : Ui.Sub }, x, y + 32, right - x, tall + 2);
                y += Math.Max(56, 42 + tall);
            }
            Size = new Size(S(Wide), S(y));
            ResumeLayout();
            if (focused) Controls.OfType<RoundButton>().FirstOrDefault()?.Focus();
            Invalidate();
        }

        void Add(Control c, int x, int y, int w, int h) { c.BackColor = Ui.Paper; c.SetBounds(S(x), S(y), S(w), S(h)); Controls.Add(c); }
        RoundButton Button(ListRow r, int at, int x, int y, int w, int h)
        {
            var b = new RoundButton { Text = r.Button, Font = Font, Primary = r.Primary };
            b.Click += (s, e) => { if (at < rows.Length) rows[at].Click?.Invoke(); };
            Add(b, x, y, w, h);
            return b;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            using (var pen = new Pen(Ui.Line)) foreach (var y in cuts) e.Graphics.DrawLine(pen, S(16), S(y), Width - S(16), S(y));
            foreach (var (y, on) in skies)
            {
                Color sky = on ? Color.FromArgb(0xB8, 0x62, 0x8A) : Color.FromArgb(0x23, 0x22, 0x4F), ball = on ? Color.FromArgb(0xFF, 0xE3, 0x9C) : Color.FromArgb(0xE6, 0xE8, 0xFF);
                Ui.Box(e.Graphics, new Rectangle(S(16), S(y + 9), S(38), S(38)), 10 * Ui.K, sky, sky);
                using (var b = new SolidBrush(ball)) e.Graphics.FillEllipse(b, S(16) + 9.5f * Ui.K, S(y + 9) + 9.5f * Ui.K, 19 * Ui.K, 19 * Ui.K);
            }
        }
    }

    /// 폰을 연결하는 QR 창. 열려 있는 동안에만 폰이 앱을 내려받을 수 있다.
    class ConnectDialog : Dialog
    {
        readonly QrBox qr = new QrBox();
        readonly Label about, scan;
        readonly Func<string, string> link;
        readonly string plain;
        string url = "";
        /// home 또는 carry
        public readonly string Role;
        /// 새 폰을 연결할 때 끊을 예전 폰. 없으면 null
        public readonly PairedPhone Old;
        public event Action NoPhone, Trouble;

        /// update면 이미 연결된 폰의 앱만 새로 받는다.
        public ConnectDialog(Font font, Icon icon, string role, PairedPhone old, bool update, Func<string, string> link) : base(font, icon, 380, role == "home" && old == null && !update ? 552 : 500)
        {
            Role = role; Old = old; this.link = link;
            bool home = role == "home";
            plain = About(home, update);
            int y = Intro(update ? L("앱 업데이트") : old != null ? L("폰 바꾸기") : home ? L("집에 두는 폰 연결") : L("들고 다니는 폰 연결"), "") - 12;
            about = Middle("", y, 42); y += 54;
            Put(qr, 82, y, 216, 216); y += 228;
            scan = Middle(update ? L("폰 카메라로 QR을 찍고 '앱 받기'를 누르세요") : L("폰 카메라로 QR을 찍으세요"), y, 24, false); scan.Font = Ui.Font(10.5f, true); y += 26;
            Middle(update ? L("안드로이드 10 이상") : L("이미 설치했다면 앱을 열기만 하면 돼요.") + "\n" + L("안드로이드 10 이상"), y, 42); y += 60;
            ActiveControl = Wide(L("연결이 안 되나요?"), () => Trouble?.Invoke(), y); y += 52;
            if (home && old == null && !update) Wide(L("집에 둘 폰이 아직 없어요"), () => NoPhone?.Invoke(), y);
            Renew();
            Fit();
        }

        public static string About(bool home, bool update = false) =>
            update ? L("새 앱으로 바꿔도 연결은 그대로 남아요.") : home ? L("안 쓰는 폰을 충전기에 꽂아 두면\n밖에서도 PC를 켤 수 있어요.") : L("평소 쓰는 폰이에요.\n이 폰으로 PC를 켜고 꺼요.");

        /// PC의 주소가 바뀌었으면 QR도 바꾼다.
        public void Renew()
        {
            var to = link(Role);
            if (to == url) return;
            url = to;
            qr.Visible = scan.Visible = to != null;
            if (to != null) qr.Show(to);
            about.Text = to != null ? plain : L("인터넷에 연결하면 QR이 나와요.");
        }
    }

    /// QR로 연결이 안 될 때 무엇이 문제인지 고르는 창
    class TroubleDialog : Dialog
    {
        /// 고른 것: camera, blocked. 그냥 돌아가면 빈 글자
        public string Asked = "";

        public TroubleDialog(Font font, Icon icon, int height = 330) : base(font, icon, 380, height)
        {
            var list = Rows(Intro(L("어떤 점이 안 되나요?"), ""));
            void Do(string what) { Asked = what; Close(); }
            ActiveControl = list.Add(L("카메라를 쓸 수 없어요"), () => Do("camera"), small: L("다른 방법으로 설치해요"));
            list.Add(L("QR을 찍어도 안 열려요"), () => Do("blocked"), small: L("막힌 곳을 찾아 해결해요"));
            Wide(L("QR로 돌아가기"), Close, height - 66);
            Fit();
        }
    }

    /// 연결된 폰 하나를 관리하는 창
    class PhoneDialog : Dialog
    {
        /// 누른 일: name, swap, update, remove. 없으면 빈 글자
        public string Asked = "";

        public PhoneDialog(Font font, Icon icon, PairedPhone p, string seen, bool old) : base(font, icon, 380, old ? 328 : 276)
        {
            int y = Intro(p.Name, (p.Role == "home" ? L("집에 두는 폰") : L("들고 다니는 폰")) + (seen == "" ? "" : " · " + seen));
            void Do(string what) { Asked = what; Close(); }
            var list = Rows(y);
            ActiveControl = list.Add(L("이름 바꾸기"), () => Do("name"), p.Name);
            list.Add(L("다른 폰으로 바꾸기"), () => Do("swap"));
            list.Add(L("연결 끊기"), () => Do("remove"), danger: true);
            if (old) ActiveControl = Wide(L("앱 업데이트"), () => Do("update"), list.Bottom + 16, true);
            Fit();
        }
    }

    /// 폰이나 AI의 이름을 바꾸는 창
    class RenameDialog : Dialog
    {
        /// 새 이름. 바꾸지 않았으면 null
        public string NewName;

        public RenameDialog(Font font, Icon icon, string name) : base(font, icon, 380, 276)
        {
            int y = Intro(L("이름 바꾸기"), L("알아보기 쉬운 이름을 적어 주세요."));
            var box = Box(name, 24, y, 332);
            box.Font = Ui.Font(12f);
            AcceptButton = Wide(L("저장"), () => { var n = Util.Clean(box.Text, 40); if (n != "" && n != name) NewName = n; Close(); }, 158, true);
            CancelButton = Wide(L("취소"), Close, 210);
            ActiveControl = box;
            box.SelectAll();
            Fit();
        }

        public static string Ask(Form owner, Font font, string name) { using (var d = new RenameDialog(font, Ui.Icon, name) { StartPosition = FormStartPosition.CenterParent }) { d.ShowDialog(owner); return d.NewName; } }
    }

    /// 연결된 AI 하나를 관리하는 창
    class AiDialog : Dialog
    {
        /// 누른 일: name, cut. 없으면 빈 글자
        public string Asked = "";

        public AiDialog(Font font, Icon icon, AiInfo ai) : base(font, icon, 380, Tall(ai))
        {
            int y = Intro(ai.Name, L("PC 상태를 보고, 켜고, 끌 수 있어요."));
            var did = Did(ai);
            if (did.Length > 0)
            {
                Say(L("최근에 한 일"), 28, y - 4, 320, 20); y += 18;
                var card = Put(new Card(), 24, y, 332, did.Length * 26 + 16);
                for (int i = 0; i < did.Length; i++)
                {
                    var what = new Label { Text = did[i].On ? L("켜기") : L("끄기#동작"), ForeColor = Ui.Ink, BackColor = Ui.Paper };
                    var when = new Label { Text = Ai.Ago(did[i].At), ForeColor = Ui.Sub, BackColor = Ui.Paper, TextAlign = ContentAlignment.TopRight };
                    what.SetBounds(16, 10 + i * 26, 140, 22); when.SetBounds(160, 10 + i * 26, 156, 22);
                    card.Controls.Add(what); card.Controls.Add(when);
                }
                y += card.Height + 16;
            }
            else { Middle(Ai.Last(ai), y - 14, 22, false); y += 22; }
            void Do(string what) { Asked = what; Close(); }
            var list = Rows(y);
            ActiveControl = list.Add(L("이름 바꾸기"), () => Do("name"), ai.Name);
            list.Add(L("연결 끊기"), () => Do("cut"), danger: true);
            Fit();
        }

        static AiDid[] Did(AiInfo ai) => ai.Did.OrderByDescending(d => d.At).Take(5).ToArray();
        static int Tall(AiInfo ai) { int n = Did(ai).Length; return 220 + (n > 0 ? 50 + n * 26 : 22); }
    }

    /// AI를 고르면 그 AI에서 할 일만 순서대로 알려 주는 창. 허용은 폰에서만 한다. 버튼 이름은 각 회사의 도움말(2026-12)에서 가져왔다.
    class AiConnectDialog : Dialog
    {
        readonly Label[] heads = new Label[4], details = new Label[4], numbers = new Label[4];
        readonly RoundButton[] names = new RoundButton[4];
        readonly RoundButton copy;
        readonly Label limit;
        readonly RoundButton ask;
        string page = "";

        public AiConnectDialog(Font font, Icon icon, string url) : base(font, icon, 500, 500)
        {
            Intro(L("AI와 연결하기"), L("어떤 AI를 쓰세요?"));
            string[] all = { "Claude", "ChatGPT", "Gemini", L("다른 AI") };
            for (int i = 0; i < 4; i++) { int me = i; names[i] = Button(all[i], false, () => Pick(me), 24 + i * 115, 94, 107, 40); }
            for (int i = 0, y = 156; i < 4; i++, y += 54)
            {
                numbers[i] = Say(i + 1 + ".", 28, y, 22, 22, false); numbers[i].Font = Ui.Font(10.5f, true);
                heads[i] = Say("", 52, y, 424, 22, false); heads[i].Font = Ui.Font(10.5f, true);
                details[i] = Say("", 52, y + 22, 424, 22);
            }
            limit = Middle("", 372, 22);
            copy = Wide("", () =>
            {
                if (!Ai.Copy(url)) return;
                if (page == "") { copy.Text = L("복사했어요"); return; }
                try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(page) { UseShellExecute = true }); }
                catch (System.ComponentModel.Win32Exception e) { Util.Log("페이지를 열지 못함: " + e.Message); PcPower.Ask.Tell(this, L("주소를 복사했어요. 인터넷 창에서 {0}을 열어 주세요.", page.Substring(8))); }
            }, 402, true);
            ask = Wide(L("어려우면 AI에게 물어보기"), null, 452);
            ask.Click += (a, b) => { if (Ai.Copy(Ai.Question(url))) ask.Text = L("복사했어요. AI에게 붙여넣어 주세요."); };
            ActiveControl = copy;
            Fit();
            Pick(0);
        }

        static int S(int v) => (int)Math.Round(v * Ui.K);

        void Pick(int ai)
        {
            for (int i = 0; i < 4; i++) names[i].Chosen = i == ai;
            string here = L("아래 버튼으로 열리는 페이지에 있어요."), copied = L("주소는 이미 복사돼 있어요."), named = L("이름은 WakeRidge라고 적으세요.") + " " + copied;
            var steps = new List<(string, string)>();
            page = "";
            string note = "";
            if (ai == 0)
            {
                page = "https://claude.ai/customize/connectors";
                steps.Add((L("추가 누르고 커스텀 커넥터 추가 고르기"), here));
                steps.Add((L("주소 붙여넣고 계속, 추가 누르기"), copied + " " + L("연결이 보이면 누르세요.")));
            }
            else if (ai == 1)
            {
                page = "https://chatgpt.com/plugins";
                steps.Add((L("+ 누르고 맞춤형 MCP 서버 추가 고르기"), here));
                steps.Add((L("이름과 주소 넣기"), named));
                steps.Add((L("플러그인으로 만들기, 설치 누르기"), L("안내 글이 나오면 읽고 확인하세요.")));
                note = L("요금제에 따라 켜고 끄기가 안 될 수 있어요.");
            }
            else if (ai == 2)
            {
                page = "https://gemini.google.com/apps";
                steps.Add((L("Add a custom app 누르기"), here));
                steps.Add((L("주소 붙여넣고 Next 누르기"), copied));
                note = L("지금은 미국에서 영어로만 쓸 수 있어요.");
            }
            else
            {
                steps.Add((L("AI 설정에서 커넥터나 MCP 찾기"), L("AI마다 이름이 조금 달라요.")));
                steps.Add((L("주소 붙여넣기"), L("아래 버튼으로 복사하세요.")));
            }
            steps.Add((L("폰에서 WakeRidge 앱을 열고 허용 누르기"), L("AI 화면에 보이는 두 자리 숫자를 적어 주세요.")));
            for (int i = 0; i < 4; i++)
            {
                bool yes = i < steps.Count;
                numbers[i].Visible = heads[i].Visible = details[i].Visible = yes;
                heads[i].Text = yes ? steps[i].Item1 : ""; details[i].Text = yes ? steps[i].Item2 : "";
            }
            limit.Text = note; limit.Visible = note != "";
            // 할 일이 적은 AI에서 빈자리가 남지 않게 아래를 끌어 올린다.
            int y = 156 + steps.Count * 54 + (note == "" ? 6 : 34);
            limit.Top = S(y - 32); copy.Top = S(y); ask.Top = S(y + 50);
            ClientSize = new Size(ClientSize.Width, S(y + 112));
            copy.Text = page == "" ? L("주소 복사") : L("주소 복사하고 {0} 열기", names[ai].Text);
        }
    }
}
