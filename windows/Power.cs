using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using static PcPower.Words;

namespace PcPower
{
    public static class Power
    {
        [DllImport("powrprof.dll")]
        [return: MarshalAs(UnmanagedType.U1)]
        static extern bool IsPwrHibernateAllowed();

        public static bool DryRun => Environment.GetEnvironmentVariable("PCPOWER_DRYRUN") == "1";

        public static bool IsMode(string a) => a == "sleep" || a == "hibernate" || a == "shutdown";
        public static bool IsAction(string a) => IsMode(a) || a == "restart";

        public static string Label(string a) =>
            a == "sleep" ? L("절전") : a == "hibernate" ? L("최대 절전") : a == "restart" ? L("다시 시작") : L("끄기");

        public static bool CanHibernate => DryRun || IsPwrHibernateAllowed();

        /// 윈도우에 든 도구의 전체 경로. 이름만 쓰면 이 프로그램 옆에 있는 같은 이름의 파일이 먼저 실행될 수 있다.
        public static string Tool(string name) => System.IO.Path.Combine(Environment.SystemDirectory, name);

        /// 최대 절전은 윈도우에서 꺼져 있을 수 있다. 관리자 확인을 거쳐 켠다.
        public static bool EnableHibernate()
        {
            try
            {
                using (var p = Process.Start(new ProcessStartInfo(Tool("powercfg.exe"), "/hibernate on") { Verb = "runas", UseShellExecute = true, WindowStyle = ProcessWindowStyle.Hidden }))
                    p.WaitForExit(20000);
            }
            catch (System.ComponentModel.Win32Exception) { }
            return CanHibernate;
        }

        /// 하지 못했으면 거짓
        public static bool Run(string action, bool force)
        {
            Util.Log("실행: " + action);
            if (action == "sleep" || action == "hibernate") { System.Threading.ThreadPool.QueueUserWorkItem(_ => Suspend(action)); return true; }
            if (DryRun) return true;
            // /t 0 은 저장하지 않은 앱이 종료를 막을 수 있게 한다. /f 를 붙이면 강제로 닫는다.
            var args = (action == "restart" ? "/r" : "/s") + " /t 0" + (force ? " /f" : "");
            Process.Start(new ProcessStartInfo(Tool("shutdown.exe"), args) { UseShellExecute = false, CreateNoWindow = true });
            return true;
        }

        // ---- 절전 ----

        /// 절전이나 최대 절전에 정말 들어갔다가 깨어났으면 참, 끝내 들어가지 못했으면 거짓으로 부른다. 화면 스레드가 아니다.
        public static event Action<bool> Suspended;

        [DllImport("powrprof.dll")] static extern uint PowerGetActiveScheme(IntPtr root, out IntPtr scheme);
        [DllImport("powrprof.dll")] static extern uint PowerSetActiveScheme(IntPtr root, ref Guid scheme);
        [DllImport("powrprof.dll")] static extern uint PowerReadACValueIndex(IntPtr root, ref Guid scheme, ref Guid group, ref Guid setting, out uint value);
        [DllImport("powrprof.dll")] static extern uint PowerReadDCValueIndex(IntPtr root, ref Guid scheme, ref Guid group, ref Guid setting, out uint value);
        [DllImport("powrprof.dll")] static extern uint PowerWriteACValueIndex(IntPtr root, ref Guid scheme, ref Guid group, ref Guid setting, uint value);
        [DllImport("powrprof.dll")] static extern uint PowerWriteDCValueIndex(IntPtr root, ref Guid scheme, ref Guid group, ref Guid setting, uint value);
        [DllImport("kernel32.dll")] static extern IntPtr LocalFree(IntPtr memory);
        [DllImport("kernel32.dll")] static extern bool QueryUnbiasedInterruptTime(out ulong time);
        [DllImport("kernel32.dll")] static extern ulong GetTickCount64();

        /// 전원 설정의 절전 묶음과, 그 안의 "자리 비움 모드 정책 허용"
        const string SleepGroup = "238c9fa8-0aad-41ed-83f4-97be242c8f20", AwaySetting = "25dfa149-5dd1-4736-b5ab-e8a37b5b8187";

        /// 다른 프로그램이 "자리 비움 모드"를 요청해 두면 윈도우는 절전 대신 화면만 끈다.
        /// 어떤 프로그램이 요청했든 진짜 절전이 되게, 절전하는 동안만 그 모드를 허용하지 않는다. 깨어나면 원래대로 돌려놓는다.
        class NoAwayMode : IDisposable
        {
            Guid scheme, group = new Guid(SleepGroup), away = new Guid(AwaySetting);
            uint ac, dc;
            readonly bool changed;
            public NoAwayMode()
            {
                if (PowerGetActiveScheme(IntPtr.Zero, out var at) != 0) return;
                scheme = (Guid)Marshal.PtrToStructure(at, typeof(Guid));
                LocalFree(at);
                if (PowerReadACValueIndex(IntPtr.Zero, ref scheme, ref group, ref away, out ac) != 0 || PowerReadDCValueIndex(IntPtr.Zero, ref scheme, ref group, ref away, out dc) != 0) { Util.Log("자리 비움 모드 설정을 읽지 못함"); return; }
                if (ac == 0 && dc == 0) return;
                // 자는 동안 전원이 끊기면 다음에 켤 때 돌려놓을 수 있게 적어 둔다.
                System.IO.File.WriteAllText(Saved, scheme + " " + ac + " " + dc);
                uint bad = Write(0, 0);
                changed = true;
                if (bad != 0) Util.Log("자리 비움 모드 설정을 바꾸지 못함: " + bad);
            }
            NoAwayMode(string[] saved) { scheme = new Guid(saved[0]); ac = uint.Parse(saved[1]); dc = uint.Parse(saved[2]); changed = true; }
            static string Saved => System.IO.Path.Combine(Config.Dir, "away.txt");
            public static void Restore()
            {
                try { if (System.IO.File.Exists(Saved)) new NoAwayMode(System.IO.File.ReadAllText(Saved).Split(' ')).Dispose(); }
                catch (Exception e) { Util.Log("자리 비움 모드 설정을 돌려놓지 못함: " + e.Message); }
            }
            uint Write(uint a, uint d)
            {
                uint x = PowerWriteACValueIndex(IntPtr.Zero, ref scheme, ref group, ref away, a), y = PowerWriteDCValueIndex(IntPtr.Zero, ref scheme, ref group, ref away, d);
                if (x != 0 || y != 0) return x != 0 ? x : y;
                // 사용자가 그 사이에 다른 전원 구성으로 바꿨으면 건드리지 않는다.
                if (PowerGetActiveScheme(IntPtr.Zero, out var at) != 0) return 1;
                var now = (Guid)Marshal.PtrToStructure(at, typeof(Guid));
                LocalFree(at);
                return now == scheme ? PowerSetActiveScheme(IntPtr.Zero, ref scheme) : 0;
            }
            /// 사용자가 "해결하기"로 아예 꺼 두었으면 그대로 둔다.
            public void Dispose()
            {
                if (!changed) return;
                if (!KeepAwayOff) Write(ac, dc);
                System.IO.File.Delete(Saved);
            }
        }
        public static volatile bool KeepAwayOff;
        /// 지난번에 자는 동안 전원이 끊겨 돌려놓지 못한 설정이 있으면 돌려놓는다.
        public static void Restore() { if (!DryRun) NoAwayMode.Restore(); }

        /// 관리자 확인을 받아 자리 비움 모드를 계속 허용하지 않게 한다. 절전하는 동안만 바꾸는 것으로 안 될 때 쓴다.
        public static bool AwayModeOff()
        {
            string set = "powercfg /set{0}valueindex SCHEME_CURRENT " + SleepGroup + " " + AwaySetting + " 0";
            return Program.Admin("/c " + string.Format(set, "ac") + " && " + string.Format(set, "dc") + " && powercfg /setactive SCHEME_CURRENT", 20000);
        }

        /// 잠들어 있던 시간(ms). 앞의 시계는 자는 동안에도 가고 뒤의 시계는 멈춘다.
        static long Asleep() { QueryUnbiasedInterruptTime(out var awake); return (long)GetTickCount64() - (long)(awake / 10000); }

        /// 윈도우가 켜진 뒤로 지난 시간(ms). 자는 동안에도 간다.
        public static long Up => (long)GetTickCount64();

        static int trying;
        static void Suspend(string action)
        {
            if (System.Threading.Interlocked.Exchange(ref trying, 1) == 1) return;
            bool slept = false;
            try
            {
                if (DryRun) { slept = Environment.GetEnvironmentVariable("PCPOWER_STAYAWAKE") != "1"; return; }
                using (new NoAwayMode())
                    for (int go = 0; go < 2 && !slept; go++)
                    {
                        long before = Asleep();
                        if (!Application.SetSuspendState(action == "sleep" ? PowerState.Suspend : PowerState.Hibernate, false, false)) Util.Log(Label(action) + " 요청이 거절됨");
                        // 진짜로 잠들면 깨어난 뒤에야 여기부터 이어진다. 화면만 꺼졌으면 잠든 시간이 늘지 않는다.
                        // 요즘 노트북의 절전은 시계가 멈추지 않는 대신 프로그램이 멈추므로, 0.5초를 쉬었는데 훨씬 오래 지났는지도 본다.
                        for (int i = 0; i < 30 && !slept; i++)
                        {
                            ulong at = GetTickCount64();
                            System.Threading.Thread.Sleep(500);
                            slept = Asleep() - before > 1500 || GetTickCount64() - at > 8000;
                        }
                    }
            }
            catch (Exception e) { Util.Log("절전 오류: " + e.Message); }
            finally
            {
                trying = 0;
                Util.Log(slept ? "절전에서 깨어남" : "절전에 들어가지 못함: " + action);
                Suspended?.Invoke(slept);
            }
        }
    }
}
