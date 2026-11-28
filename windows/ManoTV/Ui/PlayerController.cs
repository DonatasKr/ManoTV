using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Threading;
using LibVLCSharp.Shared;

namespace ManoTV
{
    /// <summary>Vienas LibVLC grotuvas visai programai. Visos (galimai blokuojančios) komandos vykdomos atskiroje gijoje eilės tvarka.</summary>
    public static class Vlc
    {
        static LibVLC lib;
        static MediaPlayer mp;
        static readonly BlockingCollection<Action> Queue = new BlockingCollection<Action>();
        static Thread worker;

        public static LibVLC Lib
        {
            get
            {
                Init();
                return lib;
            }
        }

        public static MediaPlayer Mp
        {
            get
            {
                Init();
                return mp;
            }
        }

        static void Init()
        {
            if (lib != null) return;
            lib = new LibVLC(
                "--network-caching=1500",
                "--live-caching=1500",
                "--file-caching=1500",
                "--http-reconnect",
                "--no-video-title-show",
                "--no-snapshot-preview",
                "--no-osd",
                "--no-stats",
                "--avcodec-hw=any",
                "--no-sub-autodetect-file");
            mp = new MediaPlayer(lib) { EnableKeyInput = false, EnableMouseInput = false };
            worker = new Thread(() =>
            {
                foreach (var a in Queue.GetConsumingEnumerable())
                {
                    try { a(); }
                    catch (Exception e) { App.Log("VLC: " + e.Message); }
                }
            }) { IsBackground = true, Name = "vlc-cmd" };
            worker.Start();
        }

        public static void Run(Action a)
        {
            Init();
            Queue.Add(a);
        }

        public static Task RunAsync(Action a)
        {
            var tcs = new TaskCompletionSource<bool>();
            Run(() =>
            {
                try
                {
                    a();
                    tcs.TrySetResult(true);
                }
                catch (Exception e)
                {
                    tcs.TrySetException(e);
                }
            });
            return tcs.Task;
        }

        public static void Play(Media media)
        {
            Run(() =>
            {
                Mp.Play(media);
                media.Dispose();
            });
        }

        public static void Stop() => Run(() => Mp.Stop());

        public static List<(int id, string name)> AudioTracks()
        {
            try { return Mp.AudioTrackDescription.Where(t => t.Id >= 0).Select(t => (t.Id, t.Name ?? ("Takelis " + t.Id))).ToList(); }
            catch { return new List<(int, string)>(); }
        }

        public static List<(int id, string name)> SpuTracks()
        {
            try { return Mp.SpuDescription.Select(t => (t.Id, t.Id < 0 ? "Išjungti" : (t.Name ?? ("Subtitrai " + t.Id)))).ToList(); }
            catch { return new List<(int, string)>(); }
        }
    }

    /// <summary>TV grotuvo logika: tiesioginis srautas, archyvas, atsukimas, pauzė, automatinis persijungimas.</summary>
    public class PlayerController
    {
        public class ArchiveInfo
        {
            public long ReqStart, ReqEnd;
        }

        readonly Repository repo;
        readonly Dispatcher disp;
        public Channel Channel { get; private set; }
        public ArchiveInfo Archive { get; private set; }
        public bool Paused { get; private set; }
        public bool Buffering { get; private set; } = true;
        public string Error { get; private set; }
        public Func<List<Channel>> ZapList;
        public event Action ChannelChanged;

        Channel previous;
        long pausedAt;
        int generation, retries;
        DispatcherTimer retryTimer;
        bool active;
        long startedAt;

        public PlayerController(Repository repo, Dispatcher disp)
        {
            this.repo = repo;
            this.disp = disp;
        }

        public void Attach()
        {
            active = true;
            var mp = Vlc.Mp;
            mp.Playing += OnPlaying;
            mp.Buffering += OnBuffering;
            mp.EncounteredError += OnVlcError;
            mp.EndReached += OnEndReached;
            Vlc.Run(() => Vlc.Mp.Volume = App.Prefs.D.Volume);
        }

        public void Detach()
        {
            active = false;
            generation++;
            retryTimer?.Stop();
            var mp = Vlc.Mp;
            mp.Playing -= OnPlaying;
            mp.Buffering -= OnBuffering;
            mp.EncounteredError -= OnVlcError;
            mp.EndReached -= OnEndReached;
            Vlc.Stop();
            Channel = null;
            Archive = null;
        }

        void Ui(Action a) => disp.BeginInvoke(a);

        void OnPlaying(object s, EventArgs e) => Ui(() =>
        {
            Buffering = false;
            Error = null;
            retries = 0;
        });

        void OnBuffering(object s, MediaPlayerBufferingEventArgs e)
        {
            var c = e.Cache;
            Ui(() => Buffering = c < 100f);
        }

        void OnVlcError(object s, EventArgs e) => Ui(OnError);

        void OnEndReached(object s, EventArgs e) => Ui(OnEnded);

        static long Now() => Tm.Now();

        /// <summary>Absoliutus šiuo metu žiūrimas laikas (ms).</summary>
        public long Position()
        {
            var a = Archive;
            if (a == null) return Paused ? pausedAt : Now();
            long t = 0;
            try { t = Math.Max(0, Vlc.Mp.Time); } catch { }
            return a.ReqStart + t;
        }

        public void RequestChannel(Channel ch, long? at = null)
        {
            void Go()
            {
                if (at == null) PlayLive(ch);
                else PlayArchive(ch, at.Value);
            }
            if (ch.IsLocked && ch.Key != Channel?.Key) Pin.Require("„" + ch.Name + "“ užrakintas", Go);
            else Go();
        }

        public void PlayLive(Channel ch)
        {
            generation++;
            if (Channel != null && Channel.Key != ch.Key) previous = Channel;
            bool changed = Channel?.Key != ch.Key;
            Channel = ch;
            Archive = null;
            Paused = false;
            retries = 0;
            Start(ch, ch.Url);
            Played(ch, changed);
        }

        public async void PlayArchive(Channel ch, long at)
        {
            int gen = ++generation;
            if (Channel != null && Channel.Key != ch.Key) previous = Channel;
            bool changed = Channel?.Key != ch.Key;
            Channel = ch;
            Paused = false;
            Buffering = true;
            long n = Now();
            Programme prog = null;
            try { prog = await repo.ProgrammeAt(ch, at); } catch { }
            long end = prog?.Stop ?? at + 2 * Tm.Hour;
            if (end > n) end = n;
            if (end - at < Tm.Minute) end = at + Tm.Minute;
            if (gen != generation) return;
            Archive = new ArchiveInfo { ReqStart = at, ReqEnd = end };
            Start(ch, Catchup.BuildUrl(ch, at, end, n));
            Played(ch, changed);
        }

        void Played(Channel ch, bool changed)
        {
            App.Prefs.D.LastChannelKey = ch.Key;
            App.Prefs.Save();
            if (changed) ChannelChanged?.Invoke();
        }

        public void PreviousChannel()
        {
            if (previous != null) RequestChannel(previous);
        }

        void Start(Channel ch, string url)
        {
            if (!active) return;
            retryTimer?.Stop();
            Error = null;
            Buffering = true;
            startedAt = Now();
            var ua = First(ch.UserAgent, repo.PlaylistUa(ch.PlaylistId), App.Prefs.D.DefaultUa, Http.DefaultUa);
            var media = new Media(Vlc.Lib, url, FromType.FromLocation);
            media.AddOption(":http-user-agent=" + ua);
            if (!string.IsNullOrWhiteSpace(ch.Referrer)) media.AddOption(":http-referrer=" + ch.Referrer);
            if (App.Prefs.D.Deinterlace)
            {
                media.AddOption(":deinterlace=1");
                media.AddOption(":deinterlace-mode=yadif2x");
            }
            Vlc.Play(media);
        }

        static string First(params string[] v) => v.FirstOrDefault(x => !string.IsNullOrWhiteSpace(x)) ?? "";

        void OnError()
        {
            if (!active || Channel == null) return;
            Error = "Nepavyko atkurti srauto";
            Buffering = false;
            if (retries < 6)
            {
                retries++;
                int gen = generation;
                retryTimer?.Stop();
                retryTimer = new DispatcherTimer(DispatcherPriority.Normal, disp) { Interval = TimeSpan.FromSeconds(2 * retries) };
                retryTimer.Tick += (s, e) =>
                {
                    retryTimer.Stop();
                    if (gen == generation) Restart();
                };
                retryTimer.Start();
            }
        }

        public void Restart()
        {
            var ch = Channel;
            if (ch == null) return;
            if (Archive == null) Start(ch, ch.Url);
            else PlayArchive(ch, Position());
        }

        void OnEnded()
        {
            var ch = Channel;
            if (!active || ch == null) return;
            var a = Archive;
            if (a == null)
            {
                // Tiesioginis srautas nutrūko – jungiamės iš naujo
                if (Now() - startedAt < 5000) OnError();
                else Restart();
                return;
            }
            if (a.ReqEnd >= Now() - 30_000L) PlayLive(ch);
            else PlayArchive(ch, a.ReqEnd);
        }

        /// <summary>Peršokti į absoliutų laiką: archyvas arba tiesioginis eteris.</summary>
        public void SeekTo(long t)
        {
            var ch = Channel;
            if (ch == null) return;
            long n = Now();
            if (t >= n - 15_000L)
            {
                if (Archive != null || Paused) PlayLive(ch);
                return;
            }
            if (!ch.HasArchive) return;
            long target = Math.Max(t, n - ch.ArchiveMs + Tm.Minute);
            var a = Archive;
            if (a != null)
            {
                bool seekable = false;
                long len = -1;
                try
                {
                    seekable = Vlc.Mp.IsSeekable;
                    len = Vlc.Mp.Length;
                }
                catch { }
                long off = target - a.ReqStart;
                if (seekable && len > 0 && off >= 0 && off < len - 3000)
                {
                    Paused = false;
                    Vlc.Run(() =>
                    {
                        Vlc.Mp.Time = off;
                        if (!Vlc.Mp.IsPlaying) Vlc.Mp.SetPause(false);
                    });
                    return;
                }
            }
            PlayArchive(ch, target);
        }

        public void TogglePause()
        {
            var ch = Channel;
            if (ch == null) return;
            if (!Paused)
            {
                pausedAt = Position();
                Paused = true;
                Vlc.Run(() => Vlc.Mp.SetPause(true));
            }
            else
            {
                Paused = false;
                if (Archive == null && ch.HasArchive && Now() - pausedAt > 8000) PlayArchive(ch, pausedAt);
                else if (Archive == null) Start(ch, ch.Url);
                else Vlc.Run(() => Vlc.Mp.SetPause(false));
            }
        }

        public void GoLive()
        {
            if (Channel != null) PlayLive(Channel);
        }

        public void Zap(int delta)
        {
            var list = ZapList?.Invoke() ?? new List<Channel>();
            if (list.Count == 0) return;
            int i = Channel == null ? -1 : list.FindIndex(c => c.Key == Channel.Key);
            int n = i < 0 ? 0 : ((i + delta) % list.Count + list.Count) % list.Count;
            RequestChannel(list[n]);
        }

        public bool IsLive => Archive == null && !Paused;
    }
}
