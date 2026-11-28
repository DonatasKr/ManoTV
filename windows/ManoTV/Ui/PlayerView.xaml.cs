using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using LibVLCSharp.Shared;

namespace ManoTV
{
    public partial class PlayerView : UserControl
    {
        public event Action Ready;
        public event Action Closed;
        public bool IsTorrent { get; }
        public Panel DialogLayer => DialogLayerGrid;

        static PlayerController Tv => MainWindow.I.Tv;

        readonly DispatcherTimer uiTimer;
        readonly DispatcherTimer hideTimer;
        readonly DispatcherTimer zapTimer;
        readonly DispatcherTimer seekTimer;
        readonly DispatcherTimer toastTimer;
        bool ready, closed;
        Window overlayWin;
        Point lastMouse;
        DateTime lastMouseMove;

        // TV
        long? pendingSeek;
        string zapDigits = "";
        Programme prog;
        string progKey;
        bool progLoading;
        DateTime progTried;
        string logoFor;
        DateTime epgDay = DateTime.Today;

        // Torrentai
        TItem tItem;
        TFile tFile;
        CancellationTokenSource tCts;
        bool tPlaying, tPaused, tBuffering = true, tResumeDone;
        string tError;
        string tStage = "Jungiamasi prie peer'ų…";
        DateTime tLastSave = DateTime.Now, tLastSubs = DateTime.Now, tLastLog = DateTime.Now;
        readonly HashSet<string> tSubs = new HashSet<string>();

        public PlayerView(bool torrent)
        {
            InitializeComponent();
            IsTorrent = torrent;

            uiTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(300) };
            uiTimer.Tick += (s, e) => UpdateUi();
            hideTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(4) };
            hideTimer.Tick += (s, e) =>
            {
                hideTimer.Stop();
                HideControls();
            };
            zapTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(1600) };
            zapTimer.Tick += (s, e) =>
            {
                zapTimer.Stop();
                CommitZap();
            };
            seekTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(800) };
            seekTimer.Tick += (s, e) =>
            {
                seekTimer.Stop();
                CommitSeek();
            };
            toastTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(4) };
            toastTimer.Tick += (s, e) =>
            {
                toastTimer.Stop();
                ToastBox.Visibility = Visibility.Collapsed;
            };

            Video.Loaded += OnVideoLoaded;
            Overlay.Loaded += (s, e) =>
            {
                var w = Window.GetWindow(Overlay);
                if (w != null && w != MainWindow.I && w != overlayWin)
                {
                    overlayWin = w;
                    w.PreviewKeyDown += OnOverlayKey;
                }
            };
            Overlay.MouseMove += Overlay_MouseMove;
            Overlay.MouseLeftButtonDown += Overlay_MouseDown;
            Overlay.MouseWheel += Overlay_Wheel;

            VolSlider.Value = App.Prefs.D.Volume;
            VolSlider.ValueChanged += (s, e) =>
            {
                int v = (int)VolSlider.Value;
                App.Prefs.D.Volume = v;
                Vlc.Run(() =>
                {
                    Vlc.Mp.Volume = v;
                    if (v > 0 && Vlc.Mp.Mute) Vlc.Mp.Mute = false;
                });
                ShowControls();
            };
            ChFilter.TextChanged += (s, e) => FillChannelPanel();

            if (torrent)
            {
                BtnChannels.Visibility = Visibility.Collapsed;
                BtnGuide.Visibility = Visibility.Collapsed;
                BtnPrevCh.Visibility = Visibility.Collapsed;
                BtnLive.Visibility = Visibility.Collapsed;
                LogoBox.Visibility = Visibility.Collapsed;
                Stats.Visibility = Visibility.Visible;
                BtnBack.ToolTip = "Atgal 10 s (◀)";
                BtnFwd.ToolTip = "Pirmyn 10 s (▶)";
            }
        }

        void OnVideoLoaded(object sender, RoutedEventArgs e)
        {
            if (ready || closed) return;
            ready = true;
            if (IsTorrent) AttachTorrent();
            else
            {
                Tv.Attach();
                Tv.ChannelChanged += OnChannelChanged;
            }
            Dispatcher.BeginInvoke(new Action(() =>
            {
                if (closed) return;
                // Vaizdo langas jau sukurtas – priskiriam grotuvą (kitaip VLC atidarytų atskirą langą)
                Video.MediaPlayer = null;
                Video.MediaPlayer = Vlc.Mp;
                Vlc.Run(() => Vlc.Mp.Volume = App.Prefs.D.Volume);
                uiTimer.Start();
                ShowControls();
                UpdateUi();
                Ready?.Invoke();
            }), DispatcherPriority.Background);
        }

        // ---------- Uždarymas ----------

        public async void Close()
        {
            if (closed) return;
            closed = true;
            uiTimer.Stop();
            hideTimer.Stop();
            zapTimer.Stop();
            seekTimer.Stop();
            Dialogs.CloseAll();
            if (overlayWin != null) overlayWin.PreviewKeyDown -= OnOverlayKey;
            Task stopTorrent = Task.CompletedTask;
            if (IsTorrent)
            {
                SaveTorrentPos();
                DetachTorrent();
                tCts?.Cancel();
                stopTorrent = App.Torrents.StopStream();
                Vlc.Stop();
            }
            else
            {
                Tv.ChannelChanged -= OnChannelChanged;
                Tv.Detach();
            }
            try
            {
                await Task.WhenAny(Vlc.RunAsync(() => { }), Task.Delay(4000));
            }
            catch
            {
            }
            try
            {
                Video.MediaPlayer = null;
                Video.Dispose();
            }
            catch
            {
            }
            Closed?.Invoke();
            try { await stopTorrent; } catch { }
        }

        void Back_Click(object sender, RoutedEventArgs e) => Close();

        // ---------- Valdikliai ----------

        bool controlsVisible = true;

        void ShowControls()
        {
            if (closed) return;
            if (!controlsVisible)
            {
                controlsVisible = true;
                TopBar.Visibility = Visibility.Visible;
                BottomBar.Visibility = Visibility.Visible;
                Overlay.Cursor = null;
                UpdateUi();
            }
            hideTimer.Stop();
            hideTimer.Start();
        }

        void HideControls()
        {
            if (PanelsOpen || Dialogs.IsOpen || pendingSeek != null || BottomBar.IsMouseOver)
            {
                hideTimer.Start();
                return;
            }
            bool paused = IsTorrent ? tPaused : Tv.Paused;
            if (paused) return;
            controlsVisible = false;
            TopBar.Visibility = Visibility.Collapsed;
            BottomBar.Visibility = Visibility.Collapsed;
            if (MainWindow.I.IsFullscreen) Overlay.Cursor = Cursors.None;
        }

        bool PanelsOpen => ChPanel.Visibility == Visibility.Visible || EpgPanel.Visibility == Visibility.Visible;

        void Overlay_MouseMove(object sender, MouseEventArgs e)
        {
            var p = e.GetPosition(Overlay);
            if (Math.Abs(p.X - lastMouse.X) < 3 && Math.Abs(p.Y - lastMouse.Y) < 3) return;
            lastMouse = p;
            lastMouseMove = DateTime.Now;
            ShowControls();
        }

        void Overlay_MouseDown(object sender, MouseButtonEventArgs e)
        {
            if (e.OriginalSource != Overlay) return;
            if (e.ClickCount == 2)
            {
                MainWindow.I.ToggleFullscreen();
                return;
            }
            if (PanelsOpen)
            {
                ClosePanels();
                return;
            }
            if (controlsVisible) HideControlsNow();
            else ShowControls();
        }

        void HideControlsNow()
        {
            hideTimer.Stop();
            HideControls();
        }

        void Overlay_Wheel(object sender, MouseWheelEventArgs e)
        {
            if (PanelsOpen && (ChPanel.IsMouseOver || EpgPanel.IsMouseOver)) return;
            VolSlider.Value = Math.Clamp(VolSlider.Value + (e.Delta > 0 ? 5 : -5), 0, 125);
            Toast("Garsas: " + (int)VolSlider.Value + "%");
            e.Handled = true;
        }

        public void Toast(string msg)
        {
            ToastText.Text = msg;
            ToastBox.Visibility = Visibility.Visible;
            toastTimer.Stop();
            toastTimer.Start();
        }

        // ---------- Klaviatūra ----------

        void OnOverlayKey(object sender, KeyEventArgs e) => MainWindow.I.HandleKey(e);

        public void HandleKey(KeyEventArgs e)
        {
            if (closed) return;
            var key = e.Key == Key.System ? e.SystemKey : e.Key;
            bool inText = e.OriginalSource is TextBox;
            bool ctrl = (Keyboard.Modifiers & ModifierKeys.Control) != 0;
            bool inList = ChList.IsKeyboardFocusWithin || EpgList.IsKeyboardFocusWithin;
            if (inText && key != Key.Escape && key != Key.Enter && key != Key.Down) return;
            ShowControls();
            bool handled = true;
            switch (key)
            {
                case Key.Escape:
                case Key.BrowserBack:
                    if (pendingSeek != null) { pendingSeek = null; seekTimer.Stop(); }
                    else if (zapDigits.Length > 0) { zapDigits = ""; ZapBox.Visibility = Visibility.Collapsed; }
                    else if (PanelsOpen) ClosePanels();
                    else if (MainWindow.I.IsFullscreen && key == Key.Escape) MainWindow.I.SetFullscreen(false);
                    else Close();
                    break;
                case Key.Space:
                case Key.MediaPlayPause:
                case Key.K:
                    TogglePause();
                    break;
                case Key.Enter:
                    if (inText && ChPanel.Visibility == Visibility.Visible)
                    {
                        if (ChList.Items.Count > 0 && ChList.Items[0] is Channel first) Tv.RequestChannel(first);
                    }
                    else if (inList) handled = false;
                    else if (IsTorrent) TogglePause();
                    else if (zapDigits.Length > 0) { zapTimer.Stop(); CommitZap(); }
                    else ToggleChannelPanel();
                    break;
                case Key.Left:
                    if (inList) { handled = false; break; }
                    SeekBy(-(IsTorrent ? (ctrl ? 60_000 : 10_000) : (ctrl ? 300_000 : 30_000)));
                    break;
                case Key.Right:
                    if (inList) { handled = false; break; }
                    SeekBy(IsTorrent ? (ctrl ? 60_000 : 10_000) : (ctrl ? 300_000 : 30_000));
                    break;
                case Key.Up:
                case Key.Down:
                    if (inList || (inText && key == Key.Down))
                    {
                        if (inText && ChList.Items.Count > 0)
                        {
                            ChList.SelectedIndex = 0;
                            (ChList.ItemContainerGenerator.ContainerFromIndex(0) as ListBoxItem)?.Focus();
                        }
                        else handled = false;
                        break;
                    }
                    if (IsTorrent) VolSlider.Value = Math.Clamp(VolSlider.Value + (key == Key.Up ? 5 : -5), 0, 125);
                    else
                    {
                        int d = key == Key.Up ? -1 : 1;
                        if (App.Prefs.D.InvertZap) d = -d;
                        Tv.Zap(d);
                    }
                    break;
                case Key.PageUp:
                case Key.MediaNextTrack:
                    if (!IsTorrent) Tv.Zap(1);
                    break;
                case Key.PageDown:
                case Key.MediaPreviousTrack:
                    if (!IsTorrent) Tv.Zap(-1);
                    break;
                case Key.Back:
                    if (!IsTorrent) Tv.PreviousChannel();
                    break;
                case Key.F:
                case Key.F11:
                    MainWindow.I.ToggleFullscreen();
                    break;
                case Key.M:
                case Key.VolumeMute:
                    ToggleMute();
                    break;
                case Key.Add:
                case Key.OemPlus:
                case Key.VolumeUp:
                    VolSlider.Value = Math.Clamp(VolSlider.Value + 5, 0, 125);
                    break;
                case Key.Subtract:
                case Key.OemMinus:
                case Key.VolumeDown:
                    VolSlider.Value = Math.Clamp(VolSlider.Value - 5, 0, 125);
                    break;
                case Key.G:
                    if (!IsTorrent) ToggleEpgPanel();
                    break;
                case Key.L:
                    if (!IsTorrent) Tv.GoLive();
                    break;
                case Key.A:
                    ShowTracks();
                    break;
                default:
                    int digit = DigitOf(key);
                    if (digit >= 0 && !IsTorrent) ZapDigit(digit);
                    else handled = false;
                    break;
            }
            if (handled) e.Handled = true;
        }

        static int DigitOf(Key k)
        {
            if (k >= Key.D0 && k <= Key.D9) return k - Key.D0;
            if (k >= Key.NumPad0 && k <= Key.NumPad9) return k - Key.NumPad0;
            return -1;
        }

        void ZapDigit(int d)
        {
            if (zapDigits.Length >= 4) zapDigits = "";
            zapDigits += d.ToString();
            ZapNum.Text = zapDigits;
            int n = int.Parse(zapDigits);
            var ch = App.Repo.Channels.FirstOrDefault(c => c.Number == n && !c.IsHidden);
            ZapName.Text = ch?.Name ?? "";
            ZapBox.Visibility = Visibility.Visible;
            zapTimer.Stop();
            zapTimer.Start();
        }

        void CommitZap()
        {
            ZapBox.Visibility = Visibility.Collapsed;
            if (zapDigits.Length == 0) return;
            int n = int.Parse(zapDigits);
            zapDigits = "";
            var ch = App.Repo.Channels.FirstOrDefault(c => c.Number == n && !c.IsHidden);
            if (ch != null) Tv.RequestChannel(ch);
            else Toast("Kanalo nr. " + n + " nėra");
        }

        // ---------- Atkūrimo veiksmai ----------

        void TogglePause()
        {
            if (IsTorrent)
            {
                if (!tPlaying) return;
                tPaused = !tPaused;
                bool p = tPaused;
                Vlc.Run(() => Vlc.Mp.SetPause(p));
                if (!p) ShowControls();
            }
            else Tv.TogglePause();
            UpdateUi();
        }

        void ToggleMute()
        {
            Vlc.Run(() => Vlc.Mp.Mute = !Vlc.Mp.Mute);
            Dispatcher.BeginInvoke(new Action(UpdateUi), DispatcherPriority.Background);
        }

        long CurrentPos()
        {
            if (!IsTorrent) return Tv.Position();
            try { return Math.Max(0, Vlc.Mp.Time); } catch { return 0; }
        }

        void SeekBy(long delta)
        {
            if (!IsTorrent)
            {
                var ch = Tv.Channel;
                if (ch == null) return;
                if (!ch.HasArchive)
                {
                    Toast("Šis kanalas neturi archyvo");
                    return;
                }
                long now = Tm.Now();
                long t = (pendingSeek ?? Tv.Position()) + delta;
                t = Math.Min(t, now);
                t = Math.Max(t, now - ch.ArchiveMs + Tm.Minute);
                pendingSeek = t;
            }
            else
            {
                if (!tPlaying) return;
                long len = 0;
                try { len = Vlc.Mp.Length; } catch { }
                long t = (pendingSeek ?? CurrentPos()) + delta;
                t = Math.Max(0, len > 0 ? Math.Min(t, len - 2000) : t);
                pendingSeek = t;
            }
            seekTimer.Stop();
            seekTimer.Start();
            UpdateUi();
        }

        void CommitSeek()
        {
            var t = pendingSeek;
            pendingSeek = null;
            if (t == null) return;
            SeekAbs(t.Value);
        }

        void SeekAbs(long t)
        {
            if (!IsTorrent) Tv.SeekTo(t);
            else
            {
                tBuffering = true;
                Vlc.Run(() =>
                {
                    Vlc.Mp.Time = t;
                    if (tPaused) Vlc.Mp.SetPause(false);
                });
                tPaused = false;
            }
        }

        void Play_Click(object sender, RoutedEventArgs e) => TogglePause();
        void Rew_Click(object sender, RoutedEventArgs e) => SeekBy(IsTorrent ? -10_000 : -30_000);
        void Fwd_Click(object sender, RoutedEventArgs e) => SeekBy(IsTorrent ? 10_000 : 30_000);
        void Live_Click(object sender, RoutedEventArgs e) => Tv.GoLive();
        void PrevCh_Click(object sender, RoutedEventArgs e) => Tv.PreviousChannel();
        void Full_Click(object sender, RoutedEventArgs e) => MainWindow.I.ToggleFullscreen();
        void Mute_Click(object sender, RoutedEventArgs e) => ToggleMute();
        void Tracks_Click(object sender, RoutedEventArgs e) => ShowTracks();
        void Channels_Click(object sender, RoutedEventArgs e) => ToggleChannelPanel();
        void Guide_Click(object sender, RoutedEventArgs e) => ToggleEpgPanel();
        void ClosePanels_Click(object sender, RoutedEventArgs e) => ClosePanels();

        void ShowTracks()
        {
            var items = new List<Dialogs.Item>();
            int curA = -1, curS = -1;
            try
            {
                curA = Vlc.Mp.AudioTrack;
                curS = Vlc.Mp.Spu;
            }
            catch
            {
            }
            foreach (var (id, name) in Vlc.AudioTracks())
            {
                int tid = id;
                items.Add(new Dialogs.Item("Garsas: " + name, () => Vlc.Run(() => Vlc.Mp.SetAudioTrack(tid)), "", id == curA));
            }
            foreach (var (id, name) in Vlc.SpuTracks())
            {
                int tid = id;
                items.Add(new Dialogs.Item("Subtitrai: " + name, () => Vlc.Run(() => Vlc.Mp.SetSpu(tid)), "", id == curS));
            }
            if (items.Count == 0) items.Add(new Dialogs.Item("Takelių informacija dar neįkelta", null));
            Dialogs.Menu("Garsas ir subtitrai", items, 520);
        }

        // ---------- Juosta ----------

        (long a, long b) BarSpan()
        {
            if (IsTorrent)
            {
                long len = 0;
                try { len = Vlc.Mp.Length; } catch { }
                return (0, Math.Max(1, len));
            }
            long pos = pendingSeek ?? Tv.Position();
            if (prog != null && pos >= prog.Start && pos < prog.Stop) return (prog.Start, prog.Stop);
            long h0 = pos - (pos % Tm.Hour);
            return (h0, h0 + Tm.Hour);
        }

        long BarTime(double x)
        {
            var (a, b) = BarSpan();
            double f = Math.Clamp(x / Math.Max(1, Bar.ActualWidth), 0, 1);
            return a + (long)((b - a) * f);
        }

        void Bar_Down(object sender, MouseButtonEventArgs e)
        {
            long t = BarTime(e.GetPosition(Bar).X);
            pendingSeek = null;
            seekTimer.Stop();
            if (IsTorrent)
            {
                if (tPlaying) SeekAbs(t);
            }
            else
            {
                var ch = Tv.Channel;
                if (ch == null) return;
                if (!ch.HasArchive && t < Tm.Now() - 15_000)
                {
                    Toast("Šis kanalas neturi archyvo");
                    return;
                }
                SeekAbs(Math.Min(t, Tm.Now()));
            }
            e.Handled = true;
        }

        void Bar_Move(object sender, MouseEventArgs e)
        {
            double x = e.GetPosition(Bar).X;
            long t = BarTime(x);
            HoverText.Text = IsTorrent ? Tm.Dur(t) : Tm.Local(t).ToString("HH:mm:ss");
            HoverTip.Visibility = Visibility.Visible;
            HoverTip.Margin = new Thickness(Math.Max(0, x - 30), -30, 0, 0);
        }

        void Bar_Leave(object sender, MouseEventArgs e) => HoverTip.Visibility = Visibility.Collapsed;

        static Brush R(string k) => (Brush)Application.Current.FindResource(k);

        void SetBar(double play, double buf)
        {
            double w = Bar.ActualWidth;
            play = Math.Clamp(double.IsNaN(play) ? 0 : play, 0, 1);
            buf = Math.Clamp(double.IsNaN(buf) ? 0 : buf, 0, 1);
            BarPlay.Width = w * play;
            BarBuf.Width = w * Math.Max(buf, play);
            BarKnob.Margin = new Thickness(Math.Max(0, w * play - 7), 0, 0, 0);
        }

        void SetPill(string text, string brush)
        {
            PillText.Text = text;
            Pill.Background = R(brush);
        }

        void ShowInfo(bool spin, string text, string sub = null)
        {
            InfoBox.Visibility = Visibility.Visible;
            Spin.Visibility = spin ? Visibility.Visible : Visibility.Collapsed;
            InfoText.Text = text ?? "";
            InfoSub.Text = sub ?? "";
            InfoSub.Visibility = string.IsNullOrEmpty(sub) ? Visibility.Collapsed : Visibility.Visible;
        }

        void HideInfo() => InfoBox.Visibility = Visibility.Collapsed;

        // ---------- Atnaujinimas ----------

        void UpdateUi()
        {
            if (closed) return;
            Clock.Text = DateTime.Now.ToString("HH:mm");
            bool muted = false;
            try { muted = Vlc.Mp.Mute; } catch { }
            BtnMute.Content = muted || VolSlider.Value <= 0 ? "" : "";
            BtnFull.Content = MainWindow.I.IsFullscreen ? "" : "";
            if (IsTorrent) UpdateTorrentUi();
            else UpdateTvUi();
        }

        void OnChannelChanged()
        {
            prog = null;
            progKey = null;
            epgDay = DateTime.Today;
            if (ChPanel.Visibility == Visibility.Visible) FillChannelPanel();
            if (EpgPanel.Visibility == Visibility.Visible) FillEpgPanel();
            ShowControls();
            UpdateUi();
        }

        async void EnsureProg(Channel ch, long pos)
        {
            var key = ch.Key;
            if (prog != null && progKey == key && pos >= prog.Start && pos < prog.Stop) return;
            if (progLoading) return;
            if (progKey == key && prog == null && (DateTime.Now - progTried).TotalSeconds < 20) return;
            if (progKey == key && prog != null && (DateTime.Now - progTried).TotalSeconds < 2) return;
            progLoading = true;
            progTried = DateTime.Now;
            try
            {
                var p = await App.Repo.ProgrammeAt(ch, pos);
                if (Tv.Channel?.Key == key)
                {
                    prog = p;
                    progKey = key;
                }
            }
            catch
            {
            }
            finally
            {
                progLoading = false;
            }
        }

        void UpdateTvUi()
        {
            var ch = Tv.Channel;
            if (ch == null)
            {
                ShowInfo(true, "Jungiamasi…");
                return;
            }
            if (logoFor != ch.Key)
            {
                logoFor = ch.Key;
                ChInitials.Text = ch.Initials;
                Img.SetUrl(ChLogo, ch.Logo);
            }
            ChName.Text = ch.NumberName;
            ChGroup.Text = ch.Group + (ch.HasArchive ? "  ·  archyvas " + ch.CatchupDays + " d." : "");
            long now = Tm.Now();
            long realPos = Tv.Position();
            long pos = pendingSeek ?? realPos;
            EnsureProg(ch, pos);
            var p = prog != null && progKey == ch.Key && pos >= prog.Start && pos < prog.Stop ? prog : null;
            Title.Text = p != null && !string.IsNullOrWhiteSpace(p.Title) ? p.Title : ch.Name;
            if (p != null)
            {
                var d = (p.Desc ?? "").Replace('\n', ' ');
                Sub.Text = p.TimeRange + (d.Length > 0 ? "   ·   " + d : "");
            }
            else Sub.Text = App.Repo.HasEpg(ch) ? "" : "TV programos nėra";
            var (a, b) = BarSpan();
            LeftTime.Text = Tm.Hm(a);
            RightTime.Text = Tm.Hm(b);
            double span = Math.Max(1, b - a);
            SetBar((pos - a) / span, (Math.Min(now, b) - a) / span);
            long behind = now - realPos;
            if (pendingSeek != null)
            {
                long pb = now - pendingSeek.Value;
                SetPill(pb < 20_000 ? "TIESIOGIAI" : "−" + Tm.Dur(pb), pb < 20_000 ? "Live" : "Accent2");
                PosText.Text = "→ " + Tm.Local(pendingSeek.Value).ToString("HH:mm:ss");
            }
            else if (Tv.Paused)
            {
                SetPill("PAUZĖ", "Gold");
                PosText.Text = Tm.Local(realPos).ToString("HH:mm:ss");
            }
            else if (Tv.Archive != null || behind > 20_000)
            {
                SetPill("ARCHYVAS  −" + Tm.Dur(behind), "Accent");
                PosText.Text = Tm.Local(realPos).ToString("HH:mm:ss");
            }
            else
            {
                SetPill("TIESIOGIAI", "Live");
                PosText.Text = "";
            }
            BtnLive.Visibility = Tv.Archive != null || Tv.Paused || pendingSeek != null ? Visibility.Visible : Visibility.Collapsed;
            BtnBack.IsEnabled = BtnFwd.IsEnabled = ch.HasArchive;
            BtnPlay.Content = Tv.Paused ? "" : "";
            if (Tv.Error != null) ShowInfo(false, Tv.Error, "Bandoma prisijungti iš naujo…");
            else if (Tv.Buffering && !Tv.Paused) ShowInfo(true, "Jungiamasi…", ch.NumberName);
            else HideInfo();
        }

        // ---------- Kanalų / programos skydeliai ----------

        void ClosePanels()
        {
            ChPanel.Visibility = Visibility.Collapsed;
            EpgPanel.Visibility = Visibility.Collapsed;
            Keyboard.Focus(Overlay);
        }

        void ToggleChannelPanel()
        {
            if (IsTorrent) return;
            if (ChPanel.Visibility == Visibility.Visible)
            {
                ChPanel.Visibility = Visibility.Collapsed;
                return;
            }
            EpgPanel.Visibility = Visibility.Collapsed;
            ChPanel.Visibility = Visibility.Visible;
            ChFilter.Text = "";
            FillChannelPanel();
            Dispatcher.BeginInvoke(new Action(() =>
            {
                var cur = Tv.Channel;
                int idx = cur == null ? -1 : ChList.Items.Cast<Channel>().ToList().FindIndex(c => c.Key == cur.Key);
                if (idx >= 0)
                {
                    ChList.SelectedIndex = idx;
                    ChList.ScrollIntoView(ChList.Items[idx]);
                    ChList.UpdateLayout();
                    (ChList.ItemContainerGenerator.ContainerFromIndex(idx) as ListBoxItem)?.Focus();
                }
            }), DispatcherPriority.Background);
        }

        void FillChannelPanel()
        {
            var g = MainWindow.I.CurrentGroup;
            ChPanelTitle.Text = g == ChannelsPage.All ? "Visi kanalai" : g == ChannelsPage.Favorites ? "Mėgstami" : g;
            IEnumerable<Channel> list = MainWindow.I.ZapList();
            var q = ChFilter.Text.Trim();
            if (q.Length > 0)
            {
                list = App.Repo.Channels.Where(c => !c.IsHidden && (c.Name.Contains(q, StringComparison.OrdinalIgnoreCase) || c.Number.ToString() == q));
            }
            ChList.ItemsSource = list.ToList();
        }

        void ChItem_Click(object sender, MouseButtonEventArgs e)
        {
            if ((sender as FrameworkElement)?.Tag is Channel ch) Tv.RequestChannel(ch);
        }

        void ToggleEpgPanel()
        {
            if (IsTorrent) return;
            if (EpgPanel.Visibility == Visibility.Visible)
            {
                EpgPanel.Visibility = Visibility.Collapsed;
                return;
            }
            ChPanel.Visibility = Visibility.Collapsed;
            EpgPanel.Visibility = Visibility.Visible;
            epgDay = Tv.Position() > 0 ? Tm.Local(Tv.Position()).Date : DateTime.Today;
            FillEpgPanel();
        }

        int epgGen;

        async void FillEpgPanel()
        {
            var ch = Tv.Channel;
            if (ch == null) return;
            EpgTitle.Text = ch.Name;
            EpgDay.Text = Tm.DayLabel(epgDay);
            int gen = ++epgGen;
            long from = Tm.FromLocal(epgDay), to = Tm.FromLocal(epgDay.AddDays(1));
            List<Programme> list;
            try { list = await App.Repo.Programmes(ch, from, to); }
            catch { list = new List<Programme>(); }
            if (gen != epgGen) return;
            long now = Tm.Now();
            var vms = list.Select(p => ProgrammeVm.Make(ch, p, now)).ToList();
            EpgList.ItemsSource = vms;
            long pos = Tv.Position();
            var cur = vms.FirstOrDefault(v => pos >= v.P.Start && pos < v.P.Stop) ?? vms.FirstOrDefault(v => v.P.IsLive(now));
            if (cur != null)
            {
                EpgList.SelectedItem = cur;
                EpgList.ScrollIntoView(cur);
            }
            if (vms.Count == 0) EpgList.ItemsSource = new[] { new ProgrammeVm { Time = "", Title = App.Repo.HasEpg(ch) ? "Šiai dienai programos nėra" : "TV programos nėra", P = new Programme(), Ch = ch, Opacity = 0.6 } };
        }

        void DayPrev_Click(object sender, RoutedEventArgs e)
        {
            epgDay = epgDay.AddDays(-1);
            FillEpgPanel();
        }

        void DayNext_Click(object sender, RoutedEventArgs e)
        {
            epgDay = epgDay.AddDays(1);
            FillEpgPanel();
        }

        void EpgItem_Click(object sender, MouseButtonEventArgs e)
        {
            if ((sender as FrameworkElement)?.Tag is not ProgrammeVm vm || vm.P.Stop == 0) return;
            var p = vm.P;
            long now = Tm.Now();
            if (p.IsLive(now)) Tv.SeekTo(Math.Max(p.Start, now));
            else if (p.Stop <= now)
            {
                if (vm.Ch.HasArchive && p.Start >= now - vm.Ch.ArchiveMs) Tv.PlayArchive(vm.Ch, p.Start);
                else Toast("Ši laida archyve nepasiekiama");
            }
            else Toast("Laida prasidės " + Tm.Hm(p.Start));
        }

        // ---------- Torrentai ----------

        void AttachTorrent()
        {
            var mp = Vlc.Mp;
            mp.Playing += T_Playing;
            mp.Buffering += T_Buffering;
            mp.EncounteredError += T_Error;
            mp.EndReached += T_End;
        }

        void DetachTorrent()
        {
            var mp = Vlc.Mp;
            mp.Playing -= T_Playing;
            mp.Buffering -= T_Buffering;
            mp.EncounteredError -= T_Error;
            mp.EndReached -= T_End;
        }

        void T_Playing(object s, EventArgs e) => Dispatcher.BeginInvoke(new Action(() =>
        {
            if (!tPlaying) App.Log("vlc: playing");
            tPlaying = true;
            tBuffering = false;
            if (!tResumeDone)
            {
                tResumeDone = true;
                long saved = App.Prefs.Position(PosKey());
                long len = 0;
                try { len = Vlc.Mp.Length; } catch { }
                if (saved > 15_000 && (len <= 0 || saved < len - 60_000))
                {
                    Vlc.Run(() => Vlc.Mp.Time = saved);
                    Toast("Tęsiama nuo " + Tm.Dur(saved));
                }
            }
        }));

        void T_Buffering(object s, MediaPlayerBufferingEventArgs e)
        {
            var c = e.Cache;
            Dispatcher.BeginInvoke(new Action(() => tBuffering = c < 100f));
        }

        void T_Error(object s, EventArgs e) => Dispatcher.BeginInvoke(new Action(() =>
        {
            App.Log("vlc: error");
            if (!closed) tError = "Nepavyko atkurti failo (formatas nepalaikomas arba nutrūko siuntimas)";
        }));

        void T_End(object s, EventArgs e) => Dispatcher.BeginInvoke(new Action(() =>
        {
            if (closed) return;
            App.Prefs.SetPosition(PosKey(), 0);
            var vids = tItem?.Videos ?? new List<TFile>();
            int i = vids.FindIndex(f => f.Index == tFile.Index);
            if (i >= 0 && i + 1 < vids.Count)
            {
                var next = vids[i + 1];
                var item = tItem;
                MainWindow.I.Toast("Kita serija: " + next.Name);
                Closed += () => MainWindow.I.Dispatcher.BeginInvoke(new Action(() => MainWindow.I.PlayTorrent(item, next)), DispatcherPriority.Background);
                Close();
            }
            else Close();
        }));

        string PosKey() => "t_" + tItem?.Hash + "_" + tFile?.Index;

        void SaveTorrentPos()
        {
            if (tItem == null || !tPlaying) return;
            long t = 0, len = 0;
            try
            {
                t = Vlc.Mp.Time;
                len = Vlc.Mp.Length;
            }
            catch
            {
            }
            if (t <= 0) return;
            if (len > 0 && t > len - 60_000) App.Prefs.SetPosition(PosKey(), 0);
            else App.Prefs.SetPosition(PosKey(), t);
        }

        public async void StartTorrent(TItem item, TFile file)
        {
            tItem = item;
            tFile = file;
            tCts = new CancellationTokenSource();
            ChName.Text = file.Name;
            ChGroup.Text = item.Name;
            Title.Text = Path.GetFileNameWithoutExtension(file.Name);
            try
            {
                App.Torrents.Progress = msg => Dispatcher.BeginInvoke(new Action(() => tStage = msg));
                var url = await App.Torrents.StartStream(item, file, tCts.Token);
                tStage = "Paleidžiamas vaizdas…";
                if (closed) return;
                var media = new Media(Vlc.Lib, url, FromType.FromLocation);
                media.AddOption(":network-caching=1500");
                Vlc.Play(media);
                App.Log("vlc: play requested");
            }
            catch (OperationCanceledException)
            {
            }
            catch (Exception ex)
            {
                App.Log("torrent: " + ex);
                if (!closed) tError = "Nepavyko paleisti torrento: " + ex.Message;
            }
        }

        bool subsBusy;

        async void AddSubs()
        {
            if (subsBusy) return;
            subsBusy = true;
            try
            {
                foreach (var sub in await App.Torrents.ReadySubtitles(tItem, tFile))
                {
                    if (!tSubs.Add(sub)) continue;
                    var uri = new Uri(sub).AbsoluteUri;
                    Vlc.Run(() => Vlc.Mp.AddSlave(MediaSlaveType.Subtitle, uri, false));
                }
            }
            catch
            {
            }
            finally
            {
                subsBusy = false;
            }
        }

        void UpdateTorrentUi()
        {
            if (tFile == null)
            {
                ShowInfo(true, "Ruošiamas torrentas…");
                return;
            }
            long len = 0, time = 0;
            try
            {
                len = Vlc.Mp.Length;
                time = Vlc.Mp.Time;
            }
            catch
            {
            }
            long pos = pendingSeek ?? Math.Max(0, time);
            LeftTime.Text = Tm.Dur(pos);
            RightTime.Text = len > 0 ? Tm.Dur(len) : "--:--";
            SetBar(len > 0 ? (double)pos / len : 0, len > 0 ? (double)Math.Max(0, time) / len : 0);
            var st = App.Torrents.Status();
            if (st != null && (DateTime.Now - tLastLog).TotalSeconds > 10)
            {
                tLastLog = DateTime.Now;
                App.Log($"torrent: state={st.State} progress={st.Progress:0.0} down={st.Down} peers={st.Peers} vlc={time}/{len}");
            }
            string stats = st == null ? "Jungiamasi…" : "⬇ " + Tm.Rate(st.Down) + "  ·  ⬆ " + Tm.Rate(st.Up) + "  ·  " + st.Peers + " peer'ai (seed " + st.Seeds + ")";
            Sub.Text = tItem.Name;
            Stats.Text = stats + (st?.Tracker != null ? "\n" + st.Tracker : "");
            PosText.Text = pendingSeek != null ? "→ " + Tm.Dur(pendingSeek.Value) : "";
            BtnPlay.Content = tPaused ? "" : "";
            if (tError != null)
            {
                ShowInfo(false, tError, "Spauskite Esc");
                SetPill("KLAIDA", "Live");
            }
            else if (!tPlaying)
            {
                SetPill("KRAUNAMA", "Accent2");
                ShowInfo(true, tStage, stats + (st?.Tracker != null ? "\n" + st.Tracker : "\nIeškoma peer'ų…"));
            }
            else if (tBuffering && !tPaused)
            {
                SetPill("KRAUNAMA", "Accent2");
                ShowInfo(true, "Kraunama…", stats);
            }
            else
            {
                HideInfo();
                SetPill(tPaused ? "PAUZĖ" : "TORRENTAS", tPaused ? "Gold" : "Accent");
            }
            if ((DateTime.Now - tLastSave).TotalSeconds > 5)
            {
                tLastSave = DateTime.Now;
                SaveTorrentPos();
            }
            if (tPlaying && (DateTime.Now - tLastSubs).TotalSeconds > 3)
            {
                tLastSubs = DateTime.Now;
                AddSubs();
            }
        }
    }
}
