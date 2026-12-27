using System;
using System.Collections.Generic;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;

namespace PcPower
{
    /// 설정 파일에서 폰과 PC의 열쇠가 든 칸을 윈도우의 잠금(DPAPI)으로 잠근다. 이 PC의 이 사용자만 열 수 있어, 파일을 복사해 가도 쓸 수 없다.
    static class Vault
    {
        /// 잠그는 칸들(Config의 이름)
        public static readonly string[] Parts = { "Phones", "Room", "Peers", "Errands", "Gifts" };
        static readonly byte[] Use = Encoding.ASCII.GetBytes("WakeRidge config 1");

        /// 시험할 때, 저장된 것을 시험 코드가 읽을 수 있게 잠그지 않는다.
        public static bool Off => Config.Moved && Environment.GetEnvironmentVariable("PCPOWER_PLAIN") == "1";

        /// 잠그지 못하거나 다시 열리지 않으면 null. 그때는 잠그지 않고 저장해야 연결을 잃지 않는다.
        public static string Close(string text)
        {
            try
            {
                var closed = Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(text), Use, DataProtectionScope.CurrentUser));
                if (Once(closed) == text) return closed;
                Util.Log("설정을 잠갔지만 다시 열리지 않음");
            }
            catch (Exception e) when (!(e is OutOfMemoryException)) { Util.Log("설정을 잠그지 못함: " + e.Message); }
            return null;
        }

        /// 다른 PC나 다른 사용자가 잠근 것이면 null
        public static Dictionary<string, object> Open(string closed)
        {
            for (int i = 0; ; i++)
                try { return new JavaScriptSerializer().Deserialize<Dictionary<string, object>>(Once(closed)); }
                catch (Exception e) when (!(e is OutOfMemoryException))
                {
                    if (i == 3) { Util.Log("잠긴 설정을 열지 못함: " + e.Message); return null; }
                    Thread.Sleep(300);
                }
        }

        static string Once(string closed) => Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(closed), Use, DataProtectionScope.CurrentUser));
    }
}
