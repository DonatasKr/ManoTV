using System;
using System.IO;
using System.Threading;
using System.Windows;
using System.Windows.Threading;

namespace ManoTV
{
    public partial class App : Application
    {
        public static Repository Repo { get; private set; }
        public static TorrentEngine Torrents { get; private set; }
        public static Prefs Prefs => Repo.Prefs;

        protected override void OnStartup(StartupEventArgs e)
        {
            base.OnStartup(e);
            DispatcherUnhandledException += OnUiError;
            AppDomain.CurrentDomain.UnhandledException += (s, a) => Log("Fatal: " + a.ExceptionObject);
            try
            {
                LibVLCSharp.Shared.Core.Initialize();
            }
            catch (Exception ex)
            {
                Log("LibVLC: " + ex);
            }
            var ctx = new DispatcherSynchronizationContext(Dispatcher);
            Repo = new Repository(ctx);
            Torrents = new TorrentEngine(ctx);
            var args = e.Args ?? new string[0];
            var files = new System.Collections.Generic.List<string>();
            for (int i = 0; i < args.Length; i++)
            {
                if (args[i] == "--add-playlist" && i + 1 < args.Length) ManoTV.MainWindow.SeedPlaylist = args[++i];
                else if (args[i] == "--play-first") ManoTV.MainWindow.PlayFirst = true;
                else files.Add(args[i]);
            }
            Log("start " + string.Join(" ", args));
            var w = new MainWindow();
            MainWindow = w;
            w.Show();
            if (files.Count > 0) w.OpenArgs(files.ToArray());
        }

        void OnUiError(object sender, DispatcherUnhandledExceptionEventArgs e)
        {
            Log("UI: " + e.Exception);
            e.Handled = true;
            try
            {
                (MainWindow as MainWindow)?.Toast("Klaida: " + e.Exception.Message);
            }
            catch
            {
            }
        }

        public static void Log(string s)
        {
            try
            {
                Directory.CreateDirectory(Paths.Root);
                File.AppendAllText(Path.Combine(Paths.Root, "log.txt"), DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss ") + s + Environment.NewLine);
            }
            catch
            {
            }
        }
    }
}
