package nl.jarvis.app.server

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A problem with a message that can be shown to the user. */
class SshError(message: String, val code: String = "ssh") : Exception(message)
/** The identity of a server: the kind of key and its SHA-256 fingerprint, as ssh-keygen -l prints it. */
data class HostPrint(val type: String, val print: String) { override fun toString() = "$type $print"; companion object { fun of(s: String?): HostPrint? = s?.split(' ')?.takeIf { it.size == 2 && it[1].startsWith("SHA256:") }?.let { HostPrint(it[0], it[1]) } } }
/** How to sign in. Lives in memory only while connecting; storage is encrypted. */
class Login(val password: String? = null, val privateKey: String? = null, val passphrase: String? = null, val sudo: String? = null)
class Target(val id: String, val host: String, val port: Int, val user: String, val pin: HostPrint?, val login: Login)
class Output(val code: Int, val out: String, val err: String, val timedOut: Boolean)

/** SSH in pure Java, without anything from Android, so it is tested against a real OpenSSH server. */
object Ssh {
    init {
        // Not every Android version offers these itself, so they always come from the included Bouncy Castle.
        for ((k, v) in mapOf("xdh" to "XDH", "ssh-ed25519" to "SignatureEd25519", "ssh-ed448" to "SignatureEd448", "keypairgen.eddsa" to "KeyPairGenEdDSA", "chacha20-poly1305@openssh.com" to "ChaCha20Poly1305", "mlkem768" to "MLKEM768", "mlkem1024" to "MLKEM1024")) JSch.setConfig(k, "com.jcraft.jsch.bc.$v")
    }
    private class Live(val s: Session, var last: Long, var users: Int = 0)
    private val live = HashMap<String, Live>(); private val locks = HashMap<String, Any>(); private const val IDLE = 60_000L; private const val MAX = 400_000
    private val timer by lazy { Executors.newSingleThreadScheduledExecutor { Thread(it, "ssh-idle").apply { isDaemon = true } } }

    private fun print(key: ByteArray): HostPrint { val n = ((key[0].toInt() and 255) shl 24) or ((key[1].toInt() and 255) shl 16) or ((key[2].toInt() and 255) shl 8) or (key[3].toInt() and 255); return HostPrint(String(key, 4, n), "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))) }
    /** Accepts exactly the confirmed key. Without one it only remembers what the server showed and refuses. */
    private class Pinned(val pin: HostPrint?, val type: String? = pin?.type) : HostKeyRepository {
        @Volatile var seen: HostPrint? = null
        override fun check(host: String, key: ByteArray): Int { val p = print(key); seen = p; return if (pin == null) HostKeyRepository.NOT_INCLUDED else if (MessageDigest.isEqual(p.print.toByteArray(), pin.print.toByteArray())) HostKeyRepository.OK else HostKeyRepository.CHANGED }
        override fun add(k: HostKey?, u: UserInfo?) {}; override fun remove(h: String?, t: String?) {}; override fun remove(h: String?, t: String?, k: ByteArray?) {}; override fun getKnownHostsRepositoryID() = "jarvis"; override fun getHostKey(): Array<HostKey> = emptyArray(); override fun getHostKey(h: String?, t: String?): Array<HostKey> = emptyArray()
    }
    private class Password(val pw: String) : UserInfo, UIKeyboardInteractive {
        private var asked = 0
        override fun getPassphrase(): String? = null; override fun getPassword() = pw; override fun promptPassword(m: String?) = true; override fun promptPassphrase(m: String?) = false; override fun promptYesNo(m: String?) = false; override fun showMessage(m: String?) {}
        override fun promptKeyboardInteractive(d: String?, n: String?, i: String?, prompt: Array<out String>, echo: BooleanArray?): Array<String>? = if (asked++ > 0 || prompt.size > 1) null else Array(prompt.size) { pw }
    }
    fun friendly(e: Throwable): SshError { if (e is SshError) return e; val m = (e.message ?: "") + " " + (e.cause?.toString() ?: ""); return when {
        Regex("Auth fail|Auth cancel|USERAUTH", RegexOption.IGNORE_CASE).containsMatchIn(m) -> SshError("De server weigert de aanmelding. Controleer gebruikersnaam en sleutel of wachtwoord.", "auth")
        Regex("UnknownHost").containsMatchIn(m) -> SshError("Deze servernaam bestaat niet of is nu niet te vinden.", "dns")
        Regex("refused", RegexOption.IGNORE_CASE).containsMatchIn(m) -> SshError("De server is bereikbaar, maar SSH antwoordt niet op deze poort.", "refused")
        Regex("timeout|timed out|unreachable|NoRoute|not established", RegexOption.IGNORE_CASE).containsMatchIn(m) -> SshError("De server antwoordt niet. Staat hij aan en is het netwerk (bijvoorbeeld Tailscale) verbonden?", "timeout")
        Regex("invalid privatekey|passphrase", RegexOption.IGNORE_CASE).containsMatchIn(m) -> SshError("De privésleutel is ongeldig of heeft een (ander) wachtwoord nodig.", "key")
        else -> SshError("SSH-fout: ${m.trim().take(300).ifEmpty { e.javaClass.simpleName }}") } }

    private fun session(t: Target, repo: Pinned): Session {
        val j = JSch(); j.hostKeyRepository = repo; val l = t.login
        if (l.privateKey != null) j.addIdentity("jarvis", l.privateKey.toByteArray(), null, l.passphrase?.toByteArray())
        return j.getSession(t.user, t.host, t.port).apply {
            setConfig("StrictHostKeyChecking", "yes"); setConfig("PreferredAuthentications", if (l.privateKey != null) "publickey" else "password,keyboard-interactive"); setConfig("MaxAuthTries", "2")
            // Ask for the kind of key that was confirmed; a server usually has several.
            repo.type?.let { p -> val want = if (p == "ssh-rsa") listOf("rsa-sha2-512", "rsa-sha2-256") else listOf(p); val all = JSch.getConfig("server_host_key").split(','); setConfig("server_host_key", (want + (all - want.toSet())).joinToString(",")) }
            l.password?.let { setPassword(it); userInfo = Password(it) }; setServerAliveInterval(15_000); serverAliveCountMax = 3; setDaemonThread(true) }
    }
    /** Connects only to see the server's key, so its fingerprint can be compared before anything is sent to it. [type] is the kind confirmed before. */
    fun probe(host: String, port: Int, type: String? = null): HostPrint { val r = Pinned(null, type); val s = session(Target("", host, port, "jarvis-probe", null, Login()), r); try { s.connect(12_000) } catch (e: Exception) { r.seen?.let { return it }; throw friendly(e) } finally { s.disconnect() }; throw SshError("De server liet geen sleutel zien.") }

    /** While true nothing connects; see [dropAll]. */
    @Volatile var off = false
    private fun open(t: Target): Live {
        if (off) throw SshError("Alle toegang tot computers en servers staat uit.", "paused")
        val lock = synchronized(live) { locks.getOrPut(t.id) { Any() } }
        synchronized(lock) {
            synchronized(live) { live[t.id]?.let { if (it.s.isConnected) { it.users++; return it }; live.remove(t.id) } }
            if (t.pin == null) throw SshError("De vingerafdruk van deze server is nog niet bevestigd.", "hostkey")
            val r = Pinned(t.pin); val s = try { session(t, r) } catch (e: Exception) { throw friendly(e) }
            try { s.connect(15_000) } catch (e: Exception) { s.disconnect(); val x = r.seen; throw if (x != null && x.print != t.pin.print) SshError("LET OP: de vingerafdruk van deze server is veranderd (nu $x). JARVIS verbindt niet. Heb je de server opnieuw geïnstalleerd, bevestig dan de nieuwe vingerafdruk bij Servers.", "hostkey") else friendly(e) }
            if (off) { s.disconnect(); throw SshError("Alle toegang tot computers en servers staat uit.", "paused") }; return Live(s, System.currentTimeMillis(), 1).also { synchronized(live) { live[t.id] = it } }
        }
    }
    fun exec(t: Target, cmd: String, timeoutMs: Long = 60_000, input: String? = null): Output {
        val l = open(t); var ch: ChannelExec? = null
        try {
            val c = l.s.openChannel("exec") as ChannelExec; ch = c; c.setCommand(cmd.toByteArray()); c.setInputStream((input ?: "").byteInputStream()); val o = Limited(); val e = Limited(); c.setOutputStream(o); c.setErrStream(e); c.connect(15_000)
            val end = System.nanoTime() + timeoutMs * 1_000_000; while (!c.isClosed && System.nanoTime() < end) { if (!l.s.isConnected) throw SshError("De verbinding met de server viel weg.", "lost"); Thread.sleep(20) }
            val late = !c.isClosed; if (late) try { c.sendSignal("TERM") } catch (_: Exception) {}; return Output(if (late) -1 else c.exitStatus, o.toString(), e.toString(), late)
        } catch (e: Exception) { if (e is InterruptedException) Thread.currentThread().interrupt(); drop(t.id); throw friendly(e) }
        finally { ch?.disconnect(); synchronized(live) { l.users--; l.last = System.currentTimeMillis() }; timer.schedule({ sweep() }, IDLE + 1000, TimeUnit.MILLISECONDS) }
    }
    /** File transfer as the signed-in user. */
    fun <T> sftp(t: Target, f: (ChannelSftp) -> T): T {
        val l = open(t); var ch: ChannelSftp? = null
        try { val c = l.s.openChannel("sftp") as ChannelSftp; ch = c; c.connect(15_000); return f(c) }
        catch (e: SshError) { throw e } catch (e: SftpException) { throw SshError(when (e.id) { ChannelSftp.SSH_FX_NO_SUCH_FILE -> "Dit bestand of deze map bestaat niet."; ChannelSftp.SSH_FX_PERMISSION_DENIED -> "Geen toegang als ${t.user}. Met volledige toegang (root) kan het wel."; else -> "Bestandsfout: ${e.message ?: e.id}" }, if (e.id == ChannelSftp.SSH_FX_PERMISSION_DENIED) "denied" else "file") }
        catch (e: Exception) { if (e is InterruptedException) Thread.currentThread().interrupt(); drop(t.id); throw friendly(e) }
        finally { ch?.disconnect(); synchronized(live) { l.users--; l.last = System.currentTimeMillis() }; timer.schedule({ sweep() }, IDLE + 1000, TimeUnit.MILLISECONDS) }
    }
    /** Ends every connection at once, also when a command is running. */
    fun dropAll() { off = true; val all = synchronized(live) { live.values.toList().also { live.clear() } }; all.forEach { it.s.disconnect() } }
    private class Limited : ByteArrayOutputStream() { @Synchronized override fun write(b: ByteArray, off: Int, len: Int) { if (count < MAX) super.write(b, off, minOf(len, MAX - count)) }; @Synchronized override fun write(b: Int) { if (count < MAX) super.write(b) }; override fun toString() = String(toByteArray()) }
    private fun sweep() { val old = synchronized(live) { live.filterValues { it.users == 0 && System.currentTimeMillis() - it.last >= IDLE }.also { m -> m.keys.forEach(live::remove) } }; old.values.forEach { it.s.disconnect() } }
    fun drop(id: String) { synchronized(live) { live.remove(id) }?.s?.disconnect() }

    /** A key pair for one server; the private half never leaves the phone. */
    fun newKey(comment: String): Pair<String, String> { val k = KeyPair.genKeyPair(JSch(), KeyPair.ED25519); val p = ByteArrayOutputStream(); val u = ByteArrayOutputStream(); k.publicKeyComment = comment; k.writeOpenSSHv1PrivateKey(p, null); k.writePublicKey(u, comment); k.dispose(); return p.toString() to u.toString().trim() }
    /** Checks a pasted key and returns its public half. */
    fun publicOf(key: String, pass: String?): String { try { val k = KeyPair.load(JSch(), key.toByteArray(), null); if (k.isEncrypted && !k.decrypt(pass ?: "")) throw SshError("Deze sleutel heeft een (ander) wachtwoord nodig.", "key"); val u = ByteArrayOutputStream(); k.writePublicKey(u, "jarvis"); return u.toString().trim() } catch (e: SshError) { throw e } catch (e: Exception) { throw SshError("De privésleutel is ongeldig.", "key") } }
}
