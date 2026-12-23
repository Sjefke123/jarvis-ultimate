package nl.jarvis.app.logic

enum class Risk { READ, CHANGE, DANGER, BLOCKED }
class Verdict(val risk: Risk, val why: String)

/** Judges a shell command before it runs, with the same rules as the computer (core/src/security/shellguard.ts). Unknown means "changes something". */
object ShellGuard {
    private const val D = "$"
    private fun x(p: String, why: String) = Regex(p, RegexOption.IGNORE_CASE) to why
    /** Never executed, whoever asks for it. */
    private val BLOCKED = listOf(
        x("""\brm\s+(-[a-z]*\s+)*(-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r|--recursive\s+--force)[a-z]*\s+(--no-preserve-root\s+)?["']?(/|/\*|~/?|\${D}HOME/?|/(bin|boot|dev|etc|home|lib|root|sbin|usr|var)/?\*?)["']?(\s|${D}|;|&)""", "wist het hele systeem of een systeemmap"),
        x(""":\(\)\s*\{\s*:\|:&\s*\}\s*;:""", "forkbom"),
        x("""\b(dd|cat|cp|tee)\b[^|;&]*(of=|>\s*|\s)/dev/(sd|nvme|vd|hd|mmcblk)[a-z0-9]*""", "schrijft rechtstreeks naar een schijf"),
        x(""">\s*/dev/(sd|nvme|vd|hd|mmcblk)""", "schrijft rechtstreeks naar een schijf"),
        x("""\b(ufw\s+disable|iptables\s+(-F|--flush)|nft\s+flush\s+ruleset|setenforce\s+0|systemctl\s+(stop|disable|mask)\s+(ufw|firewalld|nftables|apparmor|fail2ban|clamav\S*|crowdsec))""", "schakelt beveiliging uit"),
        x("""Set-MpPreference\b.*Disable|netsh\s+advfirewall\s+set\s+\S+\s+state\s+off|Set-NetFirewallProfile\b.*-Enabled\s+(False|\${D}false)|sc(\.exe)?\s+(stop|delete|config)\s+(WinDefend|mpssvc|wscsvc)""", "schakelt beveiliging uit"),
        x("""\b(vssadmin|wmic\s+shadowcopy)\b.*delete|wbadmin\s+delete|bcdedit\b.*recoveryenabled\s+no""", "verwijdert herstelpunten"),
        x("""\b(nc|ncat|netcat)\b[^|;&]*\s-e\s|/dev/tcp/\d|bash\s+-i\s*>&""", "opent een externe shell"),
        x("""\b(history\s+-c|shred\s+[^|;&]*/var/log|rm\s+[^|;&]*/var/log/(auth|syslog|audit))""", "wist sporen in logboeken"))
    private val DANGER = listOf(
        x("""\brm\s|\bunlink\b|\brmdir\b|\bdel\s|\berase\s|\brd\s+/s|Remove-Item|\bshred\b|\btruncate\b""", "verwijdert bestanden"),
        x("""\bmkfs|\bwipefs|\bfdisk|\bparted|\bdiskpart|\bformat(\.com)?\s+[a-z]:|Format-Volume|Clear-Disk|Initialize-Disk""", "formatteert of wijzigt een schijf"),
        x("""\b(shutdown|reboot|poweroff|halt)\b|systemctl\s+(reboot|poweroff|halt)|Restart-Computer|Stop-Computer""", "start het systeem opnieuw op of sluit het af"),
        x("""\b(curl|wget|iwr|irm|Invoke-WebRequest|Invoke-RestMethod)\b[^|;]*\|\s*(sudo\s+)?(ba|z|da)?sh\b|\b(iex|Invoke-Expression)\b""", "voert code van internet uit"),
        x("""\b(userdel|useradd|usermod|passwd|chpasswd|visudo|net\s+user|New-LocalUser|Remove-LocalUser)\b""", "wijzigt gebruikers"),
        x("""\bchmod\s+(-R\s+)?(777|a\+rwx)|\bchown\s+-R|\bicacls\b.*/grant|\btakeown\b""", "wijzigt rechten"),
        x("""\breg(\.exe)?\s+(add|delete|import)|Set-ItemProperty\s+.*HK(LM|CU)|New-ItemProperty""", "wijzigt het register"),
        x("""\bapt(-get)?\s+(remove|purge|autoremove|dist-upgrade|full-upgrade)|\bdpkg\s+(-r|-P|--purge)|\bdocker\s+(rm|rmi|system\s+prune|volume\s+(rm|prune)|compose\s+down)|\bwinget\s+uninstall""", "verwijdert software of containers"),
        x("""\bcrontab\s+-r|\bgit\s+(push\s+.*(-f|--force)|reset\s+--hard|clean\s+-[a-z]*f)""", "gooit wijzigingen weg"),
        x("""\b(sudo|su|doas|runas|pkexec)\b""", "gebruikt beheerdersrechten"))
    private val READ_ONLY = setOf("ls", "dir", "cat", "type", "head", "tail", "less", "more", "df", "du", "free", "uptime", "whoami", "id", "hostname", "uname", "date", "pwd", "echo", "ps", "top", "pgrep", "which", "where", "whereis", "stat", "file", "wc", "sort", "uniq", "grep", "egrep", "rg", "cut", "tr", "lsblk", "lscpu", "lsusb", "lspci", "ip", "ss", "netstat", "ping", "dig", "nslookup", "host", "traceroute", "journalctl", "dmesg", "sensors", "nvidia-smi", "vmstat", "iostat", "ver", "systeminfo", "tasklist", "ipconfig", "ifconfig", "get-process", "get-service", "get-childitem", "get-content", "get-date", "get-psdrive", "get-ciminstance", "get-computerinfo", "get-eventlog", "get-winevent", "get-nettcpconnection", "select-object", "where-object", "sort-object", "format-table", "format-list", "measure-object", "convertto-json", "select-string", "out-string", "true", "test", "printenv", "last", "w", "who", "findmnt", "nproc", "basename", "dirname", "realpath", "readlink", "md5sum", "sha256sum", "jq", "column", "nl", "tree", "locale", "timedatectl", "hostnamectl", "loginctl")
    private val READ_SUB = mapOf(
        "git" to Regex("""^git\s+(status|log|diff|show|branch(\s+-[av]+)?|remote(\s+-v)?|rev-parse|ls-files|describe|blame|shortlog|tag(\s+-l)?)\b"""),
        "docker" to Regex("""^docker\s+(ps|images|logs|stats|inspect|info|version|top|port|diff|system\s+df|compose\s+(ps|ls|logs|config|images|top))\b"""),
        "systemctl" to Regex("""^systemctl\s+(status|list-\S+|is-\S+|show|cat)\b"""),
        "apt" to Regex("""^apt\s+(list|show|search|policy)\b"""),
        "apt-cache" to Regex("""^apt-cache\b"""),
        "dpkg" to Regex("""^dpkg\s+(-l|-L|-s|--list|--status)\b"""),
        "npm" to Regex("""^npm\s+(ls|list|view|outdated|audit(?!\s+fix)|-v|--version)\b"""),
        "node" to Regex("""^node\s+(-v|--version)${D}"""),
        "python" to Regex("""^python3?\s+(-V|--version)${D}"""),
        "python3" to Regex("""^python3\s+(-V|--version)${D}"""),
        "java" to Regex("""^java\s+-version${D}"""),
        "winget" to Regex("""^winget\s+(list|search|show|--version)\b"""),
        "ufw" to Regex("""^ufw\s+status\b"""),
        "crontab" to Regex("""^crontab\s+-l${D}"""),
        "tailscale" to Regex("""^tailscale\s+(status|ip|ping|version|netcheck)\b"""),
        "find" to Regex("""^find\b(?!.*(-delete|-exec|-ok|-fprint))"""),
        "sed" to Regex("""^sed\s+-n\b(?!.*\s-i)"""),
        "awk" to Regex("""^awk\b(?!.*(system\s*\(|>\s*"|\|\s*"))"""))

    fun judge(cmd: String): Verdict {
        val c = cmd.trim()
        for ((re, why) in BLOCKED) if (re.containsMatchIn(c)) return Verdict(Risk.BLOCKED, why)
        for ((re, why) in DANGER) if (re.containsMatchIn(c)) return Verdict(Risk.DANGER, why)
        return if (readOnly(c)) Verdict(Risk.READ, "alleen lezen") else Verdict(Risk.CHANGE, "kan iets wijzigen")
    }
    private fun has(p: String, s: String) = Regex(p).containsMatchIn(s)
    private fun readOnly(c: String): Boolean {
        // Redirections to files, command substitution and background jobs are never treated as read-only.
        if (has("""[`]|\${D}\(|<\(|(^|[^&])&([^&>]|${D})""", c) || has(""">(?!\s*(/dev/null|&\d))""", c.replace(Regex("""\d?>&\d"""), "").replace(Regex("""\d?>\s*/dev/null"""), "")) || '\n' in c) return false
        return c.split(Regex("""\|\||&&|;|\|""")).map { it.trim() }.filter { it.isNotEmpty() }.all { p ->
            val w = p.replace(Regex("""^(LC_ALL|LANG|TZ)=\S+\s+"""), "").split(Regex("""\s+""")); val name = w[0].lowercase().removeSuffix(".exe")
            when {
                name == "ip" && has("""\b(add|del|set|flush|link\s+set)\b""", p) -> false
                name == "journalctl" && has("""--(vacuum|rotate|flush)""", p) -> false
                name == "date" && has("""\s(-s|--set)\b""", p) -> false
                name == "hostname" && w.size > 1 && !w[1].startsWith("-") -> false
                name in setOf("timedatectl", "hostnamectl", "loginctl") && has("""\b(set-|terminate|kill|lock|enable|disable)""", p) -> false
                name == "sort" && has("""\s-o\b""", p) -> false
                else -> name in READ_ONLY || READ_SUB[name]?.containsMatchIn(p) == true
            }
        }
    }
}
