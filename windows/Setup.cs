using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.ComTypes;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;
using static PcPower.Words;

namespace PcPower
{
    /// 설치와 제거. 관리자 권한 없이 사용자 폴더에 설치한다.
    /// 실행 파일은 하나뿐이고, 옆에 portable.txt가 있으면 설치하지 않고 그 자리에서 쓴다.
    static class Setup
    {
        const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
        /// 프로그램 이름이 바뀌어도 같은 프로그램으로 이어지도록 이 이름들은 바꾸지 않는다.
        const string Id = "PcPower", ListKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\" + Id;
        const string ExeName = Id + ".exe";
        static string installed;
        /// 설치한 자리. 예전 버전은 설정 폴더에 설치했으므로 거기 있으면 그 자리를 그대로 쓴다.
        public static string Installed => installed ?? (installed = Find());
        static string Find()
        {
            string old = Path.Combine(Config.Dir, ExeName);
            if (Config.Moved || File.Exists(old)) return old;
            try
            {
                using (var k = Registry.CurrentUser.OpenSubKey(ListKey))
                    if (k?.GetValue("InstallLocation") is string folder && File.Exists(Path.Combine(folder, ExeName))) return Path.Combine(folder, ExeName);
            }
            catch (Exception e) when (e is ArgumentException || e is IOException || e is UnauthorizedAccessException || e is System.Security.SecurityException) { }
            return Path.Combine(Usual, ExeName);
        }
        /// 관리자 권한 없이 설치하는 프로그램들이 보통 쓰는 폴더
        static string Usual => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "WakeRidge");
        static string Folder => Path.GetDirectoryName(Installed);

        /// 고른 폴더 안의 설치할 자리. 다른 파일과 섞이지 않게 전용 폴더를 만든다.
        public static string Inside(string picked) =>
            string.Equals(Path.GetFileName(picked.TrimEnd('\\', '/')), "WakeRidge", StringComparison.OrdinalIgnoreCase) ? picked : Path.Combine(picked, "WakeRidge");

        /// 이 프로그램의 자리를 관리자 명령에 적어도 되면 참. %는 그 안에서 다른 글자로 바뀐다.
        public static bool CanAsk => !Me.Contains("%");

        /// 이 폴더에 설치할 수 있으면 참. 관리자만 쓸 수 있는 폴더와 네트워크, USB처럼 없어질 수 있는 곳은 안 된다.
        public static bool CanUse(string folder)
        {
            // %는 관리자 확인을 받는 명령 안에서 다른 글자로 바뀐다.
            if (folder.Contains("%") || folder.StartsWith(@"\\", StringComparison.Ordinal)) return false;
            try
            {
                if (new DriveInfo(Path.GetPathRoot(folder)).DriveType != DriveType.Fixed) return false;
                bool made = !Directory.Exists(folder);
                Directory.CreateDirectory(folder);
                var trial = Path.Combine(folder, Path.GetRandomFileName());
                File.WriteAllText(trial, "");
                File.Delete(trial);
                if (made) Directory.Delete(folder);
                return true;
            }
            catch (Exception e) when (e is ArgumentException || e is NotSupportedException || e is IOException || e is UnauthorizedAccessException || e is System.Security.SecurityException) { return false; }
        }
        public static string Me => Application.ExecutablePath;
        static bool Same(string a, string b) => string.Equals(Path.GetFullPath(a), Path.GetFullPath(b), StringComparison.OrdinalIgnoreCase);
        public static bool IsInstalled => Same(Me, Installed);
        public static bool IsPortable => !IsInstalled && File.Exists(Path.Combine(Path.GetDirectoryName(Me), "portable.txt"));

        /// 처음이면 설치할 곳을 묻고, 그 폴더에 복사해 두고 그쪽을 실행한다. 새 버전도 같은 방법으로 덮어쓴다.
        /// 끝날 때까지 창을 닫지 않는다. 진행 중인 것을 보여 주고, 새로 켠 프로그램의 창이 다른 창 뒤로 가지 않게 한다.
        public static void Install()
        {
            var there = VersionOf(Installed);
            using (var d = new SetupDialog(Ui.Font(9.75f), Ui.Icon, Folder, there == null ? null : Newer(there) ? L("업데이트하고 있어요") : L("WakeRidge를 열고 있어요"))) d.ShowDialog();
        }

        /// 예전에 받은 파일을 다시 열어도 그사이 업데이트한 프로그램을 되돌리지 않는다.
        static bool Newer(Version there) => there <= Assembly.GetExecutingAssembly().GetName().Version && !SameFile(Me, Installed);

        /// 이 폴더에 설치하고 실행한다. 화면 스레드가 아닌 곳에서 부른다. 새로 켠 프로그램을 돌려준다.
        public static Process Place(string folder)
        {
            installed = Path.Combine(folder, ExeName);
            var there = VersionOf(Installed);
            bool copy = there == null || Newer(there);
            var running = Program.RunningFile();
            if (running != null && (copy || !Same(running, Installed))) // 포터블로 쓰던 것도 끝내고 설정을 이어받는다.
            {
                Program.Tell("/local/quit");
                for (int i = 0; i < 40 && Program.Running() != null; i++) Thread.Sleep(250);
            }
            if (copy)
            {
                Directory.CreateDirectory(Folder);
                Retry(() => File.Copy(Me, Installed, true));
                // 인터넷에서 받았다는 표시가 복사본에 남으면 켤 때마다 확인 창이 나온다.
                DeleteMark(Installed + ":Zone.Identifier");
            }
            using (var k = Registry.CurrentUser.CreateSubKey(ListKey)) k.SetValue("InstallLocation", Folder); // 새로 켜진 프로그램이 자기 자리를 알 수 있게 먼저 적는다.
            return Front.Start(Installed);
        }

        /// 켠 프로그램의 창이 나올 때까지 기다려 앞으로 부른다. 처음 켤 때는 백신이 살펴보느라 몇 초 걸리기도 한다.
        /// 이미 켜져 있던 프로그램이 창을 열면, 새로 켠 것은 바로 끝난다.
        public static void Await(Process p)
        {
            for (int i = 0; p != null && i < 300 && !p.HasExited; i++)
            {
                p.Refresh();
                if (p.MainWindowHandle != IntPtr.Zero) { Front.Bring(p.MainWindowHandle); return; }
                Thread.Sleep(100);
            }
        }

        [DllImport("kernel32.dll", EntryPoint = "DeleteFileW", CharSet = CharSet.Unicode)]
        static extern bool DeleteFileW(string path);
        static void DeleteMark(string path) { try { DeleteFileW(path); } catch (Exception e) when (e is DllNotFoundException || e is EntryPointNotFoundException) { } }

        static void Retry(Action work)
        {
            for (int i = 0; ; i++)
                try { work(); return; } catch (Exception e) when (i < 20 && (e is IOException || e is UnauthorizedAccessException)) { Thread.Sleep(250); }
        }

        static Version VersionOf(string exe)
        {
            if (!File.Exists(exe)) return null;
            try { return AssemblyName.GetAssemblyName(exe).Version; }
            catch (BadImageFormatException) { return null; }
        }

        static bool SameFile(string a, string b)
        {
            using (var h = System.Security.Cryptography.SHA256.Create()) using (var x = File.OpenRead(a)) using (var y = File.OpenRead(b))
                return x.Length == y.Length && Util.Hex(h.ComputeHash(x)) == Util.Hex(h.ComputeHash(y));
        }

        // ---- 윈도우와 함께 시작 ----

        static string Starts { get { using (var k = Registry.CurrentUser.OpenSubKey(RunKey)) return k?.GetValue(Id) as string; } }

        public static bool AutoStart
        {
            get => Starts != null;
            set
            {
                using (var k = Registry.CurrentUser.CreateSubKey(RunKey))
                    if (value) k.SetValue(Id, "\"" + Me + "\" --tray");
                    else k.DeleteValue(Id, false);
            }
        }

        /// 켜질 때마다 부른다. 옮겨진 자리와 새 이름, 새 버전을 윈도우에 알린다.
        public static void Register(Config config)
        {
            try
            {
                // 설치한 프로그램이 먼저다. 포터블은 자동 실행하던 파일이 없어졌을 때만 이어받는다.
                var starts = Starts;
                if (starts != null && !starts.StartsWith("\"" + Me + "\"", StringComparison.OrdinalIgnoreCase) && (IsInstalled || !File.Exists(starts.Split('"')[1]))) AutoStart = true;
                if (!IsInstalled) return;
                string name = AppName, menu = Environment.GetFolderPath(Environment.SpecialFolder.Programs), link = Path.Combine(menu, name + ".lnk");
                using (var k = Registry.CurrentUser.CreateSubKey(ListKey))
                {
                    k.SetValue("DisplayName", name);
                    k.SetValue("DisplayVersion", Program.Version);
                    k.SetValue("DisplayIcon", Installed);
                    k.SetValue("Publisher", name);
                    k.SetValue("InstallLocation", Folder);
                    k.SetValue("UninstallString", "\"" + Installed + "\" --uninstall");
                    k.SetValue("EstimatedSize", (int)(new FileInfo(Installed).Length / 1024), RegistryValueKind.DWord);
                    k.SetValue("NoModify", 1, RegistryValueKind.DWord);
                    k.SetValue("NoRepair", 1, RegistryValueKind.DWord);
                }
                if (config.Shortcut != name || !File.Exists(link))
                {
                    if (config.Shortcut != null && config.Shortcut != name) File.Delete(Path.Combine(menu, config.Shortcut + ".lnk"));
                    MakeLink(link);
                    config.Shortcut = name;
                    config.Save();
                }
            }
            catch (Exception e) { Util.Log("시작 메뉴와 제거 목록에 넣지 못함: " + e.Message); }
        }

        static void MakeLink(string path)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            var link = (IShellLink)new ShellLink();
            link.SetPath(Installed);
            link.SetWorkingDirectory(Folder);
            ((IPersistFile)link).Save(path, true);
        }

        [ComImport, Guid("00021401-0000-0000-C000-000000000046")]
        class ShellLink { }

        /// 앞의 차례가 맞아야 하므로 쓰지 않는 것도 자리를 지킨다.
        [ComImport, Guid("000214F9-0000-0000-C000-000000000046"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        interface IShellLink
        {
            void GetPath(IntPtr file, int size, IntPtr data, uint flags);
            void GetIDList(out IntPtr list);
            void SetIDList(IntPtr list);
            void GetDescription(IntPtr name, int size);
            void SetDescription([MarshalAs(UnmanagedType.LPWStr)] string name);
            void GetWorkingDirectory(IntPtr dir, int size);
            void SetWorkingDirectory([MarshalAs(UnmanagedType.LPWStr)] string dir);
            void GetArguments(IntPtr args, int size);
            void SetArguments([MarshalAs(UnmanagedType.LPWStr)] string args);
            void GetHotkey(out short key);
            void SetHotkey(short key);
            void GetShowCmd(out int show);
            void SetShowCmd(int show);
            void GetIconLocation(IntPtr path, int size, out int index);
            void SetIconLocation([MarshalAs(UnmanagedType.LPWStr)] string path, int index);
            void SetRelativePath([MarshalAs(UnmanagedType.LPWStr)] string path, uint reserved);
            void Resolve(IntPtr window, uint flags);
            void SetPath([MarshalAs(UnmanagedType.LPWStr)] string file);
        }

        // ---- 제거 ----

        /// 지금 이 파일을 지운다. 설치한 것이면 윈도우에 등록한 것도 지우고, 포터블이면 그 폴더의 우리 파일만 지운다.
        public static void Uninstall()
        {
            // 포터블만 지울 때, 설치한 프로그램이 쓰는 설정은 건드리지 않는다.
            bool all, shared = !IsInstalled && File.Exists(Installed);
            using (var d = new UninstallDialog(Ui.Font(9.75f), Ui.Icon, !shared)) { d.ShowDialog(); if (!d.Agreed) return; all = d.All; }
            try
            {
                var running = Program.RunningFile();
                if (running != null && (!shared || Same(running, Me)))
                {
                    Program.Tell("/local/quit");
                    for (int i = 0; i < 40 && Program.Running() != null; i++) Thread.Sleep(250);
                }
                var config = Config.Load();
                if ((Starts ?? "").StartsWith("\"" + Me + "\"", StringComparison.OrdinalIgnoreCase)) AutoStart = false;
                if (IsInstalled)
                {
                    if (config.Shortcut != null) File.Delete(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), config.Shortcut + ".lnk"));
                    Registry.CurrentUser.DeleteSubKeyTree(ListKey, false);
                    config.Shortcut = null;
                }
                if (CanAsk) Program.Admin("/c netsh advfirewall firewall delete rule name=\"PcPower\" program=\"" + Me + "\"", 30000);
                config.FirewallPaths.Remove(Me);
                if (!shared) config.FirewallAsked = false;
                config.Save();
                if (!shared) foreach (var f in new[] { "update", "log.txt", "away.txt", "diary.json" }) Clean(Path.Combine(Config.Dir, f));
                if (all) foreach (var f in Directory.GetFiles(Config.Dir, "config.json*")) Clean(f);
                string folder = Path.GetDirectoryName(Me);
                if (!IsInstalled) Clean(Path.Combine(folder, "portable.txt"));
                Ask.Tell(null, L("삭제했어요."));
                if (!CanAsk) return; // 이름에 %가 있으면 명령이 다른 파일을 가리킬 수 있어, 프로그램 파일은 남겨 둔다.
                // 실행 중인 자기 자신은 지울 수 없어서, 끝난 뒤에 지우게 한다. 폴더는 비어 있을 때만 지워진다.
                Process.Start(new ProcessStartInfo(Power.Tool("cmd.exe"), "/c ping -n 4 127.0.0.1 >nul & del /q \"" + Me + "\" & rmdir \"" + folder + "\"" + (all && !Config.Dir.Contains("%") ? " & rmdir \"" + Config.Dir + "\"" : ""))
                    { UseShellExecute = false, CreateNoWindow = true, WorkingDirectory = Path.GetTempPath() });
            }
            catch (Exception e) { Ask.Tell(null, L("삭제하지 못했어요.") + "\n" + e.Message); }
        }

        static void Clean(string path)
        {
            try { if (Directory.Exists(path)) Directory.Delete(path, true); else File.Delete(path); } catch (Exception e) when (e is IOException || e is UnauthorizedAccessException) { }
        }
    }

    /// 처음 설치할 때 설치할 곳을 보여 주고 바꿀 수 있게 한다. "설치"를 누르면 같은 창이 "설치하는 중"으로 바뀐다.
    /// doing이 있으면 이미 설치한 자리에 하는 것이라 묻지 않고 바로 시작한다.
    class SetupDialog : Dialog
    {
        readonly Panel ask = new Panel(), work = new Panel();
        readonly TextBox where;
        bool busy;

        public SetupDialog(Font font, Icon icon, string folder, string doing) : base(font, icon, 460, 232)
        {
            int y = Intro(L("WakeRidge를 설치할게요"), "");
            Say(L("설치할 곳"), 24, y + 8, 300, 22);
            where = Box("", 24, y + 42, 412);
            where.ReadOnly = true; where.MaxLength = 0; where.TabStop = false; where.Text = folder;
            Button(L("바꾸기"), false, () =>
            {
                using (var d = new FolderBrowserDialog { Description = L("설치할 폴더를 고르세요"), ShowNewFolderButton = true })
                {
                    if (d.ShowDialog(this) != DialogResult.OK) return;
                    var next = Setup.Inside(d.SelectedPath);
                    if (Setup.CanUse(next)) where.Text = next; else Ask.Tell(this, L("이 폴더에는 설치할 수 없어요.\n다른 폴더를 골라 주세요."));
                }
            }, 344, y, 92, 34);
            var go = Wide(L("설치"), Begin, y + 92, true);
            Gather(ask);

            Put(new Spinner(), 210, 48, 40, 40);
            Head(doing ?? L("설치하는 중이에요"), 24, 108, 412, 32).TextAlign = ContentAlignment.MiddleCenter;
            Middle(L("잠시만 기다려 주세요. 끝나면 저절로 열려요."), 148, 24);
            Gather(work);
            work.Visible = false;
            ActiveControl = go;
            Fit();
            if (doing != null) { Swap(true); Shown += (s, e) => Begin(); }
        }

        /// 지금까지 놓은 부품들을 한 장에 모은다.
        void Gather(Panel page)
        {
            page.SetBounds(0, 0, ClientSize.Width, ClientSize.Height); page.BackColor = Ui.Back;
            foreach (var c in Controls.Cast<Control>().Where(c => !(c is Panel)).ToArray()) page.Controls.Add(c);
            Controls.Add(page);
        }

        void Swap(bool working) { busy = working; work.Visible = working; ask.Visible = !working; }

        void Begin()
        {
            Swap(true);
            var folder = where.Text;
            new Thread(() =>
            {
                string bad = null;
                try { Setup.Await(Setup.Place(folder)); }
                catch (Exception e) { bad = e.Message; Util.Log("설치하지 못함: " + e); }
                BeginInvoke((Action)(() =>
                {
                    if (bad != null) { Ask.Tell(this, L("설치하지 못했어요.") + "\n" + bad); Swap(false); return; } // 다른 폴더를 골라 다시 할 수 있다.
                    busy = false;
                    Close();
                }));
            }) { IsBackground = true }.Start();
        }

        /// 설치하는 도중에는 닫히지 않는다. 윈도우를 끌 때는 막지 않는다.
        protected override void OnFormClosing(FormClosingEventArgs e) { if (busy && e.CloseReason == CloseReason.UserClosing) e.Cancel = true; base.OnFormClosing(e); }
    }

    class UninstallDialog : Dialog
    {
        public bool Agreed, All;

        public UninstallDialog(Font font, Icon icon, bool settings) : base(font, icon, 440, 218)
        {
            Head(L("WakeRidge를 삭제할까요?"), 24, 20, 392, 32);
            Say(settings ? L("삭제하면 폰으로 이 PC를 켜거나 끌 수 없어요.") : L("이 포터블 프로그램만 지워요. 설치한 프로그램은 그대로 쓸 수 있어요."), 24, 58, 392, 40);
            var all = Put(new Switch { Text = L("폰 연결과 설정도 지우기") }, 24, 106, 392, 26);
            all.Visible = settings;
            Button(L("삭제"), true, () => { Agreed = true; All = all.Checked; Close(); }, 124, 154, 142, 42);
            CancelButton = Button(L("취소"), false, Close, 274, 154, 142, 42);
            Fit();
        }
    }
}
