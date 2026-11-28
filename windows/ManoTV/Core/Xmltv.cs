using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Xml;

namespace ManoTV
{
    /// <summary>Srautinis XMLTV skaitytuvas – į DB rašo tik tų kanalų programą, kurie yra grojaraščiuose.</summary>
    public static class Xmltv
    {
        public static int Import(Stream input, int fileIdx, Dictionary<string, int> owner, HashSet<string> wantedIds,
            HashSet<string> wantedNames, long minT, long maxT, Db.EpgWriter w)
        {
            var settings = new XmlReaderSettings
            {
                DtdProcessing = DtdProcessing.Ignore,
                IgnoreComments = true,
                IgnoreProcessingInstructions = true,
                IgnoreWhitespace = true,
                CheckCharacters = false,
                XmlResolver = null,
            };
            int count = 0;
            var text = new EntityFixReader(new StreamReader(input, Encoding.UTF8, true, 1 << 16));
            try
            {
                using var r = XmlReader.Create(text, settings);
                while (r.Read())
                {
                    if (r.NodeType != XmlNodeType.Element) continue;
                    if (r.Name == "channel") ReadChannel(r, fileIdx, owner, wantedIds, wantedNames, w);
                    else if (r.Name == "programme")
                    {
                        if (ReadProgramme(r, fileIdx, owner, wantedIds, minT, maxT, w)) count++;
                    }
                }
            }
            catch (Exception)
            {
                // Sugadintas failo galas – paliekame tai, ką spėjome perskaityti
                if (count == 0) throw;
            }
            return count;
        }

        static void SkipElement(XmlReader r)
        {
            if (r.IsEmptyElement) return;
            int d = r.Depth;
            while (r.Read())
            {
                if (r.NodeType == XmlNodeType.EndElement && r.Depth == d) return;
            }
        }

        static void ReadChannel(XmlReader r, int fileIdx, Dictionary<string, int> owner, HashSet<string> ids,
            HashSet<string> names, Db.EpgWriter w)
        {
            var id = (r.GetAttribute("id") ?? "").Trim().ToLowerInvariant();
            var display = new List<string>();
            string icon = "";
            if (!r.IsEmptyElement)
            {
                int depth = r.Depth;
                string field = null;
                var sb = new StringBuilder();
                while (r.Read())
                {
                    if (r.NodeType == XmlNodeType.EndElement && r.Depth == depth) break;
                    switch (r.NodeType)
                    {
                        case XmlNodeType.Element:
                            if (r.Depth == depth + 1)
                            {
                                if (r.Name == "icon") icon = r.GetAttribute("src") ?? icon;
                                field = r.IsEmptyElement ? null : r.Name;
                                sb.Clear();
                            }
                            break;
                        case XmlNodeType.Text:
                        case XmlNodeType.CDATA:
                            if (field != null) sb.Append(r.Value);
                            break;
                        case XmlNodeType.EndElement:
                            if (r.Depth == depth + 1 && field != null)
                            {
                                if (field == "display-name") display.Add(sb.ToString().Trim());
                                field = null;
                            }
                            break;
                    }
                }
            }
            if (id.Length == 0) return;
            var norms = display.Select(Names.Norm).Where(x => x.Length > 0).Distinct().ToList();
            bool wanted = ids.Contains(id) || norms.Any(names.Contains);
            if (wanted && !owner.ContainsKey(id))
            {
                owner[id] = fileIdx;
                w.Channel(id, string.Join("\n", norms), icon);
            }
        }

        static bool ReadProgramme(XmlReader r, int fileIdx, Dictionary<string, int> owner, HashSet<string> ids,
            long minT, long maxT, Db.EpgWriter w)
        {
            var ch = (r.GetAttribute("channel") ?? "").Trim().ToLowerInvariant();
            long start = ParseTime(r.GetAttribute("start"));
            long stop0 = ParseTime(r.GetAttribute("stop"));
            long stop = stop0 > start ? stop0 : start + 30 * Tm.Minute;

            if (!owner.TryGetValue(ch, out int own))
            {
                if (ids.Contains(ch))
                {
                    owner[ch] = fileIdx;
                    own = fileIdx;
                }
                else own = -1;
            }
            bool want = own == fileIdx && start > 0 && stop > minT && start < maxT;
            if (!want || r.IsEmptyElement)
            {
                SkipElement(r);
                return false;
            }
            string title = "", desc = "", cat = "", icon = "";
            int depth = r.Depth;
            string field = null;
            bool fieldLt = false;
            var sb = new StringBuilder();
            while (r.Read())
            {
                if (r.NodeType == XmlNodeType.EndElement && r.Depth == depth) break;
                switch (r.NodeType)
                {
                    case XmlNodeType.Element:
                        if (r.Depth == depth + 1)
                        {
                            if (r.Name == "icon") icon = r.GetAttribute("src") ?? icon;
                            fieldLt = r.GetAttribute("lang") == "lt";
                            field = r.IsEmptyElement ? null : r.Name;
                            sb.Clear();
                        }
                        break;
                    case XmlNodeType.Text:
                    case XmlNodeType.CDATA:
                        if (field != null) sb.Append(r.Value);
                        break;
                    case XmlNodeType.EndElement:
                        if (r.Depth == depth + 1 && field != null)
                        {
                            var t = sb.ToString().Trim();
                            switch (field)
                            {
                                case "title":
                                    if (title.Length == 0 || (fieldLt && t.Length > 0)) title = t;
                                    break;
                                case "desc":
                                    if (desc.Length == 0 || (fieldLt && t.Length > 0)) desc = t;
                                    break;
                                case "category":
                                    if (cat.Length == 0) cat = t;
                                    break;
                            }
                            field = null;
                        }
                        break;
                }
            }
            w.Programme(ch, start, stop, title, desc, cat, icon);
            return true;
        }

        /// <summary>"20261128150000 +0200" -> epoch ms</summary>
        public static long ParseTime(string s0)
        {
            var s = s0?.Trim();
            if (s == null || s.Length < 12) return 0;
            int Num(int a, int b)
            {
                if (b > s.Length) return -1;
                int res = 0;
                for (int i = a; i < b; i++)
                {
                    char c = s[i];
                    if (c < '0' || c > '9') return -1;
                    res = res * 10 + (c - '0');
                }
                return res;
            }
            int y = Num(0, 4), mo = Num(4, 6), d = Num(6, 8), h = Num(8, 10), mi = Num(10, 12);
            int sec = Num(12, 14);
            if (sec < 0) sec = 0;
            if (y < 0 || mo < 1 || mo > 12 || d < 1 || d > 31 || h < 0 || h > 23 || mi < 0 || mi > 59) return 0;
            long ms;
            try
            {
                ms = new DateTimeOffset(y, mo, Math.Min(d, DateTime.DaysInMonth(y, mo)), h, mi, Math.Min(sec, 59), TimeSpan.Zero).ToUnixTimeMilliseconds();
            }
            catch
            {
                return 0;
            }
            int plus = s.IndexOf('+', 12);
            int idx = plus >= 0 ? plus : s.IndexOf('-', 12);
            if (idx >= 0)
            {
                int oh = Num(idx + 1, idx + 3);
                int om = Num(idx + 3, idx + 5);
                if (om < 0) om = 0;
                if (oh >= 0)
                {
                    long off = (oh * 60L + om) * 60_000L;
                    ms -= s[idx] == '+' ? off : -off;
                }
            }
            return ms;
        }
    }

    /// <summary>
    /// XMLTV failuose dažnai būna HTML esybių (&amp;nbsp; ir pan.) arba pavienių &amp; – XmlReader dėl jų sustotų.
    /// Šis skaitytuvas nežinomas esybes paverčia tekstu.
    /// </summary>
    public sealed class EntityFixReader : TextReader
    {
        readonly TextReader inner;
        readonly char[] buf = new char[1 << 16];
        int len, pos;
        readonly StringBuilder pending = new StringBuilder();
        int pendingPos;
        static readonly HashSet<string> Known = new HashSet<string> { "amp", "lt", "gt", "quot", "apos" };
        static readonly Dictionary<string, string> Html = new Dictionary<string, string>
        {
            ["nbsp"] = "&#160;", ["ndash"] = "&#8211;", ["mdash"] = "&#8212;", ["hellip"] = "&#8230;",
            ["laquo"] = "&#171;", ["raquo"] = "&#187;", ["copy"] = "&#169;", ["reg"] = "&#174;",
            ["bdquo"] = "&#8222;", ["ldquo"] = "&#8220;", ["rdquo"] = "&#8221;", ["lsquo"] = "&#8216;", ["rsquo"] = "&#8217;",
        };

        public EntityFixReader(TextReader inner) { this.inner = inner; }

        int RawRead()
        {
            if (pos >= len)
            {
                len = inner.Read(buf, 0, buf.Length);
                pos = 0;
                if (len <= 0) { len = 0; return -1; }
            }
            return buf[pos++];
        }

        int RawPeek()
        {
            if (pos >= len)
            {
                len = inner.Read(buf, 0, buf.Length);
                pos = 0;
                if (len <= 0) { len = 0; return -1; }
            }
            return buf[pos];
        }

        bool FillPending()
        {
            pending.Clear();
            pendingPos = 0;
            int c = RawRead();
            if (c < 0) return false;
            if (c != '&')
            {
                pending.Append((char)c);
                return true;
            }
            // Esybė: & + iki 12 raidžių/skaitmenų/# + ;
            var name = new StringBuilder();
            while (name.Length < 12)
            {
                int p = RawPeek();
                if (p < 0) break;
                char pc = (char)p;
                if (char.IsLetterOrDigit(pc) || (pc == '#' && name.Length == 0))
                {
                    name.Append(pc);
                    RawRead();
                }
                else break;
            }
            bool semi = RawPeek() == ';';
            var n = name.ToString();
            if (semi && n.Length > 0 && (n[0] == '#' || Known.Contains(n)))
            {
                RawRead();
                pending.Append('&').Append(n).Append(';');
            }
            else if (semi && Html.TryGetValue(n, out var rep))
            {
                RawRead();
                pending.Append(rep);
            }
            else
            {
                pending.Append("&amp;").Append(n);
            }
            return true;
        }

        public override int Peek()
        {
            if (pendingPos >= pending.Length && !FillPending()) return -1;
            return pending[pendingPos];
        }

        public override int Read()
        {
            if (pendingPos >= pending.Length && !FillPending()) return -1;
            return pending[pendingPos++];
        }

        public override int Read(char[] buffer, int index, int count)
        {
            int n = 0;
            while (n < count)
            {
                if (pendingPos >= pending.Length)
                {
                    // Greitas kelias: kopijuojam iki kito '&'
                    if (pos >= len)
                    {
                        if (n > 0) break;
                        len = inner.Read(buf, 0, buf.Length);
                        pos = 0;
                        if (len <= 0) { len = 0; break; }
                    }
                    int amp = Array.IndexOf(buf, '&', pos, len - pos);
                    int end = amp < 0 ? len : amp;
                    int take = Math.Min(end - pos, count - n);
                    if (take > 0)
                    {
                        Array.Copy(buf, pos, buffer, index + n, take);
                        pos += take;
                        n += take;
                        continue;
                    }
                    if (!FillPending()) break;
                }
                buffer[index + n++] = pending[pendingPos++];
            }
            return n;
        }

        protected override void Dispose(bool disposing)
        {
            if (disposing) inner.Dispose();
            base.Dispose(disposing);
        }
    }
}
