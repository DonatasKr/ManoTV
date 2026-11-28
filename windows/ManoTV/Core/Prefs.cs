using System;
using System.Collections.Generic;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace ManoTV
{
    public static class Paths
    {
        public static readonly string Root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "ManoTV");
        public static string Db => Path.Combine(Root, "manotv.db");
        public static string Settings => Path.Combine(Root, "settings.json");
        public static string Playlists => Dir("playlists");
        public static string Cache => Dir("cache");
        public static string Logos => Dir(Path.Combine("cache", "logos"));
        public static string TorrentMeta => Dir(Path.Combine("torrents", "meta"));
        public static string TorrentData => Dir(Path.Combine("torrents", "data"));
        public static string TorrentCache => Dir(Path.Combine("torrents", "engine"));

        static string Dir(string sub)
        {
            var p = Path.Combine(Root, sub);
            Directory.CreateDirectory(p);
            return p;
        }
    }

    public class PrefsData
    {
        public string PinHash { get; set; } = "";
        public string PinSalt { get; set; } = "";
        public bool LockSettings { get; set; }
        /// <summary>-1 = iki programos uždarymo, 0 = kiekvieną kartą, N = minučių</summary>
        public int UnlockMinutes { get; set; } = 5;
        public bool InvertZap { get; set; }
        public bool AutostartLast { get; set; }
        public string LastChannelKey { get; set; } = "";
        public string DefaultUa { get; set; } = "";
        public string EpgExtra { get; set; } = "";
        public long EpgUpdated { get; set; }
        public int EpgOffsetMin { get; set; }
        public bool LockTorrents { get; set; } = true;
        public bool Deinterlace { get; set; }
        public int Volume { get; set; } = 80;
        public bool StartFullscreen { get; set; }
        public double WinWidth { get; set; } = 1440;
        public double WinHeight { get; set; } = 880;
        public bool WinMax { get; set; }
        public Dictionary<string, long> Positions { get; set; } = new Dictionary<string, long>();
    }

    public class Prefs
    {
        public PrefsData D { get; private set; } = new PrefsData();

        public Prefs()
        {
            try
            {
                if (File.Exists(Paths.Settings))
                    D = JsonSerializer.Deserialize<PrefsData>(File.ReadAllText(Paths.Settings)) ?? new PrefsData();
            }
            catch
            {
                D = new PrefsData();
            }
            D.Positions ??= new Dictionary<string, long>();
        }

        public void Save()
        {
            try
            {
                Directory.CreateDirectory(Paths.Root);
                var tmp = Paths.Settings + ".tmp";
                File.WriteAllText(tmp, JsonSerializer.Serialize(D, new JsonSerializerOptions { WriteIndented = true }));
                File.Move(tmp, Paths.Settings, true);
            }
            catch
            {
            }
        }

        public bool HasPin => !string.IsNullOrEmpty(D.PinHash);

        public void SetPin(string pin)
        {
            if (string.IsNullOrEmpty(pin))
            {
                D.PinHash = "";
                D.PinSalt = "";
            }
            else
            {
                D.PinSalt = Convert.ToHexString(RandomNumberGenerator.GetBytes(8));
                D.PinHash = Hash(D.PinSalt + pin);
            }
            Save();
        }

        public bool CheckPin(string pin) => HasPin && Hash(D.PinSalt + pin) == D.PinHash;

        static string Hash(string s) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(s)));

        public long Position(string key) => D.Positions.TryGetValue(key, out var v) ? v : 0;

        public void SetPosition(string key, long ms)
        {
            if (ms <= 0) D.Positions.Remove(key);
            else D.Positions[key] = ms;
            Save();
        }
    }
}
