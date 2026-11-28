using System;
using System.Collections.Generic;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;

namespace ManoTV
{
    public class TileRow
    {
        public List<Channel> Items { get; set; }
        public int Columns { get; set; }
    }

    public partial class ChannelsPage : UserControl, IPage
    {
        public const string All = "\u0001all";
        public const string Favorites = "\u0001fav";

        string group = All;
        int cols;
        List<Channel> current = new List<Channel>();
        Channel heroCh;

        public ChannelsPage()
        {
            InitializeComponent();
            App.Repo.ChannelsChanged += () =>
            {
                if (IsVisible) Rebuild();
                else dirty = true;
            };
            SizeChanged += (s, e) => Relayout(false);
            Filter.TextChanged += (s, e) => Apply();
            IsVisibleChanged += (s, e) =>
            {
                if (IsVisible && dirty) Rebuild();
            };
        }

        bool dirty = true;

        public void OnShown()
        {
            Rebuild();
        }

        void Rebuild()
        {
            dirty = false;
            BuildChips();
            Apply();
            UpdateHero();
        }

        void BuildChips()
        {
            Chips.Children.Clear();
            var chs = App.Repo.Channels;
            var groups = App.Repo.Groups.Where(g => !g.Hidden).ToList();
            if (group != All && group != Favorites && !groups.Any(g => g.Name == group)) group = All;
            if (group == Favorites && !chs.Any(c => c.Favorite && !c.IsHidden)) group = All;
            AddChip(All, "Visi");
            if (chs.Any(c => c.Favorite && !c.IsHidden)) AddChip(Favorites, "★ Mėgstami");
            foreach (var g in groups) AddChip(g.Name, g.Name + (g.Locked ? "  🔒" : ""));
            MainWindow.I.CurrentGroup = group;
        }

        void AddChip(string key, string label)
        {
            var rb = new RadioButton { Style = (Style)FindResource("Chip"), Content = label, GroupName = "grp", IsChecked = key == group };
            rb.Checked += (s, e) =>
            {
                if (group == key) return;
                group = key;
                MainWindow.I.CurrentGroup = key;
                Apply();
            };
            Chips.Children.Add(rb);
        }

        void Chips_Wheel(object sender, MouseWheelEventArgs e)
        {
            if (sender is ScrollViewer sv)
            {
                sv.ScrollToHorizontalOffset(sv.HorizontalOffset - e.Delta);
                e.Handled = true;
            }
        }

        void Apply()
        {
            IEnumerable<Channel> l = App.Repo.Channels.Where(c => !c.IsHidden);
            if (group == Favorites) l = l.Where(c => c.Favorite);
            else if (group != All) l = l.Where(c => c.Group == group);
            var q = Filter.Text.Trim();
            if (q.Length > 0)
            {
                if (int.TryParse(q, out var num)) l = l.Where(c => c.Number == num || c.Name.Contains(q, StringComparison.OrdinalIgnoreCase));
                else l = l.Where(c => c.Name.Contains(q, StringComparison.OrdinalIgnoreCase));
            }
            current = l.ToList();
            int total = App.Repo.Channels.Count;
            Sub.Text = total == 0 ? "" : current.Count + " kanalų" + (App.Repo.Busy != null ? " · " + App.Repo.Busy : "");
            bool noPlaylists = App.Repo.Loaded && App.Repo.Playlists.Count == 0;
            Empty.Visibility = current.Count == 0 && App.Repo.Loaded ? Visibility.Visible : Visibility.Collapsed;
            if (current.Count == 0 && !noPlaylists)
            {
                EmptyTitle.Text = q.Length > 0 ? "Nieko nerasta" : "Kanalų nėra";
                EmptyText.Text = q.Length > 0 ? "Pabandykite kitą paieškos žodį." : "Grojaraštis dar kraunamas arba jame nėra kanalų.";
                EmptyBtn.Visibility = Visibility.Collapsed;
            }
            else
            {
                EmptyTitle.Text = "Dar nėra kanalų";
                EmptyText.Text = "Pridėkite M3U / M3U8 grojaraštį (nuorodą arba failą) ir, jei reikia, EPG (TV programos) šaltinį.";
                EmptyBtn.Visibility = Visibility.Visible;
            }
            Relayout(true);
        }

        void Relayout(bool force)
        {
            double w = Rows.ActualWidth - 18;
            if (w <= 0) w = ActualWidth - 60;
            int c = Math.Max(2, (int)(w / 214));
            if (!force && c == cols) return;
            cols = c;
            var rows = new List<TileRow>();
            for (int i = 0; i < current.Count; i += c)
                rows.Add(new TileRow { Items = current.Skip(i).Take(c).ToList(), Columns = c });
            Rows.ItemsSource = rows;
        }

        void UpdateHero()
        {
            var key = App.Prefs.D.LastChannelKey;
            heroCh = string.IsNullOrEmpty(key) ? null : App.Repo.Channels.FirstOrDefault(c => c.Key == key && !c.IsHidden);
            if (heroCh == null)
            {
                Hero.Visibility = Visibility.Collapsed;
                return;
            }
            Hero.Visibility = Visibility.Visible;
            HeroName.Text = heroCh.NumberName;
            HeroInitials.Text = heroCh.Initials;
            Img.SetUrl(HeroLogo, heroCh.Logo);
            HeroNow.Text = string.IsNullOrEmpty(heroCh.NowTitle) ? heroCh.Group : "Dabar: " + heroCh.NowTitle + "   " + heroCh.NowTime;
            HeroProg.Value = heroCh.NowProgress;
        }

        void Hero_Click(object sender, MouseButtonEventArgs e)
        {
            if (e.OriginalSource is FrameworkElement fe && fe.TemplatedParent is Button) return;
            if (heroCh != null) MainWindow.I.PlayChannel(heroCh);
        }

        void Hero_Play(object sender, RoutedEventArgs e)
        {
            e.Handled = true;
            if (heroCh != null) MainWindow.I.PlayChannel(heroCh);
        }

        void Tile_Click(object sender, MouseButtonEventArgs e)
        {
            if ((sender as FrameworkElement)?.Tag is Channel ch) MainWindow.I.PlayChannel(ch);
        }

        void Tile_RightClick(object sender, MouseButtonEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is Channel ch)
            {
                ChannelMenu.Show(ch, fe);
                e.Handled = true;
            }
        }

        void Empty_Click(object sender, RoutedEventArgs e)
        {
            if (EmptyBtn.Visibility == Visibility.Visible) MainWindow.I.OpenAddPlaylist();
        }
    }

    /// <summary>Kanalo kontekstinis meniu (dešinys pelės klavišas).</summary>
    public static class ChannelMenu
    {
        static MenuItem Item(string text, string icon, Action a)
        {
            var mi = new MenuItem { Header = text, Tag = icon };
            mi.Click += (s, e) => a();
            return mi;
        }

        public static void Show(Channel ch, FrameworkElement target)
        {
            var repo = App.Repo;
            var cm = new ContextMenu();
            cm.Items.Add(Item("Žiūrėti", "\uE768", () => MainWindow.I.PlayChannel(ch)));
            if (repo.HasEpg(ch)) cm.Items.Add(Item("TV programa", "\uE787", () => MainWindow.I.ShowGuideFor(ch)));
            cm.Items.Add(Item(ch.Favorite ? "Pašalinti iš mėgstamų" : "Į mėgstamus", ch.Favorite ? "\uE735" : "\uE734",
                () => repo.SetChannelFlags(ch, !ch.Favorite, ch.Locked, ch.Hidden)));
            cm.Items.Add(Item(ch.Locked ? "Atrakinti kanalą" : "Užrakinti kanalą (PIN)", "\uE72E",
                () => Pin.Ensure(() => repo.SetChannelFlags(ch, ch.Favorite, !ch.Locked, ch.Hidden))));
            cm.Items.Add(Item("Paslėpti kanalą", "\uED1A",
                () => Pin.Ensure(() =>
                {
                    repo.SetChannelFlags(ch, ch.Favorite, ch.Locked, true);
                    MainWindow.I.Toast("„" + ch.Name + "“ paslėptas. Grąžinti: Nustatymai → Paslėpti kanalai");
                })));
            cm.Items.Add(Item(ch.GroupLocked ? "Atrakinti grupę „" + ch.Group + "“" : "Užrakinti grupę „" + ch.Group + "“", "\uE72E",
                () => Pin.Ensure(() => repo.SetGroupFlags(ch.Group, !ch.GroupLocked, ch.GroupHidden))));
            cm.PlacementTarget = target;
            cm.IsOpen = true;
        }
    }
}
