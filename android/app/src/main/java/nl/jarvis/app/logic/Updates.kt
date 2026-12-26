package nl.jarvis.app.logic

/** Where a new version of JARVIS comes from, and which file belongs to this phone. */
object Updates {
    /** Kept in the repository, so the download page can change without a new app. */
    const val FEED = "https://raw.githubusercontent.com/Sjefke123/jarvis-ultimate/main/update.json"
    const val RELEASE = "https://api.github.com/repos/Sjefke123/jarvis-ultimate/releases/latest"
    /** Used when the feed can't be read. */
    const val PAGE = "https://github.com/Sjefke123/jarvis-ultimate/releases"

    class File(val name: String, val url: String, val size: Long, val sha: String)

    private fun parts(v: String): List<Int>? = Regex("^v?(\\d{1,5})\\.(\\d{1,5})\\.(\\d{1,5})$").find(v.trim())?.groupValues?.drop(1)?.map { it.toInt() }
    fun clean(v: String): String = parts(v)?.joinToString(".") ?: ""
    fun newer(a: String, than: String): Boolean { val x = parts(a) ?: return false; val y = parts(than) ?: return true; for (i in 0..2) if (x[i] != y[i]) return x[i] > y[i]; return false }
    /** Only a normal https page is ever opened. */
    fun page(u: String): String = if (Regex("^https://[a-z0-9.-]+\\.[a-z]{2,}(/\\S*)?$", RegexOption.IGNORE_CASE).matches(u)) u else PAGE
    /** The app file of a release; the light one goes first because every phone installs it. */
    fun pick(l: List<File>): File? = l.filter { it.name.startsWith("JARVIS-", true) && it.name.endsWith(".apk", true) && !it.name.contains("test", true) && it.url.startsWith("https://") }.minByOrNull { if (it.name.contains("installeren", true)) 0 else 1 }
}
