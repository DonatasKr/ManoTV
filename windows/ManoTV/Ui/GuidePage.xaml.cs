using System;
using System.Collections.Generic;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace ManoTV
{
    public class ProgrammeVm
    {
        public Programme P { get; set; }
        public Channel Ch { get; set; }
        public string Time { get; set; }
        public string Title { get; set; }
        public string Desc { get; set; }
        public Visibility DescVis => string.IsNullOrWhiteSpace(Desc) ? Visibility.Collapsed : Visibility.Visible;
        public double Progress { get; set; }
        public Visibility LiveVis { get; set; } = Visibility.Collapsed;
        public string Badge { get; set; } = "";
        public Brush BadgeBrush { get; set; } = Brushes.Transparent;
        public Visibility BadgeVis => string.IsNullOrEmpty(Badge) ? Visibility.Collapsed : Visibility.Visible;
        public double Opacity { get; set; } = 1;
        public Brush TimeBrush { get; set; }

        static Brush R(string k) => (Brush)Application.Current.FindResource(k);

        public static ProgrammeVm Make(Channel ch, Programme p, long now, bool withDate = false)
        {
            var vm = new ProgrammeVm
            {
                P = p,
                Ch = ch,
                Time = withDate ? Tm.DayLabel(Tm.Local(p.Start)) + " " + Tm.Hm(p.Start) : Tm.Hm(p.Start),
                Title = string.IsNullOrWhiteSpace(p.Title) ? "(be pavadinimo)" : p.Title,
                Desc = p.Desc == null ? "" : (p.Desc.Length > 240 ? p.Desc.Substring(0, 240) + "…" : p.Desc),
                TimeBrush = R("Fg"),
            };
            if (p.IsLive(now))
            {
                vm.Badge = "TIESIOGIAI";
                vm.BadgeBrush = R("Live");
                vm.LiveVis = Visibility.Visible;
                vm.Progress = p.Progress(now);
                vm.TimeBrush = R("Accent2");
            }
            else if (p.Stop <= now)
            {
                bool arch = ch.HasArchive && p.Start >= now - ch.ArchiveMs;
                if (arch)
                {
                    vm.Badge = "ARCHYVAS";
                    vm.BadgeBrush = R("Accent");
                }
                else vm.Opacity = 0.5;
            }
            else
            {
                vm.TimeBrush = R("Dim");
            }
            return vm;
        }
    }

    public partial class GuidePage : UserControl, IPage
    {
        Channel ch;
        DateTime day = DateTime.Today;
        int loadGen;
        bool building;

        public GuidePage()
        {
            InitializeComponent();
            GroupBox.SelectionChanged += (s, e) =>
            {
                if (!building) FillChannels();
            };
            App.Repo.ChannelsChanged += () =>
            {
                if (IsVisible) Rebuild();
            };
            App.Repo.EpgChanged += () =>
            {
                if (IsVisible && ch != null) LoadProgrammes(false);
            };
        }

        public void OnShown() => Rebuild();

        void Rebuild()
        {
            building = true;
            var sel = (GroupBox.SelectedItem as ComboBoxItem)?.Tag as string ?? MainWindow.I.CurrentGroup;
            GroupBox.Items.Clear();
            void Add(string key, string label)
            {
                var it = new ComboBoxItem { Content = label, Tag = key };
                GroupBox.Items.Add(it);
                if (key == sel) GroupBox.SelectedItem = it;
            }
            Add(ChannelsPage.All, "Visi kanalai");
            if (App.Repo.Channels.Any(c => c.Favorite && !c.IsHidden)) Add(ChannelsPage.Favorites, "★ Mėgstami");
            foreach (var g in App.Repo.Groups.Where(g => !g.Hidden)) Add(g.Name, g.Name);
            if (GroupBox.SelectedItem == null && GroupBox.Items.Count > 0) GroupBox.SelectedIndex = 0;
            building = false;
            FillChannels();
        }

        void FillChannels()
        {
            var key = (GroupBox.SelectedItem as ComboBoxItem)?.Tag as string ?? ChannelsPage.All;
            IEnumerable<Channel> l = App.Repo.Channels.Where(c => !c.IsHidden);
            if (key == ChannelsPage.Favorites) l = l.Where(c => c.Favorite);
            else if (key != ChannelsPage.All) l = l.Where(c => c.Group == key);
            var list = l.ToList();
            var prev = ch;
            ChList.ItemsSource = list;
            var pick = prev != null ? list.FirstOrDefault(c => c.Key == prev.Key) : null;
            pick ??= list.FirstOrDefault(c => c.Key == App.Prefs.D.LastChannelKey) ?? list.FirstOrDefault(c => c.EpgId != null) ?? list.FirstOrDefault();
            if (pick != null)
            {
                ChList.SelectedItem = pick;
                ChList.ScrollIntoView(pick);
            }
            else
            {
                ch = null;
                ChTitle.Text = "";
                ChInfo.Text = "";
                ProgList.ItemsSource = null;
            }
        }

        public void Select(Channel c)
        {
            if (c == null) return;
            if (ChList.ItemsSource is List<Channel> l && !l.Contains(c))
            {
                foreach (ComboBoxItem it in GroupBox.Items)
                {
                    if ((string)it.Tag == ChannelsPage.All)
                    {
                        GroupBox.SelectedItem = it;
                        break;
                    }
                }
            }
            ch = c;
            day = DateTime.Today;
            ChList.SelectedItem = c;
            ChList.ScrollIntoView(c);
        }

        void Ch_Selected(object sender, SelectionChangedEventArgs e)
        {
            if (ChList.SelectedItem is not Channel c) return;
            if (ch == null || ch.Key != c.Key) day = DateTime.Today;
            ch = c;
            ChTitle.Text = c.NumberName;
            ChInfo.Text = c.Group + (c.HasArchive ? " · archyvas " + c.CatchupDays + " d." : "") + (c.IsLocked ? " · užrakintas" : "");
            BuildDays();
            LoadProgrammes(true);
        }

        void BuildDays()
        {
            Days.Children.Clear();
            int back = ch != null && ch.HasArchive ? Math.Min(14, Math.Max(1, ch.CatchupDays)) : 1;
            for (int i = -back; i <= 3; i++)
            {
                var d = DateTime.Today.AddDays(i);
                var rb = new RadioButton { Style = (Style)FindResource("Chip"), Content = Tm.DayLabel(d), GroupName = "days", IsChecked = d == day };
                rb.Checked += (s, e) =>
                {
                    day = d;
                    LoadProgrammes(true);
                };
                Days.Children.Add(rb);
            }
        }

        async void LoadProgrammes(bool scroll)
        {
            var c = ch;
            if (c == null) return;
            int gen = ++loadGen;
            long from = Tm.FromLocal(day), to = Tm.FromLocal(day.AddDays(1));
            List<Programme> list;
            try { list = await App.Repo.Programmes(c, from, to); }
            catch { list = new List<Programme>(); }
            if (gen != loadGen) return;
            long now = Tm.Now();
            var vms = list.Select(p => ProgrammeVm.Make(c, p, now)).ToList();
            ProgList.ItemsSource = vms;
            NoEpg.Visibility = vms.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
            NoEpg.Text = App.Repo.HasEpg(c)
                ? "Šiai dienai TV programos nėra."
                : "Šiam kanalui TV programos nėra. Patikrinkite EPG šaltinį nustatymuose.";
            if (scroll && vms.Count > 0)
            {
                var live = vms.FirstOrDefault(v => v.P.IsLive(now)) ?? (day == DateTime.Today ? vms.FirstOrDefault(v => v.P.Start > now) : null);
                if (live != null)
                {
                    int idx = vms.IndexOf(live);
                    var target = vms[Math.Min(vms.Count - 1, idx + 4)];
                    ProgList.ScrollIntoView(target);
                    ProgList.ScrollIntoView(live);
                }
                else ProgList.ScrollIntoView(vms[0]);
            }
        }

        void Prog_Click(object sender, MouseButtonEventArgs e)
        {
            if ((sender as FrameworkElement)?.Tag is not ProgrammeVm vm) return;
            Open(vm);
        }

        public static void Open(ProgrammeVm vm)
        {
            var p = vm.P;
            var c = vm.Ch;
            long now = Tm.Now();
            if (p.IsLive(now)) MainWindow.I.PlayChannel(c);
            else if (p.Stop <= now)
            {
                if (c.HasArchive && p.Start >= now - c.ArchiveMs) MainWindow.I.PlayChannel(c, p.Start);
                else MainWindow.I.Toast(c.HasArchive ? "Ši laida jau nebepasiekiama archyve" : "Šis kanalas neturi archyvo");
            }
            else MainWindow.I.Toast("Laida prasidės " + Tm.DayLabel(Tm.Local(p.Start)).ToLowerInvariant() + " " + Tm.Hm(p.Start));
        }

        void Watch_Click(object sender, RoutedEventArgs e)
        {
            if (ch != null) MainWindow.I.PlayChannel(ch);
        }
    }
}
