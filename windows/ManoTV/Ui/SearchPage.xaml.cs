using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;

namespace ManoTV
{
    public partial class SearchPage : UserControl, IPage
    {
        readonly DispatcherTimer debounce;
        int gen;

        public SearchPage()
        {
            InitializeComponent();
            debounce = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(350) };
            debounce.Tick += (s, e) =>
            {
                debounce.Stop();
                Run();
            };
            Box.TextChanged += (s, e) =>
            {
                debounce.Stop();
                debounce.Start();
            };
        }

        public void OnShown() => FocusBox();

        public void FocusBox()
        {
            Dispatcher.BeginInvoke(new Action(() =>
            {
                Box.Focus();
                Keyboard.Focus(Box);
            }), DispatcherPriority.Input);
        }

        async void Run()
        {
            var q = Box.Text.Trim();
            int g = ++gen;
            if (q.Length < 2)
            {
                ChRes.ItemsSource = null;
                ProgRes.ItemsSource = null;
                ChHead.Visibility = ChRes.Visibility = PHead.Visibility = Visibility.Collapsed;
                Hint.Visibility = Visibility.Visible;
                return;
            }
            var chs = App.Repo.Channels.Where(c => !c.IsHidden && c.Name.Contains(q, StringComparison.OrdinalIgnoreCase)).Take(40).ToList();
            ChRes.ItemsSource = chs;
            ChHead.Visibility = ChRes.Visibility = chs.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
            var res = await App.Repo.SearchProgrammes(q);
            if (g != gen) return;
            long now = Tm.Now();
            var vms = res.Select(r => ProgrammeVm.Make(r.ch, r.p, now, true)).ToList();
            ProgRes.ItemsSource = vms;
            PHead.Visibility = vms.Count > 0 ? Visibility.Visible : Visibility.Collapsed;
            Hint.Visibility = vms.Count == 0 && chs.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
            if (vms.Count == 0 && chs.Count == 0) Hint.Text = "Nieko nerasta pagal „" + q + "“.";
        }

        void Ch_Click(object sender, MouseButtonEventArgs e)
        {
            if ((sender as FrameworkElement)?.Tag is Channel ch) MainWindow.I.PlayChannel(ch);
        }

        void Ch_Right(object sender, MouseButtonEventArgs e)
        {
            if (sender is FrameworkElement fe && fe.Tag is Channel ch)
            {
                ChannelMenu.Show(ch, fe);
                e.Handled = true;
            }
        }

        void Prog_Click(object sender, MouseButtonEventArgs e)
        {
            if ((sender as FrameworkElement)?.Tag is ProgrammeVm vm) GuidePage.Open(vm);
        }
    }
}
