using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Runtime.CompilerServices;
using System.Text;
using System.Text.RegularExpressions;

namespace ManoTV
{
    public abstract class Bindable : INotifyPropertyChanged
    {
        public event PropertyChangedEventHandler PropertyChanged;

        protected bool Set<T>(ref T field, T value, [CallerMemberName] string name = null)
        {
            if (EqualityComparer<T>.Default.Equals(field, value)) return false;
            field = value;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
            return true;
        }

        protected void Raise(string name) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
    }

    public static class Tm
    {
        public const long Minute = 60_000L;
        public const long Hour = 3_600_000L;
        public const long Day = 86_400_000L;

        public static long Now() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

        public static DateTime Local(long ms) => DateTimeOffset.FromUnixTimeMilliseconds(ms).LocalDateTime;

        public static long FromLocal(DateTime local) => new DateTimeOffset(local).ToUnixTimeMilliseconds();

        public static string Hm(long ms) => Local(ms).ToString("HH:mm");

        public static string Dur(long ms)
        {
            if (ms < 0) ms = 0;
            long s = ms / 1000;
            long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
            return h > 0 ? $"{h}:{m:00}:{sec:00}" : $"{m:00}:{sec:00}";
        }

        public static string Size(long b)
        {
            if (b < 1024) return b + " B";
            double v = b;
            string[] u = { "KB", "MB", "GB", "TB" };
            int i = -1;
            while (v >= 1024 && i < u.Length - 1) { v /= 1024; i++; }
            return (v >= 100 ? v.ToString("0") : v.ToString("0.#")) + " " + u[i];
        }

        public static string Rate(long bps) => Size(bps) + "/s";

        static readonly string[] DayNames = { "Sekmadienis", "Pirmadienis", "Antradienis", "Trečiadienis", "Ketvirtadienis", "Penktadienis", "Šeštadienis" };
        static readonly string[] DayShort = { "Sk", "Pr", "An", "Tr", "Kt", "Pn", "Št" };

        public static string DayLabel(DateTime d)
        {
            var today = DateTime.Today;
            if (d.Date == today) return "Šiandien";
            if (d.Date == today.AddDays(-1)) return "Vakar";
            if (d.Date == today.AddDays(1)) return "Rytoj";
            return DayShort[(int)d.DayOfWeek] + " " + d.ToString("MM-dd");
        }

        public static string DayLong(DateTime d) => DayNames[(int)d.DayOfWeek] + ", " + d.ToString("MM-dd");
    }

    public class Playlist
    {
        public long Id { get; set; }
        public string Name { get; set; } = "";
        public string Url { get; set; } = "";
        public string EpgUrl { get; set; } = "";
        public string UserAgent { get; set; } = "";
        /// <summary>auto = iš grojaraščio, detect = visiems automatiškai, shift, flussonic, xc, default, append, none</summary>
        public string CatchupMode { get; set; } = "auto";
        public int CatchupDays { get; set; }
        public bool SkipVod { get; set; } = true;
        public long Updated { get; set; }
        public int ChannelCount { get; set; }
        public string LastError { get; set; } = "";

        public Playlist Copy() => (Playlist)MemberwiseClone();

        public string Info
        {
            get
            {
                var s = ChannelCount + " kanalų";
                if (Updated > 0) s += " · atnaujinta " + Tm.Local(Updated).ToString("yyyy-MM-dd HH:mm");
                if (!string.IsNullOrEmpty(LastError)) s += " · klaida: " + LastError;
                return s;
            }
        }
    }

    public class Channel : Bindable
    {
        public long Id { get; set; }
        public long PlaylistId { get; set; }
        public string Key { get; set; } = "";
        public int Number { get; set; }
        public string Name { get; set; } = "";
        public string Url { get; set; } = "";
        public string Logo { get; set; } = "";
        public string Group { get; set; } = "";
        public string TvgId { get; set; } = "";
        public string TvgName { get; set; } = "";
        public int ShiftMin { get; set; }
        public string CatchupMode { get; set; } = "";
        public string CatchupSource { get; set; } = "";
        public int CatchupDays { get; set; }
        public string UserAgent { get; set; } = "";
        public string Referrer { get; set; } = "";
        public string EpgId { get; set; }

        bool favorite, locked, hidden, groupLocked, groupHidden;
        public bool Favorite { get => favorite; set { if (Set(ref favorite, value)) Raise(nameof(Badges)); } }
        public bool Locked { get => locked; set { if (Set(ref locked, value)) { Raise(nameof(IsLocked)); Raise(nameof(Badges)); } } }
        public bool Hidden { get => hidden; set { if (Set(ref hidden, value)) Raise(nameof(IsHidden)); } }
        public bool GroupLocked { get => groupLocked; set { if (Set(ref groupLocked, value)) { Raise(nameof(IsLocked)); Raise(nameof(Badges)); } } }
        public bool GroupHidden { get => groupHidden; set { if (Set(ref groupHidden, value)) Raise(nameof(IsHidden)); } }

        public bool HasArchive => !string.IsNullOrEmpty(CatchupMode) && CatchupDays > 0;
        public bool IsLocked => Locked || GroupLocked;
        public bool IsHidden => Hidden || GroupHidden;
        public long ArchiveMs => CatchupDays * Tm.Day;

        public string Badges
        {
            get
            {
                var sb = new StringBuilder();
                if (Favorite) sb.Append('\uE735');
                if (IsLocked) sb.Append('\uE72E');
                if (HasArchive) sb.Append('\uE81C');
                return sb.ToString();
            }
        }

        // --- Dabar rodoma laida (atnaujinama periodiškai) ---
        string nowTitle = "";
        double nowProgress;
        string nowTime = "";
        public string NowTitle { get => nowTitle; set => Set(ref nowTitle, value); }
        public double NowProgress { get => nowProgress; set => Set(ref nowProgress, value); }
        public string NowTime { get => nowTime; set => Set(ref nowTime, value); }

        public string NumberName => Number + ". " + Name;

        public string Initials
        {
            get
            {
                var parts = (Name ?? "").Split(new[] { ' ', '-', '.', ':', '|' }, StringSplitOptions.RemoveEmptyEntries);
                var sb = new StringBuilder();
                foreach (var p in parts)
                {
                    if (sb.Length >= 3) break;
                    if (char.IsLetterOrDigit(p[0])) sb.Append(char.ToUpperInvariant(p[0]));
                }
                return sb.ToString();
            }
        }
    }

    public class Programme
    {
        public long Start { get; set; }
        public long Stop { get; set; }
        public string Title { get; set; } = "";
        public string Desc { get; set; } = "";
        public string Category { get; set; } = "";
        public string Icon { get; set; } = "";

        public bool IsLive(long now) => now >= Start && now < Stop;

        public double Progress(long t) => Stop <= Start ? 0 : Math.Clamp((double)(t - Start) / (Stop - Start), 0, 1);

        public Programme Shifted(long ms)
        {
            if (ms == 0) return this;
            var p = (Programme)MemberwiseClone();
            p.Start += ms;
            p.Stop += ms;
            return p;
        }

        public string TimeRange => Tm.Hm(Start) + " – " + Tm.Hm(Stop);
    }

    public class GroupInfo : Bindable
    {
        public string Name { get; set; } = "";
        public int Count { get; set; }
        bool locked, hidden;
        public bool Locked { get => locked; set => Set(ref locked, value); }
        public bool Hidden { get => hidden; set => Set(ref hidden, value); }
    }

    public static class Names
    {
        static readonly Regex Prefix = new Regex(@"^[a-z]{2,4}\s*[:|]\s*", RegexOptions.Compiled);
        static readonly Regex Brackets = new Regex(@"[\[(][^\])]*[\])]", RegexOptions.Compiled);
        static readonly Regex Quality = new Regex(@"\b(fhd|uhd|hd|sd|4k|hevc|h265|h264|50fps|60fps|backup|orig|lq|hq)\b", RegexOptions.Compiled);

        /// <summary>Normalizuotas pavadinimas EPG susiejimui: "LT: LRT HD" -> "lrt"</summary>
        public static string Norm(string s)
        {
            if (string.IsNullOrWhiteSpace(s)) return "";
            var t = s.ToLowerInvariant().Trim();
            t = Prefix.Replace(t, "");
            t = Brackets.Replace(t, " ");
            t = Quality.Replace(t, " ");
            var sb = new StringBuilder(t.Length);
            foreach (var c in t) if (char.IsLetterOrDigit(c)) sb.Append(c);
            return sb.ToString();
        }
    }
}
