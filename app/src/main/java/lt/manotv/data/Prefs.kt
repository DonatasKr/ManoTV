package lt.manotv.data

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("manotv", Context.MODE_PRIVATE)

    private fun str(k: String, d: String = "") = sp.getString(k, d) ?: d
    private fun putStr(k: String, v: String) = sp.edit().putString(k, v).apply()
    private fun putInt(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    private fun putBool(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    // ---------- PIN ----------
    val hasPin: Boolean get() = str("pin_hash").isNotEmpty()

    fun setPin(pin: String?) {
        if (pin.isNullOrEmpty()) {
            sp.edit().remove("pin_hash").remove("pin_salt").apply()
            return
        }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        sp.edit().putString("pin_salt", salt).putString("pin_hash", hash(salt + pin)).apply()
    }

    fun checkPin(pin: String): Boolean = hasPin && hash(str("pin_salt") + pin) == str("pin_hash")

    private fun hash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Ar nustatymus saugoti PIN kodu */
    var lockSettings: Boolean
        get() = sp.getBoolean("lock_settings", true)
        set(v) = putBool("lock_settings", v)

    /** 0 = kiekvieną kartą, -1 = iki programėlės uždarymo, kitaip minutės */
    var unlockMinutes: Int
        get() = sp.getInt("unlock_min", 0)
        set(v) = putInt("unlock_min", v)

    // ---------- Grotuvas ----------
    var invertZap: Boolean
        get() = sp.getBoolean("invert_zap", false)
        set(v) = putBool("invert_zap", v)

    var autostartLast: Boolean
        get() = sp.getBoolean("autostart", false)
        set(v) = putBool("autostart", v)

    var lastChannelKey: String
        get() = str("last_ch")
        set(v) = putStr("last_ch", v)

    /** 0 = talpinti, 1 = ištempti, 2 = priartinti */
    var resizeMode: Int
        get() = sp.getInt("resize", 0)
        set(v) = putInt("resize", v)

    var defaultUa: String
        get() = str("default_ua")
        set(v) = putStr("default_ua", v)

    // ---------- EPG ----------
    var epgExtra: String
        get() = str("epg_extra")
        set(v) = putStr("epg_extra", v)

    var epgUpdated: Long
        get() = sp.getLong("epg_updated", 0L)
        set(v) = sp.edit().putLong("epg_updated", v).apply()

    var epgOffsetMin: Int
        get() = sp.getInt("epg_offset", 0)
        set(v) = putInt("epg_offset", v)

    // ---------- Torrentai ----------
    /** Upload riba KB/s, 0 = neribota */
    var torrentUploadKb: Int
        get() = sp.getInt("t_upload_kb", 100)
        set(v) = putInt("t_upload_kb", v)

    /** Ar toliau dalinti baigus žiūrėti */
    var torrentSeedAfter: Boolean
        get() = sp.getBoolean("t_seed_after", false)
        set(v) = putBool("t_seed_after", v)

    /** Torrentų skiltis tik su PIN */
    var lockTorrents: Boolean
        get() = sp.getBoolean("t_lock", true)
        set(v) = putBool("t_lock", v)

    fun getLong(k: String): Long = sp.getLong(k, 0L)
    fun putLong(k: String, v: Long) = sp.edit().putLong(k, v).apply()
}
