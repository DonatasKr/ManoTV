using System;
using System.Collections.Generic;
using Microsoft.Data.Sqlite;

namespace ManoTV
{
    public class Db
    {
        readonly SqliteConnection rd;
        readonly SqliteConnection wr;
        readonly object rdLock = new object();
        readonly object wrLock = new object();

        public Db(string path)
        {
            var cs = new SqliteConnectionStringBuilder { DataSource = path, Mode = SqliteOpenMode.ReadWriteCreate, Cache = SqliteCacheMode.Private }.ToString();
            wr = new SqliteConnection(cs);
            wr.Open();
            Exec(wr, "PRAGMA journal_mode=WAL;");
            Exec(wr, "PRAGMA synchronous=NORMAL;");
            Create();
            rd = new SqliteConnection(cs);
            rd.Open();
        }

        static void Exec(SqliteConnection c, string sql, params (string, object)[] args)
        {
            using var cmd = c.CreateCommand();
            cmd.CommandText = sql;
            foreach (var (k, v) in args) cmd.Parameters.AddWithValue(k, v ?? DBNull.Value);
            cmd.ExecuteNonQuery();
        }

        void Create()
        {
            Exec(wr, "CREATE TABLE IF NOT EXISTS playlists(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, url TEXT, epg_url TEXT, " +
                     "user_agent TEXT, catchup_mode TEXT, catchup_days INTEGER, skip_vod INTEGER, updated INTEGER, " +
                     "ch_count INTEGER, last_error TEXT, sort INTEGER DEFAULT 0)");
            Exec(wr, "CREATE TABLE IF NOT EXISTS channels(id INTEGER PRIMARY KEY AUTOINCREMENT, playlist_id INTEGER, idx INTEGER, ckey TEXT, " +
                     "name TEXT, url TEXT, logo TEXT, grp TEXT, tvg_id TEXT, tvg_name TEXT, shift_min INTEGER, " +
                     "catchup_mode TEXT, catchup_source TEXT, catchup_days INTEGER, user_agent TEXT, referrer TEXT)");
            Exec(wr, "CREATE INDEX IF NOT EXISTS ix_ch_pl ON channels(playlist_id, idx)");
            Exec(wr, "CREATE TABLE IF NOT EXISTS channel_prefs(ckey TEXT PRIMARY KEY, favorite INTEGER DEFAULT 0, locked INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0)");
            Exec(wr, "CREATE TABLE IF NOT EXISTS group_prefs(name TEXT PRIMARY KEY, locked INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0)");
            Exec(wr, "CREATE TABLE IF NOT EXISTS epg_channels(epg_id TEXT PRIMARY KEY, names TEXT, icon TEXT)");
            Exec(wr, "CREATE TABLE IF NOT EXISTS programmes(epg_id TEXT, start INTEGER, stop INTEGER, title TEXT, descr TEXT, category TEXT, icon TEXT)");
            Exec(wr, "CREATE INDEX IF NOT EXISTS ix_prog ON programmes(epg_id, start)");
            Exec(wr, "CREATE INDEX IF NOT EXISTS ix_prog_start ON programmes(start)");
        }

        static string S(SqliteDataReader r, int i) => r.IsDBNull(i) ? "" : r.GetString(i);

        // ---------- Grojaraščiai ----------

        public List<Playlist> Playlists()
        {
            var o = new List<Playlist>();
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT id,name,url,epg_url,user_agent,catchup_mode,catchup_days,skip_vod,updated,ch_count,last_error FROM playlists ORDER BY sort, id";
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    o.Add(new Playlist
                    {
                        Id = r.GetInt64(0), Name = S(r, 1), Url = S(r, 2), EpgUrl = S(r, 3), UserAgent = S(r, 4),
                        CatchupMode = S(r, 5).Length == 0 ? "auto" : S(r, 5), CatchupDays = r.IsDBNull(6) ? 0 : r.GetInt32(6),
                        SkipVod = !r.IsDBNull(7) && r.GetInt32(7) != 0, Updated = r.IsDBNull(8) ? 0 : r.GetInt64(8),
                        ChannelCount = r.IsDBNull(9) ? 0 : r.GetInt32(9), LastError = S(r, 10),
                    });
                }
            }
            return o;
        }

        public long SavePlaylist(Playlist p)
        {
            lock (wrLock)
            {
                using var cmd = wr.CreateCommand();
                if (p.Id == 0)
                {
                    cmd.CommandText = "INSERT INTO playlists(name,url,epg_url,user_agent,catchup_mode,catchup_days,skip_vod,updated,ch_count,last_error) " +
                                      "VALUES($n,$u,$e,$ua,$cm,$cd,$sv,$up,$cc,$le); SELECT last_insert_rowid();";
                }
                else
                {
                    cmd.CommandText = "UPDATE playlists SET name=$n,url=$u,epg_url=$e,user_agent=$ua,catchup_mode=$cm,catchup_days=$cd," +
                                      "skip_vod=$sv,updated=$up,ch_count=$cc,last_error=$le WHERE id=$id";
                    cmd.Parameters.AddWithValue("$id", p.Id);
                }
                cmd.Parameters.AddWithValue("$n", p.Name ?? "");
                cmd.Parameters.AddWithValue("$u", p.Url ?? "");
                cmd.Parameters.AddWithValue("$e", p.EpgUrl ?? "");
                cmd.Parameters.AddWithValue("$ua", p.UserAgent ?? "");
                cmd.Parameters.AddWithValue("$cm", p.CatchupMode ?? "auto");
                cmd.Parameters.AddWithValue("$cd", p.CatchupDays);
                cmd.Parameters.AddWithValue("$sv", p.SkipVod ? 1 : 0);
                cmd.Parameters.AddWithValue("$up", p.Updated);
                cmd.Parameters.AddWithValue("$cc", p.ChannelCount);
                cmd.Parameters.AddWithValue("$le", p.LastError ?? "");
                if (p.Id == 0) return Convert.ToInt64(cmd.ExecuteScalar());
                cmd.ExecuteNonQuery();
                return p.Id;
            }
        }

        public void DeletePlaylist(long id)
        {
            lock (wrLock)
            {
                Exec(wr, "DELETE FROM channels WHERE playlist_id=$id", ("$id", id));
                Exec(wr, "DELETE FROM playlists WHERE id=$id", ("$id", id));
            }
        }

        // ---------- Kanalai ----------

        public void ReplaceChannels(long playlistId, List<ParsedChannel> rows)
        {
            lock (wrLock)
            {
                using var tx = wr.BeginTransaction();
                using (var del = wr.CreateCommand())
                {
                    del.Transaction = tx;
                    del.CommandText = "DELETE FROM channels WHERE playlist_id=$id";
                    del.Parameters.AddWithValue("$id", playlistId);
                    del.ExecuteNonQuery();
                }
                using (var cmd = wr.CreateCommand())
                {
                    cmd.Transaction = tx;
                    cmd.CommandText = "INSERT INTO channels(playlist_id,idx,ckey,name,url,logo,grp,tvg_id,tvg_name,shift_min," +
                                      "catchup_mode,catchup_source,catchup_days,user_agent,referrer) VALUES($p,$i,$k,$n,$u,$l,$g,$ti,$tn,$s,$cm,$cs,$cd,$ua,$rf)";
                    var ps = new[] { "$p", "$i", "$k", "$n", "$u", "$l", "$g", "$ti", "$tn", "$s", "$cm", "$cs", "$cd", "$ua", "$rf" };
                    var prm = new SqliteParameter[ps.Length];
                    for (int j = 0; j < ps.Length; j++)
                    {
                        prm[j] = cmd.CreateParameter();
                        prm[j].ParameterName = ps[j];
                        prm[j].Value = "";
                        cmd.Parameters.Add(prm[j]);
                    }
                    cmd.Prepare();
                    for (int i = 0; i < rows.Count; i++)
                    {
                        var r = rows[i];
                        prm[0].Value = playlistId;
                        prm[1].Value = i;
                        prm[2].Value = playlistId + "|" + r.TvgId + "|" + r.Name;
                        prm[3].Value = r.Name;
                        prm[4].Value = r.Url;
                        prm[5].Value = r.Logo;
                        prm[6].Value = r.Group;
                        prm[7].Value = r.TvgId;
                        prm[8].Value = r.TvgName;
                        prm[9].Value = r.ShiftMin;
                        prm[10].Value = r.CatchupMode;
                        prm[11].Value = r.CatchupSource;
                        prm[12].Value = r.CatchupDays;
                        prm[13].Value = r.UserAgent;
                        prm[14].Value = r.Referrer;
                        cmd.ExecuteNonQuery();
                    }
                }
                tx.Commit();
            }
        }

        public List<Channel> LoadChannels()
        {
            var o = new List<Channel>();
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT c.id,c.playlist_id,c.ckey,c.name,c.url,c.logo,c.grp,c.tvg_id,c.tvg_name,c.shift_min," +
                                  "c.catchup_mode,c.catchup_source,c.catchup_days,c.user_agent,c.referrer," +
                                  "IFNULL(p.favorite,0),IFNULL(p.locked,0),IFNULL(p.hidden,0) " +
                                  "FROM channels c JOIN playlists pl ON pl.id=c.playlist_id " +
                                  "LEFT JOIN channel_prefs p ON p.ckey=c.ckey ORDER BY pl.sort, pl.id, c.idx";
                using var r = cmd.ExecuteReader();
                int n = 0;
                while (r.Read())
                {
                    n++;
                    o.Add(new Channel
                    {
                        Id = r.GetInt64(0), PlaylistId = r.GetInt64(1), Key = S(r, 2), Number = n, Name = S(r, 3),
                        Url = S(r, 4), Logo = S(r, 5), Group = S(r, 6), TvgId = S(r, 7), TvgName = S(r, 8),
                        ShiftMin = r.IsDBNull(9) ? 0 : r.GetInt32(9), CatchupMode = S(r, 10), CatchupSource = S(r, 11),
                        CatchupDays = r.IsDBNull(12) ? 0 : r.GetInt32(12), UserAgent = S(r, 13), Referrer = S(r, 14),
                        Favorite = r.GetInt32(15) != 0, Locked = r.GetInt32(16) != 0, Hidden = r.GetInt32(17) != 0,
                    });
                }
            }
            return o;
        }

        public Dictionary<string, (bool locked, bool hidden)> GroupPrefs()
        {
            var m = new Dictionary<string, (bool, bool)>();
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT name,locked,hidden FROM group_prefs";
                using var r = cmd.ExecuteReader();
                while (r.Read()) m[S(r, 0)] = (r.GetInt32(1) != 0, r.GetInt32(2) != 0);
            }
            return m;
        }

        public void SetChannelPref(string key, bool favorite, bool locked, bool hidden)
        {
            lock (wrLock)
                Exec(wr, "INSERT OR REPLACE INTO channel_prefs(ckey,favorite,locked,hidden) VALUES($k,$f,$l,$h)",
                    ("$k", key), ("$f", favorite ? 1 : 0), ("$l", locked ? 1 : 0), ("$h", hidden ? 1 : 0));
        }

        public void SetGroupPref(string name, bool locked, bool hidden)
        {
            lock (wrLock)
                Exec(wr, "INSERT OR REPLACE INTO group_prefs(name,locked,hidden) VALUES($n,$l,$h)",
                    ("$n", name), ("$l", locked ? 1 : 0), ("$h", hidden ? 1 : 0));
        }

        // ---------- EPG ----------

        public sealed class EpgWriter
        {
            readonly SqliteCommand ch, pr;
            readonly SqliteParameter[] cp, pp;

            internal EpgWriter(SqliteConnection c, SqliteTransaction tx)
            {
                ch = c.CreateCommand();
                ch.Transaction = tx;
                ch.CommandText = "INSERT OR REPLACE INTO epg_channels(epg_id,names,icon) VALUES($a,$b,$c)";
                cp = new[] { ch.Parameters.Add("$a", SqliteType.Text), ch.Parameters.Add("$b", SqliteType.Text), ch.Parameters.Add("$c", SqliteType.Text) };
                ch.Prepare();
                pr = c.CreateCommand();
                pr.Transaction = tx;
                pr.CommandText = "INSERT INTO programmes(epg_id,start,stop,title,descr,category,icon) VALUES($a,$b,$c,$d,$e,$f,$g)";
                pp = new[]
                {
                    pr.Parameters.Add("$a", SqliteType.Text), pr.Parameters.Add("$b", SqliteType.Integer), pr.Parameters.Add("$c", SqliteType.Integer),
                    pr.Parameters.Add("$d", SqliteType.Text), pr.Parameters.Add("$e", SqliteType.Text), pr.Parameters.Add("$f", SqliteType.Text),
                    pr.Parameters.Add("$g", SqliteType.Text),
                };
                pr.Prepare();
            }

            public void Channel(string id, string names, string icon)
            {
                cp[0].Value = id;
                cp[1].Value = names ?? "";
                cp[2].Value = icon ?? "";
                ch.ExecuteNonQuery();
            }

            public void Programme(string id, long start, long stop, string title, string desc, string cat, string icon)
            {
                pp[0].Value = id;
                pp[1].Value = start;
                pp[2].Value = stop;
                pp[3].Value = title ?? "";
                pp[4].Value = desc ?? "";
                pp[5].Value = cat ?? "";
                pp[6].Value = icon ?? "";
                pr.ExecuteNonQuery();
            }

            internal void Dispose()
            {
                ch.Dispose();
                pr.Dispose();
            }
        }

        public void ReplaceEpg(Action<EpgWriter> block)
        {
            lock (wrLock)
            {
                using var tx = wr.BeginTransaction();
                using (var c = wr.CreateCommand())
                {
                    c.Transaction = tx;
                    c.CommandText = "DELETE FROM programmes; DELETE FROM epg_channels;";
                    c.ExecuteNonQuery();
                }
                var w = new EpgWriter(wr, tx);
                try
                {
                    block(w);
                }
                finally
                {
                    w.Dispose();
                }
                tx.Commit();
            }
        }

        public class EpgIndex
        {
            public HashSet<string> Ids = new HashSet<string>();
            public Dictionary<string, string> ByName = new Dictionary<string, string>();
            public Dictionary<string, string> Icons = new Dictionary<string, string>();
        }

        public EpgIndex Index()
        {
            var x = new EpgIndex();
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT epg_id,names,icon FROM epg_channels";
                using var r = cmd.ExecuteReader();
                while (r.Read())
                {
                    var id = S(r, 0);
                    x.Ids.Add(id);
                    foreach (var n in S(r, 1).Split('\n'))
                        if (n.Length > 0 && !x.ByName.ContainsKey(n)) x.ByName[n] = id;
                    var ic = S(r, 2);
                    if (ic.Length > 0) x.Icons[id] = ic;
                }
            }
            return x;
        }

        List<Programme> Progs(string where, params (string, object)[] args)
        {
            var o = new List<Programme>();
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT start,stop,title,descr,category,icon FROM programmes " + where;
                foreach (var (k, v) in args) cmd.Parameters.AddWithValue(k, v);
                using var r = cmd.ExecuteReader();
                while (r.Read())
                    o.Add(new Programme { Start = r.GetInt64(0), Stop = r.GetInt64(1), Title = S(r, 2), Desc = S(r, 3), Category = S(r, 4), Icon = S(r, 5) });
            }
            return o;
        }

        public List<Programme> Programmes(string epgId, long from, long to) =>
            Progs("WHERE epg_id=$id AND start<$to AND stop>$from AND start>$min ORDER BY start", ("$id", epgId), ("$to", to), ("$from", from), ("$min", from - Tm.Day));

        public List<Programme> NowNext(string epgId, long t) =>
            Progs("WHERE epg_id=$id AND stop>$t AND start>$min ORDER BY start LIMIT 2", ("$id", epgId), ("$t", t), ("$min", t - Tm.Day));

        public Programme ProgrammeAt(string epgId, long t)
        {
            var l = Progs("WHERE epg_id=$id AND start<=$t AND stop>$t AND start>$min ORDER BY start DESC LIMIT 1", ("$id", epgId), ("$t", t), ("$min", t - Tm.Day));
            return l.Count > 0 ? l[0] : null;
        }

        public Programme NextAfter(string epgId, long t)
        {
            var l = Progs("WHERE epg_id=$id AND start>=$t AND start<$max ORDER BY start LIMIT 1", ("$id", epgId), ("$t", t), ("$max", t + Tm.Day));
            return l.Count > 0 ? l[0] : null;
        }

        /// <summary>Visų kanalų dabar rodomos laidos: epg_id -> laida.</summary>
        public Dictionary<string, Programme> AllNow(long t)
        {
            var m = new Dictionary<string, Programme>();
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT epg_id,start,stop,title FROM programmes WHERE start>$min AND start<=$t AND stop>$t";
                cmd.Parameters.AddWithValue("$min", t - Tm.Day);
                cmd.Parameters.AddWithValue("$t", t);
                using var r = cmd.ExecuteReader();
                while (r.Read()) m[S(r, 0)] = new Programme { Start = r.GetInt64(1), Stop = r.GetInt64(2), Title = S(r, 3) };
            }
            return m;
        }

        public List<(string epgId, Programme p)> Search(string q, long from, long to, int limit)
        {
            var o = new List<(string, Programme)>();
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT epg_id,start,stop,title,descr,category FROM programmes WHERE title LIKE $q AND stop>$from AND start<$to ORDER BY start LIMIT $lim";
                cmd.Parameters.AddWithValue("$q", "%" + q + "%");
                cmd.Parameters.AddWithValue("$from", from);
                cmd.Parameters.AddWithValue("$to", to);
                cmd.Parameters.AddWithValue("$lim", limit);
                using var r = cmd.ExecuteReader();
                while (r.Read())
                    o.Add((S(r, 0), new Programme { Start = r.GetInt64(1), Stop = r.GetInt64(2), Title = S(r, 3), Desc = S(r, 4), Category = S(r, 5) }));
            }
            return o;
        }

        public int ProgrammeCount()
        {
            lock (rdLock)
            {
                using var cmd = rd.CreateCommand();
                cmd.CommandText = "SELECT COUNT(*) FROM programmes";
                return Convert.ToInt32(cmd.ExecuteScalar());
            }
        }
    }
}
