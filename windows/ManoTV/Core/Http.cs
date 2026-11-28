using System;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;
using SharpCompress.Compressors.Xz;

namespace ManoTV
{
    public static class Http
    {
        public const string DefaultUa = "VLC/3.0.20 LibVLC/3.0.20";

        public static readonly HttpClient Client = new HttpClient(new SocketsHttpHandler
        {
            AutomaticDecompression = DecompressionMethods.All,
            AllowAutoRedirect = true,
            MaxAutomaticRedirections = 10,
            ConnectTimeout = TimeSpan.FromSeconds(15),
            PooledConnectionLifetime = TimeSpan.FromMinutes(5),
        })
        {
            Timeout = TimeSpan.FromMinutes(10),
        };

        public static bool IsLocal(string u)
        {
            u = u.Trim();
            return u.StartsWith("file://", StringComparison.OrdinalIgnoreCase) || (u.Length > 2 && u[1] == ':') || u.StartsWith("\\\\");
        }

        public static string LocalPath(string u)
        {
            u = u.Trim();
            if (u.StartsWith("file://", StringComparison.OrdinalIgnoreCase))
            {
                try { return new Uri(u).LocalPath; } catch { return u.Substring(7); }
            }
            return u;
        }

        /// <summary>Parsisiunčia nuorodą (arba nukopijuoja vietinį failą) į [dest].</summary>
        public static async Task Download(string url, string dest, string ua, CancellationToken ct = default)
        {
            var u = url.Trim();
            if (IsLocal(u))
            {
                File.Copy(LocalPath(u), dest, true);
                return;
            }
            using var req = new HttpRequestMessage(HttpMethod.Get, u);
            req.Headers.TryAddWithoutValidation("User-Agent", string.IsNullOrWhiteSpace(ua) ? DefaultUa : ua);
            using var resp = await Client.SendAsync(req, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
            if (!resp.IsSuccessStatusCode) throw new IOException("HTTP " + (int)resp.StatusCode);
            using (var s = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false))
            using (var f = new FileStream(dest, FileMode.Create, FileAccess.Write, FileShare.None, 1 << 16))
            {
                await s.CopyToAsync(f, 1 << 16, ct).ConfigureAwait(false);
            }
            if (new FileInfo(dest).Length == 0) throw new IOException("Tuščias failas");
        }

        /// <summary>Atidaro failą, automatiškai atpažindamas gzip ir xz.</summary>
        public static Stream OpenMaybeCompressed(string path)
        {
            var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, 1 << 16);
            var h = new byte[6];
            int n = 0;
            while (n < 6)
            {
                int r = fs.Read(h, n, 6 - n);
                if (r <= 0) break;
                n += r;
            }
            fs.Position = 0;
            if (n >= 2 && h[0] == 0x1f && h[1] == 0x8b)
                return new BufferedStream(new GZipStream(fs, CompressionMode.Decompress), 1 << 16);
            if (n >= 6 && h[0] == 0xfd && h[1] == 0x37 && h[2] == 0x7a && h[3] == 0x58 && h[4] == 0x5a && h[5] == 0x00)
                return new BufferedStream(new XZStream(fs), 1 << 16);
            return fs;
        }
    }
}
