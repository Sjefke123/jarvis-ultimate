package nl.jarvis.app.server

import nl.jarvis.app.logic.*

class Service(val name: String, val state: String, val text: String, val up: Boolean)

/** What JARVIS can do on a server, with the same commands and limits as the computer (core/src/server/servers.ts). */
class Linux(val name: String, private val t: Target) {
    private fun sh(s: String) = "'" + s.replace("'", "'\\''") + "'"
    fun exec(cmd: String, ms: Long = 60_000, input: String? = null) = Ssh.exec(t, cmd, ms, input)
    /** Without a password when sudo allows it, otherwise with the stored one through standard input, never on the command line. */
    fun root(cmd: String, ms: Long = 60_000): Output {
        if (t.user == "root") return exec(cmd, ms); if (exec("sudo -n true", 10_000).code == 0) return exec("sudo -n sh -c ${sh(cmd)}", ms)
        val pw = t.login.sudo ?: t.login.password ?: throw SshError("Hiervoor zijn beheerdersrechten nodig op $name. Vul bij deze server het sudo-wachtwoord in; het wordt versleuteld bewaard.", "sudo")
        val x = exec("sudo -S -p '' sh -c ${sh(cmd)}", ms, pw + "\n"); if (Regex("incorrect password|Sorry, try again|not in the sudoers", RegexOption.IGNORE_CASE).containsMatchIn(x.err)) throw SshError("Het sudo-wachtwoord voor $name klopt niet of ${t.user} mag geen beheerder zijn.", "sudo"); return x
    }
    private fun text(cmd: String, root: Boolean = false): String { val x = if (root) root(cmd) else exec(cmd); if (x.timedOut) throw SshError("De server deed te lang over deze opdracht.", "timeout"); return x.out }

    fun status(): ServerStatus = StatusProbe.parse(text(StatusProbe.SCRIPT)) ?: throw SshError("De server gaf geen bruikbare statusgegevens (alleen Linux wordt ondersteund).", "status")
    fun services(): List<Service> = text("systemctl list-units --type=service --all --no-legend --plain --no-pager 2>/dev/null").split('\n').map { it.trim().removePrefix("●").trim().split(WS) }.filter { it.size >= 4 && it[1] != "not-found" }.map { Service(it[0], "${it[2]} (${it[3]})", it.drop(4).joinToString(" "), it[2] == "active") }
    fun containers(): List<Service> = docker("ps -a --format '{{.Names}}|{{.State}}|{{.Status}}|{{.Image}}'").split('\n').map { it.split('|') }.filter { it.size >= 4 }.map { Service(it[0], it[2], it[3], it[1] == "running") }
    fun logs(unit: String = "", container: String = "", lines: Int = 100, errors: Boolean = false): String {
        val n = lines.coerceIn(5, 1000); if (container.isNotEmpty()) { container(container); return docker("logs --tail $n ${sh(container)} 2>&1").trim() }; if (unit.isNotEmpty()) unit(unit)
        val cmd = "journalctl --no-pager -o short-iso -n $n" + (if (unit.isEmpty()) "" else " -u ${sh(unit)}") + (if (errors) " -p err" else "") + " 2>&1"; val a = text(cmd)
        return (if (Regex("not seeing messages from other users|No journal files were opened|insufficient permissions", RegexOption.IGNORE_CASE).containsMatchIn(a)) try { text(cmd, true) } catch (e: SshError) { a } else a).trim().ifEmpty { "Geen regels gevonden." }
    }
    fun restart(unit: String): String {
        unit(unit); val x = root("systemctl restart ${sh(unit)}", 90_000); if (x.code != 0) throw SshError("$unit opnieuw starten lukt niet: ${why(x)}"); Thread.sleep(1200)
        val st = text("systemctl is-active ${sh(unit)}").trim(); if (st != "active") throw SshError("$unit is na de herstart niet actief ($st). Bekijk de logs."); return "$unit op $name is opnieuw gestart, status nu $st."
    }
    fun restartContainer(c: String): String { container(c); docker("restart ${sh(c)}", 120_000); val st = docker("inspect -f '{{.State.Status}}' ${sh(c)}").trim(); if (st != "running") throw SshError("Container $c draait niet na de herstart ($st)."); return "Container $c op $name is opnieuw gestart ($st)." }
    /** Runs what [ShellGuard] allows. The caller must have shown exactly this text and got permission. */
    fun run(cmd: String, root: Boolean = false, ms: Long = 120_000): String {
        val v = ShellGuard.judge(cmd); if (v.risk == Risk.BLOCKED) throw SshError("JARVIS voert dit niet uit: ${v.why}.", "blocked"); if (cmd.isBlank()) throw SshError("Er is geen opdracht ingevuld.", "empty")
        val x = if (root) root(cmd, ms) else exec(cmd, ms); val o = listOf(x.out.trim(), x.err.trim()).filter { it.isNotEmpty() }.joinToString("\n")
        if (x.timedOut) throw SshError("De opdracht was na ${ms / 1000} seconden niet klaar en is gestopt.${if (o.isEmpty()) "" else "\n" + o.takeLast(1500)}", "timeout"); return (if (x.code == 0) "" else "Mislukt met code ${x.code}.\n") + o.ifEmpty { if (x.code == 0) "Uitgevoerd, zonder uitvoer." else "" }
    }
    /** Adds the public key for this user, if it is not there yet. */
    fun install(pub: String) { if ('\n' in pub || !Regex("^(ssh|ecdsa)-\\S+ [A-Za-z0-9+/=]+( .*)?$").matches(pub)) throw SshError("Ongeldige publieke sleutel."); val x = exec("umask 077; mkdir -p ~/.ssh && touch ~/.ssh/authorized_keys && { grep -qF ${sh(pub.split(' ')[1])} ~/.ssh/authorized_keys || printf '\\n%s\\n' ${sh(pub)} >> ~/.ssh/authorized_keys; }"); if (x.code != 0) throw SshError("De sleutel kon niet op de server worden gezet: ${why(x)}") }

    private fun docker(a: String, ms: Long = 60_000): String { var x = exec("docker $a", ms); if (x.code != 0 && Regex("permission denied", RegexOption.IGNORE_CASE).containsMatchIn(x.err + x.out)) x = root("docker $a", ms); if (x.code == 127) throw SshError("Docker is niet geïnstalleerd op $name.", "nodocker"); if (x.timedOut) throw SshError("Docker deed te lang over deze opdracht.", "timeout"); if (x.code != 0) throw SshError(why(x)); return x.out }
    private fun why(x: Output) = x.err.ifBlank { x.out }.trim().take(500).ifEmpty { if (x.timedOut) "het duurde te lang" else "code ${x.code}" }
    private fun unit(u: String) { if (!UNIT.matches(u) || u.startsWith("-")) throw SshError("Ongeldige servicenaam.", "name") }
    private fun container(c: String) { if (!NAME.matches(c)) throw SshError("Ongeldige containernaam.", "name") }
    companion object { private val WS = Regex("\\s+"); private val UNIT = Regex("^[\\w@.:-]{1,120}$"); private val NAME = Regex("^\\w[\\w.-]{0,120}$"); val HOST = Regex("^[\\w.:][\\w.:-]*$"); val USER = Regex("^[A-Za-z_][\\w.-]*$")
        fun installCommand(pub: String) = "mkdir -p ~/.ssh && chmod 700 ~/.ssh && echo '$pub' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys" }
}
