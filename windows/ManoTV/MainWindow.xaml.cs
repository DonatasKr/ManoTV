using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;

namespace ManoTV
{
    public partial class MainWindow : Window
    {
        public static MainWindow I { get; private set; }

        public PlayerController Tv { get; }
        ChannelsPage channelsPage;
        GuidePage guidePage;
        SearchPage searchPage;
        TorrentsPage torrentsPage;
        SettingsPage settingsPage;
        PlayerView player;
        readonly DispatcherTimer toastTimer;
        readonly DispatcherTimer nowTimer;
        bool fullscreen;
        WindowState prevState = WindowState.Normal;
        bool fullscreenByPlayer;

        /// <summary>Dabartinė kanalų grupė (perjungimui grotuve).</summary>
        public string CurrentGroup { get; set; } = ChannelsPage.All;

        public MainWindow()
        {
            InitializeComponent();
            I = this;
            var d = App.Prefs.D;
            if (d.WinWidth >= MinWidth && d.WinWidth < 10000) Width = d.WinWidth;
            if (d.WinHeight >= MinHeight && d.WinHeight < 10000) Height = d.WinHeight;
            if (d.WinMax) WindowState = WindowState.Maximized;

            Tv = new PlayerController(App.Repo, Dispatcher);
            Tv.ZapList = () => this.ZapList();
            Dialogs.HostProvider = () => player != null ? player.DialogLayer : (Panel)DialogHost;

            toastTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(4) };
            toastTimer.Tick += (s, e) =>
            {
                toastTimer.Stop();
                ToastBox.Visibility = Visibility.Collapsed;
            };
            nowTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(30) };
            nowTimer.Tick += async (s, e) => await SafeUpdateNow();

            NavTv.Checked += (s, e) => ShowPage(channelsPage ??= new ChannelsPage());
            NavGuide.Checked += (s, e) => ShowPage(guidePage ??= new GuidePage());
            NavSearch.Checked += (s, e) => ShowPage(searchPage ??= new SearchPage());
            NavTorrents.Checked += (s, e) => ShowPage(torrentsPage ??= new TorrentsPage());
            NavSettings.Checked += (s, e) => ShowPage(settingsPage ??= new SettingsPage());
            NavSettings.PreviewMouseLeftButtonDown += (s, e) =>
            {
                if (NavSettings.IsChecked == true) return;
                if (App.Prefs.D.LockSettings && App.Prefs.HasPin)
                {
                    e.Handled = true;
                    Pin.Require("Nustatymai užrakinti", () => NavSettings.IsChecked = true);
                }
            };
            NavTorrents.PreviewMouseLeftButtonDown += (s, e) =>
            {
                if (NavTorrents.IsChecked == true) return;
                if (App.Prefs.D.LockTorrents && App.Prefs.HasPin)
                {
                    e.Handled = true;
                    Pin.Require("Torrentai užrakinti", () => NavTorrents.IsChecked = true);
                }
            };

            App.Repo.BusyChanged += () =>
            {
                var b = App.Repo.Busy;
                BusyText.Text = b ?? "";
                BusyBar.Visibility = string.IsNullOrEmpty(b) ? Visibility.Collapsed : Visibility.Visible;
            };
            App.Repo.Toast += Toast;
            App.Repo.ChannelsChanged += () => SafeUpdateNow();
            App.Repo.EpgChanged += () => SafeUpdateNow();

            Loaded += OnLoaded;
            Closing += OnClosing;
            PreviewKeyDown += OnPreviewKeyDown;
            Drop += OnDrop;
            DragOver += (s, e) =>
            {
                e.Effects = e.Data.GetDataPresent(DataFormats.FileDrop) || e.Data.GetDataPresent(DataFormats.Text) ? DragDropEffects.Copy : DragDropEffects.None;
                e.Handled = true;
            };
        }

        async Task SafeUpdateNow()
        {
            try { await App.Repo.UpdateNow(); } catch { }
        }

        bool autostarted;

        /// <summary>Komandinės eilutės parinktys (naudojamos ir automatiniam testavimui).</summary>
        public static string SeedPlaylist;
        public static bool PlayFirst;

        async void OnLoaded(object sender, RoutedEventArgs e)
        {
            NavTv.IsChecked = true;
            App.Repo.ChannelsChanged += TryAutostart;
            App.Repo.Start();
            nowTimer.Start();
            if (!string.IsNullOrEmpty(SeedPlaylist) && File.Exists(SeedPlaylist))
            {
                try
                {
                    await Task.Delay(1500);
                    App.Log("seed: playlists=" + App.Repo.Playlists.Count + " file=" + SeedPlaylist);
                    if (App.Repo.Playlists.Count == 0)
                    {
                        var id = await App.Repo.SavePlaylist(new Playlist { Name = Path.GetFileNameWithoutExtension(SeedPlaylist) }, SeedPlaylist);
                        var ok = await App.Repo.RefreshPlaylist(id);
                        App.Log("seed: id=" + id + " ok=" + ok + " channels=" + App.Repo.Channels.Count);
                    }
                }
                catch (Exception ex)
                {
                    App.Log("seed: " + ex);
                }
            }
        }

        void TryAutostart()
        {
            if (autostarted || !App.Repo.Loaded) return;
            if (PlayFirst)
            {
                var first = App.Repo.Channels.FirstOrDefault(c => !c.IsHidden);
                if (first == null) return;
                autostarted = true;
                PlayChannel(first);
                return;
            }
            autostarted = true;
            if (!App.Prefs.D.AutostartLast) return;
            var ch = App.Repo.Channels.FirstOrDefault(c => c.Key == App.Prefs.D.LastChannelKey);
            if (ch != null && !ch.IsHidden) PlayChannel(ch);
        }

        void OnClosing(object sender, System.ComponentModel.CancelEventArgs e)
        {
            var d = App.Prefs.D;
            if (!fullscreen)
            {
                d.WinMax = WindowState == WindowState.Maximized;
                if (WindowState == WindowState.Normal)
                {
                    d.WinWidth = Width;
                    d.WinHeight = Height;
                }
            }
            App.Prefs.Save();
            try
            {
                player?.Close();
                Tv.Detach();
            }
            catch
            {
            }
            try
            {
                Task.Run(() => App.Torrents.Shutdown()).Wait(TimeSpan.FromSeconds(4));
            }
            catch
            {
            }
        }

        void ShowPage(UserControl page)
        {
            PageHost.Content = page;
            if (page is IPage p) p.OnShown();
        }

        public void Navigate(string where)
        {
            switch (where)
            {
                case "tv": NavTv.IsChecked = true; break;
                case "guide": NavGuide.IsChecked = true; break;
                case "search": NavSearch.IsChecked = true; break;
                case "torrents": NavTorrents.IsChecked = true; break;
                case "settings": NavSettings.IsChecked = true; break;
            }
        }

        public void ShowGuideFor(Channel ch)
        {
            NavGuide.IsChecked = true;
            guidePage?.Select(ch);
        }

        // ---------- Pranešimai ----------

        public void Toast(string msg)
        {
            if (string.IsNullOrEmpty(msg)) return;
            if (player != null)
            {
                player.Toast(msg);
                return;
            }
            ToastText.Text = msg;
            ToastBox.Visibility = Visibility.Visible;
            toastTimer.Stop();
            toastTimer.Start();
        }

        // ---------- Kanalų sąrašas perjungimui ----------

        public List<Channel> ZapList()
        {
            var all = App.Repo.Channels.Where(c => !c.IsHidden);
            if (CurrentGroup == ChannelsPage.Favorites) all = all.Where(c => c.Favorite);
            else if (CurrentGroup != ChannelsPage.All) all = all.Where(c => c.Group == CurrentGroup);
            var l = all.ToList();
            return l.Count > 0 ? l : App.Repo.Channels.Where(c => !c.IsHidden).ToList();
        }

        // ---------- Grotuvas ----------

        public bool PlayerOpen => player != null;

        void OpenPlayer(Action<PlayerView> onReady, bool torrent)
        {
            if (player != null)
            {
                onReady(player);
                return;
            }
            Dialogs.CloseAll();
            ToastBox.Visibility = Visibility.Collapsed;
            var v = new PlayerView(torrent);
            player = v;
            v.Ready += () => onReady(v);
            v.Closed += () =>
            {
                PlayerHost.Children.Clear();
                PlayerHost.Visibility = Visibility.Collapsed;
                BrowseRoot.Visibility = Visibility.Visible;
                player = null;
                if (fullscreen && fullscreenByPlayer) SetFullscreen(false);
                fullscreenByPlayer = false;
                if (PageHost.Content is IPage p) p.OnShown();
                Activate();
                Focus();
            };
            BrowseRoot.Visibility = Visibility.Collapsed;
            PlayerHost.Visibility = Visibility.Visible;
            PlayerHost.Children.Add(v);
            if (App.Prefs.D.StartFullscreen && !fullscreen)
            {
                fullscreenByPlayer = true;
                SetFullscreen(true);
            }
        }

        public void PlayChannel(Channel ch, long? at = null)
        {
            if (ch == null) return;
            void Go()
            {
                Pin.MarkVerified();
                OpenPlayer(v =>
                {
                    if (v.IsTorrent)
                    {
                        v.Close();
                        return;
                    }
                    if (at == null) Tv.PlayLive(ch);
                    else Tv.PlayArchive(ch, at.Value);
                }, false);
            }
            if (ch.IsLocked && (player == null || Tv.Channel?.Key != ch.Key))
            {
                if (!App.Prefs.HasPin)
                {
                    Go();
                    return;
                }
                Pin.Require("„" + ch.Name + "“ užrakintas", Go);
            }
            else
            {
                if (player == null)
                {
                    OpenPlayer(v =>
                    {
                        if (at == null) Tv.PlayLive(ch);
                        else Tv.PlayArchive(ch, at.Value);
                    }, false);
                }
                else Tv.RequestChannel(ch, at);
            }
        }

        public void PlayTorrent(TItem item, TFile file)
        {
            if (player != null)
            {
                var old = player;
                old.Closed += () => Dispatcher.BeginInvoke(new Action(() => PlayTorrent(item, file)), DispatcherPriority.Background);
                old.Close();
                return;
            }
            OpenPlayer(v => v.StartTorrent(item, file), true);
        }

        public void ToggleFullscreen() => SetFullscreen(!fullscreen);

        public bool IsFullscreen => fullscreen;

        public void SetFullscreen(bool on)
        {
            if (on == fullscreen) return;
            if (on)
            {
                prevState = WindowState;
                fullscreen = true;
                WindowStyle = WindowStyle.None;
                ResizeMode = ResizeMode.NoResize;
                if (WindowState == WindowState.Maximized) WindowState = WindowState.Normal;
                WindowState = WindowState.Maximized;
            }
            else
            {
                fullscreen = false;
                WindowStyle = WindowStyle.SingleBorderWindow;
                ResizeMode = ResizeMode.CanResize;
                WindowState = prevState == WindowState.Minimized ? WindowState.Normal : prevState;
            }
        }

        // ---------- Klaviatūra ----------

        void OnPreviewKeyDown(object sender, KeyEventArgs e) => HandleKey(e);

        public void HandleKey(KeyEventArgs e)
        {
            if (Dialogs.HandleKey(e)) return;
            if (Dialogs.IsOpen) return;
            if (player != null)
            {
                player.HandleKey(e);
                return;
            }
            bool ctrl = (Keyboard.Modifiers & ModifierKeys.Control) != 0;
            if (ctrl && e.Key == Key.F)
            {
                NavSearch.IsChecked = true;
                searchPage?.FocusBox();
                e.Handled = true;
            }
            else if (e.Key == Key.F11)
            {
                ToggleFullscreen();
                e.Handled = true;
            }
            else if (e.Key == Key.Escape && fullscreen)
            {
                SetFullscreen(false);
                e.Handled = true;
            }
        }

        // ---------- Failai ----------

        async void OnDrop(object sender, DragEventArgs e)
        {
            try
            {
                if (e.Data.GetDataPresent(DataFormats.FileDrop))
                {
                    var files = (string[])e.Data.GetData(DataFormats.FileDrop);
                    await OpenFiles(files);
                }
                else if (e.Data.GetDataPresent(DataFormats.Text))
                {
                    var t = (e.Data.GetData(DataFormats.Text) as string ?? "").Trim();
                    if (t.StartsWith("magnet:", StringComparison.OrdinalIgnoreCase)) await AddMagnet(t);
                }
            }
            catch (Exception ex)
            {
                Toast("Nepavyko: " + ex.Message);
            }
        }

        public async void OpenArgs(string[] args)
        {
            try { await OpenFiles(args); }
            catch (Exception ex) { Toast("Nepavyko: " + ex.Message); }
        }

        async Task OpenFiles(IEnumerable<string> files)
        {
            foreach (var f in files)
            {
                if (f.StartsWith("magnet:", StringComparison.OrdinalIgnoreCase))
                {
                    await AddMagnet(f);
                    continue;
                }
                var ext = Path.GetExtension(f).ToLowerInvariant();
                if (ext == ".torrent" && File.Exists(f))
                {
                    var item = await App.Torrents.AddTorrentBytes(await File.ReadAllBytesAsync(f));
                    Toast("Pridėta: " + item.Name);
                    if (player == null) OpenTorrentsWith(item);
                }
                else if ((ext == ".m3u" || ext == ".m3u8") && File.Exists(f))
                {
                    if (player != null) player.Close();
                    var path = f;
                    WithSettings(sp => sp.AddPlaylistFromFile(path));
                }
            }
        }

        void WithSettings(Action<SettingsPage> a)
        {
            void Go()
            {
                NavSettings.IsChecked = true;
                if (settingsPage != null) a(settingsPage);
            }
            if (App.Prefs.D.LockSettings && App.Prefs.HasPin && NavSettings.IsChecked != true) Pin.Require("Nustatymai užrakinti", Go);
            else Go();
        }

        public void OpenAddPlaylist() => WithSettings(sp => sp.ShowAddPlaylist());

        public async Task AddMagnet(string uri)
        {
            NavTorrents.IsChecked = true;
            if (torrentsPage != null) await torrentsPage.AddMagnet(uri);
        }

        void OpenTorrentsWith(TItem item)
        {
            void Go()
            {
                NavTorrents.IsChecked = true;
                torrentsPage?.Open(item);
            }
            if (App.Prefs.D.LockTorrents && App.Prefs.HasPin && NavTorrents.IsChecked != true) Pin.Require("Torrentai užrakinti", Go);
            else Go();
        }
    }

    public interface IPage
    {
        void OnShown();
    }
}
