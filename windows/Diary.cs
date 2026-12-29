using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Web.Script.Serialization;

namespace PcPower
{
    /// 누가 켜거나 껐는지. Kind는 phone, pc(다른 PC), ai, local(PC에서 직접)
    public class By
    {
        public string Kind = "local", Name = "";
        public static readonly string[] Kinds = { "phone", "pc", "ai", "local" };
    }

    /// 사용 이력의 한 줄. What은 on, sleep, hibernate, shutdown, restart이고, Why는 되지 않은 이유(됐으면 빈 글자)
    public class Event
    {
        public long At { get; set; }
        public string What { get; set; } = "";
        public string Kind { get; set; } = "local";
        public string Name { get; set; } = "";
        public string Why { get; set; } = "";
    }

    /// 이 PC를 언제 누가 켜고 껐는지. 이 PC에만 적고 연결된 폰에만 보여 준다. 30일이 지나면 지운다.
    public class Diary
    {
        const int Most = 300;
        const long Days = 30L * 86400000;
        class Book { public string Mark { get; set; } = ""; public List<Event> List { get; set; } = new List<Event>(); }
        readonly Book book;
        readonly object gate = new object();
        static string FilePath => Path.Combine(Config.Dir, "diary.json");
        /// 새로 적었다. 집에 두는 폰이 PC가 꺼지기 전에 받아 가게 한다.
        public event Action Changed;

        public Diary()
        {
            try { if (File.Exists(FilePath)) book = new JavaScriptSerializer().Deserialize<Book>(File.ReadAllText(FilePath)); }
            catch (Exception e) when (e is IOException || e is UnauthorizedAccessException || e is ArgumentException || e is InvalidOperationException) { Util.Log("사용 이력을 읽지 못함: " + e.Message); }
            if (book?.List == null || book.Mark == null || book.List.Any(e => e?.What == null || e.Kind == null || e.Name == null || e.Why == null)) book = new Book();
        }

        /// 바뀔 때마다 달라지는 표시
        public string Mark { get { lock (gate) return book.Mark; } }
        public Event[] List() { lock (gate) return book.List.Where(e => e.At > Server.NowMs() - Days).ToArray(); }

        void Save(Action change)
        {
            lock (gate)
            {
                change();
                book.List.RemoveAll(e => e.At < Server.NowMs() - Days);
                if (book.List.Count > Most) book.List.RemoveRange(0, book.List.Count - Most);
                book.Mark = Util.RandomHex(4);
                try
                {
                    var tmp = FilePath + ".tmp";
                    File.WriteAllText(tmp, new JavaScriptSerializer().Serialize(book));
                    if (File.Exists(FilePath)) File.Replace(tmp, FilePath, null); else File.Move(tmp, FilePath);
                }
                catch (Exception e) when (e is IOException || e is UnauthorizedAccessException) { Util.Log("사용 이력을 적지 못함: " + e.Message); }
            }
            Changed?.Invoke();
        }

        Event Last { get { lock (gate) return book.List.LastOrDefault(); } }
        static bool Off(Event e) => e != null && e.What != "on" && e.Why == "";
        static bool Within(Event e, int seconds) => e != null && Math.Abs(Server.NowMs() - e.At) < seconds * 1000L;

        public void Clear() => Save(() => book.List.Clear());
        public void Add(string what, By by, string why = "") => Save(() => book.List.Add(new Event { At = Server.NowMs(), What = what, Kind = by.Kind, Name = by.Name, Why = why }));

        /// 이 PC에서 직접 껐거나 껐을 것이다. 방금 요청을 받아 끄는 중이면 그 일이므로 적지 않는다.
        public void Leaves(string what) { var last = Last; if (!(Off(last) && Within(last, 180))) Add(what, new By()); }

        /// 켜졌다. withWindows는 윈도우와 함께 시작했으면 참. 누가 켰는지는 켠 쪽이 곧 알려 준다(Woke).
        public void Starts(bool withWindows, long upMs)
        {
            var last = Last;
            if (!withWindows || upMs > 900000 && !Off(last)) return; // 켜져 있던 PC에서 프로그램만 다시 켰거나 다시 로그인했다.
            if (last != null && (last.What == "restart" && last.Why == "" && Within(last, 900) || last.What == "on" && Within(last, 180))) return;
            Add("on", new By());
        }
        public void Resumes() { var last = Last; if (last == null || Off(last)) Add("on", new By()); }

        /// 켠 쪽이 알려 왔다. 방금 켜진 것이 아니면 이미 켜져 있던 것이라 적지 않는다.
        public void Woke(By by)
        {
            var last = Last;
            if (last == null || Off(last)) { Add("on", by); return; }
            if (last.What == "on" && last.Kind == "local" && Within(last, 300)) Save(() => { last.Kind = by.Kind; last.Name = by.Name; });
        }

        /// 절전에 들어가지 못했다.
        public void Stayed() { var last = Last; if (Off(last) && Within(last, 180)) Save(() => last.Why = "blocked"); }
    }
}
