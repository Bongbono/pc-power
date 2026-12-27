using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;

namespace PcPower
{
    /// 화면에 보이는 글. 한국어 문장이 열쇠이고, 다른 언어는 i18n 폴더의 파일(예: en.tsv)에 모아 둔다.
    /// 언어를 추가하려면 파일을 만들고 Languages에 적는다.
    public static class Words
    {
        /// 프로그램 이름. 언어와 상관없이 같다.
        public const string AppName = "WakeRidge";
        public static readonly string[] Languages = { "auto", "ko", "en" };
        public static string LanguageLabel(string l) => l == "ko" ? "한국어" : l == "en" ? "English" : L("기기 설정 따르기");

        static readonly Dictionary<string, Dictionary<string, string>> tables = Languages.Where(l => l != "auto" && l != "ko").ToDictionary(l => l, Read);
        static string now = System();
        public static string Now => now;

        static Dictionary<string, string> Read(string language) =>
            Encoding.UTF8.GetString(Program.Resource(language + ".tsv")).Split('\n').Select(l => l.TrimEnd('\r').Split('\t')).Where(p => p.Length == 2)
                .ToDictionary(p => p[0].Replace("\\n", "\n"), p => p[1].Replace("\\n", "\n"));

        /// 기기의 언어. 번역이 없는 언어면 영어로 보여 준다.
        static string System() => Known(CultureInfo.CurrentUICulture.TwoLetterISOLanguageName);
        static string Known(string code) => code == "ko" || tables.ContainsKey(code) ? code : "en";

        public static void UseLanguage(string choice) => now = choice == "ko" || choice != null && tables.ContainsKey(choice) ? choice : System();

        /// 폰 브라우저가 원하는 언어(Accept-Language)
        public static string ForBrowser(string header) => string.IsNullOrEmpty(header) ? now : Known(header.Trim().Split('-', ',', ';')[0].ToLowerInvariant());

        public static string L(string text, params object[] args)
        {
            var t = In(now, text);
            return args.Length == 0 ? t : string.Format(t, args);
        }

        /// 여기서 바꾸지 않고, 보여 주는 쪽에서 그 기기의 언어로 바꿀 글
        public static string K(string text) => text;

        /// 한국어로는 같지만 다른 언어에서는 다른 글은 뒤에 "#동작"이나 "#목록"을 붙여 구별한다. 화면에는 나오지 않는다.
        static string Plain(string text) => text.EndsWith("#동작") || text.EndsWith("#목록") ? text.Substring(0, text.Length - 3) : text;

        public static string In(string language, string text)
        {
            if (language == "ko" || !tables.TryGetValue(language, out var table)) return Plain(text);
            if (table.TryGetValue(text, out var t)) return t;
            // "설명: 자세한 오류"처럼 뒤에 오류 내용이 붙은 글
            int i = text.IndexOf(": ", StringComparison.Ordinal);
            return i > 0 && table.TryGetValue(text.Substring(0, i), out t) ? t + text.Substring(i) : Plain(text);
        }
    }
}
