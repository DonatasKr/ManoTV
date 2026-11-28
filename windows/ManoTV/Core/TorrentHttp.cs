using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Reflection;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using MonoTorrent;
using MonoTorrent.Client;
using MonoTorrent.PiecePicking;
using MonoTorrent.Streaming;

namespace ManoTV
{
    /// <summary>
    /// Vietinis HTTP serveris (127.0.0.1) siunčiamam torrento failui. VLC per HTTP gali greitai peršokti
    /// (pvz. į MP4 „moov“ failo gale), o kiekvienas užklausos poslinkis perkelia siuntimo prioritetą.
    /// </summary>
    public sealed class TorrentHttp : IDisposable
    {
        readonly TorrentManager m;
        readonly ITorrentManagerFile f;
        readonly IStreamingPieceRequester picker;
        readonly TcpListener listener;
        readonly long pieceLen;
        volatile bool disposed;
        int latest;

        public string Url { get; }

        public TorrentHttp(TorrentManager m, ITorrentManagerFile f)
        {
            this.m = m;
            this.f = f;
            pieceLen = m.Torrent.PieceLength;
            picker = GetPicker(m);
            listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            int port = ((IPEndPoint)listener.LocalEndpoint).Port;
            Url = "http://127.0.0.1:" + port + "/" + DateTime.Now.Ticks + "/" + Uri.EscapeDataString(Path.GetFileName(f.Path));
            Task.Run(AcceptLoop);
            Seek(0);
        }

        static IStreamingPieceRequester GetPicker(TorrentManager m)
        {
            try
            {
                var sp = m.StreamProvider;
                if (sp == null) return null;
                var prop = typeof(StreamProvider).GetProperty("PieceRequester", BindingFlags.Instance | BindingFlags.NonPublic | BindingFlags.Public);
                return prop?.GetValue(sp) as IStreamingPieceRequester;
            }
            catch
            {
                return null;
            }
        }

        public bool HasPicker => picker != null;

        void Seek(long pos)
        {
            try { picker?.SeekToPosition(f, pos); } catch { }
        }

        void ReadTo(long pos)
        {
            try { picker?.ReadToPosition(f, pos); } catch { }
        }

        int PieceOf(long pos) => (int)((f.OffsetInTorrent + pos) / pieceLen);

        async Task AcceptLoop()
        {
            while (!disposed)
            {
                TcpClient c;
                try
                {
                    c = await listener.AcceptTcpClientAsync();
                }
                catch
                {
                    if (disposed) return;
                    await Task.Delay(50);
                    continue;
                }
                _ = Task.Run(() => Handle(c));
            }
        }

        static async Task<string> ReadHeaders(NetworkStream ns)
        {
            var buf = new byte[16384];
            int n = 0;
            while (n < buf.Length)
            {
                int r = await ns.ReadAsync(buf, n, buf.Length - n);
                if (r <= 0) return null;
                n += r;
                var s = Encoding.ASCII.GetString(buf, 0, n);
                if (s.Contains("\r\n\r\n")) return s;
            }
            return null;
        }

        static bool Closed(TcpClient c)
        {
            try
            {
                return c.Client.Poll(0, SelectMode.SelectRead) && c.Client.Available == 0;
            }
            catch
            {
                return true;
            }
        }

        string Mime()
        {
            switch (Path.GetExtension(f.Path).ToLowerInvariant())
            {
                case ".mkv": return "video/x-matroska";
                case ".mp4": case ".m4v": return "video/mp4";
                case ".avi": return "video/x-msvideo";
                case ".ts": case ".m2ts": return "video/mp2t";
                case ".webm": return "video/webm";
                default: return "application/octet-stream";
            }
        }

        FileStream TryOpen()
        {
            try
            {
                if (!File.Exists(f.FullPath)) return null;
                return new FileStream(f.FullPath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete, 1, FileOptions.RandomAccess);
            }
            catch
            {
                return null;
            }
        }

        async Task Handle(TcpClient c)
        {
            using (c)
            {
                FileStream file = null;
                try
                {
                    c.NoDelay = true;
                    var ns = c.GetStream();
                    var hdr = await ReadHeaders(ns);
                    if (hdr == null) return;
                    var lines = hdr.Split(new[] { "\r\n" }, StringSplitOptions.None);
                    var method = lines[0].Split(' ')[0].ToUpperInvariant();
                    long len = f.Length;
                    long start = 0, end = len - 1;
                    bool partial = false;
                    foreach (var l in lines.Skip(1))
                    {
                        if (!l.StartsWith("Range:", StringComparison.OrdinalIgnoreCase)) continue;
                        var v = l.Substring(6).Trim();
                        if (!v.StartsWith("bytes=", StringComparison.OrdinalIgnoreCase)) continue;
                        var r = v.Substring(6).Split(',')[0].Split('-');
                        if (r[0].Trim().Length > 0)
                        {
                            start = long.Parse(r[0].Trim());
                            if (r.Length > 1 && r[1].Trim().Length > 0) end = Math.Min(len - 1, long.Parse(r[1].Trim()));
                        }
                        else if (r.Length > 1 && r[1].Trim().Length > 0)
                        {
                            start = Math.Max(0, len - long.Parse(r[1].Trim()));
                        }
                        partial = true;
                    }
                    if (start >= len || start > end)
                    {
                        var bad = Encoding.ASCII.GetBytes("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + len + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                        await ns.WriteAsync(bad, 0, bad.Length);
                        return;
                    }
                    var sb = new StringBuilder();
                    sb.Append(partial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
                    sb.Append("Content-Type: ").Append(Mime()).Append("\r\n");
                    sb.Append("Accept-Ranges: bytes\r\n");
                    sb.Append("Content-Length: ").Append(end - start + 1).Append("\r\n");
                    if (partial) sb.Append("Content-Range: bytes ").Append(start).Append('-').Append(end).Append('/').Append(len).Append("\r\n");
                    sb.Append("Connection: close\r\n\r\n");
                    var head = Encoding.ASCII.GetBytes(sb.ToString());
                    await ns.WriteAsync(head, 0, head.Length);
                    if (method == "HEAD") return;

                    int id = Interlocked.Increment(ref latest);
                    Seek(start);
                    var buf = new byte[64 * 1024];
                    long pos = start;
                    int flushed = -1;
                    while (pos <= end && !disposed)
                    {
                        int piece = PieceOf(pos);
                        while (!m.Bitfield[piece])
                        {
                            if (disposed || Closed(c)) return;
                            await Task.Delay(40);
                        }
                        if (piece != flushed)
                        {
                            try { await m.Engine.DiskManager.FlushAsync(m, piece, piece); } catch { }
                            flushed = piece;
                        }
                        long pieceEnd = (piece + 1L) * pieceLen - f.OffsetInTorrent;
                        int n = (int)Math.Min(buf.Length, Math.Min(pieceEnd - pos, end + 1 - pos));
                        file ??= TryOpen();
                        int got = 0;
                        if (file != null)
                        {
                            file.Position = pos;
                            got = file.Read(buf, 0, n);
                        }
                        if (got <= 0)
                        {
                            if (disposed || Closed(c)) return;
                            await Task.Delay(50);
                            continue;
                        }
                        await ns.WriteAsync(buf, 0, got);
                        pos += got;
                        if (id == latest) ReadTo(pos);
                    }
                }
                catch
                {
                }
                finally
                {
                    file?.Dispose();
                }
            }
        }

        public void Dispose()
        {
            disposed = true;
            try { listener.Stop(); } catch { }
        }
    }
}
