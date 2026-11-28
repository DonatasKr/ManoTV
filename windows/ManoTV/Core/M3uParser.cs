using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Text.RegularExpressions;

namespace ManoTV
{
    public class ParsedChannel
    {
        public string Name = "", Url = "", Logo = "", Group = "", TvgId = "", TvgName = "";
        public int ShiftMin;
        public string CatchupMode = "", CatchupSource = "";
        public int CatchupDays;
        public string UserAgent = "", Referrer = "";
    }

    public class ParsedPlaylist
    {
        public List<ParsedChannel> Channels = new List<ParsedChannel>();
        public List<string> EpgUrls = new List<string>();
    }

    public static class M3uParser
    {
        static readonly Regex AttrRe = new Regex("([A-Za-z0-9_\\-]+)\\s*=\\s*\"([^\"]*)\"", RegexOptions.Compiled);

        public static Dictionary<string, string> Attrs(string s)
        {
            var m = new Dictionary<string, string>();
            foreach (Match r in AttrRe.Matches(s)) m[r.Groups[1].Value.ToLowerInvariant()] = r.Groups[2].Value.Trim();
            return m;
        }

        static string Get(Dictionary<string, string> a, params string[] keys)
        {
            foreach (var k in keys) if (a.TryGetValue(k, out var v)) return v;
            return null;
        }

        public static string NormMode(string raw)
        {
            switch ((raw ?? "").Trim().ToLowerInvariant())
            {
                case "": return "";
                case "default": case "vod": return "default";
                case "append": return "append";
                case "shift": case "timeshift": return "shift";
                case "flussonic": case "flussonic-hls": case "flussonic-ts": case "fs": return "flussonic";
                case "xc": case "xtream": case "xtreamcodes": case "xtream-codes": return "xc";
                case "auto": return "auto";
                default: return "shift";
            }
        }

        static int? ShiftToMin(string v)
        {
            if (v == null) return null;
            if (double.TryParse(v.Replace(',', '.').Trim(), NumberStyles.Float, CultureInfo.InvariantCulture, out var d)) return (int)(d * 60);
            return null;
        }

        static int? Days(Dictionary<string, string> a)
        {
            var v = Get(a, "catchup-days", "tvg-rec", "timeshift");
            if (v != null && double.TryParse(v.Trim(), NumberStyles.Float, CultureInfo.InvariantCulture, out var d)) return (int)d;
            return null;
        }

        public static ParsedPlaylist Parse(TextReader reader, bool skipVod)
        {
            var res = new ParsedPlaylist();
            var epg = new List<string>();
            string hMode = "", hSource = "";
            int hDays = 0, hShift = 0;
            Dictionary<string, string> inf = null;
            string infName = "";
            string extGrp = null;
            string ua = "", rf = "";
            bool first = true;
            string line;

            while ((line = reader.ReadLine()) != null)
            {
                if (first)
                {
                    line = line.TrimStart('\uFEFF');
                    first = false;
                }
                line = line.Trim();
                if (line.Length == 0) continue;

                if (line.StartsWith("#EXTM3U", StringComparison.OrdinalIgnoreCase))
                {
                    var a = Attrs(line);
                    foreach (var key in new[] { "url-tvg", "x-tvg-url", "tvg-url" })
                    {
                        if (!a.TryGetValue(key, out var v)) continue;
                        foreach (var u in v.Split(',').Select(x => x.Trim()).Where(x => x.Length > 0))
                            if (!epg.Contains(u)) epg.Add(u);
                    }
                    hMode = NormMode(Get(a, "catchup", "catchup-type") ?? "");
                    hSource = Get(a, "catchup-source") ?? "";
                    hDays = Days(a) ?? 0;
                    hShift = ShiftToMin(Get(a, "tvg-shift")) ?? 0;
                }
                else if (line.StartsWith("#EXTINF", StringComparison.OrdinalIgnoreCase))
                {
                    int colon = line.IndexOf(':');
                    var body = colon >= 0 ? line.Substring(colon + 1) : "";
                    bool q = false;
                    int comma = -1;
                    for (int i = 0; i < body.Length; i++)
                    {
                        char c = body[i];
                        if (c == '"') q = !q;
                        else if (c == ',' && !q) { comma = i; break; }
                    }
                    var attrPart = comma >= 0 ? body.Substring(0, comma) : body;
                    infName = comma >= 0 ? body.Substring(comma + 1).Trim() : "";
                    inf = Attrs(attrPart);
                }
                else if (line.StartsWith("#EXTGRP:", StringComparison.OrdinalIgnoreCase))
                {
                    extGrp = line.Substring(8).Trim();
                }
                else if (line.StartsWith("#EXTVLCOPT:", StringComparison.OrdinalIgnoreCase))
                {
                    var opt = line.Substring(11).Trim();
                    int eq = opt.IndexOf('=');
                    var k = (eq >= 0 ? opt.Substring(0, eq) : opt).Trim().ToLowerInvariant();
                    var v = eq >= 0 ? opt.Substring(eq + 1).Trim() : "";
                    if (k == "http-user-agent") ua = v;
                    else if (k == "http-referrer" || k == "http-referer") rf = v;
                }
                else if (line.StartsWith("#"))
                {
                    // kitos žymos ignoruojamos
                }
                else
                {
                    var url = line;
                    var lua = ua;
                    var lref = rf;
                    int pipe = url.IndexOf('|');
                    if (pipe > 0)
                    {
                        var opts = url.Substring(pipe + 1);
                        url = url.Substring(0, pipe);
                        foreach (var kv in opts.Split('&'))
                        {
                            int eq = kv.IndexOf('=');
                            var k = (eq >= 0 ? kv.Substring(0, eq) : kv).Trim().ToLowerInvariant();
                            var raw = eq >= 0 ? kv.Substring(eq + 1) : "";
                            string v;
                            try { v = WebUtility.UrlDecode(raw); } catch { v = raw; }
                            if (k == "user-agent") lua = v;
                            else if (k == "referer" || k == "referrer") lref = v;
                        }
                    }
                    var a = inf ?? new Dictionary<string, string>();
                    bool vod = skipVod && (url.Contains("/movie/") || url.Contains("/series/"));
                    if (!vod && url.Contains("://"))
                    {
                        var mode = NormMode(Get(a, "catchup", "catchup-type") ?? "");
                        var source = Get(a, "catchup-source") ?? "";
                        if (mode.Length == 0)
                        {
                            mode = hMode;
                            if (source.Length == 0) source = hSource;
                        }
                        int d = Days(a) ?? hDays;
                        if (mode.Length == 0 && d > 0) mode = "auto";
                        var name = infName;
                        if (name.Length == 0) name = Get(a, "tvg-name") ?? "";
                        if (name.Length == 0) name = url.Substring(url.LastIndexOf('/') + 1);
                        // Kai kurie tiekėjai group-title rašo tik numerį, o tikrą pavadinimą – #EXTGRP
                        var gt = (Get(a, "group-title") ?? "");
                        int semi = gt.IndexOf(';');
                        if (semi >= 0) gt = gt.Substring(0, semi);
                        gt = gt.Trim();
                        var eg = (extGrp ?? "").Trim();
                        string group = eg.Length > 0 && (gt.Length == 0 || gt.All(char.IsDigit)) ? eg : (gt.Length > 0 ? gt : eg);
                        res.Channels.Add(new ParsedChannel
                        {
                            Name = name,
                            Url = url,
                            Logo = Get(a, "tvg-logo", "logo") ?? "",
                            Group = group.Length > 0 ? group : "Kiti",
                            TvgId = Get(a, "tvg-id") ?? "",
                            TvgName = Get(a, "tvg-name") ?? "",
                            ShiftMin = ShiftToMin(Get(a, "tvg-shift")) ?? hShift,
                            CatchupMode = mode,
                            CatchupSource = source,
                            CatchupDays = d,
                            UserAgent = lua,
                            Referrer = lref,
                        });
                    }
                    inf = null;
                    infName = "";
                    extGrp = null;
                    ua = "";
                    rf = "";
                }
            }
            res.EpgUrls = epg;
            return res;
        }
    }

    /// <summary>
    /// Archyvo (catch-up) nuorodų generavimas. Suderinama su Kodi pvr.iptvsimple formatais:
    /// default / append / shift / flussonic / xc ir {utc} {lutc} {duration} {Y}-{m}-{d} ... žymomis.
    /// </summary>
    public static class Catchup
    {
        static readonly Regex XcRe = new Regex(@"^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\d+)(\.[A-Za-z0-9]+)?$", RegexOptions.Compiled);
        static readonly Regex FsRe = new Regex(@"^(https?://[^/]+)/(.*)/([^/]*)(mpegts|\.m3u8)(\?.*)?$", RegexOptions.Compiled);
        static readonly Regex FsDetect = new Regex(@"^https?://[^/]+/.+/(index|video|mono|playlist)?(\.m3u8|mpegts)(\?.*)?$", RegexOptions.Compiled);
        static readonly Regex TokRe = new Regex(@"\$\{([a-z_]+)\}|\{([a-zA-Z_]+)(?::([^}]*))?\}", RegexOptions.Compiled);

        static string NoQuery(string u)
        {
            int i = u.IndexOf('?');
            return i >= 0 ? u.Substring(0, i) : u;
        }

        public static bool IsXtream(string url) => XcRe.IsMatch(NoQuery(url));

        public static bool IsFlussonic(string url) => FsDetect.IsMatch(url);

        public static string ResolveMode(string mode, string url, string source)
        {
            switch (mode)
            {
                case "auto":
                    if (IsXtream(url)) return "xc";
                    if (IsFlussonic(url)) return "flussonic";
                    return "shift";
                case "default":
                case "append":
                    return string.IsNullOrWhiteSpace(source) ? "shift" : mode;
                default:
                    return mode;
            }
        }

        public static string BuildUrl(Channel ch, long startMs, long endMs, long nowMs)
        {
            var url = ch.Url;
            string tpl;
            switch (ch.CatchupMode)
            {
                case "default":
                    tpl = ch.CatchupSource.StartsWith("http", StringComparison.OrdinalIgnoreCase) ? ch.CatchupSource : url + ch.CatchupSource;
                    break;
                case "append":
                    tpl = url + ch.CatchupSource;
                    break;
                case "xc":
                    tpl = Xc(url) ?? Shift(url);
                    break;
                case "flussonic":
                    tpl = Flussonic(url) ?? Shift(url);
                    break;
                default:
                    tpl = Shift(url);
                    break;
            }
            return Format(tpl, startMs, endMs, nowMs);
        }

        static string Shift(string url) => url + (url.Contains('?') ? "&" : "?") + "utc={utc}&lutc={lutc}";

        static string Xc(string url)
        {
            var m = XcRe.Match(url);
            if (!m.Success) return null;
            var ext = string.Equals(m.Groups[5].Value, ".m3u8", StringComparison.OrdinalIgnoreCase) ? ".m3u8" : ".ts";
            return $"{m.Groups[1].Value}/timeshift/{m.Groups[2].Value}/{m.Groups[3].Value}/{{duration:60}}/{{Y}}-{{m}}-{{d}}:{{H}}-{{M}}/{m.Groups[4].Value}{ext}";
        }

        static string Flussonic(string url)
        {
            var m = FsRe.Match(url);
            if (!m.Success) return null;
            var host = m.Groups[1].Value;
            var chId = m.Groups[2].Value;
            var list = m.Groups[3].Value;
            var kind = m.Groups[4].Value;
            var q = m.Groups[5].Value;
            return kind == "mpegts"
                ? $"{host}/{chId}/timeshift_abs-{{utc}}.ts{q}"
                : $"{host}/{chId}/{(list.Length == 0 ? "index" : list)}-{{utc}}-{{duration}}.m3u8{q}";
        }

        public static string Format(string tpl, long startMs, long endMs, long nowMs)
        {
            long utc = startMs / 1000, end = endMs / 1000, lutc = nowMs / 1000;
            long dur = Math.Max(60, end - utc);
            return TokRe.Replace(tpl, m =>
            {
                var dollar = m.Groups[1].Value;
                if (dollar.Length > 0)
                {
                    switch (dollar)
                    {
                        case "start": case "utc": return utc.ToString();
                        case "end": case "utcend": return end.ToString();
                        case "now": case "timestamp": case "lutc": return lutc.ToString();
                        case "offset": return (lutc - utc).ToString();
                        case "duration": return dur.ToString();
                        default: return m.Value;
                    }
                }
                var name = m.Groups[2].Value;
                var arg = m.Groups[3].Value;
                long div = long.TryParse(arg, out var dv) && dv > 0 ? dv : 1;
                switch (name)
                {
                    case "utc": case "start": return arg.Length > 0 ? Fmt(arg, startMs) : utc.ToString();
                    case "utcend": case "end": return arg.Length > 0 ? Fmt(arg, endMs) : end.ToString();
                    case "lutc": case "now": case "timestamp": return arg.Length > 0 ? Fmt(arg, nowMs) : lutc.ToString();
                    case "duration": return (dur / div).ToString();
                    case "offset": return ((lutc - utc) / div).ToString();
                    case "Y": case "m": case "d": case "H": case "M": case "S": return Fmt(name, startMs);
                    default: return m.Value;
                }
            });
        }

        static string Fmt(string f, long ms)
        {
            var c = Tm.Local(ms);
            var sb = new System.Text.StringBuilder();
            foreach (var ch in f)
            {
                switch (ch)
                {
                    case 'Y': sb.Append(c.Year.ToString("0000")); break;
                    case 'm': sb.Append(c.Month.ToString("00")); break;
                    case 'd': sb.Append(c.Day.ToString("00")); break;
                    case 'H': sb.Append(c.Hour.ToString("00")); break;
                    case 'M': sb.Append(c.Minute.ToString("00")); break;
                    case 'S': sb.Append(c.Second.ToString("00")); break;
                    default: sb.Append(ch); break;
                }
            }
            return sb.ToString();
        }
    }
}
