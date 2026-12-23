package nl.jarvis.app.logic

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** The backup file that ServerDeck makes under More, Config: readable JSON, or the same locked with a password. */
object DeckFile {
    const val PREFIX = "SHUB1."
    fun locked(s: String) = s.trim().startsWith(PREFIX)
    fun open(s: String, password: String): String {
        val raw = try { Base64.getMimeDecoder().decode(s.trim().removePrefix(PREFIX)) } catch (e: IllegalArgumentException) { throw IllegalArgumentException("beschadigd") }; require(raw.size > 44) { "beschadigd" }
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password.toCharArray(), raw.copyOfRange(0, 16), 210_000, 256)).encoded
        return try { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, raw.copyOfRange(16, 28))); String(c.doFinal(raw, 28, raw.size - 28), Charsets.UTF_8) } catch (e: Exception) { throw IllegalArgumentException("wachtwoord") }
    }
}

/** New passwords, made on the phone with the secure random source of the system. */
object NewPassword {
    private const val LOW = "abcdefghijkmnopqrstuvwxyz"; private const val UP = "ABCDEFGHJKLMNPQRSTUVWXYZ"; private const val NUM = "23456789"; private const val SIGN = "!@#%&*-_=+?"
    /** Without letters and digits that look alike, and with at least one of every kind. */
    fun make(length: Int = 20, signs: Boolean = true): String { val r = SecureRandom(); val sets = listOf(LOW, UP, NUM) + if (signs) listOf(SIGN) else emptyList(); val n = length.coerceIn(12, 64); val all = sets.joinToString(""); val l = (sets.map { it[r.nextInt(it.length)] } + List(n - sets.size) { all[r.nextInt(all.length)] }).toMutableList(); for (i in l.size - 1 downTo 1) { val j = r.nextInt(i + 1); val x = l[i]; l[i] = l[j]; l[j] = x }; return String(l.toCharArray()) }
}

/** The website somebody means: "youtube", "mijn google account" or a full address. Only well-known addresses are filled in; the rest must be typed or searched. */
object Sites {
    private val KNOWN = mapOf("youtube" to "https://www.youtube.com", "google" to "https://accounts.google.com", "gmail" to "https://mail.google.com", "github" to "https://github.com/login", "gitlab" to "https://gitlab.com/users/sign_in", "netflix" to "https://www.netflix.com/login", "spotify" to "https://accounts.spotify.com/login", "facebook" to "https://www.facebook.com/login", "instagram" to "https://www.instagram.com/accounts/login/", "tiktok" to "https://www.tiktok.com/login", "twitter" to "https://x.com/login", "x" to "https://x.com/login", "reddit" to "https://www.reddit.com/login", "linkedin" to "https://www.linkedin.com/login", "discord" to "https://discord.com/login", "twitch" to "https://www.twitch.tv/login", "steam" to "https://store.steampowered.com/login/", "amazon" to "https://www.amazon.nl", "bol" to "https://www.bol.com/nl/nl/account/login/", "marktplaats" to "https://www.marktplaats.nl", "microsoft" to "https://login.live.com", "outlook" to "https://outlook.live.com", "apple" to "https://account.apple.com", "proton" to "https://account.proton.me/login", "protonmail" to "https://account.proton.me/login", "dropbox" to "https://www.dropbox.com/login", "tailscale" to "https://login.tailscale.com", "cloudflare" to "https://dash.cloudflare.com/login", "openai" to "https://chatgpt.com", "chatgpt" to "https://chatgpt.com", "claude" to "https://claude.ai/login", "paypal" to "https://www.paypal.com/signin", "disney" to "https://www.disneyplus.com/login", "whatsapp" to "https://web.whatsapp.com", "pinterest" to "https://www.pinterest.com/login/", "roblox" to "https://www.roblox.com/login", "epic games" to "https://www.epicgames.com/id/login", "epic" to "https://www.epicgames.com/id/login", "minecraft" to "https://www.minecraft.net/login")
    private val HOST = Regex("^(https?://)?([\\p{L}\\d]([\\p{L}\\d-]*[\\p{L}\\d])?(\\.[\\p{L}\\d]([\\p{L}\\d-]*[\\p{L}\\d])?)+)(:\\d+)?(/\\S*)?$")
    fun url(q: String): String? { val t = q.trim(); if (HOST.matches(t)) return if (t.contains("://")) t else "https://$t"; val w = t.lowercase().replace(Regex("^(mijn|my|de|the|het) "), "").replace(Regex("[ -]*(account|site|website|app|\\.com|\\.nl)$"), "").trim(); return KNOWN[w] ?: Mend.best(w, KNOWN.keys.filter { it.length > 3 }.toList())?.let { KNOWN.values.toList()[KNOWN.keys.indexOf(KNOWN.keys.filter { k -> k.length > 3 }[it])] } }
    /** "www.youtube.com/watch" to "youtube.com", as password managers know it. */
    fun domain(url: String): String = url.substringAfter("://").substringBefore('/').substringBefore(':').removePrefix("www.").lowercase()
}

/** Coding agents that run on the user's own computer or server, each with the way its maker documents for one task without questions. */
enum class Coder(val id: String, val title: String, /** Exits 0 when signed in. Never prints a key. */ val login: String, val help: String) {
    CLAUDE("claude", "Claude Code", "claude auth status >/dev/null 2>&1 || [ -s \"\$HOME/.claude/.credentials.json\" ] || [ -n \"\$ANTHROPIC_API_KEY\$CLAUDE_CODE_OAUTH_TOKEN\" ]", "claude"),
    OPENCODE("opencode", "OpenCode", "[ -s \"\$HOME/.local/share/opencode/auth.json\" ] && [ \"\$(tr -d ' \\n' < \"\$HOME/.local/share/opencode/auth.json\")\" != '{}' ] || opencode auth list 2>/dev/null | grep -qiE '[1-9][0-9]* (credential|environment)'", "opencode auth login"),
    CODEX("codex", "Codex", "codex login status >/dev/null 2>&1", "codex login"),
    GEMINI("gemini", "Gemini CLI", "[ -s \"\$HOME/.gemini/oauth_creds.json\" ] || [ -n \"\$GEMINI_API_KEY\" ]", "gemini"),
    AIDER("aider", "Aider", "[ -n \"\$OPENAI_API_KEY\$ANTHROPIC_API_KEY\$GEMINI_API_KEY\$OPENROUTER_API_KEY\" ] || [ -s \"\$HOME/.aider.conf.yml\" ]", "aider");
    /** [f] is the file with the task on that computer, [resume] an earlier session of Claude Code. [look] means read and advise only. */
    fun command(f: String, look: Boolean, resume: String = ""): String = when (this) {
        CLAUDE -> "claude -p --output-format json --permission-mode ${if (look) "plan" else "acceptEdits"}${if (Regex("^[a-f0-9-]{36}$").matches(resume)) " --resume $resume" else ""} < $f"
        OPENCODE -> "opencode run${if (look) " --agent plan" else ""} \"\$(cat $f)\" </dev/null"
        CODEX -> "codex exec --sandbox ${if (look) "read-only" else "workspace-write"} --skip-git-repo-check - < $f"
        GEMINI -> "gemini --approval-mode ${if (look) "default" else "auto_edit"} -p \"\$(cat $f)\" </dev/null"
        AIDER -> "aider --no-check-update --no-stream --yes-always${if (look) " --dry-run" else " --no-auto-commits"} --message-file $f </dev/null" }
    companion object { fun of(s: String): Coder? { val w = s.lowercase().replace(Regex("[^a-z]"), ""); return entries.firstOrNull { it.id == w || it.title.lowercase().replace(Regex("[^a-z]"), "") == w } ?: when { "claude" in w || "clode" in w || "cloud" in w -> CLAUDE; "open" in w && "code" in w -> OPENCODE; "codex" in w -> CODEX; "gemini" in w -> GEMINI; "aider" in w -> AIDER; else -> null } } } }

/** Shell scripts around one task of a coding agent. Everything about it stays in ~/.jarvis/code on that computer, so the phone may go away. */
object CodeRun {
    val ID = Regex("^[a-z0-9]{6,20}$"); const val PATH = "export PATH=\"\$PATH:\$HOME/.local/bin:\$HOME/bin:\$HOME/.opencode/bin:\$HOME/.npm-global/bin:\$HOME/.cargo/bin:\$HOME/.bun/bin:/usr/local/bin:/opt/homebrew/bin\"; for n in \"\$HOME\"/.nvm/versions/node/*/bin; do [ -d \"\$n\" ] && PATH=\"\$PATH:\$n\"; done"
    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
    /** Before anything changes the current state is kept: in git as a hidden ref, otherwise as an archive of at most 300 MB. */
    fun start(id: String, dir: String, c: Coder, look: Boolean, resume: String): String { require(ID.matches(id)); return """umask 077; $PATH
D="${'$'}HOME/.jarvis/code/$id"; cd ${q(dir)} 2>/dev/null || { echo "GEENMAP"; exit 3; }
command -v ${c.id} >/dev/null 2>&1 || { echo "GEENPROGRAMMA"; exit 4; }
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then R=${'$'}(GIT_AUTHOR_NAME=jarvis GIT_AUTHOR_EMAIL=jarvis@localhost GIT_COMMITTER_NAME=jarvis GIT_COMMITTER_EMAIL=jarvis@localhost git stash create 2>/dev/null); [ -n "${'$'}R" ] || R=${'$'}(git rev-parse HEAD 2>/dev/null); [ -n "${'$'}R" ] && git update-ref refs/jarvis/$id "${'$'}R" && echo git > "${'$'}D/save"; git ls-files --others --exclude-standard > "${'$'}D/new-before"
else K=${'$'}(du -sk . 2>/dev/null | cut -f1); if [ "${'$'}{K:-999999}" -lt 300000 ]; then tar -czf "${'$'}D/before.tgz" . 2>/dev/null && echo tar > "${'$'}D/save"; else echo none > "${'$'}D/save"; fi; touch "${'$'}D/stamp"; fi
[ -f "${'$'}D/save" ] || echo none > "${'$'}D/save"; pwd > "${'$'}D/dir"; echo ${c.id} > "${'$'}D/agent"
nohup sh -c ${q("${c.command("\"\$D/task\"", look, resume)} > \"\$D/out\" 2> \"\$D/err\"; echo \$? > \"\$D/code\"").replace("\$D", "\$HOME/.jarvis/code/$id")} </dev/null >/dev/null 2>&1 & echo ${'$'}! > "${'$'}D/pid"; echo "BEGONNEN ${'$'}(cat "${'$'}D/save")" """ }
    /** What is going on, and what really changed according to git or the file times, not according to the agent. */
    fun look(id: String): String { require(ID.matches(id)); return """D="${'$'}HOME/.jarvis/code/$id"; [ -d "${'$'}D" ] || { echo "@weg"; exit; }
echo "@code"; cat "${'$'}D/code" 2>/dev/null; echo "@alive"; P=${'$'}(cat "${'$'}D/pid" 2>/dev/null); kill -0 "${'$'}P" 2>/dev/null && ! grep -q '^State:.*Z' "/proc/${'$'}P/status" 2>/dev/null && echo ja; echo "@save"; cat "${'$'}D/save" 2>/dev/null
cd "${'$'}(cat "${'$'}D/dir" 2>/dev/null)" 2>/dev/null && { echo "@stat"; if [ "${'$'}(cat "${'$'}D/save")" = git ]; then git diff --stat=100 refs/jarvis/$id 2>/dev/null | tail -60; echo "@new"; git ls-files --others --exclude-standard | sort > "${'$'}D/new-now"; sort "${'$'}D/new-before" | comm -13 - "${'$'}D/new-now" | head -60; else [ -f "${'$'}D/stamp" ] && find . -type f -newer "${'$'}D/stamp" -not -path '*/node_modules/*' -not -path '*/.cache/*' 2>/dev/null | head -60; fi; }
echo "@err"; tail -c 3000 "${'$'}D/err" 2>/dev/null; echo; echo "@out"; tail -c 60000 "${'$'}D/out" 2>/dev/null""" }
    fun stop(id: String): String { require(ID.matches(id)); return "D=\"\$HOME/.jarvis/code/$id\"; P=\$(cat \"\$D/pid\" 2>/dev/null); k() { for c in \$(pgrep -P \"\$1\" 2>/dev/null); do k \"\$c\"; done; kill -TERM \"\$1\" 2>/dev/null; }; [ -n \"\$P\" ] && k \"\$P\"; sleep 1; echo gestopt > \"\$D/code\"; echo ok" }
    /** Puts back the state from before. New files stay, so nothing of the user is thrown away. */
    fun undo(id: String): String { require(ID.matches(id)); return "D=\"\$HOME/.jarvis/code/$id\"; cd \"\$(cat \"\$D/dir\")\" || exit 3; case \"\$(cat \"\$D/save\")\" in git) cd \"\$(git rev-parse --show-toplevel)\" && git restore --source=refs/jarvis/$id --worktree -- . && echo TERUG;; tar) tar -xzf \"\$D/before.tgz\" && echo TERUG;; *) echo GEENKOPIE; exit 5;; esac" }
    /** The project's own tests, found from its files. Prints which command ran and how it ended. */
    fun tests(dir: String) = """$PATH
cd ${q(dir)} || exit 3; if [ -f package.json ] && grep -q '"test"' package.json && ! grep -q 'no test specified' package.json; then C="npm test --silent"; elif [ -f gradlew ]; then C="sh ./gradlew test"; elif [ -f Cargo.toml ]; then C="cargo test"; elif [ -f go.mod ]; then C="go test ./..."; elif [ -f pytest.ini ] || [ -d tests ] && ls tests/test_*.py >/dev/null 2>&1 || ls test_*.py >/dev/null 2>&1; then C="python3 -m pytest -q"; elif [ -f Makefile ] && grep -q '^test:' Makefile; then C="make test"; else echo "@geen"; exit 0; fi
echo "@test ${'$'}C"; F=${'$'}(mktemp); CI=1 timeout 900 sh -c "${'$'}C" > "${'$'}F" 2>&1 </dev/null; R=${'$'}?; tail -c 6000 "${'$'}F"; rm -f "${'$'}F"; echo; echo "@code ${'$'}R"""" + "\n"
}
