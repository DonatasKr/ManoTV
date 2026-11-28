package lt.manotv.torrent

import java.io.File

/** Atlaisvina failo dalį diske (dydis lieka tas pats, duomenys tampa nuliais). */
object Hole {
    private val loaded: Boolean = try {
        System.loadLibrary("manohole")
        true
    } catch (t: Throwable) {
        false
    }

    @JvmStatic
    private external fun punch0(path: String, off: Long, len: Long): Int

    /** 0 – pavyko, kitaip -errno. */
    fun punch(f: File, off: Long, len: Long): Int {
        if (!loaded) return -38
        if (len <= 0) return 0
        return try {
            punch0(f.absolutePath, off, len)
        } catch (t: Throwable) {
            -38
        }
    }
}
