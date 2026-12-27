using System;
using System.Diagnostics;
using System.Globalization;
using System.Linq;
using System.Net.NetworkInformation;
using System.Text;
using Microsoft.Win32;
using static PcPower.Words;

namespace PcPower
{
    /// 꺼진 PC를 폰으로 켤 수 있는지 살펴보고, 윈도우 쪽 설정을 맞춘다.
    public class WakeState
    {
        const string NetClass = @"SYSTEM\CurrentControlSet\Control\Class\{4d36e972-e325-11ce-bfc1-08002be10318}";
        const string PowerKey = @"SYSTEM\CurrentControlSet\Control\Session Manager\Power";

        /// 유선 랜카드. 없으면 null.
        public string Card, CardId;
        public bool Connected, Supported, Armed, FastStartup;
        public string Maker = "", Board = "";
        /// 켜는 데 걸릴 만한 것이 하나라도 있으면 참
        public bool Trouble => Card == null || !Connected || Supported && !Armed;
        public bool WindowsReady => Card != null && Armed;

        /// 몇 초 걸릴 수 있어 화면 스레드에서 부르지 않는다.
        public static WakeState Read()
        {
            var w = new WakeState();
            var nic = NetworkInterface.GetAllNetworkInterfaces().Where(IsWired)
                .OrderByDescending(n => n.OperationalStatus == OperationalStatus.Up).FirstOrDefault();
            if (nic != null)
            {
                w.Card = nic.Description;
                w.CardId = nic.Id;
                w.Connected = nic.OperationalStatus == OperationalStatus.Up;
                var armed = Lists(Tool("powercfg.exe", "/devicequery wake_armed"), w.Card);
                w.Supported = armed || Lists(Tool("powercfg.exe", "/devicequery wake_programmable"), w.Card);
                w.Armed = armed && Setting(w.CardId, "*WakeOnMagicPacket") != "0";
            }
            w.FastStartup = Read(PowerKey, "HiberbootEnabled") == "1" && Power.CanHibernate;
            const string bios = @"HARDWARE\DESCRIPTION\System\BIOS";
            string systemMaker = Read(bios, "SystemManufacturer") ?? "", boardMaker = Read(bios, "BaseBoardManufacturer") ?? "";
            // 완제품 PC는 메인보드보다 제품 이름으로 찾아야 안내가 나온다.
            bool brand = BiosGuide.IsPcBrand(systemMaker);
            w.Maker = (brand ? systemMaker : boardMaker).Trim();
            w.Board = ((brand ? Read(bios, "SystemProductName") : Read(bios, "BaseBoardProduct")) ?? "").Trim();
            return w;
        }

        static string Read(string key, string name)
        {
            using (var k = Registry.LocalMachine.OpenSubKey(key)) return k?.GetValue(name)?.ToString();
        }

        /// 이 랜카드의 드라이버 설정이 들어 있는 레지스트리 자리
        static T InClass<T>(string id, Func<RegistryKey, T> read)
        {
            using (var all = Registry.LocalMachine.OpenSubKey(NetClass))
            {
                if (all == null) return default(T);
                foreach (var name in all.GetSubKeyNames().Where(n => n.Length == 4 && n.All(char.IsDigit)))
                    using (var k = all.OpenSubKey(name))
                        if (string.Equals(k?.GetValue("NetCfgInstanceId") as string, id, StringComparison.OrdinalIgnoreCase)) return read(k);
            }
            return default(T);
        }

        static string Setting(string id, string name) => InClass(id, k => k.GetValue(name)?.ToString());

        /// 가상 랜카드와 와이파이를 뺀, 실제로 꽂혀 있는 유선 랜카드
        static bool IsWired(NetworkInterface n) =>
            n.NetworkInterfaceType != NetworkInterfaceType.Wireless80211 && n.NetworkInterfaceType != NetworkInterfaceType.Loopback &&
            n.GetPhysicalAddress().GetAddressBytes().Length == 6 && !n.Description.Contains("Bluetooth") &&
            InClass(n.Id, k => (k.GetValue("Characteristics") as int? ?? 0) & 4) != 0;

        /// powercfg가 한 줄에 하나씩 적는 장치 이름 가운데 있는지
        public static bool Lists(string output, string device) =>
            output.Split('\n').Any(l => string.Equals(l.Trim(), device.Trim(), StringComparison.OrdinalIgnoreCase));

        /// 마지막으로 PC를 깨운 것이 이 랜카드인지
        public static bool WokenBy(string card) => card != null && Tool("powercfg.exe", "/lastwake").IndexOf(card, StringComparison.OrdinalIgnoreCase) >= 0;

        static string Tool(string file, string args)
        {
            try
            {
                using (var p = Process.Start(new ProcessStartInfo(Power.Tool(file), args)
                {
                    UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true,
                    StandardOutputEncoding = Encoding.GetEncoding(CultureInfo.CurrentCulture.TextInfo.OEMCodePage)
                }))
                {
                    var text = p.StandardOutput.ReadToEnd();
                    p.WaitForExit(10000);
                    return text;
                }
            }
            catch (System.ComponentModel.Win32Exception e) { Util.Log(file + "를 실행하지 못함: " + e.Message); return ""; }
        }

        /// 랜카드가 켜기 신호에만 깨어나게 하는 명령. 관리자 권한으로 실행해야 한다.
        /// restart가 참이면 바로 적용되도록 랜카드를 다시 켠다. 그동안 네트워크가 몇 초 끊긴다.
        public static string FixCommand(string cardId, bool restart)
        {
            var id = new Guid(cardId).ToString("B");
            var script =
                "$ErrorActionPreference='SilentlyContinue'\n" +
                "$a=Get-NetAdapter -IncludeHidden | Where-Object {$_.InterfaceGuid -eq '" + id + "'}\n" +
                "if(-not $a){exit 1}\n" +
                "Set-NetAdapterAdvancedProperty -InputObject (Get-NetAdapterAdvancedProperty -Name $a.Name -RegistryKeyword '*WakeOnMagicPacket') -RegistryValue 1 -NoRestart\n" +
                // 일부 랜카드는 완전히 끈 상태에서 켜는 설정이 따로 있다.
                "Set-NetAdapterAdvancedProperty -InputObject (Get-NetAdapterAdvancedProperty -Name $a.Name -RegistryKeyword 'S5WakeOnLan') -RegistryValue 1 -NoRestart\n" +
                "Enable-NetAdapterPowerManagement -Name $a.Name -WakeOnMagicPacket -NoRestart\n" +
                "powercfg.exe /deviceenablewake $a.InterfaceDescription\n" +
                // 다른 통신 때문에 저절로 깨어나지 않게 한다.
                "$p=(Get-PnpDevice -InstanceId $a.PnPDeviceID).InstanceId\n" +
                "Get-CimInstance -Namespace root/wmi -ClassName MSNdis_DeviceWakeOnMagicPacketOnly | Where-Object {$p -and $_.InstanceName -like ($p+'*')} | Set-CimInstance -Property @{EnableWakeOnMagicPacketOnly=$true}\n" +
                (restart ? "Restart-NetAdapter -Name $a.Name -Confirm:$false\n" : "") + "exit 0";
            return "powershell.exe -NoProfile -NonInteractive -EncodedCommand " + Convert.ToBase64String(Encoding.Unicode.GetBytes(script));
        }

        public static string FirstCard() => NetworkInterface.GetAllNetworkInterfaces().Where(IsWired)
            .OrderByDescending(n => n.OperationalStatus == OperationalStatus.Up).FirstOrDefault()?.Id;

        public bool Fix() => Program.Admin("/c " + FixCommand(CardId, true), 60000);
        public static bool FastStartupOff() =>
            Program.Admin("/c reg add \"HKLM\\" + PowerKey + "\" /v HiberbootEnabled /t REG_DWORD /d 0 /f", 20000);
    }

    /// 메인보드(BIOS)에서 켜기 신호를 허용하는 방법. 메뉴 이름은 모델마다 조금씩 다르다.
    public static class BiosGuide
    {
        static readonly string[] Brands = { "dell", "alienware", "hewlett", "hp", "lenovo", "samsung", "lg elec", "acer", "microsoft" };
        static bool Starts(string maker, string word) => maker.Trim().StartsWith(word, StringComparison.OrdinalIgnoreCase);
        public static bool IsPcBrand(string maker) => Brands.Any(b => Starts(maker, b));

        public static string For(string maker)
        {
            string save = "\n" + L("마지막에 F10을 눌러 저장해요.");
            if (Starts(maker, "asus")) return L("PC를 켜자마자 Del 키를 여러 번 누르고, F7로 Advanced Mode에 들어가요.\nAdvanced > APM Configuration에서 Power On By PCI-E를 Enabled로, ErP Ready를 Disabled로 바꿔요.") + save;
            if (Starts(maker, "micro-star") || Starts(maker, "msi")) return L("PC를 켜자마자 Del 키를 여러 번 눌러요.\nSettings > Advanced > Wake Up Event Setup에서 Resume By PCI-E Device를 Enabled로 바꿔요.\nSettings > Advanced > Power Management Setup에서 ErP Ready를 Disabled로 바꿔요.") + save;
            if (Starts(maker, "gigabyte")) return L("PC를 켜자마자 Del 키를 여러 번 눌러요.\n전원 관리(Power Management 또는 Platform Power) 메뉴에서 ErP를 Disabled로 바꾸고, Wake on LAN이나 PME Event Wake Up이 보이면 Enabled로 바꿔요.") + save;
            if (Starts(maker, "asrock")) return L("PC를 켜자마자 F2나 Del 키를 여러 번 눌러요.\nAdvanced > ACPI Configuration에서 PCIE Devices Power On을 Enabled로 바꿔요.") + save;
            if (Starts(maker, "dell") || Starts(maker, "alienware")) return L("PC를 켜자마자 F2 키를 여러 번 눌러요.\nPower Management(또는 System Management) 메뉴에서 Wake on LAN을 LAN Only로, Deep Sleep Control을 Disabled로 바꾸고 저장해요.");
            if (Starts(maker, "lenovo")) return L("PC를 켜자마자 F1 키를 여러 번 눌러요.\nConfig > Network 또는 Power 메뉴에서 Wake on LAN을 Enabled로 바꾸고, Deep Sleep이 보이면 Disabled로 바꿔요.") + save;
            return L("PC를 켜자마자 Del이나 F2 키를 여러 번 누르면 시작 설정(BIOS)이 열려요.\n전원 관리 메뉴에서 Wake on LAN 또는 PCI-E로 켜기를 Enabled로, ErP나 Deep Sleep을 Disabled로 바꾸고 저장해요.");
        }

        public static string SearchUrl(string maker, string board) =>
            "https://www.google.com/search?q=" + Uri.EscapeDataString((maker + " " + board + " " + L("BIOS Wake on LAN 설정")).Trim());
    }
}
