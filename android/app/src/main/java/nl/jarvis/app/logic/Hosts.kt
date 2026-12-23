package nl.jarvis.app.logic

enum class Os(val title: String) { LINUX("Linux"), MAC("macOS"), WINDOWS("Windows");
    companion object { fun of(s: String) = entries.firstOrNull { it.name.equals(s, true) } ?: LINUX
        /** From the output of `uname -s`, which only Windows does not know, and of `ver`. */
        fun detect(uname: String, ver: String): Os? = when { uname.contains("Linux") -> LINUX; uname.contains("Darwin") -> MAC; Regex("Windows", RegexOption.IGNORE_CASE).containsMatchIn(ver) -> WINDOWS; else -> null } } }

/** [READ] runs at once, [ASK] may be allowed for a conversation, [ALWAYS] is asked every single time and [NEVER] is refused. */
enum class Need { READ, ASK, ALWAYS, NEVER }
class Decision(val need: Need, val why: String) {
    /** The reason in the language of the app. */
    fun reason(nl: Boolean) = if (nl) why else EN[why] ?: if (need == Need.NEVER) "this could damage the computer" else "may change something"
    private companion object { val EN = mapOf("alleen lezen" to "only reads", "leest alleen" to "only reads", "kan iets wijzigen" to "may change something", "is leeg" to "it is empty", "is geen geldig pad" to "this is not a valid path", "kan wachtwoorden of sleutels lezen" to "may read passwords or keys", "raakt toegang, beveiliging of het systeem" to "touches access, security or the system", "schrijft rechtstreeks naar het systeem" to "writes directly to the system", "voert code uit die JARVIS niet kan beoordelen" to "runs code JARVIS can't judge", "wijzigt een bestand" to "changes a file", "wijzigt een systeembestand" to "changes a system file", "schakelt beveiliging of toegang uit" to "turns off security or access", "schakelt beveiliging uit" to "turns off security", "formatteert of wijzigt een schijf" to "formats or changes a disk", "gebruikt beheerdersrechten" to "uses administrator rights", "gooit wijzigingen weg" to "throws away changes", "opent een externe shell" to "opens a remote shell", "schrijft rechtstreeks naar een schijf" to "writes directly to a disk", "start het systeem opnieuw op of sluit het af" to "restarts or shuts down the system", "verwijdert bestanden" to "deletes files", "verwijdert herstelpunten" to "deletes restore points", "verwijdert software of containers" to "removes software or containers", "voert code van internet uit" to "runs code from the internet", "wijzigt gebruikers" to "changes users", "wijzigt het register" to "changes the registry", "wijzigt rechten" to "changes permissions", "wist het hele systeem of een systeemmap" to "erases the whole system or a system folder", "wist sporen in logboeken" to "erases traces in logs") }
}

/**
 * Decides whether a command on another computer needs permission. Stricter than [ShellGuard] about what counts as reading, because that
 * runs without a question. Only a button in the app gives permission; text from a web page, file or tool never can.
 */
object HostPolicy {
    private fun i(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val NEVER = listOf(i("""\bcsrutil\s+disable|\bspctl\s+--(master|global)-disable|\bfdesetup\s+disable|\bmanage-bde\b.*-off|Disable-BitLocker|\bauditctl\s+-e\s*0|\bsystemsetup\s+.*-setremotelogin\s+off""") to "schakelt beveiliging of toegang uit")
    private val HIDDEN = listOf(i("""\b(ba|z|da|k|c|fi)?sh\s+(-\w+\s+)*-\w*c\b|\b(cmd|cmd\.exe)\s+/[ck]\b|\beval\b|\bbase64\s+(-d|-D|--decode)\b|\b(powershell|pwsh)\b.*\s-(enc|encodedcommand|e|ec)\s|\bxargs\b|\bosascript\b"""), i("""\|\s*(sudo\s+)?(\S*/)?((ba|z|da|k)?sh|python[\d.]*|perl|ruby|node|php|powershell|pwsh)\b"""), i("""\b(python[\d.]*|perl|ruby|node|php)\s+(-\w+\s+)*-\w*[cer]\b"""), i("""\bfind\b.*\s-(delete|exec|execdir|ok|okdir)\b"""))
    private val GUARDED = i("""/etc/(sudoers|ssh|passwd|shadow|group|pam|crontab|cron)|authorized_keys|sshd_config|\bdscl\b|\bdiskutil\b|\bsecurity\s+(delete|import|add|set)|\bnet(\.exe)?\s+(user|localgroup)\b|Set-ExecutionPolicy|\b(ufw|firewall-cmd|iptables|nft|pfctl|netsh)\b.*\b(allow|delete|reset|add|-A|-D|-I|-X|-P|set|off|-d)\b|\bcrontab\b(?!\s+-l)|\bat\s+now|\bkill(all)?\s+-(9|KILL)\s+1\b""")
    private val SECRET = i("""(^|[\s"'/\\=])(\.ssh|\.gnupg|\.aws|\.kube|\.docker/config\.json|\.netrc|\.pgpass|\.git-credentials|\.env(\.\w+)?|\.bash_history|\.zsh_history|\.password-store)(\b|/|\\|$)|id_(rsa|ed25519|ecdsa|dsa)\b|/etc/(shadow|gshadow|sudoers|ssl/private|krb5\.keytab)|/proc/(\d+|self|\*)/(environ|mem)|\bprintenv\b|\benv\b\s*($|\|)|\.(pem|key|p12|pfx|kdbx|keychain(-db)?)\b|\bKeychains?\b|\bsecurity\s+(find|dump|export)|Login Data|logins\.json|key4\.db|Credentials\\|\\config\\(SAM|SYSTEM|SECURITY)|wallet\.dat|/etc/ssh/ssh_host|\bcmdkey\b|\bwp-config\.php|\b(grep|egrep|rg|select-string)\b.*(passw|wachtwoord|secret|token|api.?key)""")
    /** Reading commands that can still write, run something else or change a setting. */
    private val NOT_READ = listOf(i("""\b(tree|docker|git|sort)\b.*\s(-o|--output)|\s-fls\b|\s-fprint|\s--compress-program|\s--pre\b|\s--ext-diff"""), i("""\b(less|more)\b.*\s["']?\+"""), i("""\bsort\b.*\s-\w*o"""), i("""\buniq\s+(-\S+\s+)*[^-\s]"""), i("""\bdmesg\b.*\s(-\w*[cde]\w*|--(clear|console|read-clear)\S*)(\s|$)"""), i("""\bfile\b.*\s(-\w*c\w*|--compile)(\s|$)"""), i("""\bss\b.*\s(-\w*k\w*|--kill)(\s|$)"""), i("""\bifconfig\s+\S+\s+\S"""), i("""\bsensors\s+-s"""), i("""\bjournalctl\b.*--(setup-keys|sync|relinquish|update-catalog|smart-relinquish)"""), i("""\bnvidia-smi\s+(?!(-q|-L|--query\S*|--format\S*)(\s|$|=))\S"""), i("""\bawk\b.*(system|getline|[>|])"""), i("""\bgit\s+(branch|tag|remote)\s+(?!(-a|-v|-vv|-l|-r|-av)(\s*$))\S"""), i("""\bloginctl\s+(?!(list|show|status))\S"""), i("""\btimedatectl\s+(?!(status|show|list|timesync))\S"""), i("""\bhostnamectl\s+(?!status)\S"""), i("""\bhostname\s+(?!-(i|f|s|d|a|I|A)(\s*$))\S"""), i("""\bdate\s+(?!(\+|["']\+|-u|-R|-I|-d|--(utc|date|iso-8601|rfc)))\S"""), i("""\bnetstat\b.*\s-\w*c\b"""), i("""\bnpm\s+audit\s+fix"""), i("""\bdir\b.*[({\[]"""))
    /** Wildcards, variables and whole folders could show a file with secrets that is not named in the command. */
    private val WIDE = i("""\b(cat|head|tail|less|more|grep|egrep|cut|sort|nl|jq|sed|awk|tr|uniq|column|type|get-content|select-string)\b[^|;&]*[*?\[${'$'}{]|\b(grep|egrep)\b.*\s(-\w*r\w*|--recursive|--dereference-recursive)(\s|$)|\brg\b""")
    private val SED = Regex("""^sed\s+-n\s+["']?[\d,$]+p["']?(\s+[^\s;]+)*$"""); private val IP = Regex("""^ip(\s+-\S+)*\s+(a|addr|address|r|route|l|link|n|neigh|rule)(\s+(show|list|ls|get)(\s.*)?)?$""")
    private const val MAC_READ = """^(sw_vers|vm_stat|system_profiler(\s+-listDataTypes|\s+SP\w+)*|sysctl\s+-n?\s*[\w.]+|sysctl\s+[\w.]+|pmset\s+-g(\s+\w+)?|launchctl\s+(list|print)(\s+\S+)?|networksetup\s+-(list|get)\S+(\s.*)?|brew\s+(list|info|outdated|search)(\s.*)?|log\s+show\s.*|mdfind\s.*|defaults\s+read(\s.*)?)$"""
    private val MAC = Regex(MAC_READ)

    fun judge(cmd: String, os: Os): Decision {
        val c = cmd.trim(); if (c.isEmpty()) return Decision(Need.NEVER, "is leeg")
        // The same command without quotes and backslashes: hiding a word must not make it look harmless.
        val bare = c.replace(Regex("""\\\n"""), " ").replace(Regex("""["'^`\\]"""), ""); val forms = listOf(c, bare)
        for (f in forms) { val v = ShellGuard.judge(f); if (v.risk == Risk.BLOCKED) return Decision(Need.NEVER, v.why); for ((re, why) in NEVER) if (re.containsMatchIn(f)) return Decision(Need.NEVER, why) }
        for (f in forms) { val v = ShellGuard.judge(f); if (v.risk == Risk.DANGER) return Decision(Need.ALWAYS, v.why); if (HIDDEN.any { it.containsMatchIn(f) }) return Decision(Need.ALWAYS, "voert code uit die JARVIS niet kan beoordelen"); if (SECRET.containsMatchIn(f)) return Decision(Need.ALWAYS, "kan wachtwoorden of sleutels lezen") }
        if (reads(c, os)) return Decision(Need.READ, "leest alleen")
        return if (forms.any { GUARDED.containsMatchIn(it) }) Decision(Need.ALWAYS, "raakt toegang, beveiliging of het systeem") else Decision(Need.ASK, "kan iets wijzigen")
    }
    private fun reads(c: String, os: Os): Boolean {
        if (os == Os.WINDOWS && Regex("""[(){}\[\]${'$'}`%^@]""").containsMatchIn(c)) return false
        if (NOT_READ.any { it.containsMatchIn(c) } || WIDE.containsMatchIn(c) || Regex("""[\n\r`]|\$\(""").containsMatchIn(c)) return false
        val parts = c.split(Regex("""\|\||&&|;|\|""")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.any { p -> p.startsWith("sed") && !SED.matches(p) || Regex("^ip\\s").containsMatchIn(p) && !IP.matches(p) }) return false
        if (os == Os.MAC) return parts.isNotEmpty() && !Regex("[<>&]").containsMatchIn(c) && parts.all { MAC.matches(it) || ShellGuard.judge(it).risk == Risk.READ } || ShellGuard.judge(c).risk == Risk.READ
        return ShellGuard.judge(c).risk == Risk.READ
    }
    fun path(p: String, write: Boolean): Decision { val q = p.trim(); return when {
        q.isEmpty() || q.any { it == '\u0000' || it == '\n' || it == '\r' } -> Decision(Need.NEVER, "is geen geldig pad")
        write && Regex("^/(dev|proc|sys)(/|$)").containsMatchIn(norm(q)) -> Decision(Need.NEVER, "schrijft rechtstreeks naar het systeem")
        SECRET.containsMatchIn(q) || SECRET.containsMatchIn(norm(q)) -> Decision(Need.ALWAYS, if (write) "raakt sleutels of wachtwoorden" else "kan wachtwoorden of sleutels lezen")
        write && (GUARDED.containsMatchIn(norm(q)) || Regex("^(/(etc|boot|bin|sbin|lib|lib64|usr|System|Library)(/|$)|/?[A-Za-z]:[/\\\\](Windows|Program Files))", RegexOption.IGNORE_CASE).containsMatchIn(norm(q)) || Regex("(^|/)\\.(bashrc|profile|bash_profile|zshrc|zprofile|config/(autostart|systemd))|LaunchAgents|Startup").containsMatchIn(q)) -> Decision(Need.ALWAYS, "wijzigt een systeembestand")
        write -> Decision(Need.ASK, "wijzigt een bestand"); else -> Decision(Need.READ, "leest alleen") } }
    /** Without double slashes, `.` and `..`. */
    fun norm(p: String): String { val out = ArrayList<String>(); for (x in p.split('/')) when (x) { "", "." -> {}; ".." -> out.removeLastOrNull(); else -> out += x }; return (if (p.startsWith("/")) "/" else "") + out.joinToString("/") }

    private val HIDE = listOf(i("""\b(bearer|basic)\s+[^\s"']+""") to "$1 •••", i("""((?:pass(?:word|wd|phrase)?|wachtwoord|token|secret|api[_-]?key|authorization|bearer)["']?\s*[:=\s]\s*)("[^"]*"|'[^']*'|\S+)""") to "$1•••", i("""(://[^/\s:@]+:)[^@\s]+@""") to "$1•••@", Regex("""(\s-p)(?=\S)(?!\d+\b)\S+""") to "$1•••", Regex("""\b(sk-|ghp_|github_pat_|xox[abp]-|AKIA)[\w-]{8,}""") to "•••")
    /** For the log: what looks like a password or key is left out. */
    fun hide(s: String): String = HIDE.fold(s) { a, (re, r) -> re.replace(a, r) }
}

/** Ready-made commands per system, shown exactly like this before they run. */
object HostCommands {
    private val APP = Regex("^[\\p{L}\\d][\\p{L}\\d ._+@-]{0,80}$"); private val PKG = Regex("^[A-Za-z\\d][\\w.+@/-]{0,100}$")
    /** Encoded, so it works whether the other side starts cmd or PowerShell. Only for the fixed scripts here. */
    fun ps(s: String) = "powershell -NoProfile -NonInteractive -EncodedCommand " + java.util.Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_16LE))
    fun processes(os: Os) = when (os) { Os.LINUX -> "ps -eo pid,user,pcpu,pmem,comm --sort=-pcpu | head -60"; Os.MAC -> "ps -Aro pid,user,pcpu,pmem,comm | head -60"; Os.WINDOWS -> "tasklist /fo csv /nh" }
    fun stop(os: Os, pid: Int) = if (os == Os.WINDOWS) "taskkill /pid $pid" else "kill $pid"
    /** Opens a program on the screen of whoever is signed in there. */
    fun open(os: Os, app: String): String { require(APP.matches(app)) { "Ongeldige programmanaam." }; return when (os) { Os.LINUX -> "systemd-run --user --collect -- '${app.trim()}'"; Os.MAC -> "open -a '${app.trim()}'"; Os.WINDOWS -> "schtasks /create /tn JARVIS-open /tr \"${app.trim()}\" /sc once /st 00:00 /it /f && schtasks /run /tn JARVIS-open && schtasks /delete /tn JARVIS-open /f" } }
    fun install(os: Os, name: String): String { require(PKG.matches(name)) { "Ongeldige pakketnaam." }; return when (os) { Os.LINUX -> "if command -v apt-get >/dev/null; then DEBIAN_FRONTEND=noninteractive apt-get install -y $name; elif command -v dnf >/dev/null; then dnf install -y $name; elif command -v pacman >/dev/null; then pacman -S --noconfirm $name; elif command -v zypper >/dev/null; then zypper -n install $name; else echo 'Geen bekend pakketbeheer' >&2; exit 1; fi"; Os.MAC -> "PATH=/opt/homebrew/bin:/usr/local/bin:\$PATH brew install $name"; Os.WINDOWS -> "winget install --exact --id $name --silent --accept-package-agreements --accept-source-agreements" } }
    fun update(os: Os) = when (os) { Os.LINUX -> "if command -v apt-get >/dev/null; then apt-get update -q && DEBIAN_FRONTEND=noninteractive apt-get -y -q -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold upgrade; elif command -v dnf >/dev/null; then dnf upgrade -y; elif command -v pacman >/dev/null; then pacman -Syu --noconfirm; elif command -v zypper >/dev/null; then zypper -n update; else echo 'Geen bekend pakketbeheer' >&2; exit 1; fi"; Os.MAC -> "softwareupdate --install --all"; Os.WINDOWS -> "winget upgrade --all --silent --accept-package-agreements --accept-source-agreements" }
    /** Homebrew and winget work for the user, the rest needs root. */
    fun root(os: Os, what: String) = os == Os.LINUX && what != "open" || os == Os.MAC && what in setOf("update", "power")
    fun power(os: Os, restart: Boolean) = when (os) { Os.LINUX -> if (restart) "systemctl reboot" else "systemctl poweroff"; Os.MAC -> if (restart) "shutdown -r now" else "shutdown -h now"; Os.WINDOWS -> if (restart) "shutdown /r /t 5" else "shutdown /s /t 5" }
    val macStatus = """export LC_ALL=C; echo os=macOS ${'$'}(sw_vers -productVersion); echo host=${'$'}(hostname -s); echo kernel=${'$'}(uname -r); echo cpus=${'$'}(sysctl -n hw.ncpu); echo boot=${'$'}(sysctl -n kern.boottime | sed 's/^{ sec = \([0-9]*\).*/\1/'); echo now=${'$'}(date +%s); echo total=${'$'}(sysctl -n hw.memsize)
vm_stat | awk '/page size of/ {p=${'$'}8} /Pages active|Pages wired|occupied by compressor/ {gsub(/\./,"",${'$'}NF); u+=${'$'}NF} END {printf "used=%.0f\n", u*p}'
top -l 2 -n 0 -s 1 | awk '/CPU usage/ {l=${'$'}7} END {gsub(/%/,"",l); print "cpu=" 100-l}'; echo load=${'$'}(sysctl -n vm.loadavg | tr -d '{}')
df -kP / | tail -1 | awk '{print "disk=/|" ${'$'}2 "|" ${'$'}3 "|" ${'$'}4}'"""
    val windowsStatus = ps("${'$'}ProgressPreference='SilentlyContinue'; ${'$'}o=Get-CimInstance Win32_OperatingSystem; ${'$'}c=(Get-CimInstance Win32_Processor | Measure-Object LoadPercentage -Average).Average; 'os='+${'$'}o.Caption; 'host='+${'$'}env:COMPUTERNAME; 'kernel='+${'$'}o.Version; 'cpus='+${'$'}env:NUMBER_OF_PROCESSORS; 'up='+[int64]((Get-Date)-${'$'}o.LastBootUpTime).TotalSeconds; 'total='+(${'$'}o.TotalVisibleMemorySize*1024); 'used='+((${'$'}o.TotalVisibleMemorySize-${'$'}o.FreePhysicalMemory)*1024); 'cpu='+[int]${'$'}c; Get-CimInstance Win32_LogicalDisk -Filter 'DriveType=3' | ForEach-Object { 'disk='+${'$'}_.DeviceID+'|'+[int64](${'$'}_.Size/1024)+'|'+[int64]((${'$'}_.Size-${'$'}_.FreeSpace)/1024)+'|'+[int64](${'$'}_.FreeSpace/1024) }")
    val windowsAdmin = ps("([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)")
    val windowsServices = ps("Get-Service | ForEach-Object { ${'$'}_.Name+'|'+${'$'}_.Status+'|'+${'$'}_.DisplayName }")
    fun windowsRestart(n: String) = ps("Restart-Service -Name '$n' -ErrorAction Stop; (Get-Service -Name '$n').Status")
    fun windowsLogs(n: Int, errors: Boolean) = ps("Get-WinEvent -FilterHashtable @{LogName='System'${if (errors) ";Level=1,2" else ""}} -MaxEvents $n | ForEach-Object { ${'$'}_.TimeCreated.ToString('s')+' '+${'$'}_.ProviderName+': '+(${'$'}_.Message -replace '\\s+',' ') }")
    /** Reads the key=value lines of the macOS and Windows scripts. */
    fun parse(out: String): ServerStatus? { val l = out.split('\n').map { it.trim() }.filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=').trim() }; val m = l.toMap(); val total = m["total"]?.toDoubleOrNull()?.toLong() ?: return null; fun d(k: String) = m[k]?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
        val disks = l.filter { it.first == "disk" }.map { it.second.split('|') }.filter { it.size == 4 && (it[1].toLongOrNull() ?: 0) > 0 }.map { val u = (it[2].toLongOrNull() ?: 0) * 1024; val f = (it[3].toLongOrNull() ?: 0) * 1024; Disk(it[0], it[1].toLong() * 1024, u, Math.round(1000.0 * u / maxOf(1, u + f)) / 10.0, 0) }
        return ServerStatus(m["os"] ?: "", m["host"] ?: "", m["kernel"] ?: "", if ("up" in m) d("up").toLong() else (d("now") - d("boot")).toLong().coerceAtLeast(0), d("cpus").toInt().coerceAtLeast(1), d("cpu").coerceIn(0.0, 100.0), m["load"].orEmpty().trim().split(' ').mapNotNull { it.toDoubleOrNull() }.take(3), total, d("used").toLong(), 0, 0, disks, 0, 0, null, emptyList(), null, false, emptyList()) }
}

class FileItem(val name: String, val dir: Boolean, val size: Long, val at: String)
object Listing {
    private val L = Regex("^([-dlcbps])\\S*\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+(?:,\\s*\\d+)?)\\s+(\\w{3}\\s+\\d+\\s+[\\d:]+)\\s(.*)$")
    /** Output of `LC_ALL=C ls -lAn`, the same on Linux and macOS. */
    fun parse(out: String): List<FileItem> = out.split('\n').mapNotNull { L.find(it)?.destructured }.map { (t, s, d, n) -> FileItem(if (t == "l") n.substringBefore(" -> ") else n, t == "d", s.toLongOrNull() ?: 0, d) }
}

class Proc(val pid: Int, val name: String, val info: String)
fun HostCommands.processList(os: Os, out: String): List<Proc> = if (os == Os.WINDOWS) out.lines().map { Regex("\"([^\"]*)\"").findAll(it).map { m -> m.groupValues[1] }.toList() }.filter { it.size >= 5 }.mapNotNull { p -> p[1].toIntOrNull()?.let { Proc(it, p[0], "PID $it · ${p[4]}") to (p[4].filter(Char::isDigit).toLongOrNull() ?: 0) } }.sortedByDescending { it.second }.take(60).map { it.first }
    else out.lines().drop(1).map { it.trim().split(Regex("\\s+"), 5) }.filter { it.size == 5 }.mapNotNull { p -> p[0].toIntOrNull()?.let { Proc(it, p[4].substringAfterLast('/'), "PID $it · ${p[1]} · ${p[2]}% CPU · ${p[3]}% RAM") } }
