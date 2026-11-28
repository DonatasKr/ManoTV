using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using MonoTorrent;
using MonoTorrent.Client;

namespace ManoTV
{
    public class TFile
    {
        public int Index { get; set; }
        public string Path { get; set; } = "";
        public string Name { get; set; } = "";
        public long Size { get; set; }
        public string Ext => System.IO.Path.GetExtension(Name).TrimStart('.').ToLowerInvariant();
        public bool IsVideo => TorrentEngine.Video.Contains(Ext);
        public bool IsSub => TorrentEngine.Subs.Contains(Ext);
        public string SizeText => Tm.Size(Size);
    }

    public class TItem
    {
        public string Hash { get; set; } = "";
        public string Name { get; set; } = "";
        public long Size { get; set; }
        public bool IsPrivate { get; set; }
        public List<TFile> Files { get; set; } = new List<TFile>();
        public DateTime Added { get; set; }
        public List<TFile> Videos => Files.Where(f => f.IsVideo).OrderBy(f => f.Path, StringComparer.OrdinalIgnoreCase).ToList();
        public string Info => Tm.Size(Size) + " · " + Videos.Count + (Videos.Count == 1 ? " vaizdo failas" : " vaizdo failai") + (IsPrivate ? " · privatus" : "");
    }

    public class TStatus
    {
        public string State = "";
        public long Down, Up;
        public int Peers, Seeds;
        public double Progress;
        public string Tracker;
    }

    /// <summary>
    /// Torrentai (MonoTorrent): tik transliacija – siunčiama nuo žiūrimos vietos, upload apribotas iki minimumo,
    /// išėjus iš grotuvo duomenys ištrinami.
    /// </summary>
    public class TorrentEngine
    {
        public static readonly HashSet<string> Video = new HashSet<string> { "mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "mpg", "mpeg", "wmv", "flv", "3gp" };
        public static readonly HashSet<string> Subs = new HashSet<string> { "srt", "ass", "ssa", "sub", "vtt" };

        ClientEngine engine;
        readonly object gate = new object();
        public List<TItem> Items { get; private set; } = new List<TItem>();
        public event Action ItemsChanged;
        /// <summary>Paleidimo eigos tekstas (rodomas grotuve).</summary>
        public Action<string> Progress;
        readonly SynchronizationContext ui;

        TorrentManager active;
        readonly ConcurrentDictionary<string, string> trackerMsgs = new ConcurrentDictionary<string, string>();

        public TorrentEngine(SynchronizationContext ui)
        {
            this.ui = ui;
            Task.Run(() =>
            {
                Wipe();
                LoadItems();
                // Variklis paruošiamas iš anksto – pirmas torrentas startuoja greičiau
                try { Engine(); } catch { }
            });
        }

        void Post(Action a)
        {
            if (ui != null) ui.Post(_ => a(), null);
            else a();
        }

        ClientEngine Engine()
        {
            lock (gate)
            {
                if (engine != null) return engine;
                var sb = new EngineSettingsBuilder
                {
                    CacheDirectory = Paths.TorrentCache,
                    AllowPortForwarding = true,
                    AutoSaveLoadDhtCache = true,
                    AutoSaveLoadFastResume = false,
                    AutoSaveLoadMagnetLinkMetadata = true,
                    // Upload – mažas (MonoTorrent riboja ir protokolo žinutes, per mažas limitas stabdo siuntimą)
                    MaximumUploadRate = 64 * 1024,
                    MaximumConnections = 250,
                    MaximumHalfOpenConnections = 40,
                };
                engine = new ClientEngine(sb.ToSettings());
                return engine;
            }
        }

        static TorrentSettings TSettings() => new TorrentSettingsBuilder
        {
            AllowDht = true,
            AllowPeerExchange = true,
            MaximumConnections = 150,
            UploadSlots = 1,
            MaximumUploadRate = 48 * 1024,
            CreateContainingDirectory = true,
        }.ToSettings();

        void Wipe()
        {
            try
            {
                foreach (var d in Directory.GetDirectories(Paths.TorrentData)) Directory.Delete(d, true);
                foreach (var f in Directory.GetFiles(Paths.TorrentData)) File.Delete(f);
            }
            catch
            {
            }
        }

        // ---------- Sąrašas ----------

        void LoadItems()
        {
            var list = new List<TItem>();
            foreach (var f in Directory.GetFiles(Paths.TorrentMeta, "*.torrent"))
            {
                try
                {
                    var t = Torrent.Load(f);
                    list.Add(ToItem(t, File.GetLastWriteTime(f)));
                }
                catch
                {
                }
            }
            list = list.OrderByDescending(i => i.Added).ToList();
            Post(() =>
            {
                Items = list;
                ItemsChanged?.Invoke();
            });
        }

        static TItem ToItem(Torrent t, DateTime added)
        {
            var it = new TItem
            {
                Hash = t.InfoHashes.V1OrV2.ToHex().ToLowerInvariant(),
                Name = t.Name,
                Size = t.Size,
                IsPrivate = t.IsPrivate,
                Added = added,
            };
            for (int i = 0; i < t.Files.Count; i++)
            {
                var f = t.Files[i];
                if (f.Length <= 0) continue;
                it.Files.Add(new TFile { Index = i, Path = f.Path, Name = System.IO.Path.GetFileName(f.Path), Size = f.Length });
            }
            return it;
        }

        string MetaPath(string hash) => System.IO.Path.Combine(Paths.TorrentMeta, hash + ".torrent");

        public async Task<TItem> AddTorrentBytes(byte[] bytes)
        {
            return await Task.Run(() =>
            {
                var t = Torrent.Load(new ReadOnlySpan<byte>(bytes));
                var item = ToItem(t, DateTime.Now);
                File.WriteAllBytes(MetaPath(item.Hash), bytes);
                Post(() =>
                {
                    Items = new[] { item }.Concat(Items.Where(i => i.Hash != item.Hash)).ToList();
                    ItemsChanged?.Invoke();
                });
                return item;
            });
        }

        public async Task<TItem> AddMagnet(string uri, IProgress<string> progress)
        {
            var link = MagnetLink.Parse(uri.Trim());
            var eng = Engine();
            var tmp = System.IO.Path.Combine(Paths.TorrentData, "magnet_" + Guid.NewGuid().ToString("N"));
            var m = await eng.AddAsync(link, tmp, TSettings());
            try
            {
                progress?.Report("Gaunama torrento informacija…");
                await m.StartAsync();
                using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(120));
                await m.WaitForMetadataAsync(cts.Token);
                byte[] bytes = null;
                for (int i = 0; i < 50 && bytes == null; i++)
                {
                    if (File.Exists(m.MetadataPath)) bytes = File.ReadAllBytes(m.MetadataPath);
                    else await Task.Delay(100);
                }
                if (bytes == null) throw new IOException("nepavyko išsaugoti torrento informacijos");
                return await AddTorrentBytes(bytes);
            }
            catch (OperationCanceledException)
            {
                throw new IOException("nepavyko gauti torrento informacijos (nėra peer'ų?)");
            }
            finally
            {
                try
                {
                    if (m.State != TorrentState.Stopped) await m.StopAsync(TimeSpan.FromSeconds(5));
                    await eng.RemoveAsync(m, RemoveMode.CacheDataAndDownloadedData);
                }
                catch
                {
                }
                try { Directory.Delete(tmp, true); } catch { }
            }
        }

        public async Task Remove(string hash)
        {
            if (active != null && ItemHash(active) == hash) await StopStream();
            try { File.Delete(MetaPath(hash)); } catch { }
            Items = Items.Where(i => i.Hash != hash).ToList();
            ItemsChanged?.Invoke();
        }

        static string ItemHash(TorrentManager m) => m.InfoHashes.V1OrV2.ToHex().ToLowerInvariant();

        public async Task ClearAll()
        {
            await StopStream();
            await Task.Run(Wipe);
        }

        public long UsedBytes()
        {
            try
            {
                return new DirectoryInfo(Paths.TorrentData).EnumerateFiles("*", SearchOption.AllDirectories).Sum(f => f.Length);
            }
            catch
            {
                return 0;
            }
        }

        // ---------- Srautas ----------

        TorrentHttp activeHttp;

        /// <summary>Paleidžia torrentą ir grąžina vietinę HTTP nuorodą grotuvui.</summary>
        public async Task<string> StartStream(TItem item, TFile file, CancellationToken ct)
        {
            await StopStream();
            var eng = Engine();
            var t = await Torrent.LoadAsync(MetaPath(item.Hash));
            var dir = System.IO.Path.Combine(Paths.TorrentData, item.Hash);
            trackerMsgs.Clear();
            App.Log("torrent: add " + item.Name + " / " + file.Path + " private=" + t.IsPrivate + " pieces=" + t.PieceLength);
            var m = await eng.AddStreamingAsync(t, dir, TSettings());
            active = m;
            m.TrackerManager.AnnounceComplete += OnAnnounce;
            foreach (var f in m.Files)
            {
                bool want = f.Path == file.Path || (f.Path.EndsWith(".srt", StringComparison.OrdinalIgnoreCase) && SameBase(f.Path, file.Path));
                await m.SetFilePriorityAsync(f, want ? Priority.Normal : Priority.DoNotDownload);
            }
            await m.StartAsync();
            ct.ThrowIfCancellationRequested();
            var mf = m.Files.First(f => f.Path == file.Path);
            // Iš anksto parsiunčiam failo galą ir pradžią (MKV cues / MP4 moov), kad VLC nešokinėtų pirmyn-atgal
            Progress?.Invoke("Siunčiama failo pradžia…");
            try
            {
                using var pre = await m.StreamProvider.CreateStreamAsync(mf, true, ct);
            }
            catch (OperationCanceledException)
            {
                throw;
            }
            catch (Exception e)
            {
                App.Log("torrent: prebuffer " + e.Message);
            }
            ct.ThrowIfCancellationRequested();
            App.Log("torrent: prebuffer done");
            var http = new TorrentHttp(m, mf);
            activeHttp = http;
            App.Log("torrent: started, http=" + http.Url + " picker=" + http.HasPicker);
            File.SetLastWriteTime(MetaPath(item.Hash), DateTime.Now);
            return http.Url;
        }

        static bool SameBase(string a, string b)
        {
            var x = System.IO.Path.GetFileNameWithoutExtension(a);
            var y = System.IO.Path.GetFileNameWithoutExtension(b);
            return x.StartsWith(y, StringComparison.OrdinalIgnoreCase);
        }

        void OnAnnounce(object sender, MonoTorrent.Trackers.AnnounceResponseEventArgs e)
        {
            try
            {
                var host = e.Tracker?.Uri?.Host ?? "trackeris";
                string msg;
                if (e.Successful)
                {
                    int n = e.Peers?.Values.Sum(l => l.Count) ?? 0;
                    msg = "atsakė, " + n + " peer'ų";
                    if (!string.IsNullOrEmpty(e.Tracker?.WarningMessage)) msg += " (" + e.Tracker.WarningMessage + ")";
                }
                else
                {
                    var f = e.Tracker?.FailureMessage;
                    msg = "klaida – " + (string.IsNullOrEmpty(f) ? "nepasiekiamas" : f);
                }
                trackerMsgs[host] = msg.Length > 120 ? msg.Substring(0, 120) : msg;
            }
            catch
            {
            }
        }

        public TStatus Status()
        {
            var m = active;
            if (m == null) return null;
            var tr = string.Join(" · ", trackerMsgs.OrderBy(k => k.Key).Select(k => k.Key + ": " + k.Value));
            return new TStatus
            {
                State = m.State.ToString(),
                Down = m.Monitor.DownloadRate,
                Up = m.Monitor.UploadRate,
                Peers = m.OpenConnections,
                Seeds = m.Peers.Seeds,
                Progress = m.Progress,
                Tracker = tr.Length > 0 ? tr : null,
            };
        }

        public async Task<List<string>> ReadySubtitles(TItem item, TFile video)
        {
            var o = new List<string>();
            var m = active;
            if (m == null) return o;
            var done = new List<string>();
            foreach (var f in m.Files)
            {
                if (!f.Path.EndsWith(".srt", StringComparison.OrdinalIgnoreCase) || !SameBase(f.Path, video.Path)) continue;
                try
                {
                    if (f.BitField.AllTrue) done.Add(f.FullPath);
                }
                catch
                {
                }
            }
            if (done.Count == 0) return o;
            try { await m.Engine.DiskManager.FlushAsync(m); } catch { }
            foreach (var p in done) if (File.Exists(p)) o.Add(p);
            return o;
        }

        /// <summary>Sustabdo ir ištrina atsisiųstus duomenis.</summary>
        public async Task StopStream()
        {
            var m = active;
            var h = activeHttp;
            active = null;
            activeHttp = null;
            trackerMsgs.Clear();
            try { h?.Dispose(); } catch { }
            if (m == null) return;
            try { m.TrackerManager.AnnounceComplete -= OnAnnounce; } catch { }
            try
            {
                var eng = Engine();
                await m.StopAsync(TimeSpan.FromSeconds(5));
                await eng.RemoveAsync(m, RemoveMode.CacheDataAndDownloadedData);
            }
            catch
            {
            }
            await Task.Run(Wipe);
        }

        public async Task Shutdown()
        {
            await StopStream();
            try { if (engine != null) await engine.StopAllAsync(); } catch { }
        }
    }
}
