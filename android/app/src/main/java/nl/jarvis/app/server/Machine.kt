package nl.jarvis.app.server

import com.jcraft.jsch.ChannelSftp
import nl.jarvis.app.logic.*
import java.io.ByteArrayOutputStream

class Service(val name: String, val state: String, val text: String, val up: Boolean)

/**
 * What JARVIS can do on a computer or server. Asking permission is up to the caller ([Access]); this class only refuses what is never allowed.
 * The server commands and limits are those of the computer (core/src/server/servers.ts).
 */
class Machine(val name: String, private val t: Target, val os: Os = Os.LINUX) {
    private fun sh(s: String) = "'" + s.replace("'", "'\\''") + "'"
    fun exec(cmd: String, ms: Long = 60_000) = Ssh.exec(t, cmd, ms)
    /**
     * With sudo: without a password when that is allowed, otherwise with the stored one through standard input, never on the command line.
     * The command itself gets an empty input, so it can never read the password. On Windows an administrator who signs in with SSH already has all rights.
     */
    fun root(cmd: String, ms: Long = 60_000): Output {
        if (t.user == "root" || os == Os.WINDOWS) return exec(cmd, ms); val run = "sh -c ${sh("exec </dev/null\n$cmd")}"; if (exec("sudo -n true", 10_000).code == 0) return exec("sudo -n $run", ms)
        val pw = t.login.sudo ?: t.login.password ?: throw SshError("Hiervoor zijn beheerdersrechten nodig op $name. Vul bij deze computer het sudo-wachtwoord in; het wordt versleuteld bewaard.", "sudo")
        val x = Ssh.exec(t, "sudo -k -S -p '' $run", ms, pw + "\n"); if (x.code == 1 && Regex("incorrect password|Sorry, try again|not in the sudoers|not allowed to", RegexOption.IGNORE_CASE).containsMatchIn(x.err)) throw SshError("Het sudo-wachtwoord voor $name klopt niet of ${t.user} mag geen beheerder zijn.", "sudo")
        return if (pw.length >= 4 && (pw in x.out || pw in x.err)) Output(x.code, x.out.replace(pw, "•••"), x.err.replace(pw, "•••"), x.timedOut) else x
    }
    /** A fixed script of JARVIS itself, given to a plain sh whatever shell the user has. */
    fun script(s: String, ms: Long = 60_000, input: String? = null) = Ssh.exec(t, "sh -c ${sh(s)}", ms, input)
    fun dockerRows(): String = docker("ps -a --format '{{.Names}}|{{.Image}}|{{.State}}|{{.Ports}}|{{.Label \"com.docker.compose.project\"}}|{{.Label \"com.docker.compose.service\"}}'").trim()
    /** Containers with their state, and every port that something listens on. */
    fun alive(): Pair<Map<String, String>, Set<Int>> { val c = try { docker("ps -a --format '{{.Names}}|{{.State}}'").split('\n').map { it.trim().split('|') }.filter { it.size == 2 }.associate { it[0] to it[1] } } catch (_: SshError) { emptyMap() }
        return c to AppScan.listening(script(AppScan.PORTS, 20_000).out.split('\n')).map { it.port }.toSet() }
    /** Starts, stops or restarts one container or service and looks afterwards whether that really happened. */
    fun control(c: String, u: String, act: String): String {
        if (act !in setOf("start", "stop", "restart")) throw SshError("Onbekende opdracht: $act.", "name"); val on = act != "stop"
        if (c.isNotEmpty()) { container(c); docker("$act $c", 120_000); Thread.sleep(800); val up = containers().firstOrNull { it.name == c }?.up ?: false; if (up != on) throw SshError("Container $c ${if (on) "draait niet" else "draait nog"} na deze opdracht. Bekijk het logboek."); return "Container $c op $name ${if (on) "draait" else "is gestopt"}." }
        unit(u); if (os != Os.LINUX) { if (act == "restart") return restart(u); throw SshError("Starten en stoppen van diensten kan hier alleen op Linux.") }; if (act == "restart") return restart(u)
        val x = root("systemctl $act ${sh(u)}", 90_000); if (x.code != 0) throw SshError("$u ${if (on) "starten" else "stoppen"} lukt niet: ${why(x)}"); Thread.sleep(800); val st = text("systemctl is-active ${sh(u)}").trim(); if ((st == "active") != on) throw SshError("$u is nu $st. Bekijk het logboek."); return "$u op $name is nu $st."
    }
    /** Really asks the other side who JARVIS is there. */
    fun testRoot(): String { if (os == Os.WINDOWS) { val a = exec(HostCommands.windowsAdmin, 30_000).out.trim(); if (!a.equals("True", true)) throw SshError("${t.user} is geen beheerder op $name. Meld je aan met een beheerdersaccount.", "root"); return "Beheerder op $name bevestigd (${t.user})." }
        val x = root("id -u", 20_000); if (x.out.trim() != "0") throw SshError("Geen root op $name: ${why(x)}", "root"); return "Root op $name bevestigd (id -u geeft 0)." }
    private fun text(cmd: String, root: Boolean = false): String { val x = if (root) root(cmd) else exec(cmd); if (x.timedOut) throw SshError("$name deed te lang over deze opdracht.", "timeout"); return x.out }

    fun status(): ServerStatus = when (os) { Os.LINUX -> StatusProbe.parse(text(StatusProbe.SCRIPT)); Os.MAC -> HostCommands.parse(text(HostCommands.macStatus)); Os.WINDOWS -> HostCommands.parse(text(HostCommands.windowsStatus)) } ?: throw SshError("$name gaf geen bruikbare statusgegevens.", "status")
    fun services(): List<Service> = when (os) {
        Os.LINUX -> text("systemctl list-units --type=service --all --no-legend --plain --no-pager 2>/dev/null").split('\n').map { it.trim().removePrefix("●").trim().split(WS) }.filter { it.size >= 4 && it[1] != "not-found" }.map { Service(it[0], "${it[2]} (${it[3]})", it.drop(4).joinToString(" "), it[2] == "active") }
        Os.MAC -> text("launchctl list").split('\n').drop(1).map { it.trim().split(WS) }.filter { it.size >= 3 }.map { Service(it[2], if (it[0] == "-") "niet actief" else "actief (${it[0]})", "", it[0] != "-") }
        Os.WINDOWS -> text(HostCommands.windowsServices).split('\n').map { it.trim().split('|') }.filter { it.size >= 3 }.map { Service(it[0], it[1], it[2], it[1] == "Running") } }
    fun containers(): List<Service> = docker(if (os == Os.WINDOWS) "ps -a --format \"{{.Names}}|{{.State}}|{{.Status}}|{{.Image}}\"" else "ps -a --format '{{.Names}}|{{.State}}|{{.Status}}|{{.Image}}'").split('\n').map { it.trim().split('|') }.filter { it.size >= 4 }.map { Service(it[0], it[2], it[3], it[1] == "running") }
    fun logs(unit: String = "", container: String = "", lines: Int = 100, errors: Boolean = false): String {
        val n = lines.coerceIn(5, 1000); if (container.isNotEmpty()) { container(container); return docker("logs --tail $n $container 2>&1").trim() }; if (unit.isNotEmpty()) unit(unit)
        if (os == Os.WINDOWS) return text(HostCommands.windowsLogs(n, errors)).trim().ifEmpty { "Geen regels gevonden." }; if (os == Os.MAC) return text("log show --last 15m --style compact${if (errors) " --predicate 'messageType == error'" else if (unit.isNotEmpty()) " --predicate ${sh("subsystem CONTAINS \"$unit\"")}" else ""} 2>&1 | tail -n $n").trim().ifEmpty { "Geen regels gevonden." }
        val cmd = "journalctl --no-pager -o short-iso -n $n" + (if (unit.isEmpty()) "" else " -u ${sh(unit)}") + (if (errors) " -p err" else "") + " 2>&1"; val a = text(cmd)
        return (if (Regex("not seeing messages from other users|No journal files were opened|insufficient permissions", RegexOption.IGNORE_CASE).containsMatchIn(a)) try { text(cmd, true) } catch (e: SshError) { a } else a).trim().ifEmpty { "Geen regels gevonden." }
    }
    fun restart(unit: String): String {
        unit(unit); if (os == Os.WINDOWS) { val x = exec(HostCommands.windowsRestart(unit), 90_000); if (x.code != 0 || "Running" !in x.out) throw SshError("$unit opnieuw starten lukt niet: ${why(x)}"); return "$unit op $name is opnieuw gestart." }
        if (os == Os.MAC) { val x = root("launchctl kickstart -k system/$unit", 90_000); if (x.code != 0) throw SshError("$unit opnieuw starten lukt niet: ${why(x)}"); return "$unit op $name is opnieuw gestart." }
        val x = root("systemctl restart ${sh(unit)}", 90_000); if (x.code != 0) throw SshError("$unit opnieuw starten lukt niet: ${why(x)}"); Thread.sleep(1200)
        val st = text("systemctl is-active ${sh(unit)}").trim(); if (st != "active") throw SshError("$unit is na de herstart niet actief ($st). Bekijk de logs."); return "$unit op $name is opnieuw gestart, status nu $st."
    }
    fun restartContainer(c: String): String { container(c); docker("restart $c", 120_000); if (containers().none { it.name == c && it.up }) throw SshError("Container $c draait niet na de herstart."); return "Container $c op $name is opnieuw gestart." }
    /** The caller must have shown exactly this text and got permission where [HostPolicy] asks for it. */
    fun run(cmd: String, root: Boolean = false, ms: Long = 120_000): String {
        val v = HostPolicy.judge(cmd, os); if (v.need == Need.NEVER) throw SshError("JARVIS voert dit niet uit: deze opdracht ${v.why}.", "blocked")
        val x = if (root) root(cmd, ms) else exec(cmd, ms); val o = listOf(x.out.trim(), x.err.trim()).filter { it.isNotEmpty() }.joinToString("\n")
        if (x.timedOut) throw SshError("De opdracht was na ${ms / 1000} seconden niet klaar en is gestopt.${if (o.isEmpty()) "" else "\n" + o.takeLast(1500)}", "timeout"); return (if (x.code == 0) "" else "Mislukt met code ${x.code}.\n") + o.ifEmpty { if (x.code == 0) "Uitgevoerd, zonder uitvoer." else "" }
    }

    // ---- files -----------------------------------------------------------------------------------------------------------
    private fun path(p: String, write: Boolean): String { val v = HostPolicy.path(p, write); if (v.need == Need.NEVER) throw SshError("Dit pad kan niet: het ${v.why}.", "blocked"); return p.trim().let { if (os == Os.WINDOWS) it.replace('\\', '/').replace(Regex("^([A-Za-z]:)"), "/$1") else it } }
    /** SFTP names are patterns; this makes one mean exactly itself. */
    private fun g(p: String) = p.replace(Regex("[\\\\*?]")) { "\\" + it.value }
    /** Where files start: the home folder of the user. */
    fun home(): String = Ssh.sftp(t) { it.home }
    fun files(dir: String, root: Boolean = false): List<FileItem> { val p = path(dir, false)
        val l = if (root && os != Os.WINDOWS && t.user != "root") { val x = root("LC_ALL=C ls -lAn -- ${sh(p.trimEnd('/') + "/")}"); if (x.code != 0) throw SshError(why(x), "file"); Listing.parse(x.out) }
        else Ssh.sftp(t) { c -> val v = ArrayList<FileItem>(); c.ls(g(p)) { e -> val a = e.attrs; if (e.filename != "." && e.filename != "..") v += FileItem(e.filename, a.isDir || a.isLink && try { c.stat(g(p.trimEnd('/') + "/" + e.filename)).isDir } catch (_: Exception) { false }, a.size, java.text.SimpleDateFormat("d MMM yyyy HH:mm", java.util.Locale.ROOT).format(java.util.Date(a.mTime * 1000L))); if (v.size >= 3000) 1 else 0 }; v }
        return l.sortedWith(compareBy({ !it.dir }, { it.name.lowercase() })) }
    fun read(file: String, root: Boolean = false, max: Int = 200_000): String { val p = path(file, false)
        val s = if (root && os != Os.WINDOWS && t.user != "root") { val x = root("head -c ${max + 1} -- ${sh(p)}"); if (x.code != 0) throw SshError(why(x), "file"); x.out }
        else String(Ssh.sftp(t) { c -> if (c.stat(g(p)).isDir) throw SshError("Dit is een map.", "file"); val o = ByteArrayOutputStream(); c.get(g(p)).use { i -> val b = ByteArray(16384); while (o.size() <= max) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n) } }; o.toByteArray() })
        if ('\u0000' in s) throw SshError("Dit is geen tekstbestand.", "binary"); return if (s.length > max) s.take(max) + "\n… (ingekort)" else s }
    fun exists(file: String, root: Boolean = false): Boolean { val p = path(file, false); return if (root && os != Os.WINDOWS && t.user != "root") root("test -e ${sh(p)}").code == 0 else Ssh.sftp(t) { c -> try { c.stat(g(p)); true } catch (e: com.jcraft.jsch.SftpException) { if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) false else throw e } } }
    /** Writes the whole file. The previous version stays next to it as `.jarvis-oud`. */
    fun write(file: String, text: String, root: Boolean = false): String {
        val p = path(file, true); val had = exists(p, root); val data = text.toByteArray(); val old = "$p.jarvis-oud"
        if (root && os != Os.WINDOWS && t.user != "root") {
            // First as the user into a private file, then moved into place by root; standard input is only for the sudo password.
            val tmp = ".jarvis-" + java.util.UUID.randomUUID(); val full = Ssh.sftp(t) { c -> c.put(ByteArray(0).inputStream(), tmp); c.chmod(384, tmp); c.put(data.inputStream(), tmp); c.home.trimEnd('/') + "/" + tmp }
            try { val x = root((if (had) "cp -p -- ${sh(p)} ${sh(old)} && " else "") + "cat -- ${sh(full)} > ${sh(p)}"); if (x.code != 0) throw SshError("Schrijven lukt niet: ${why(x)}", "file") } finally { try { Ssh.sftp(t) { it.rm(tmp) } } catch (_: SshError) {} }
        } else Ssh.sftp(t) { c -> if (had) { val b = ByteArrayOutputStream(); c.get(g(p), b); val mode = c.stat(g(p)).permissions and 511; c.put(ByteArray(0).inputStream(), g(old)); if (os != Os.WINDOWS) c.chmod(mode, g(old)); c.put(b.toByteArray().inputStream(), g(old)) }; c.put(data.inputStream(), g(p), ChannelSftp.OVERWRITE) }
        return "$p ${if (had) "bijgewerkt; de vorige versie staat in $old" else "gemaakt"} (${data.size} bytes)."
    }
    /** Adds the public key for this user, if it is not there yet. */
    fun install(pub: String) { if ('\n' in pub || !Regex("^(ssh|ecdsa)-\\S+ [A-Za-z0-9+/=]+( [\\w.-]+)?$").matches(pub)) throw SshError("Ongeldige publieke sleutel.")
        val x = if (os == Os.WINDOWS) exec(HostCommands.ps("\$k='$pub'; \$a=([Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator); if (\$a) { \$f=\$env:ProgramData+'\\ssh\\administrators_authorized_keys' } else { New-Item -ItemType Directory -Force (\$env:USERPROFILE+'\\.ssh') | Out-Null; \$f=\$env:USERPROFILE+'\\.ssh\\authorized_keys' }; if (-not ((Test-Path \$f) -and (Select-String -Path \$f -SimpleMatch \$k -Quiet))) { Add-Content -Encoding ascii -Path \$f -Value \$k }; if (\$a) { icacls \$f /inheritance:r /grant '*S-1-5-32-544:F' /grant '*S-1-5-18:F' | Out-Null }"))
        else exec("umask 077; mkdir -p ~/.ssh && touch ~/.ssh/authorized_keys && { grep -qF ${sh(pub.split(' ')[1])} ~/.ssh/authorized_keys || printf '\\n%s\\n' ${sh(pub)} >> ~/.ssh/authorized_keys; }"); if (x.code != 0) throw SshError("De sleutel kon niet op $name worden gezet: ${why(x)}") }

    private fun docker(a: String, ms: Long = 60_000): String { val d = if (os == Os.MAC) "PATH=\$PATH:/usr/local/bin:/opt/homebrew/bin docker $a" else "docker $a"; var x = exec(d, ms); if (x.code != 0 && os == Os.LINUX && Regex("permission denied", RegexOption.IGNORE_CASE).containsMatchIn(x.err + x.out)) x = root(d, ms); if (x.code == 127 || os == Os.WINDOWS && x.code != 0 && "docker" in x.err && Regex("not recognized|niet herkend").containsMatchIn(x.err)) throw SshError("Docker is niet geïnstalleerd op $name.", "nodocker"); if (x.timedOut) throw SshError("Docker deed te lang over deze opdracht.", "timeout"); if (x.code != 0) throw SshError(why(x)); return x.out }
    private fun why(x: Output) = x.err.ifBlank { x.out }.trim().take(500).ifEmpty { if (x.timedOut) "het duurde te lang" else "code ${x.code}" }
    private fun unit(u: String) { if (!UNIT.matches(u) || u.startsWith("-")) throw SshError("Ongeldige servicenaam.", "name") }
    private fun container(c: String) { if (!NAME.matches(c)) throw SshError("Ongeldige containernaam.", "name") }
    companion object { private val WS = Regex("\\s+"); private val UNIT = Regex("^[\\w@.:-]{1,120}$"); private val NAME = Regex("^\\w[\\w.-]{0,120}$"); val HOST = Regex("^[\\w.:][\\w.:-]*$"); val USER = Regex("^[^\\s-][^\\r\\n\\u0000:]{0,100}$")
        /** Which system answers here. */
        fun detect(t: Target): Os { val u = Ssh.exec(t, "uname -s", 15_000).out; return Os.detect(u, if (Regex("Linux|Darwin").containsMatchIn(u)) "" else Ssh.exec(t, "cmd /c ver", 15_000).out) ?: throw SshError("Verbonden, maar dit is geen Linux, macOS of Windows.", "os") }
        fun installCommand(pub: String) = "mkdir -p ~/.ssh && chmod 700 ~/.ssh && echo '$pub' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys" }
}
