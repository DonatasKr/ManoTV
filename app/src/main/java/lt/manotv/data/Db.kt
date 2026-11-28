package lt.manotv.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "manotv.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE playlists(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, url TEXT, epg_url TEXT, " +
                "user_agent TEXT, catchup_mode TEXT, catchup_days INTEGER, skip_vod INTEGER, updated INTEGER, " +
                "ch_count INTEGER, last_error TEXT, sort INTEGER DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE channels(id INTEGER PRIMARY KEY AUTOINCREMENT, playlist_id INTEGER, idx INTEGER, ckey TEXT, " +
                "name TEXT, url TEXT, logo TEXT, grp TEXT, tvg_id TEXT, tvg_name TEXT, shift_min INTEGER, " +
                "catchup_mode TEXT, catchup_source TEXT, catchup_days INTEGER, user_agent TEXT, referrer TEXT)"
        )
        db.execSQL("CREATE INDEX ix_ch_pl ON channels(playlist_id, idx)")
        db.execSQL("CREATE TABLE channel_prefs(ckey TEXT PRIMARY KEY, favorite INTEGER DEFAULT 0, locked INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE group_prefs(name TEXT PRIMARY KEY, locked INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0)")
        db.execSQL("CREATE TABLE epg_channels(epg_id TEXT PRIMARY KEY, names TEXT, icon TEXT)")
        db.execSQL("CREATE TABLE programmes(epg_id TEXT, start INTEGER, stop INTEGER, title TEXT, descr TEXT, category TEXT, icon TEXT)")
        db.execSQL("CREATE INDEX ix_prog ON programmes(epg_id, start)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    private fun Cursor.s(i: Int): String = getString(i) ?: ""

    // ---------- Grojaraščiai ----------

    fun playlists(): List<Playlist> {
        val out = ArrayList<Playlist>()
        readableDatabase.rawQuery(
            "SELECT id,name,url,epg_url,user_agent,catchup_mode,catchup_days,skip_vod,updated,ch_count,last_error " +
                "FROM playlists ORDER BY sort, id", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Playlist(
                        id = c.getLong(0), name = c.s(1), url = c.s(2), epgUrl = c.s(3), userAgent = c.s(4),
                        catchupMode = c.s(5).ifEmpty { "auto" }, catchupDays = c.getInt(6), skipVod = c.getInt(7) != 0,
                        updated = c.getLong(8), channelCount = c.getInt(9), lastError = c.s(10),
                    )
                )
            }
        }
        return out
    }

    fun savePlaylist(p: Playlist): Long {
        val cv = ContentValues()
        cv.put("name", p.name)
        cv.put("url", p.url)
        cv.put("epg_url", p.epgUrl)
        cv.put("user_agent", p.userAgent)
        cv.put("catchup_mode", p.catchupMode)
        cv.put("catchup_days", p.catchupDays)
        cv.put("skip_vod", if (p.skipVod) 1 else 0)
        cv.put("updated", p.updated)
        cv.put("ch_count", p.channelCount)
        cv.put("last_error", p.lastError)
        return if (p.id == 0L) {
            writableDatabase.insert("playlists", null, cv)
        } else {
            writableDatabase.update("playlists", cv, "id=?", arrayOf(p.id.toString()))
            p.id
        }
    }

    fun deletePlaylist(id: Long) {
        val w = writableDatabase
        w.delete("channels", "playlist_id=?", arrayOf(id.toString()))
        w.delete("playlists", "id=?", arrayOf(id.toString()))
    }

    // ---------- Kanalai ----------

    fun replaceChannels(playlistId: Long, rows: List<ParsedChannel>) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            w.delete("channels", "playlist_id=?", arrayOf(playlistId.toString()))
            val st = w.compileStatement(
                "INSERT INTO channels(playlist_id,idx,ckey,name,url,logo,grp,tvg_id,tvg_name,shift_min," +
                    "catchup_mode,catchup_source,catchup_days,user_agent,referrer) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"
            )
            rows.forEachIndexed { i, r ->
                st.clearBindings()
                st.bindLong(1, playlistId)
                st.bindLong(2, i.toLong())
                st.bindString(3, "$playlistId|${r.tvgId}|${r.name}")
                st.bindString(4, r.name)
                st.bindString(5, r.url)
                st.bindString(6, r.logo)
                st.bindString(7, r.group)
                st.bindString(8, r.tvgId)
                st.bindString(9, r.tvgName)
                st.bindLong(10, r.shiftMin.toLong())
                st.bindString(11, r.catchupMode)
                st.bindString(12, r.catchupSource)
                st.bindLong(13, r.catchupDays.toLong())
                st.bindString(14, r.userAgent)
                st.bindString(15, r.referrer)
                st.executeInsert()
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    fun loadChannels(): List<Channel> {
        val out = ArrayList<Channel>()
        val sql = "SELECT c.id,c.playlist_id,c.ckey,c.name,c.url,c.logo,c.grp,c.tvg_id,c.tvg_name,c.shift_min," +
            "c.catchup_mode,c.catchup_source,c.catchup_days,c.user_agent,c.referrer," +
            "IFNULL(p.favorite,0),IFNULL(p.locked,0),IFNULL(p.hidden,0) " +
            "FROM channels c JOIN playlists pl ON pl.id=c.playlist_id " +
            "LEFT JOIN channel_prefs p ON p.ckey=c.ckey ORDER BY pl.sort, pl.id, c.idx"
        readableDatabase.rawQuery(sql, null).use { c ->
            var n = 0
            while (c.moveToNext()) {
                n++
                out.add(
                    Channel(
                        id = c.getLong(0), playlistId = c.getLong(1), key = c.s(2), number = n, name = c.s(3),
                        url = c.s(4), logo = c.s(5), group = c.s(6), tvgId = c.s(7), tvgName = c.s(8),
                        shiftMin = c.getInt(9), catchupMode = c.s(10), catchupSource = c.s(11),
                        catchupDays = c.getInt(12), userAgent = c.s(13), referrer = c.s(14),
                        favorite = c.getInt(15) != 0, locked = c.getInt(16) != 0, hidden = c.getInt(17) != 0,
                    )
                )
            }
        }
        return out
    }

    fun groupPrefs(): Map<String, Pair<Boolean, Boolean>> {
        val m = HashMap<String, Pair<Boolean, Boolean>>()
        readableDatabase.rawQuery("SELECT name,locked,hidden FROM group_prefs", null).use { c ->
            while (c.moveToNext()) m[c.s(0)] = Pair(c.getInt(1) != 0, c.getInt(2) != 0)
        }
        return m
    }

    fun setChannelPref(key: String, favorite: Boolean, locked: Boolean, hidden: Boolean) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO channel_prefs(ckey,favorite,locked,hidden) VALUES(?,?,?,?)",
            arrayOf<Any>(key, if (favorite) 1 else 0, if (locked) 1 else 0, if (hidden) 1 else 0)
        )
    }

    fun setGroupPref(name: String, locked: Boolean, hidden: Boolean) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO group_prefs(name,locked,hidden) VALUES(?,?,?)",
            arrayOf<Any>(name, if (locked) 1 else 0, if (hidden) 1 else 0)
        )
    }

    // ---------- EPG ----------

    inner class EpgWriter(w: SQLiteDatabase) {
        private val chSt: SQLiteStatement =
            w.compileStatement("INSERT OR REPLACE INTO epg_channels(epg_id,names,icon) VALUES(?,?,?)")
        private val prSt: SQLiteStatement =
            w.compileStatement("INSERT INTO programmes(epg_id,start,stop,title,descr,category,icon) VALUES(?,?,?,?,?,?,?)")

        fun channel(id: String, names: String, icon: String) {
            chSt.clearBindings()
            chSt.bindString(1, id)
            chSt.bindString(2, names)
            chSt.bindString(3, icon)
            chSt.executeInsert()
        }

        fun programme(id: String, start: Long, stop: Long, title: String, desc: String, cat: String, icon: String) {
            prSt.clearBindings()
            prSt.bindString(1, id)
            prSt.bindLong(2, start)
            prSt.bindLong(3, stop)
            prSt.bindString(4, title)
            prSt.bindString(5, desc)
            prSt.bindString(6, cat)
            prSt.bindString(7, icon)
            prSt.executeInsert()
        }
    }

    fun replaceEpg(block: (EpgWriter) -> Unit) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            w.delete("programmes", null, null)
            w.delete("epg_channels", null, null)
            block(EpgWriter(w))
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    class EpgIndex(val ids: Set<String>, val byName: Map<String, String>, val icons: Map<String, String>)

    fun epgIndex(): EpgIndex {
        val ids = HashSet<String>()
        val names = HashMap<String, String>()
        val icons = HashMap<String, String>()
        readableDatabase.rawQuery("SELECT epg_id,names,icon FROM epg_channels", null).use { c ->
            while (c.moveToNext()) {
                val id = c.s(0)
                ids.add(id)
                c.s(1).split('\n').forEach { n -> if (n.isNotEmpty() && !names.containsKey(n)) names[n] = id }
                val ic = c.s(2)
                if (ic.isNotEmpty()) icons[id] = ic
            }
        }
        return EpgIndex(ids, names, icons)
    }

    private fun progs(sql: String, args: Array<String>): List<Programme> {
        val out = ArrayList<Programme>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                out.add(Programme(c.getLong(0), c.getLong(1), c.s(2), c.s(3), c.s(4), c.s(5)))
            }
        }
        return out
    }

    private val cols = "SELECT start,stop,title,descr,category,icon FROM programmes "

    fun programmes(epgId: String, from: Long, to: Long): List<Programme> = progs(
        cols + "WHERE epg_id=? AND start<? AND stop>? AND start>? ORDER BY start",
        arrayOf(epgId, to.toString(), from.toString(), (from - DAY).toString())
    )

    fun nowNext(epgId: String, t: Long): List<Programme> = progs(
        cols + "WHERE epg_id=? AND stop>? AND start>? ORDER BY start LIMIT 2",
        arrayOf(epgId, t.toString(), (t - DAY).toString())
    )

    fun programmeAt(epgId: String, t: Long): Programme? = progs(
        cols + "WHERE epg_id=? AND start<=? AND stop>? AND start>? ORDER BY start DESC LIMIT 1",
        arrayOf(epgId, t.toString(), t.toString(), (t - DAY).toString())
    ).firstOrNull()

    fun nextAfter(epgId: String, t: Long): Programme? = progs(
        cols + "WHERE epg_id=? AND start>=? AND start<? ORDER BY start LIMIT 1",
        arrayOf(epgId, t.toString(), (t + DAY).toString())
    ).firstOrNull()

    fun programmeCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM programmes", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    companion object {
        const val DAY = 86_400_000L
    }
}
