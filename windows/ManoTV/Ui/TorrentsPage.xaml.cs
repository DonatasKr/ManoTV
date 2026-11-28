using System;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Microsoft.Win32;

namespace ManoTV
{
    public partial class TorrentsPage : UserControl, IPage
    {
        public TorrentsPage()
        {
            InitializeComponent();
            App.Torrents.ItemsChanged += Refresh;
        }

        public void OnShown() => Refresh();

        void Refresh()
        {
            var items = App.Torrents.Items;
            List.ItemsSource = items.ToList();
            Empty.Visibility = items.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        }

        async void Open_Click(object sender, RoutedEventArgs e)
        {
            var dlg = new OpenFileDialog { Filter = "Torrent failai (*.torrent)|*.torrent|Visi failai (*.*)|*.*", Multiselect = true };
            if (dlg.ShowDialog(Window.GetWindow(this)) != true) return;
            TItem last = null;
            foreach (var f in dlg.FileNames)
            {
                try
                {
                    last = await App.Torrents.AddTorrentBytes(await File.ReadAllBytesAsync(f));
                }
                catch (Exception ex)
                {
                    MainWindow.I.Toast("Netinkamas torrento failas: " + ex.Message);
                }
            }
            if (last != null && dlg.FileNames.Length == 1) Open(last);
        }

        async void Magnet_Click(object sender, RoutedEventArgs e)
        {
            string clip = "";
            try
            {
                if (Clipboard.ContainsText()) clip = Clipboard.GetText().Trim();
            }
            catch
            {
            }
            var init = clip.StartsWith("magnet:", StringComparison.OrdinalIgnoreCase) ? clip : "";
            var v = await Dialogs.Input("Magnet nuoroda", init, "Įklijuokite magnet:?xt=urn:btih:… nuorodą");
            if (string.IsNullOrWhiteSpace(v)) return;
            await AddMagnet(v.Trim());
        }

        public async Task AddMagnet(string uri)
        {
            Busy.Text = "Gaunama torrento informacija…";
            try
            {
                var item = await App.Torrents.AddMagnet(uri, new Progress<string>(s => Busy.Text = s));
                Busy.Text = "";
                Open(item);
            }
            catch (Exception ex)
            {
                Busy.Text = "";
                MainWindow.I.Toast("Nepavyko: " + ex.Message);
            }
        }

        public void Open(TItem item)
        {
            var vids = item.Videos;
            if (vids.Count == 0)
            {
                MainWindow.I.Toast("Šiame torrente nėra vaizdo failų");
                return;
            }
            if (vids.Count == 1)
            {
                MainWindow.I.PlayTorrent(item, vids[0]);
                return;
            }
            var items = vids.Select(f =>
            {
                long pos = App.Prefs.Position("t_" + item.Hash + "_" + f.Index);
                var label = f.Path.Replace('\\', '/') + "   ·   " + f.SizeText + (pos > 0 ? "   ·   tęsti nuo " + Tm.Dur(pos) : "");
                return new Dialogs.Item(label, () => MainWindow.I.PlayTorrent(item, f), "\uE8B2");
            });
            Dialogs.Menu(item.Name, items, 860);
        }

        void Item_Click(object sender, MouseButtonEventArgs e)
        {
            if ((sender as FrameworkElement)?.Tag is TItem it) Open(it);
        }

        void Play_Click(object sender, RoutedEventArgs e)
        {
            e.Handled = true;
            if ((sender as FrameworkElement)?.Tag is TItem it) Open(it);
        }

        async void Remove_Click(object sender, RoutedEventArgs e)
        {
            e.Handled = true;
            if ((sender as FrameworkElement)?.Tag is not TItem it) return;
            if (await Dialogs.Confirm("Pašalinti torrentą?", it.Name, "Pašalinti")) await App.Torrents.Remove(it.Hash);
        }
    }
}
