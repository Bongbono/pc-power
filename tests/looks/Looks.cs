using System;
using System.Collections.Generic;
using System.Drawing;
using System.Linq;
using System.Reflection;
using System.Windows.Forms;

/// 모든 창을 정해진 배율로 띄워 그림으로 저장하고, 칸보다 큰 글자를 찾는다.
/// 인자: PcPower.exe 경로, 배율(1, 1.25 ..), 그림을 둘 폴더, 언어(ko, en), 화면 모드(light, dark)
static class Looks
{
    const BindingFlags All = BindingFlags.Instance | BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
    static Assembly app;
    static float k;
    static int bad;
    static string folder;
    static object Make(string type, params object[] args) => Activator.CreateInstance(app.GetType("PcPower." + type), All & ~BindingFlags.Static, null, args, null);
    static void Set(object o, string name, object v)
    {
        var f = o.GetType().GetField(name, All);
        if (f != null) f.SetValue(o, v); else o.GetType().GetProperty(name, All).SetValue(o, v);
    }
    static object Call(object o, string name, params object[] args) => o.GetType().GetMethod(name, All).Invoke(o, args);

    [STAThread]
    static int Main(string[] a)
    {
        app = Assembly.LoadFrom(a[0]);
        k = float.Parse(a[1], System.Globalization.CultureInfo.InvariantCulture);
        folder = a[2];
        AppDomain.CurrentDomain.AssemblyResolve += (s, e) => e.Name.StartsWith("QRCoder,") ? Assembly.Load((byte[])app.GetType("PcPower.Program").GetMethod("Resource", All).Invoke(null, new object[] { "QRCoder.dll" })) : null;
        app.GetType("PcPower.Ui").GetField("K", All).SetValue(null, k);
        app.GetType("PcPower.Words").GetMethod("UseLanguage", All).Invoke(null, new object[] { a[3] });
        app.GetType("PcPower.Ui").GetMethod("UseTheme", All).Invoke(null, new object[] { a[4] });
        app.GetType("PcPower.Fade").GetField("Off", All).SetValue(null, true);
        Func<string, string> t = s => (string)app.GetType("PcPower.Words").GetMethod("In", All).Invoke(null, new object[] { a[3], s });

        var config = Make("Config");
        Set(config, "Name", "거실 PC");
        var server = Make("Server", config);
        Steps(config, server);
        var main = (Form)Make("MainForm", config, server, false, false);
        Look(main, "main-first");
        Phone(config, "home", "서랍 속 구형 갤럭시"); Phone(config, "carry", "내 갤럭시 S24"); Phone(config, "carry", "가족 폰");
        Call(main, "Sync");
        Look(main, "main-waiting");
        // 맨 위의 상태 칸: 폰으로 켤 수 없음, 정상(시험 전과 후), 밖에서 쓸 수 없음
        var wired = Make("WakeState"); Set(wired, "Card", "랜카드"); Set(wired, "Connected", true); Set(wired, "Supported", true);
        void Status(string name) { Set(main, "lookedAt", long.MaxValue / 2); Set(main, "wake", wired); Set(main, "lostAt", 0L); Call(main, "Sync"); Look(main, "main-" + name); }
        var seen = (System.Collections.IDictionary)server.GetType().GetField("lastSeen", All).GetValue(server);
        foreach (var p in (Array)Call(config, "List")) seen[p.GetType().GetProperty("Id").GetValue(p)] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        Status("no-outside");
        ((List<string>)config.GetType().GetProperty("RelayAddresses").GetValue(config)).Add("https://example");
        Status("not-armed");
        Set(wired, "Armed", true); Status("untested");
        Set(config, "WakeOk", "2026-01-01"); Status("good");
        Set(config, "WakeFailed", true); Status("test-failed"); Set(config, "WakeFailed", false);
        Set(main, "awake", true); Status("sleep-failed"); Set(main, "awake", false); Set(wired, "Connected", false); Set(config, "WakeOk", null); Status("nocable"); Set(wired, "Connected", true); Set(config, "WakeOk", "2026-01-01");
        Ai(config, "Claude", 5, true); Ai(config, "ChatGPT", 60 * 30, false); Set(config, "AiUrl", "https://pc-power-relay.tail1234.ts.net/mcp");
        Status("ais");
        // 다른 PC: 한 장소, 두 장소, 켜는 중과 실패, 집에 두는 폰의 배터리
        Pc(config, "작업실 PC", (string)config.GetType().GetProperty("PlaceId").GetValue(config), "우리 집"); Pc(config, "아이 방 PC", (string)config.GetType().GetProperty("PlaceId").GetValue(config), "우리 집");
        var views = (Array)Call(main.GetType().GetField("book", All).GetValue(main), "List");
        Set(views.GetValue(0), "On", true); Set(views.GetValue(1), "On", false);
        Status("pcs");
        Pc(config, "사무실 PC", "p2", "사무실"); Pc(config, "거실 PC", "p3", "우리 집");
        views = (Array)Call(main.GetType().GetField("book", All).GetValue(main), "List");
        Set(views.GetValue(0), "Goal", false); Set(views.GetValue(0), "Left", 8); Set(views.GetValue(1), "Goal", true); Set(views.GetValue(2), "Note", "late"); Set(views.GetValue(2), "On", false);
        Set(server, "Battery", 15); Set(server, "Charging", false);
        Status("pcs-places");
        Look((Form)Make("MoveDialog", main.Font, main.Icon), "move"); Look((Form)Make("MoreDialog", main.Font, main.Icon), "more"); Look((Form)Make("CutDialog", main.Font, main.Icon, "내 갤럭시 S24"), "cut");
        Set(config, "FirewallRefused", true); Status("firewall"); Set(config, "FirewallRefused", false);
        var versions = (System.Collections.IDictionary)server.GetType().GetField("appVersion", All).GetValue(server);
        foreach (var p in (Array)Call(config, "List")) versions[p.GetType().GetProperty("Id").GetValue(p)] = "0.1.1";
        Call(main, "Sync");
        Look(main, "main-old-apps");

        var font = main.Font; var icon = main.Icon;
        foreach (var role in new[] { "home", "carry" })
        {
            var r = Activator.CreateInstance(app.GetType("PcPower.Server+PairRequest"));
            Set(r, "Role", role); Set(r, "Name", "갤럭시 A6"); Set(r, "Number", "0482");
            var none = Array.CreateInstance(app.GetType("PcPower.PairedPhone"), 0);
            Look((Form)Make("PairDialog", font, icon, r, none, "우리 집"), "pair-" + role);
        }
        foreach (var x in new[] { "hibernate", "shutdown", "restart" }) { var by = Make("By"); by.GetType().GetField("Name").SetValue(by, "내 갤럭시 S24"); Look((Form)Make("Countdown", font, icon, x, by), "countdown-" + x); }
        Look((Form)Make("InstallDialog", font, icon), "install");
        Func<string, string> link = r => "http://192.168.123.100:47110/app?" + r;
        var some = (Array)Call(config, "List");
        foreach (var role in new[] { "home", "carry" }) Look((Form)Make("ConnectDialog", font, icon, role, null, false, link), "connect-" + role);
        Look((Form)Make("ConnectDialog", font, icon, "home", null, false, (Func<string, string>)(r => null)), "connect-offline");
        Look((Form)Make("TroubleDialog", font, icon, 500), "connect-trouble");
        Look((Form)Make("RenameDialog", font, icon, "거실 폰"), "rename");
        Look((Form)Make("ConnectDialog", font, icon, "home", some.GetValue(0), false, link), "connect-swap");
        Look((Form)Make("ConnectDialog", font, icon, "carry", null, true, link), "connect-update");
        Look((Form)Make("PhoneDialog", font, icon, some.GetValue(0), t("지금 연결됨"), true), "phone-home");
        Look((Form)Make("PhoneDialog", font, icon, some.GetValue(1), "", false), "phone-carry");
        foreach (var x in (Array)Call(config, "ListAis")) Look((Form)Make("AiDialog", font, icon, x), "ai-" + x.GetType().GetProperty("Name").GetValue(x));
        Look((Form)Make("AiConnectDialog", font, icon, "https://pc-power-relay.tail1234.ts.net/mcp"), "ai-connect");
        for (int i = 1; i < 4; i++) { var d = (Form)Make("AiConnectDialog", font, icon, "https://pc-power-relay.tail1234.ts.net/mcp"); Call(d, "Pick", i); Look(d, "ai-connect-" + i); }
        Look((Form)Make("NoticesDialog", font, icon), "notices");
        Look((Form)Make("ContactDialog", font, icon), "contact"); Look((Form)Make("PrivacyDialog", font, icon, true), "privacy-ask"); Look((Form)Make("PrivacyDialog", font, icon, false), "privacy");
        Look((Form)Make("SetupDialog", font, icon, @"C:\Users\아주긴사용자이름\AppData\Local\Programs\WakeRidge", null), "place"); { var d = (Form)Make("SetupDialog", font, icon, @"C:\x", null); Call(d, "Swap", true); Look(d, "installing"); Call(d, "Swap", false); }
        Look((Form)Make("NamesDialog", font, icon, config), "names");

        app.GetType("PcPower.Updater").GetField("note", All).SetValue(null, "새 버전이 준비됐어요.");
        app.GetType("PcPower.Updater").GetField("checkedAt", All).SetValue(null, 1L);
        Look((Form)Make("SettingsDialog", font, icon, config), "settings");
        Look((Form)Make("Ask", t("빠른 시작을 끌까요?\n\nPC가 조금 천천히 켜지지만, 폰으로는 더 잘 켜져요."), t("빠른 시작 끄기"), t("취소")), "ask");

        Look((Form)Make("ApplyingDialog", font, icon), "applying");
        Look((Form)Make("ChangesDialog", font, icon), "changes");
        for (int i = 0; i < 5; i++) Phone(config, "carry", "폰 " + i);
        Look((Form)Make("NamesDialog", font, icon, config), "names-many");
        app.GetType("PcPower.Updater").GetField("Ready", All).SetValue(null, "0.10.12");
        Call(main, "ShowUpdate");
        Look(main, "main-update");
        Look((Form)Make("SettingsDialog", font, icon, config), "settings-update");

        var wake = (Form)Make("WakeDialog", font, icon, config);
        foreach (var maker in new[] { "ASUSTeK COMPUTER INC.", "Micro-Star International Co., Ltd.", "Gigabyte Technology Co., Ltd.", "ASRock", "Dell Inc.", "LENOVO", "" })
        {
            var s = Make("WakeState");
            Set(s, "Card", "Realtek PCIe 2.5GbE Family Controller"); Set(s, "Connected", true); Set(s, "Supported", true); Set(s, "FastStartup", true);
            Set(s, "Maker", maker); Set(s, "Board", maker == "" ? "" : "PRIME B760M-A D4");
            wake.GetType().GetMethod("Show", new[] { s.GetType() }).Invoke(wake, new[] { s });
            Set(wake, "busy", true); // 이 컴퓨터를 살펴본 결과로 덮어쓰지 않게 한다.
            Look(wake, "wake-" + (maker + "none").Substring(0, 4).Trim());
        }
        Set(wake, "open", false);
        var fine = Make("WakeState"); Set(fine, "Card", "랜카드"); Set(fine, "Connected", true); Set(fine, "Supported", true); Set(fine, "Armed", true);
        wake.GetType().GetMethod("Show", new[] { fine.GetType() }).Invoke(wake, new[] { fine });
        Look(wake, "wake-fine");
        var empty = Make("WakeState");
        wake.GetType().GetMethod("Show", new[] { empty.GetType() }).Invoke(wake, new[] { empty });
        Look(wake, "wake-nocard");
        Console.WriteLine("배율 " + k + ": 넘치는 글자 " + bad + "곳");
        Environment.Exit(bad == 0 ? 0 : 1);
        return 0;
    }

    /// 처음 안내의 모든 화면
    static void Steps(object config, object server)
    {
        var main = (Form)Make("MainForm", config, server, false, false);
        var guide = main.GetType().GetField("guide", All).GetValue(main);
        void Step(int n, string name) { Set(config, "GuideStep", n); Set(guide, "Step", n); Set(guide, "looking", true); Call(guide, "Draw"); Look(main, "guide-" + name); }
        Step(0, "0-hello");
        Set(config, "Agreed", true); Step(0, "0-hello-again"); Set(config, "Agreed", false);
        Set(guide, "preparing", true); Call(guide, "Fill"); ((Label)guide.GetType().GetField("about", All).GetValue(guide)).Text = (string)app.GetType("PcPower.Words").GetMethod("L", All, null, new[] { typeof(string), typeof(object[]) }, null).Invoke(null, new object[] { "준비하고 있어요.\n잠시만 기다려 주세요.", new object[0] }); Look(main, "guide-0-preparing"); Set(guide, "preparing", false);
        Step(1, "1-checking");
        var state = Make("WakeState");
        var from = app.GetType("PcPower.PcCheck").GetMethod("From", All);
        void Check(string name, params object[] a) { Set(guide, "found", from.Invoke(null, a)); Set(guide, "shown", 4); Call(guide, "Draw"); Look(main, "guide-" + name); }
        Check("1-nocable", true, false, state, true);
        Set(state, "Card", "Realtek PCIe 2.5GbE Family Controller"); Set(state, "Connected", true);
        Check("1-unsupported", false, false, state, true);
        Set(state, "Supported", true);
        Check("1-fixable", true, true, state, false);
        Set(state, "Armed", true);
        Check("1-good", true, true, state, true);
        Func<string, string> link = r => "http://192.168.123.100:47110/app?" + r;
        var nobody = Array.CreateInstance(app.GetType("PcPower.PairedPhone"), 0);
        Call(guide, "Set", nobody, "", link);
        Step(2, "2-carry"); Step(3, "3-home"); Step(4, "4-test"); Set(guide, "Apart", (Func<bool>)(() => true)); Step(4, "4-move"); Set(guide, "Apart", (Func<bool>)(() => false));
        Phone(config, "home", "서랍 속 구형 갤럭시"); Phone(config, "carry", "내 갤럭시 S24");
        Call(guide, "Set", Call(config, "List"), "", link);
        Step(2, "2-carry-done"); Step(3, "3-home-done");
        Set(config, "WakeOk", "2026-01-01"); Step(4, "4-test-done"); Step(5, "5-done");
        foreach (var p in (Array)Call(config, "List")) Call(config, "Remove", p.GetType().GetProperty("Id").GetValue(p));
        Set(config, "WakeOk", null); Set(config, "Guided", true); Set(config, "Agreed", true);
        main.Hide();
        Look((Form)Make("UninstallDialog", main.Font, main.Icon, true), "uninstall"); Look((Form)Make("UninstallDialog", main.Font, main.Icon, false), "uninstall-portable");
    }

    static void Phone(object config, string role, string name)
    {
        var p = Make("PairedPhone");
        Set(p, "Id", Guid.NewGuid().ToString()); Set(p, "Phone", name); Set(p, "Role", role); Set(p, "Name", name); Set(p, "Key", "00");
        Call(config, "Add", p);
    }

    static void Pc(object config, string name, string placeId, string place)
    {
        var p = Make("Peer");
        Set(p, "By", "x"); Set(p, "Id", name); Set(p, "Kind", "pc"); Set(p, "Name", name); Set(p, "PlaceId", placeId); Set(p, "Place", place); Set(p, "Mode", "sleep"); Set(p, "Key", new string('0', 64));
        ((List<string>)p.GetType().GetProperty("Relays").GetValue(p)).Add("http://127.0.0.1:9");
        Call(config.GetType().GetProperty("Peers").GetValue(config), "Add", p);
    }

    static void Ai(object config, string name, int minutesAgo, bool did)
    {
        var a = Make("AiInfo");
        long at = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - minutesAgo * 60000L;
        Set(a, "Id", name); Set(a, "Name", name); Set(a, "Seen", at);
        if (did) for (int i = 0; i < 6; i++) { var d = Make("AiDid"); Set(d, "On", i % 2 == 0); Set(d, "At", at - i * 5000000L); Call(a.GetType().GetProperty("Did", All)?.GetValue(a) ?? a.GetType().GetField("Did", All).GetValue(a), "Add", d); }
        Call(config.GetType().GetProperty("Ais").GetValue(config), "Add", a);
    }

    static void Look(Form f, string name)
    {
        f.Show();
        Application.DoEvents();
        using (var b = new Bitmap(f.ClientSize.Width, f.ClientSize.Height))
        {
            using (var g = Graphics.FromImage(b)) { g.Clear(f.BackColor); Draw(g, f, 0, 0); }
            b.Save(System.IO.Path.Combine(folder, name + ".png"));
        }
        foreach (var c in Every(f)) Check(c, name);
    }

    static void Draw(Graphics g, Control parent, int x, int y)
    {
        foreach (Control c in parent.Controls.Cast<Control>().Reverse())
        {
            if (!c.Visible || c.Width < 1 || c.Height < 1) continue;
            using (var b = new Bitmap(c.Width, c.Height)) { c.DrawToBitmap(b, new Rectangle(0, 0, c.Width, c.Height)); g.DrawImageUnscaled(b, x + c.Left, y + c.Top); }
            var clip = g.Clip;
            g.IntersectClip(new Rectangle(x + c.Left, y + c.Top, c.Width, c.Height));
            Draw(g, c, x + c.Left, y + c.Top);
            g.Clip = clip;
        }
    }

    static IEnumerable<Control> Every(Control c) => c.Controls.Cast<Control>().Where(x => x.Visible).SelectMany(x => new[] { x }.Concat(Every(x)));

    static void Check(Control c, string where)
    {
        if (c.Parent != null && c.Parent.GetType().Name != "Scroller" && (c.Right > c.Parent.ClientSize.Width || c.Bottom > c.Parent.ClientSize.Height)) Bad(c, where, "칸을 벗어남");
        if (string.IsNullOrEmpty(c.Text) || c is TextBox) return;
        // 프로그램이 그릴 때와 같은 방법으로 잰다.
        if (c is Label l)
        {
            // 이름처럼 길이를 알 수 없는 글은 줄임표로 줄인다.
            if (l.AutoEllipsis && l.Height < 40 * k) return;
            int tall = Ui("HeightOf", c.Text, c.Font, c.Width);
            if (tall > c.Height + 1) Bad(c, where, "높이 " + tall + " > " + c.Height);
            return;
        }
        int width = Ui("WidthOf", c.Text, c.Font);
        if (width + (c is CheckBox ? 46 : 14) * k > c.Width) Bad(c, where, "너비 " + width + " > " + c.Width);
    }

    static int Ui(string name, params object[] args) => (int)app.GetType("PcPower.Ui").GetMethod(name, All, null, args.Select(x => x.GetType()).ToArray(), null).Invoke(null, args);

    static void Bad(Control c, string where, string why) { bad++; Console.WriteLine("  [" + where + "] '" + c.Text.Replace("\n", "/") + "' " + why); }
}
