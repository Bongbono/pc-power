using System;
using System.Diagnostics;
using System.Runtime.InteropServices;

namespace PcPower
{
    /// 윈도우는 사용자가 쓰고 있지 않은 프로그램이 창을 맨 앞에 띄우지 못하게 막는다. 사용자가 쓰고 있던 프로그램이 허락하면 된다.
    static class Front
    {
        const int Anyone = -1;

        /// 우리 프로그램을 새로 켜고, 그 창이 앞에 나올 수 있게 한다.
        public static Process Start(string exe, string arguments = "")
        {
            var p = Process.Start(exe, arguments);
            if (p != null) Try(() => AllowSetForegroundWindow(p.Id));
            return p;
        }

        /// 이미 켜져 있는 우리 프로그램에 창을 열어 달라고 하기 전에 부른다.
        public static void Allow() => Try(() => AllowSetForegroundWindow(Anyone));

        /// 다른 프로그램의 창을 앞으로 부른다.
        public static void Bring(IntPtr window) => Try(() => SetForegroundWindow(window));

        /// 시험할 때 쓰는 리눅스(Mono)에는 이 기능이 없다.
        static void Try(Func<bool> call) { try { call(); } catch (Exception e) when (e is DllNotFoundException || e is EntryPointNotFoundException) { } }

        [DllImport("user32.dll")] static extern bool AllowSetForegroundWindow(int process);
        [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr window);
    }
}
