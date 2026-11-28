using System;
using System.Collections.Concurrent;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace ManoTV
{
    /// <summary>Asinchroninis logotipų įkėlimas su disko podėliu: &lt;Image local:Img.Url="{Binding Logo}"/&gt;</summary>
    public static class Img
    {
        public static readonly DependencyProperty UrlProperty =
            DependencyProperty.RegisterAttached("Url", typeof(string), typeof(Img), new PropertyMetadata(null, OnUrl));

        public static string GetUrl(DependencyObject o) => (string)o.GetValue(UrlProperty);
        public static void SetUrl(DependencyObject o, string v) => o.SetValue(UrlProperty, v);

        static readonly ConcurrentDictionary<string, ImageSource> Mem = new ConcurrentDictionary<string, ImageSource>();
        static readonly ConcurrentDictionary<string, bool> Failed = new ConcurrentDictionary<string, bool>();
        static readonly ConcurrentDictionary<string, Task<ImageSource>> Pending = new ConcurrentDictionary<string, Task<ImageSource>>();
        static readonly SemaphoreSlim Net = new SemaphoreSlim(6);

        static async void OnUrl(DependencyObject d, DependencyPropertyChangedEventArgs e)
        {
            if (d is not Image img) return;
            var url = e.NewValue as string;
            img.Source = null;
            if (string.IsNullOrWhiteSpace(url) || Failed.ContainsKey(url)) return;
            if (Mem.TryGetValue(url, out var src))
            {
                img.Source = src;
                return;
            }
            ImageSource res = null;
            try
            {
                res = await Pending.GetOrAdd(url, Load);
            }
            catch
            {
            }
            finally
            {
                Pending.TryRemove(url, out _);
            }
            if (res != null && GetUrl(img) == url) img.Source = res;
        }

        static string Key(string url)
        {
            var h = SHA1.HashData(Encoding.UTF8.GetBytes(url));
            return Convert.ToHexString(h);
        }

        static async Task<ImageSource> Load(string url)
        {
            try
            {
                var file = Path.Combine(Paths.Logos, Key(url) + ".img");
                byte[] bytes = null;
                if (File.Exists(file)) bytes = await File.ReadAllBytesAsync(file);
                else if (Http.IsLocal(url))
                {
                    var lp = Http.LocalPath(url);
                    if (File.Exists(lp)) bytes = await File.ReadAllBytesAsync(lp);
                }
                else
                {
                    await Net.WaitAsync();
                    try
                    {
                        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(20));
                        using var req = new System.Net.Http.HttpRequestMessage(System.Net.Http.HttpMethod.Get, url);
                        req.Headers.TryAddWithoutValidation("User-Agent", "Mozilla/5.0 ManoTV");
                        using var resp = await Http.Client.SendAsync(req, cts.Token);
                        if (resp.IsSuccessStatusCode)
                        {
                            bytes = await resp.Content.ReadAsByteArrayAsync(cts.Token);
                            if (bytes.Length > 0 && bytes.Length < 4_000_000)
                            {
                                var tmp = file + ".tmp";
                                await File.WriteAllBytesAsync(tmp, bytes);
                                File.Move(tmp, file, true);
                            }
                        }
                    }
                    finally
                    {
                        Net.Release();
                    }
                }
                if (bytes == null || bytes.Length == 0)
                {
                    Failed[url] = true;
                    return null;
                }
                var src = await Task.Run(() => Decode(bytes));
                if (src == null)
                {
                    Failed[url] = true;
                    return null;
                }
                if (Mem.Count > 1500) Mem.Clear();
                Mem[url] = src;
                return src;
            }
            catch
            {
                Failed[url] = true;
                return null;
            }
        }

        static ImageSource Decode(byte[] bytes)
        {
            try
            {
                var bmp = new BitmapImage();
                bmp.BeginInit();
                bmp.CacheOption = BitmapCacheOption.OnLoad;
                bmp.CreateOptions = BitmapCreateOptions.IgnoreColorProfile;
                bmp.StreamSource = new MemoryStream(bytes);
                bmp.DecodePixelHeight = 96;
                bmp.EndInit();
                bmp.Freeze();
                return bmp;
            }
            catch
            {
                return null;
            }
        }
    }
}
