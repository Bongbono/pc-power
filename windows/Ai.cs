using System;
using System.Collections.Generic;
using System.Linq;
using System.Windows.Forms;
using Microsoft.Win32;
using static PcPower.Words;

namespace PcPower
{
    /// 집에 두는 폰이 알려 준, 이 PC를 다룰 수 있는 AI 하나
    public class AiInfo
    {
        public string Id { get; set; }
        public string Name { get; set; }
        /// 집에 두는 폰의 주소가 바뀌어 AI에 새 주소를 넣어야 하면 참
        public bool Old { get; set; }
        /// 마지막으로 상태를 본 시각
        public long Seen { get; set; }
        public List<AiDid> Did { get; set; } = new List<AiDid>();
    }
    public class AiDid { public bool On { get; set; } public long At { get; set; } }

    /// PC에서 누른 일. 집에 두는 폰이 받아 가서 하고, 다음 목록에 나타나면 지운다. Name이 null이면 연결 끊기
    public class AiOrder { public string Id { get; set; } public string Name { get; set; } }

    static class Ai
    {
        public static string Ago(long at)
        {
            var m = (Server.NowMs() - at) / 60000;
            return m < 1 ? L("방금 전") : m < 60 ? L("{0}분 전", m) : m < 1440 ? L("{0}시간 전", m / 60) : L("{0}일 전", m / 1440);
        }

        public static string Last(AiInfo a)
        {
            var d = a.Did.OrderByDescending(x => x.At).FirstOrDefault();
            if (d != null && d.At >= a.Seen) return d.On ? L("{0}에 이 PC를 켰어요", Ago(d.At)) : L("{0}에 이 PC를 껐어요", Ago(d.At));
            return a.Seen > 0 ? L("{0}에 상태를 봤어요", Ago(a.Seen)) : L("아직 쓰지 않았어요");
        }

        public static bool Copy(string text)
        {
            try { Clipboard.SetText(text.Replace("\r", "").Replace("\n", "\r\n")); return true; }
            catch (System.Runtime.InteropServices.ExternalException e) { Util.Log("복사하지 못함: " + e.Message); return false; } // 다른 프로그램이 클립보드를 쓰는 중
        }

        /// 연결 방법을 모를 때 쓰는 AI에 보낼 글. 폰의 앱과 같은 글이다.
        public static string Question(string url) => L("내 PC를 켜고 끄는 앱 \"WakeRidge\"을 너와 연결하고 싶어. 나는 이런 설정이 처음이야.\n\n연결할 주소(원격 MCP 서버):\n{0}\n\n이렇게 도와줘.\n1. 먼저 네가 어떤 AI인지 말하고, 직접 만든 MCP 서버를 추가할 수 있는지 네 공식 도움말에서 최신 내용을 확인해 줘. 내 요금제나 기기 때문에 안 될 수 있으면 먼저 알려 줘.\n2. 할 수 있으면 어디를 눌러야 하는지 한 번에 한 단계씩만 알려 줘. 내가 \"했어\"라고 하면 다음 단계로 넘어가 줘. 화면이 설명과 다르면 화면 사진을 보내 달라고 해 줘.\n3. 이름을 적으라고 하면 \"WakeRidge\", 주소를 적으라고 하면 위 주소를 그대로 넣으면 돼. 클라이언트 ID나 비밀번호 같은 칸은 비워 두면 돼.\n4. 연결을 누르면 네 쪽 화면에 숫자가 나와. 내 폰에서 WakeRidge 앱을 열면 연결할지 물어봐. 네 쪽 화면의 숫자를 거기에 적고 \"허용\"을 누르라고 알려 줘.\n5. 연결되면 PC가 켜져 있는지 상태만 확인해 줘. 내가 말하기 전에는 PC를 켜거나 끄지 마.\n\n네가 이 연결을 지원하지 않으면 억지로 다른 방법을 만들지 말고, 지원하지 않는다고 알려 줘. 내 비밀번호나 인증 코드는 묻지 마.", url);

        /// 폰으로 켜지지 않을 때 쓰는 AI에 보낼 글
        public static string WakeQuestion(WakeState w, Config c) => L("폰으로 내 PC를 켜고 싶은데(Wake-on-LAN) 안 켜져. 나는 초보자야.\n\n{0}\n\n이 모델의 공식 설명서를 먼저 확인하고, BIOS에서 바꿀 것을 한 번에 한 단계씩 알려 줘. 화면이 다르면 사진을 보내 달라고 해 줘. 이 문제와 상관없는 설정이나 BIOS 업데이트는 건드리지 않게 해 줘.",
            Facts(w) + "\n" + (c.WakeFailed ? L("상황: {0}에서 폰으로 켜기를 눌렀는데 안 켜짐", Power.Label(c.Mode)) : L("상황: 처음 점검에서 문제가 나왔고, 켜기는 아직 시험하지 않음")));

        /// 메인보드와 점검 결과. PC 이름, IP, 랜카드 주소는 넣지 않는다.
        public static string Facts(WakeState w)
        {
            string yes = L("정상"), no = L("바꿔야 함"), unknown = L("알 수 없음");
            return L("메인보드: {0}", w.Board == "" ? unknown : (w.Maker + " " + w.Board).Trim()) + "\n" + L("윈도우: {0}", Windows()) + "\n" +
                L("랜카드: {0}", w.Card ?? unknown) + "\n" +
                L("랜선: {0}", w.Card != null && w.Connected ? L("연결됨") : L("연결 안 됨")) + " / " + L("윈도우 켜기 설정: {0}", w.Card == null || !w.Supported ? unknown : w.Armed ? yes : no) + " / " + L("빠른 시작: {0}", w.FastStartup ? L("켜짐") : L("꺼짐"));
        }

        static string Windows()
        {
            using (var k = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows NT\CurrentVersion"))
            {
                string Get(string name) => k?.GetValue(name)?.ToString() ?? "";
                var name11 = Get("ProductName");
                // 윈도우 11도 이 자리에는 10이라고 적혀 있다.
                if (int.TryParse(Get("CurrentBuild"), out var build) && build >= 22000) name11 = name11.Replace("Windows 10", "Windows 11");
                return (name11 + " " + Get("DisplayVersion")).Trim() + (build > 0 ? " (" + build + ")" : "");
            }
        }
    }
}
