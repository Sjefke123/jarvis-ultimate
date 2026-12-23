package nl.jarvis.app.logic

class Disk(val mount: String, val total: Long, val used: Long, val percent: Double, val inodes: Int)
class Docker(val total: Int, val running: Int, val unhealthy: List<String>, val stopped: List<String>)
class ServerStatus(val os: String, val host: String, val kernel: String, val uptimeSec: Long, val cpus: Int, val cpu: Double, val load: List<Double>, val ramTotal: Long, val ramUsed: Long, val swapTotal: Long, val swapUsed: Long, val disks: List<Disk>, val rx: Long, val tx: Long, val temp: Double?, val failed: List<String>, val docker: Docker?, val reboot: Boolean, val top: List<String>) {
    val ram get() = if (ramTotal > 0) pct(ramUsed, ramTotal) else 0.0
    val disk get() = disks.maxOfOrNull { it.percent } ?: 0.0
}
private fun pct(a: Long, b: Long) = Math.round(1000.0 * a / maxOf(1, b)) / 10.0

/** Reads a Linux server with one plain sh script; nothing is installed on the server. Same script as core/src/server/servers.ts. */
object StatusProbe {
    private const val D = "$"
    const val SCRIPT = """export LC_ALL=C
echo @os; (. /etc/os-release 2>/dev/null; echo "${D}PRETTY_NAME"); hostname; uname -r; cat /proc/uptime; nproc
echo @cpu1; head -1 /proc/stat; echo @net1; cat /proc/net/dev; sleep 0.6; echo @cpu2; head -1 /proc/stat; echo @net2; cat /proc/net/dev
echo @mem; grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo
echo @load; cat /proc/loadavg
echo @disk; df -kPT -x tmpfs -x devtmpfs -x overlay -x squashfs -x efivarfs 2>/dev/null | tail -n +2
echo @inode; df -iP -x tmpfs -x devtmpfs -x overlay -x squashfs 2>/dev/null | tail -n +2
echo @temp; cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null | sort -rn | head -1
echo @failed; systemctl list-units --failed --no-legend --plain 2>/dev/null | awk '{print ${D}1}'
echo @reboot; [ -f /var/run/reboot-required ] && echo ja
echo @top; ps -eo pid=,pcpu=,pmem=,comm= --sort=-pcpu 2>/dev/null | head -8
echo @docker; command -v docker >/dev/null 2>&1 && (docker ps -a --format '{{.Names}}|{{.State}}|{{.Status}}' 2>/dev/null || sudo -n docker ps -a --format '{{.Names}}|{{.State}}|{{.Status}}' 2>/dev/null) && echo @dockerok
true
"""
    private val WS = Regex("\\s+")
    fun parse(out: String): ServerStatus? {
        val sec = HashMap<String, MutableList<String>>(); var cur: MutableList<String>? = null
        for (l in out.split('\n')) if (Regex("^@\\w+$").matches(l)) cur = ArrayList<String>().also { sec[l.drop(1)] = it } else if (l.isNotBlank()) cur?.add(l)
        val os = sec["os"] ?: return null; val memL = sec["mem"]?.takeIf { it.isNotEmpty() } ?: return null
        fun cpu(k: String): Pair<Long, Long> { val n = sec[k]?.firstOrNull().orEmpty().split(WS).drop(1).take(8).map { it.toLongOrNull() ?: 0 }; return (n.getOrElse(3) { 0 } + n.getOrElse(4) { 0 }) to n.sum() }
        fun net(k: String): Pair<Long, Long> { var r = 0L; var t = 0L; for (l in sec[k].orEmpty().drop(2)) { val c = l.trim().split(Regex("[:\\s]+")); if (Regex("^(lo|docker|br-|veth|virbr)").containsMatchIn(c[0])) continue; r += c.getOrNull(1)?.toLongOrNull() ?: 0; t += c.getOrNull(9)?.toLongOrNull() ?: 0 }; return r to t }
        val a = cpu("cpu1"); val b = cpu("cpu2"); val n1 = net("net1"); val n2 = net("net2")
        val mem = memL.mapNotNull { Regex("^(\\w+):\\s+(\\d+)").find(it)?.let { m -> m.groupValues[1] to m.groupValues[2].toLong() * 1024 } }.toMap(); val total = mem["MemTotal"] ?: 0; val swap = mem["SwapTotal"] ?: 0
        val ino = sec["inode"].orEmpty().associate { val c = it.trim().split(WS); c.drop(5).joinToString(" ") to (c.getOrNull(4)?.removeSuffix("%")?.toIntOrNull() ?: 0) }
        val seen = HashSet<String>(); val disks = sec["disk"].orEmpty().map { it.trim().split(WS) }.filter { it.size >= 7 && !Regex("^/(boot/efi|snap)").containsMatchIn(it[6]) && (it[2].toLongOrNull() ?: 0) > 100_000 && seen.add(it[0]) }.map { val m = it.drop(6).joinToString(" "); val u = (it[3].toLongOrNull() ?: 0) * 1024; val f = (it[4].toLongOrNull() ?: 0) * 1024; Disk(m, it[2].toLong() * 1024, u, pct(u, u + f), ino[m] ?: 0) }
        val dock = if ("dockerok" in sec) sec["docker"].orEmpty().map { it.split('|') }.filter { it.size >= 3 } else null; val dt = b.second - a.second
        return ServerStatus(os.getOrElse(0) { "Linux" }, os.getOrElse(1) { "" }, os.getOrElse(2) { "" }, os.getOrNull(3)?.substringBefore(' ')?.toDoubleOrNull()?.toLong() ?: 0, os.getOrNull(4)?.trim()?.toIntOrNull() ?: 1,
            if (dt <= 0) 0.0 else pct(dt - (b.first - a.first), dt).coerceIn(0.0, 100.0), sec["load"]?.firstOrNull().orEmpty().split(' ').take(3).mapNotNull { it.toDoubleOrNull() }, total, total - (mem["MemAvailable"] ?: total), swap, swap - (mem["SwapFree"] ?: swap), disks,
            ((n2.first - n1.first).coerceAtLeast(0) / 0.6).toLong(), ((n2.second - n1.second).coerceAtLeast(0) / 0.6).toLong(), sec["temp"]?.firstOrNull()?.trim()?.toDoubleOrNull()?.let { Math.round(it / 100) / 10.0 }, sec["failed"].orEmpty().map { it.trim() },
            dock?.let { d -> Docker(d.size, d.count { it[1] == "running" }, d.filter { Regex("unhealthy|restarting", RegexOption.IGNORE_CASE).containsMatchIn(it[1] + " " + it[2]) }.map { it[0] }, d.filter { it[1] == "exited" || it[1] == "dead" }.map { it[0] }) },
            sec["reboot"].orEmpty().isNotEmpty(), sec["top"].orEmpty().map { it.trim().split(WS) }.filter { it.size >= 4 }.map { "${it.drop(3).joinToString(" ")} ${it[1]}%" })
    }
    fun span(s: Long, nl: Boolean): String { val d = s / 86400; val h = s % 86400 / 3600; val m = s % 3600 / 60; return when { d > 0 -> "$d ${if (nl) (if (d == 1L) "dag" else "dagen") else if (d == 1L) "day" else "days"}" + if (h > 0) " $h ${if (nl) "uur" else "h"}" else ""; h > 0 -> "$h ${if (nl) "uur" else "h"} $m min"; else -> "$m min" } }
    /** What needs attention; empty when all is well. */
    fun problems(s: ServerStatus, nl: Boolean): List<String> = buildList {
        for (d in s.disks) { if (d.percent >= 90) add(if (nl) "schijf ${d.mount} is ${d.percent.toInt()}% vol" else "disk ${d.mount} is ${d.percent.toInt()}% full"); if (d.inodes >= 90) add(if (nl) "bijna geen bestandsruimte (inodes) op ${d.mount}" else "almost out of inodes on ${d.mount}") }
        if (s.ram >= 95) add(if (nl) "geheugen is ${s.ram.toInt()}% vol" else "memory is ${s.ram.toInt()}% full"); if (s.cpu >= 95 && (s.load.firstOrNull() ?: 0.0) > s.cpus) add(if (nl) "processor is overbelast" else "processor is overloaded"); if ((s.temp ?: 0.0) >= 85) add(if (nl) "temperatuur is ${s.temp} °C" else "temperature is ${s.temp} °C")
        if (s.failed.isNotEmpty()) add((if (nl) "mislukte diensten: " else "failed services: ") + s.failed.joinToString(", ")); s.docker?.unhealthy?.takeIf { it.isNotEmpty() }?.let { add((if (nl) "containers met problemen: " else "unhealthy containers: ") + it.joinToString(", ")) }
    }
    fun describe(name: String, s: ServerStatus, nl: Boolean): String { val p = problems(s, nl); return buildString {
        append(if (nl) "$name draait ${span(s.uptimeSec, true)} (${s.os}). Processor ${s.cpu.toInt()}%, geheugen ${s.ram.toInt()}%, schijf ${s.disk.toInt()}%." else "$name has been up ${span(s.uptimeSec, false)} (${s.os}). Processor ${s.cpu.toInt()}%, memory ${s.ram.toInt()}%, disk ${s.disk.toInt()}%.")
        s.docker?.let { append(if (nl) " Docker: ${it.running} van ${it.total} containers actief." else " Docker: ${it.running} of ${it.total} containers running.") }
        append(if (p.isEmpty()) (if (nl) " Geen problemen gevonden." else " No problems found.") else (if (nl) " Let op: " else " Attention: ") + p.joinToString("; ") + "."); if (s.reboot) append(if (nl) " Een herstart is nodig na updates." else " A restart is needed after updates.") } }
}
