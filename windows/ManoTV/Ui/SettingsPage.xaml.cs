using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Microsoft.Win32;

namespace ManoTV
{
    public partial class SettingsPage : UserControl, IPage
    {
        bool loading;

        static readonly (int v, string label)[] OffsetOptions =
        {
            (-180, "−3 val."), (-120, "−2 val."), (-60, "−1 val."), (-30, "−30 min."), (0, "Nėra"),
            (30, "+30 min."), (60, "+1 val."), (120, "+2 val."), (180, "+3 val."),
        };

        static readonly (int v, string label)[] UnlockOptions =
        {
            (0, "Kiekvieną kartą"), (5, "5 min."), (15, "15 min."), (30, "30 min."), (60, "1 val."), (-1, "Iki programos uždarymo"),
        };

        public SettingsPage()
        {
            InitializeComponent();
            foreach (var o in OffsetOptions) Offset.Items.Add(new ComboBoxItem { Content = o.label, Tag = o.v });
            foreach (var o in UnlockOptions) Unlock.Items.Add(new ComboBoxItem { Content = o.label, Tag = o.v });

            Offset.SelectionChanged += (s, e) =>
            {
                if (loading || Offset.SelectedItem is not ComboBoxItem it) return;
                App.Prefs.D.EpgOffsetMin = (int)it.Tag;
                App.Prefs.Save();
                _ = App.Repo.UpdateNow();
            };
            Unlock.SelectionChanged += (s, e) =>
            {
                if (loading || Unlock.SelectedItem is not ComboBoxItem it) return;
                var v = (int)it.Tag;
                Guard(() =>
                {
                    App.Prefs.D.UnlockMinutes = v;
                    App.Prefs.Save();
                });
            };
            Switch(LockSettings, v => App.Prefs.D.LockSettings = v, true);
            Switch(LockTorrents, v => App.Prefs.D.LockTorrents = v, true);
            Switch(InvertZap, v => App.Prefs.D.InvertZap = v, false);
            Switch(Autostart, v => App.Prefs.D.AutostartLast = v, false);
            Switch(StartFull, v => App.Prefs.D.StartFullscreen = v, false);
            Switch(Deint, v => App.Prefs.D.Deinterlace = v, false);

            App.Repo.PlaylistsChanged += () =>
            {
                if (IsVisible) Load();
            };
            App.Repo.EpgChanged += () =>
            {
                if (IsVisible) EpgInfo.Text = App.Repo.EpgInfo;
            };
            App.Repo.BusyChanged += () =>
            {
                if (IsVisible) EpgInfo.Text = App.Repo.Busy ?? App.Repo.EpgInfo;
            };
            var ver = Assembly.GetExecutingAssembly().GetName().Version;
            About.Text = "ManoTV for Windows " + (ver == null ? "" : ver.Major + "." + ver.Minor + "." + ver.Build);
        }

        /// <summary>Tėvų kontrolės pakeitimai reikalauja PIN.</summary>
        static void Guard(Action a)
        {
            if (App.Prefs.HasPin) Pin.Require("Įveskite PIN", a);
            else a();
        }

        void Switch(CheckBox cb, Action<bool> set, bool needsPin)
        {
            cb.Click += (s, e) =>
            {
                bool v = cb.IsChecked == true;
                if (needsPin)
                {
                    cb.IsChecked = !v;
                    Pin.Ensure(() =>
                    {
                        cb.IsChecked = v;
                        set(v);
                        App.Prefs.Save();
                    });
                }
                else
                {
                    set(v);
                    App.Prefs.Save();
                    if (cb == InvertZap) ZapInfo.Text = ZapText();
                }
            };
        }

        static string ZapText() => App.Prefs.D.InvertZap ? "▲ – kitas kanalas, ▼ – ankstesnis" : "▲ – ankstesnis kanalas, ▼ – kitas";

        public void OnShown() => Load();

        void Load()
        {
            loading = true;
            var d = App.Prefs.D;
            BuildPlaylists();
            EpgInfo.Text = App.Repo.Busy ?? App.Repo.EpgInfo;
            EpgExtra.Text = string.IsNullOrWhiteSpace(d.EpgExtra) ? "Nėra" : d.EpgExtra.Replace("\n", ", ");
            Select(Offset, d.EpgOffsetMin);
            Select(Unlock, d.UnlockMinutes);
            PinInfo.Text = App.Prefs.HasPin ? "Nustatytas" : "Nenustatytas – kanalų užrakinimas neveiks";
            PinSet.Content = App.Prefs.HasPin ? "Pakeisti PIN" : "Nustatyti PIN";
            PinRemove.Visibility = App.Prefs.HasPin ? Visibility.Visible : Visibility.Collapsed;
            LockSettings.IsChecked = d.LockSettings;
            LockTorrents.IsChecked = d.LockTorrents;
            InvertZap.IsChecked = d.InvertZap;
            ZapInfo.Text = ZapText();
            Autostart.IsChecked = d.AutostartLast;
            StartFull.IsChecked = d.StartFullscreen;
            Deint.IsChecked = d.Deinterlace;
            UaInfo.Text = string.IsNullOrWhiteSpace(d.DefaultUa) ? Http.DefaultUa + " (numatytasis)" : d.DefaultUa;
            var gs = App.Repo.Groups;
            GroupsInfo.Text = gs.Count + " grupių · užrakinta " + gs.Count(g => g.Locked) + " · paslėpta " + gs.Count(g => g.Hidden);
            var chs = App.Repo.Channels;
            HiddenInfo.Text = "Paslėpta " + chs.Count(c => c.Hidden) + " · užrakinta " + chs.Count(c => c.Locked);
            TorrentUsed.Text = "Užimta " + Tm.Size(App.Torrents.UsedBytes());
            loading = false;
        }

        static void Select(ComboBox cb, int v)
        {
            foreach (ComboBoxItem it in cb.Items)
            {
                if ((int)it.Tag == v)
                {
                    cb.SelectedItem = it;
                    return;
                }
            }
            cb.SelectedIndex = 0;
        }

        // ---------- Grojaraščiai ----------

        void BuildPlaylists()
        {
            PlaylistsPanel.Children.Clear();
            var pls = App.Repo.Playlists;
            if (pls.Count == 0)
            {
                PlaylistsPanel.Children.Add(new TextBlock { Text = "Grojaraščių dar nėra.", Style = (Style)FindResource("DimText"), FontSize = 14 });
                return;
            }
            foreach (var p in pls)
            {
                var row = new DockPanel { Margin = new Thickness(0, 6, 0, 6) };
                var btns = new StackPanel { Orientation = Orientation.Horizontal };
                DockPanel.SetDock(btns, Dock.Right);
                var pl = p;
                btns.Children.Add(IconButton("\uE72C", "Atnaujinti", async () => await App.Repo.RefreshPlaylist(pl.Id)));
                btns.Children.Add(IconButton("\uE70F", "Redaguoti", () => EditPlaylist(pl)));
                btns.Children.Add(IconButton("\uE74D", "Ištrinti", async () =>
                {
                    if (await Dialogs.Confirm("Ištrinti grojaraštį?", pl.Name, "Ištrinti")) await App.Repo.DeletePlaylist(pl.Id);
                }));
                row.Children.Add(btns);
                var info = new StackPanel();
                info.Children.Add(new TextBlock { Text = p.Name, FontSize = 15, FontWeight = FontWeights.SemiBold });
                var sub = new TextBlock { Text = p.Info, Style = (Style)FindResource("DimText") };
                if (!string.IsNullOrEmpty(p.LastError)) sub.Foreground = (Brush)FindResource("Live");
                info.Children.Add(sub);
                row.Children.Add(info);
                PlaylistsPanel.Children.Add(row);
            }
        }

        Button IconButton(string icon, string tip, Action a)
        {
            var b = new Button { Content = icon, Style = (Style)FindResource("IconBtn"), ToolTip = tip, Margin = new Thickness(4, 0, 0, 0) };
            b.Click += (s, e) => a();
            return b;
        }

        void AddPlaylist_Click(object sender, RoutedEventArgs e) => EditPlaylist(null);

        public void ShowAddPlaylist() => EditPlaylist(null);

        public void AddPlaylistFromFile(string path) => EditPlaylist(null, path);

        async void RefreshAll_Click(object sender, RoutedEventArgs e) => await App.Repo.RefreshAll();

        static readonly (string v, string label)[] Modes =
        {
            ("auto", "Pagal grojaraštį (rekomenduojama)"), ("detect", "Automatiškai visiems kanalams"), ("shift", "shift (?utc=)"),
            ("flussonic", "Flussonic"), ("xc", "Xtream Codes"), ("default", "default (catchup-source)"), ("append", "append"), ("none", "Išjungti archyvą"),
        };

        static readonly (int v, string label)[] DaysOpt = { (0, "Pagal grojaraštį"), (1, "1 d."), (2, "2 d."), (3, "3 d."), (5, "5 d."), (7, "7 d."), (14, "14 d.") };

        void EditPlaylist(Playlist existing, string file = null)
        {
            var p = existing?.Copy() ?? new Playlist();
            var body = new StackPanel();
            TextBox Field(string label, string value, string hint)
            {
                body.Children.Add(Dialogs.Label(label));
                var tb = new TextBox { Text = value ?? "", Tag = hint };
                body.Children.Add(tb);
                return tb;
            }
            var name = Field("Pavadinimas", string.IsNullOrEmpty(p.Name) ? (file != null ? Path.GetFileNameWithoutExtension(file) : "") : p.Name, "pvz. Mano TV");
            body.Children.Add(Dialogs.Label("Grojaraščio nuoroda (M3U / M3U8) arba failas"));
            var urlRow = new DockPanel();
            var browse = new Button { Content = "Failas…", Style = (Style)FindResource("Btn"), Margin = new Thickness(8, 0, 0, 0) };
            DockPanel.SetDock(browse, Dock.Right);
            var url = new TextBox { Text = file ?? (Http.IsLocal(p.Url) ? Http.LocalPath(p.Url) : p.Url), Tag = "http://…/playlist.m3u8" };
            urlRow.Children.Add(browse);
            urlRow.Children.Add(url);
            body.Children.Add(urlRow);
            browse.Click += (s, e) =>
            {
                var dlg = new OpenFileDialog { Filter = "Grojaraščiai (*.m3u;*.m3u8)|*.m3u;*.m3u8|Visi failai (*.*)|*.*" };
                if (dlg.ShowDialog(Window.GetWindow(this)) == true)
                {
                    url.Text = dlg.FileName;
                    if (string.IsNullOrWhiteSpace(name.Text)) name.Text = Path.GetFileNameWithoutExtension(dlg.FileName);
                }
            };
            var epg = Field("EPG (TV programos) nuoroda – nebūtina", p.EpgUrl, "http://…/epg.xml.gz (galima kelias, atskirtas kableliu)");
            var ua = Field("User-Agent – nebūtina", p.UserAgent, "paliekant tuščią naudojamas numatytasis");

            body.Children.Add(Dialogs.Label("Archyvas (catch-up)"));
            var grid = new Grid();
            grid.ColumnDefinitions.Add(new ColumnDefinition());
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(12) });
            grid.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(170) });
            var mode = new ComboBox();
            foreach (var m in Modes) mode.Items.Add(new ComboBoxItem { Content = m.label, Tag = m.v });
            mode.SelectedItem = mode.Items.Cast<ComboBoxItem>().FirstOrDefault(i => (string)i.Tag == p.CatchupMode) ?? mode.Items[0];
            var days = new ComboBox { MinWidth = 150 };
            foreach (var d in DaysOpt) days.Items.Add(new ComboBoxItem { Content = d.label, Tag = d.v });
            days.SelectedItem = days.Items.Cast<ComboBoxItem>().FirstOrDefault(i => (int)i.Tag == p.CatchupDays) ?? days.Items[0];
            Grid.SetColumn(days, 2);
            grid.Children.Add(mode);
            grid.Children.Add(days);
            body.Children.Add(grid);

            var skip = new CheckBox { Style = (Style)FindResource("Switch"), IsChecked = p.SkipVod, Margin = new Thickness(0, 16, 0, 0), Content = new TextBlock { Text = "Praleisti filmus ir serialus (VOD)", FontSize = 14 } };
            body.Children.Add(skip);

            var err = new TextBlock { Foreground = (Brush)FindResource("Live"), Margin = new Thickness(0, 10, 0, 0), Visibility = Visibility.Collapsed, TextWrapping = TextWrapping.Wrap };
            body.Children.Add(err);

            DialogHandle h = null;
            var buttons = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 20, 0, 0) };
            buttons.Children.Add(Dialogs.Button("Atšaukti", () => h.Close()));
            buttons.Children.Add(Dialogs.Button(existing == null ? "Pridėti" : "Išsaugoti", async () =>
            {
                var u = url.Text.Trim();
                if (u.Length == 0)
                {
                    err.Text = "Įveskite nuorodą arba pasirinkite failą";
                    err.Visibility = Visibility.Visible;
                    return;
                }
                string local = null;
                if (Http.IsLocal(u))
                {
                    var lp = Http.LocalPath(u);
                    if (!File.Exists(lp))
                    {
                        err.Text = "Failas nerastas: " + lp;
                        err.Visibility = Visibility.Visible;
                        return;
                    }
                    local = lp;
                }
                else if (!u.Contains("://"))
                {
                    err.Text = "Nuoroda turi prasidėti http:// arba https://";
                    err.Visibility = Visibility.Visible;
                    return;
                }
                p.Name = name.Text.Trim().Length > 0 ? name.Text.Trim() : "Grojaraštis";
                p.Url = local == null ? u : p.Url;
                p.EpgUrl = epg.Text.Trim();
                p.UserAgent = ua.Text.Trim();
                p.CatchupMode = (string)((ComboBoxItem)mode.SelectedItem).Tag;
                p.CatchupDays = (int)((ComboBoxItem)days.SelectedItem).Tag;
                p.SkipVod = skip.IsChecked == true;
                h.Close();
                bool keepLocal = local != null && existing != null && Http.IsLocal(existing.Url) &&
                                 string.Equals(Http.LocalPath(existing.Url), local, StringComparison.OrdinalIgnoreCase);
                var id = await App.Repo.SavePlaylist(p, keepLocal ? null : local);
                MainWindow.I.Toast("Įkeliamas grojaraštis „" + p.Name + "“…");
                if (await App.Repo.RefreshPlaylist(id)) await App.Repo.RefreshEpg();
            }, true));
            body.Children.Add(buttons);
            h = Dialogs.Open(existing == null ? "Naujas grojaraštis" : "Grojaraštis", body, 640);
        }

        // ---------- EPG ----------

        async void RefreshEpg_Click(object sender, RoutedEventArgs e) => await App.Repo.RefreshEpg();

        async void EpgExtra_Click(object sender, RoutedEventArgs e)
        {
            var v = await Dialogs.Input("Papildomi EPG šaltiniai", App.Prefs.D.EpgExtra, "Po vieną nuorodą eilutėje (XMLTV .xml, .gz arba .xz)", true);
            if (v == null) return;
            App.Prefs.D.EpgExtra = v.Trim();
            App.Prefs.Save();
            Load();
            await App.Repo.RefreshEpg();
        }

        // ---------- PIN ----------

        void PinSet_Click(object sender, RoutedEventArgs e)
        {
            if (!App.Prefs.HasPin)
            {
                SetPin();
                return;
            }
            Pin.Require("Dabartinis PIN", SetPin, true);
        }

        async void SetPin()
        {
            if (await Pin.SetNew())
            {
                MainWindow.I.Toast("PIN nustatytas");
                Load();
            }
        }

        void PinRemove_Click(object sender, RoutedEventArgs e)
        {
            Pin.Require("Įveskite PIN", () =>
            {
                App.Prefs.SetPin(null);
                App.Prefs.D.LockSettings = false;
                App.Prefs.Save();
                MainWindow.I.Toast("PIN pašalintas");
                Load();
            }, true);
        }

        void Groups_Click(object sender, RoutedEventArgs e) => Guard(ShowGroups);

        void ShowGroups()
        {
            var list = new StackPanel();
            foreach (var g in App.Repo.Groups)
            {
                var row = new DockPanel { Margin = new Thickness(0, 4, 0, 4) };
                var grp = g;
                var lockCb = new CheckBox { Style = (Style)FindResource("Switch"), IsChecked = g.Locked, Content = new TextBlock { Text = "Užrakinta", Style = (Style)FindResource("DimText") }, Margin = new Thickness(16, 0, 0, 0) };
                var hideCb = new CheckBox { Style = (Style)FindResource("Switch"), IsChecked = g.Hidden, Content = new TextBlock { Text = "Paslėpta", Style = (Style)FindResource("DimText") }, Margin = new Thickness(16, 0, 0, 0) };
                lockCb.Click += (s, e) => App.Repo.SetGroupFlags(grp.Name, lockCb.IsChecked == true, grp.Hidden);
                hideCb.Click += (s, e) => App.Repo.SetGroupFlags(grp.Name, grp.Locked, hideCb.IsChecked == true);
                DockPanel.SetDock(hideCb, Dock.Right);
                DockPanel.SetDock(lockCb, Dock.Right);
                row.Children.Add(hideCb);
                row.Children.Add(lockCb);
                row.Children.Add(new TextBlock { Text = g.Name + "  (" + g.Count + ")", FontSize = 14, VerticalAlignment = VerticalAlignment.Center });
                list.Children.Add(row);
            }
            var body = new DockPanel();
            var close = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 16, 0, 0) };
            DockPanel.SetDock(close, Dock.Bottom);
            DialogHandle h = null;
            close.Children.Add(Dialogs.Button("Uždaryti", () =>
            {
                h.Close();
                Load();
            }, true));
            body.Children.Add(close);
            body.Children.Add(new ScrollViewer { Content = list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, MaxHeight = 560 });
            h = Dialogs.Open("Kanalų grupės", body, 720, Load);
        }

        void Hidden_Click(object sender, RoutedEventArgs e) => Guard(ShowHidden);

        void ShowHidden()
        {
            var chs = App.Repo.Channels.Where(c => c.Hidden || c.Locked).ToList();
            var list = new StackPanel();
            if (chs.Count == 0) list.Children.Add(new TextBlock { Text = "Nėra paslėptų ar užrakintų kanalų. Kanalą galima paslėpti ar užrakinti spaudžiant ant jo dešiniu pelės klavišu.", Style = (Style)FindResource("DimText"), TextWrapping = TextWrapping.Wrap, FontSize = 14, TextTrimming = TextTrimming.None });
            foreach (var c in chs)
            {
                var ch = c;
                var row = new DockPanel { Margin = new Thickness(0, 4, 0, 4) };
                var lockCb = new CheckBox { Style = (Style)FindResource("Switch"), IsChecked = c.Locked, Content = new TextBlock { Text = "Užrakintas", Style = (Style)FindResource("DimText") }, Margin = new Thickness(16, 0, 0, 0) };
                var hideCb = new CheckBox { Style = (Style)FindResource("Switch"), IsChecked = c.Hidden, Content = new TextBlock { Text = "Paslėptas", Style = (Style)FindResource("DimText") }, Margin = new Thickness(16, 0, 0, 0) };
                lockCb.Click += (s, e) => App.Repo.SetChannelFlags(ch, ch.Favorite, lockCb.IsChecked == true, ch.Hidden);
                hideCb.Click += (s, e) => App.Repo.SetChannelFlags(ch, ch.Favorite, ch.Locked, hideCb.IsChecked == true);
                DockPanel.SetDock(hideCb, Dock.Right);
                DockPanel.SetDock(lockCb, Dock.Right);
                row.Children.Add(hideCb);
                row.Children.Add(lockCb);
                row.Children.Add(new TextBlock { Text = c.NumberName + "  ·  " + c.Group, FontSize = 14, VerticalAlignment = VerticalAlignment.Center });
                list.Children.Add(row);
            }
            var body = new DockPanel();
            var close = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right, Margin = new Thickness(0, 16, 0, 0) };
            DockPanel.SetDock(close, Dock.Bottom);
            DialogHandle h = null;
            close.Children.Add(Dialogs.Button("Uždaryti", () =>
            {
                h.Close();
                Load();
            }, true));
            body.Children.Add(close);
            body.Children.Add(new ScrollViewer { Content = list, VerticalScrollBarVisibility = ScrollBarVisibility.Auto, MaxHeight = 560 });
            h = Dialogs.Open("Paslėpti ir užrakinti kanalai", body, 760, Load);
        }

        // ---------- Kita ----------

        async void Ua_Click(object sender, RoutedEventArgs e)
        {
            var v = await Dialogs.Input("Numatytasis User-Agent", App.Prefs.D.DefaultUa, "Palikite tuščią – bus naudojamas " + Http.DefaultUa);
            if (v == null) return;
            App.Prefs.D.DefaultUa = v.Trim();
            App.Prefs.Save();
            Load();
        }

        async void ClearTorrents_Click(object sender, RoutedEventArgs e)
        {
            await App.Torrents.ClearAll();
            TorrentUsed.Text = "Išvalyta";
        }

        void OpenData_Click(object sender, RoutedEventArgs e)
        {
            try
            {
                Process.Start(new ProcessStartInfo("explorer.exe", "\"" + Paths.Root + "\"") { UseShellExecute = true });
            }
            catch
            {
            }
        }
    }
}
