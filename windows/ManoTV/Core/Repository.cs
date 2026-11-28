using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace ManoTV
{
    public class Repository
    {
        static readonly Regex Adult = new Regex("(?i)(xxx|adult|18\\+|porn|erotic|эрот|взросл|для взрослых)", RegexOptions.Compiled);

        public readonly Db Db;
        public readonly Prefs Prefs;
        readonly SynchronizationContext ui;
        readonly SemaphoreSlim refreshLock = new SemaphoreSlim(1, 1);
        Dictionary<string, (bool locked, bool hidden)> groupPrefs = new Dictionary<string, (bool, bool)>();

        public List<Playlist> Playlists { get; private set; } = new List<Playlist>();
        public List<Channel> Channels { get; private set; } = new List<Channel>();
        public List<GroupInfo> Groups { get; private set; } = new List<GroupInfo>();
        public string EpgInfo { get; private set; } = "";
        public bool Loaded { get; private set; }

        string busy;
        public string Busy => busy;

        public event Action ChannelsChanged;
        public event Action PlaylistsChanged;
        public event Action EpgChanged;
        public event Action BusyChanged;
        public event Action<string> Toast;

        public Repository(SynchronizationContext ui)
        {
            this.ui = ui;
            Directory.CreateDirectory(Paths.Root);
            Db = new Db(Paths.Db);
            Prefs = new Prefs();
        }

        void Post(Action a)
        {
            if (a == null) return;
            if (ui != null) ui.Post(_ => a(), null);
            else a();
        }

        public void ShowToast(string msg)
        {
            App.Log("toast: " + msg);
            Post(() => Toast?.Invoke(msg));
        }

        void SetBusy(string b)
        {
            busy = b;
            Post(() => BusyChanged?.Invoke());
        }

        public void Start()
        {
            Task.Run(async () =>
            {
                try
                {
                    Reload();
                }
                catch (Exception e)
                {
                    ShowToast("Klaida įkeliant duomenis: " + e.Message);
                }
                Loaded = true;
                Post(() => ChannelsChanged?.Invoke());
                await AutoRefresh();
                while (true)
                {
                    await Task.Delay(TimeSpan.FromHours(1));
                    await AutoRefresh();
                }
            });
        }

        // ---------- Įkėlimas iš DB ----------

        void Reload()
        {
            var pls = Db.Playlists();
            var gp = Db.GroupPrefs();
            var idx = Db.Index();
            var list = Db.LoadChannels();
            foreach (var ch in list)
            {
                if (gp.TryGetValue(ch.Group, out var g))
                {
                    ch.GroupLocked = g.locked;
                    ch.GroupHidden = g.hidden;
                }
                ch.EpgId = ResolveEpg(ch, idx);
                if (string.IsNullOrWhiteSpace(ch.Logo) && ch.EpgId != null && idx.Icons.TryGetValue(ch.EpgId, out var ic)) ch.Logo = ic;
            }
            groupPrefs = gp;
            var groups = BuildGroups(list, gp);
            var info = BuildEpgInfo();
            Post(() =>
            {
                Playlists = pls;
                Channels = list;
                Groups = groups;
                EpgInfo = info;
                PlaylistsChanged?.Invoke();
                ChannelsChanged?.Invoke();
                EpgChanged?.Invoke();
            });
        }

        string BuildEpgInfo()
        {
            int n = Db.ProgrammeCount();
            long t = Prefs.D.EpgUpdated;
            return t == 0 ? "Dar neatnaujinta" : n + " laidų · atnaujinta " + Tm.Local(t).ToString("yyyy-MM-dd HH:mm");
        }

        static string ResolveEpg(Channel ch, Db.EpgIndex idx)
        {
            var id = ch.TvgId.Trim().ToLowerInvariant();
            if (id.Length > 0 && idx.Ids.Contains(id)) return id;
            var n1 = Names.Norm(ch.TvgName);
            if (n1.Length > 0 && idx.ByName.TryGetValue(n1, out var a)) return a;
            var n2 = Names.Norm(ch.Name);
            if (n2.Length > 0 && idx.ByName.TryGetValue(n2, out var b)) return b;
            return null;
        }

        static List<GroupInfo> BuildGroups(List<Channel> list, Dictionary<string, (bool locked, bool hidden)> gp)
        {
            var counts = new Dictionary<string, int>();
            var order = new List<string>();
            foreach (var c in list)
            {
                if (!counts.ContainsKey(c.Group))
                {
                    counts[c.Group] = 0;
                    order.Add(c.Group);
                }
                counts[c.Group]++;
            }
            return order.Select(n =>
            {
                gp.TryGetValue(n, out var g);
                return new GroupInfo { Name = n, Count = counts[n], Locked = g.locked, Hidden = g.hidden };
            }).ToList();
        }

        // ---------- Grojaraščiai ----------

        public async Task<long> SavePlaylist(Playlist p, string localFile)
        {
            return await Task.Run(() =>
            {
                long id = Db.SavePlaylist(p);
                if (!string.IsNullOrEmpty(localFile))
                {
                    var dest = Path.Combine(Paths.Playlists, "playlist_" + id + ".m3u");
                    if (!string.Equals(Path.GetFullPath(localFile), Path.GetFullPath(dest), StringComparison.OrdinalIgnoreCase))
                        File.Copy(localFile, dest, true);
                    var q = p.Copy();
                    q.Id = id;
                    q.Url = new Uri(dest).AbsoluteUri;
                    Db.SavePlaylist(q);
                }
                var pls = Db.Playlists();
                Post(() =>
                {
                    Playlists = pls;
                    PlaylistsChanged?.Invoke();
                });
                return id;
            });
        }

        public async Task DeletePlaylist(long id)
        {
            await Task.Run(() =>
            {
                Db.DeletePlaylist(id);
                try { File.Delete(Path.Combine(Paths.Playlists, "playlist_" + id + ".m3u")); } catch { }
                Reload();
            });
        }

        public async Task<bool> RefreshPlaylist(long id)
        {
            await refreshLock.WaitAsync();
            try { return await DoRefreshPlaylist(id); }
            finally { refreshLock.Release(); }
        }

        public async Task<bool> RefreshEpg()
        {
            await refreshLock.WaitAsync();
            try { return await DoRefreshEpg(); }
            finally { refreshLock.Release(); }
        }

        public async Task RefreshAll()
        {
            await refreshLock.WaitAsync();
            try
            {
                foreach (var p in Db.Playlists()) await DoRefreshPlaylist(p.Id);
                await DoRefreshEpg();
            }
            finally { refreshLock.Release(); }
        }

        async Task AutoRefresh()
        {
            await refreshLock.WaitAsync();
            try
            {
                long now = Tm.Now();
                bool changed = false;
                foreach (var p in Db.Playlists())
                {
                    if (now - p.Updated > 24 * Tm.Hour)
                    {
                        await DoRefreshPlaylist(p.Id);
                        changed = true;
                    }
                }
                if (changed || now - Prefs.D.EpgUpdated > 12 * Tm.Hour || Db.ProgrammeCount() == 0) await DoRefreshEpg();
            }
            catch (Exception e)
            {
                ShowToast("Atnaujinimo klaida: " + e.Message);
            }
            finally { refreshLock.Release(); }
        }

        static ParsedChannel Resolve(ParsedChannel pc, Playlist p)
        {
            var mode = pc.CatchupMode;
            int days = pc.CatchupDays;
            switch (p.CatchupMode)
            {
                case "auto": case "": break;
                case "none": mode = ""; break;
                case "detect": mode = "auto"; break;
                default: mode = p.CatchupMode; break;
            }
            if (p.CatchupDays > 0 && mode.Length > 0) days = p.CatchupDays;
            if (mode.Length > 0 && days <= 0) days = 7;
            if (mode.Length > 0) mode = Catchup.ResolveMode(mode, pc.Url, pc.CatchupSource);
            pc.CatchupMode = mode;
            pc.CatchupDays = mode.Length == 0 ? 0 : days;
            return pc;
        }

        async Task<bool> DoRefreshPlaylist(long id)
        {
            var p = Db.Playlists().FirstOrDefault(x => x.Id == id);
            if (p == null) return false;
            SetBusy("Atnaujinamas „" + p.Name + "“…");
            var f = Path.Combine(Paths.Cache, "pl_" + p.Id + ".m3u");
            try
            {
                await Http.Download(p.Url, f, string.IsNullOrWhiteSpace(p.UserAgent) ? Prefs.D.DefaultUa : p.UserAgent);
                ParsedPlaylist parsed;
                using (var s = Http.OpenMaybeCompressed(f))
                using (var rd = new StreamReader(s, Encoding.UTF8, true))
                    parsed = M3uParser.Parse(rd, p.SkipVod);
                if (parsed.Channels.Count == 0) throw new IOException("grojaraštyje nerasta kanalų");
                var rows = parsed.Channels.Select(c => Resolve(c, p)).ToList();
                await Task.Run(() => Db.ReplaceChannels(p.Id, rows));
                // Suaugusiųjų grupės pirmą kartą automatiškai paslepiamos ir užrakinamos
                var gp = Db.GroupPrefs();
                foreach (var g in rows.Select(r => r.Group).Distinct())
                    if (Adult.IsMatch(g) && !gp.ContainsKey(g)) Db.SetGroupPref(g, true, true);
                var q = p.Copy();
                q.Updated = Tm.Now();
                q.ChannelCount = rows.Count;
                q.LastError = "";
                if (string.IsNullOrWhiteSpace(p.EpgUrl)) q.EpgUrl = string.Join(",", parsed.EpgUrls);
                Db.SavePlaylist(q);
                Reload();
                return true;
            }
            catch (Exception e)
            {
                var q = p.Copy();
                q.LastError = e.Message;
                Db.SavePlaylist(q);
                ShowToast("Nepavyko atnaujinti „" + p.Name + "“: " + e.Message);
                Reload();
                return false;
            }
            finally
            {
                try { File.Delete(f); } catch { }
                SetBusy(null);
            }
        }

        public List<string> EpgUrls()
        {
            var o = new List<string>();
            void Add(string s)
            {
                foreach (var u in (s ?? "").Split(new[] { ',', '\n', '\r', ' ' }, StringSplitOptions.RemoveEmptyEntries))
                {
                    var t = u.Trim();
                    if (t.Length > 0 && !o.Contains(t)) o.Add(t);
                }
            }
            foreach (var p in Db.Playlists()) Add(p.EpgUrl);
            Add(Prefs.D.EpgExtra);
            return o;
        }

        async Task<bool> DoRefreshEpg()
        {
            var urls = EpgUrls();
            var chs = Db.LoadChannels();
            if (urls.Count == 0 || chs.Count == 0) return false;
            var files = new List<string>();
            var errors = new List<string>();
            try
            {
                for (int i = 0; i < urls.Count; i++)
                {
                    SetBusy($"Siunčiama TV programa ({i + 1}/{urls.Count})…");
                    try
                    {
                        var f = Path.Combine(Paths.Cache, "epg_" + i + ".xml");
                        await Http.Download(urls[i], f, Prefs.D.DefaultUa);
                        files.Add(f);
                    }
                    catch (Exception e)
                    {
                        errors.Add(urls[i].Substring(0, Math.Min(60, urls[i].Length)) + ": " + e.Message);
                    }
                }
                if (files.Count == 0)
                {
                    ShowToast("Nepavyko parsisiųsti TV programos. " + errors.FirstOrDefault());
                    return false;
                }
                SetBusy("Apdorojama TV programa…");
                var ids = new HashSet<string>();
                var names = new HashSet<string>();
                foreach (var c in chs)
                {
                    var id = c.TvgId.Trim().ToLowerInvariant();
                    if (id.Length > 0) ids.Add(id);
                    var a = Names.Norm(c.TvgName);
                    if (a.Length > 0) names.Add(a);
                    var b = Names.Norm(c.Name);
                    if (b.Length > 0) names.Add(b);
                }
                long now = Tm.Now();
                long minT = now - 15 * Tm.Day, maxT = now + 10 * Tm.Day;
                int count = 0;
                await Task.Run(() =>
                {
                    Db.ReplaceEpg(w =>
                    {
                        var owner = new Dictionary<string, int>();
                        for (int fi = 0; fi < files.Count; fi++)
                        {
                            try
                            {
                                using var inp = Http.OpenMaybeCompressed(files[fi]);
                                count += Xmltv.Import(inp, fi, owner, ids, names, minT, maxT, w);
                            }
                            catch (Exception e)
                            {
                                errors.Add("EPG " + (fi + 1) + ": " + e.Message);
                            }
                        }
                    });
                });
                Prefs.D.EpgUpdated = now;
                Prefs.Save();
                Reload();
                if (count == 0) ShowToast("TV programa įkelta, bet nerasta atitinkančių kanalų (patikrinkite tvg-id).");
                else if (errors.Count > 0) ShowToast("TV programa: " + count + " laidų. Klaidos: " + errors[0]);
                else ShowToast("TV programa atnaujinta: " + count + " laidų");
                return true;
            }
            finally
            {
                foreach (var f in files) { try { File.Delete(f); } catch { } }
                SetBusy(null);
            }
        }

        // ---------- Žymos ----------

        public void SetChannelFlags(Channel ch, bool favorite, bool locked, bool hidden)
        {
            ch.Favorite = favorite;
            ch.Locked = locked;
            ch.Hidden = hidden;
            var key = ch.Key;
            Task.Run(() => Db.SetChannelPref(key, favorite, locked, hidden));
            ChannelsChanged?.Invoke();
        }

        public void SetGroupFlags(string name, bool locked, bool hidden)
        {
            groupPrefs[name] = (locked, hidden);
            foreach (var c in Channels)
            {
                if (c.Group != name) continue;
                c.GroupLocked = locked;
                c.GroupHidden = hidden;
            }
            foreach (var g in Groups)
            {
                if (g.Name != name) continue;
                g.Locked = locked;
                g.Hidden = hidden;
            }
            Task.Run(() => Db.SetGroupPref(name, locked, hidden));
            ChannelsChanged?.Invoke();
        }

        public string PlaylistUa(long id) => Playlists.FirstOrDefault(p => p.Id == id)?.UserAgent ?? "";

        // ---------- TV programa ----------

        long ShiftMs(Channel ch) => (ch.ShiftMin + Prefs.D.EpgOffsetMin) * Tm.Minute;

        public bool HasEpg(Channel ch) => ch.EpgId != null;

        public Task<List<Programme>> NowNext(Channel ch, long now) => Task.Run(() =>
        {
            if (ch.EpgId == null) return new List<Programme>();
            long s = ShiftMs(ch);
            return Db.NowNext(ch.EpgId, now - s).Select(p => p.Shifted(s)).ToList();
        });

        public Task<List<Programme>> Programmes(Channel ch, long from, long to) => Task.Run(() =>
        {
            if (ch.EpgId == null) return new List<Programme>();
            long s = ShiftMs(ch);
            return Db.Programmes(ch.EpgId, from - s, to - s).Select(p => p.Shifted(s)).ToList();
        });

        public Task<Programme> ProgrammeAt(Channel ch, long t) => Task.Run(() =>
        {
            if (ch.EpgId == null) return null;
            long s = ShiftMs(ch);
            return Db.ProgrammeAt(ch.EpgId, t - s)?.Shifted(s);
        });

        public Task<Programme> NextAfter(Channel ch, long t) => Task.Run(() =>
        {
            if (ch.EpgId == null) return null;
            long s = ShiftMs(ch);
            return Db.NextAfter(ch.EpgId, t - s)?.Shifted(s);
        });

        /// <summary>Atnaujina visų kanalų „dabar rodoma“ laukus (plytelėms).</summary>
        public async Task UpdateNow()
        {
            var chs = Channels;
            long now = Tm.Now();
            var res = await Task.Run(() =>
            {
                var o = new List<(Channel, Programme)>();
                foreach (var grp in chs.Where(c => c.EpgId != null).GroupBy(ShiftMs))
                {
                    long s = grp.Key;
                    var m = Db.AllNow(now - s);
                    foreach (var c in grp)
                        o.Add((c, m.TryGetValue(c.EpgId, out var p) ? p.Shifted(s) : null));
                }
                return o;
            });
            foreach (var (c, p) in res)
            {
                c.NowTitle = p?.Title ?? "";
                c.NowProgress = p?.Progress(now) ?? 0;
                c.NowTime = p == null ? "" : p.TimeRange;
            }
        }

        public Task<List<(Channel ch, Programme p)>> SearchProgrammes(string q)
        {
            var byEpg = Channels.Where(c => c.EpgId != null && !c.IsHidden).GroupBy(c => c.EpgId).ToDictionary(g => g.Key, g => g.First());
            return Task.Run(() =>
            {
                long now = Tm.Now();
                var o = new List<(Channel, Programme)>();
                foreach (var (epg, p) in Db.Search(q, now - 8 * Tm.Day, now + 8 * Tm.Day, 400))
                {
                    if (!byEpg.TryGetValue(epg, out var ch)) continue;
                    var sp = p.Shifted(ShiftMs(ch));
                    bool past = sp.Stop <= now;
                    if (past && (!ch.HasArchive || sp.Start < now - ch.ArchiveMs)) continue;
                    o.Add((ch, sp));
                }
                return o.OrderBy(x => Math.Abs(x.Item2.Start - now)).Take(150).OrderBy(x => x.Item2.Start).ToList();
            });
        }
    }
}
