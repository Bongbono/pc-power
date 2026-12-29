using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Reflection;
using System.Threading;
using System.Windows.Forms;
using static PcPower.Words;

namespace PcPower
{
    static class Program
    {
        public static readonly string Version = Assembly.GetExecutingAssembly().GetName().Version.ToString(3);
        /// 언어를 바꾸면 창을 새로 만들도록 프로그램을 다시 켠다.
        public static bool Again;
        /// 창을 닫은 뒤 바꿔 넣을 새 버전. 창이 숨어 있었으면 Hidden도 참
        public static string Update;
        public static bool Hidden;
        /// 처음 인사하는 창이 떠 있는 동안 또 켜지지 않게 한다. 그 뒤에는 서버가 같은 일을 한다.
        static Mutex only;

        [STAThread]
        static void Main(string[] args)
        {
            AppDomain.CurrentDomain.AssemblyResolve += (s, e) =>
                e.Name.StartsWith("QRCoder,") ? Assembly.Load(Resource("QRCoder.dll")) : null;
            Run(args);
        }

        public static byte[] Resource(string name)
        {
            using (var from = Assembly.GetExecutingAssembly().GetManifestResourceStream(name))
            using (var to = new MemoryStream()) { from.CopyTo(to); return to.ToArray(); }
        }

        static void Run(string[] args)
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.ThreadException += (s, e) => Util.Log("오류: " + e.Exception);

            Ui.UseTheme("auto");
            if (Array.IndexOf(args, "--uninstall") >= 0) { UseSaved(Config.Load()); Setup.Uninstall(); return; }
            if (!Setup.IsInstalled && !Setup.IsPortable) { Setup.Install(); return; }
            Updater.CleanUp(Application.ExecutablePath);
            bool withWindows = Array.IndexOf(args, "--tray") >= 0;
            Front.Allow();
            if (Tell("/local/show")) return;

            var config = Config.Load();
            UseSaved(config);
            // 전부터 여기서 쓰던 사람은 그대로 쓰게 두고, 처음 켤 때만 막는다.
            if (!Setup.CanAsk && !config.AskedFor(Setup.Me)) { Ask.Tell(null, L("폴더 이름에 % 글자가 있으면 쓸 수 없어요.\n다른 폴더로 옮긴 뒤 다시 열어 주세요.")); return; }
            bool hidden = Array.IndexOf(args, "--hidden") >= 0 || withWindows && config.StartHidden;
            var server = new Server(config);
            // 처음이면 인사부터 하고, "시작"을 누른 뒤에 관리자 확인을 받고 서버를 켠다.
            if (!config.Guided && config.GuideStep == 0 && config.List().Length == 0 && !config.FirewallAsked && !hidden)
            {
                only = new Mutex(true, "PcPower-" + Util.Hmac("00", Config.Dir).Substring(0, 16), out bool first);
                if (!first) return;
            }
            else
            {
                var bad = Prepare(config, server);
                if (bad != null) { Ask.Tell(null, bad); return; }
            }
            Power.Restore();
            server.Diary.Starts(withWindows, Power.DryRun ? 0 : Power.Up);
            Application.Run(new MainForm(config, server, hidden, Array.IndexOf(args, "--updated") >= 0));
            GC.KeepAlive(only);
            if (Update != null) 
            {
                server.Stop();
                // 창을 보고 있었으면 바꾸는 중이라고 알려 준다.
                var applying = Hidden ? null : new ApplyingDialog(Ui.Font(9.75f), Ui.Icon);
                applying?.Show();
                Updater.Swap(Application.ExecutablePath, Update, Hidden);
                applying?.Dispose();
                return;
            }
            if (!Again) return;
            server.Stop();
            Front.Start(Application.ExecutablePath);
        }

        static void UseSaved(Config config) { Ui.UseTheme(config.Theme); Words.UseLanguage(config.Language); }

        /// 이 자리에서 처음 켰으면 관리자 확인을 받고, 폰을 기다리기 시작한다. 시작하지 못했으면 이유를 돌려준다.
        public static string Prepare(Config config, Server server)
        {
            if (server.Started) return null;
            if (!config.AskedFor(Setup.Me))
            {
                if (!config.FirewallAsked) Setup.AutoStart = true;
                AllowFirewall(config, true);
            }
            Setup.Register(config);
            try { server.Start(); return null; }
            catch (SocketException e) { Util.Log("시작하지 못함: " + e.Message); return L("다른 프로그램 때문에 시작하지 못했어요. PC를 다시 시작해 보세요."); }
        }

        /// 지금 실행 중인 프로그램의 버전과 파일. 없으면 null. v0.1.4까지는 파일을 알려 주지 않는다.
        public static string Running() => About("version");
        public static string RunningFile() => About("file") ?? (Running() == null ? null : Setup.Installed);

        static string About(string what)
        {
            var text = Talk("/local/version");
            if (text == null) return null;
            try { return new System.Web.Script.Serialization.JavaScriptSerializer().Deserialize<Dictionary<string, string>>(text).TryGetValue(what, out var v) ? v : null; }
            catch (Exception e) when (e is ArgumentException || e is InvalidOperationException) { return null; }
        }

        public static bool Tell(string path) => Talk(path) != null;

        static string Talk(string path)
        {
            try
            {
                var r = (HttpWebRequest)WebRequest.Create("http://127.0.0.1:" + Server.Port + path);
                r.Method = "POST"; r.Proxy = null; r.Timeout = 1500; r.ContentLength = 0;
                r.Headers["X-PcPower-Local"] = "1";
                using (var a = r.GetResponse()) using (var t = new StreamReader(a.GetResponseStream())) return t.ReadToEnd();
            }
            catch (WebException) { return null; }
            catch (IOException) { return null; }
        }

        /// 폰의 연결을 허용한다. withWake면 랜카드의 켜기 설정도 맞추고, restart면 바로 적용되게 랜카드를 다시 켠다.
        public static bool AllowFirewall(Config config, bool withWake = false, bool restart = false)
        {
            if (!Setup.CanAsk) return false;
            // 내부망과 Tailscale 주소에서 오는 연결만 받는다.
            const string from = "remoteip=localsubnet,100.64.0.0/10";
            string rule = "netsh advfirewall firewall add rule name=\"PcPower\" dir=in action=allow profile=any " + from +
                          " program=\"" + Setup.Me + "\"";
            // 윈도우가 물었을 때 취소하면 막는 규칙이 남고, 그것이 허용보다 먼저라서 이 프로그램의 옛 규칙을 모두 지운다.
            string cmd = "/c netsh advfirewall firewall delete rule name=all dir=in program=\"" + Setup.Me + "\" & " + rule;
            // 처음 실행할 때는 관리자 확인을 한 번만 묻도록, 랜카드의 켜기 설정도 함께 맞춘다.
            string card = withWake ? WakeState.FirstCard() : null;
            if (card != null) cmd += " && (" + WakeState.FixCommand(card, restart) + " & exit 0)";
            bool ok = Admin(cmd, 60000);
            config.Allowed(Setup.Me, ok);
            return ok;
        }

        /// 시험할 때, 관리자 명령이 걸리는 시간(ms)을 흉내 낸다.
        static int Slow => int.TryParse(Environment.GetEnvironmentVariable("PCPOWER_SLOW"), out var ms) ? ms : 0;

        /// 사용자가 확인 창에서 '예'를 눌렀을 때 부른다. 화면 스레드가 아니다.
        public static Action Accepted;

        /// 관리자 확인을 받아 명령을 실행한다. 거절하거나 실패하면 거짓.
        public static bool Admin(string cmdArguments, int waitMs)
        {
            if (Power.DryRun) { Util.Log("관리자 명령: " + cmdArguments.Substring(0, Math.Min(200, cmdArguments.Length))); Accepted?.Invoke(); Thread.Sleep(Slow); return true; }
            try
            {
                using (var p = Process.Start(new ProcessStartInfo(Power.Tool("cmd.exe"), cmdArguments) { WorkingDirectory = Environment.SystemDirectory, Verb = "runas", UseShellExecute = true, WindowStyle = ProcessWindowStyle.Hidden }))
                {
                    Accepted?.Invoke();
                    p.WaitForExit(waitMs);
                    return p.HasExited && p.ExitCode == 0;
                }
            }
            catch (System.ComponentModel.Win32Exception) { return false; }
        }
    }
}
