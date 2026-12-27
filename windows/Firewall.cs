using System;
using System.Collections;
using System.Reflection;

namespace PcPower
{
    /// 윈도우 방화벽이 지금 이 프로그램으로 오는 연결을 막는지 살펴본다. 읽기만 하므로 관리자 확인이 필요 없다.
    static class Firewall
    {
        /// 막고 있으면 참, 막지 않으면 거짓. 알 수 없으면 null
        public static bool? Blocks()
        {
            if (Power.DryRun) return null;
            try
            {
                var policy = Activator.CreateInstance(Type.GetTypeFromProgID("HNetCfg.FwPolicy2", true));
                int now = Convert.ToInt32(Get(policy, "CurrentProfileTypes"));
                bool on = false;
                foreach (int kind in new[] { 1, 2, 4 }) // 도메인, 개인, 공용 네트워크
                    if ((now & kind) != 0 && (bool)Get(policy, "FirewallEnabled", kind)) on = true;
                // 다른 보안 프로그램이 대신 맡고 있으면 여기서는 알 수 없다.
                if (!on) return null;
                bool allowed = false;
                foreach (var rule in (IEnumerable)Get(policy, "Rules"))
                {
                    if (!(Get(rule, "ApplicationName") is string app) || !string.Equals(Environment.ExpandEnvironmentVariables(app), Setup.Me, StringComparison.OrdinalIgnoreCase)) continue;
                    if (Convert.ToInt32(Get(rule, "Direction")) != 1 || !(bool)Get(rule, "Enabled") || (Convert.ToInt32(Get(rule, "Profiles")) & now) == 0) continue;
                    if (Convert.ToInt32(Get(rule, "Action")) == 0) return true; // 막는 규칙이 허용하는 규칙보다 먼저다.
                    allowed = true;
                }
                return !allowed;
            }
            catch (Exception e) { Util.Log("방화벽을 살펴보지 못함: " + e.Message); return null; }
        }

        static object Get(object o, string name, params object[] args) => o.GetType().InvokeMember(name, BindingFlags.GetProperty, null, o, args);
    }
}
