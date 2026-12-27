package nl.jarvis.app.logic

/** One online AI the user added. JARVIS only uses it while it is ticked ([on]). */
data class Source(val id: String, val name: String, val url: String, val model: String, val on: Boolean = true) {
    /** FreeLLMAPI picks a model by itself and knows auto:fast and auto:smart. */
    val free get() = url.contains(":3001") || name == "FreeLLMAPI"
    val host get() = url.substringAfter("//").substringBefore('/').substringBefore(':')
    /** Where its key is kept. The first one keeps the name it had when there was only one. */
    val secret get() = if (id == FIRST) "provider" else "provider.$id"
    companion object { const val FIRST = "p1" }
}
/** How the phone is connected right now. [net] is false on a network without real internet; [vpn] reaches home from outside. */
data class Link(val wifi: Boolean, val mobile: Boolean, val net: Boolean, val vpn: Boolean = false) { val any get() = wifi || mobile }

/** An online AI that is known by name. The addresses come from the makers' own documentation. */
class Preset(val name: String, val url: String, val keyUrl: String, val nl: String, val en: String)

/** Decides which AI answers: online with wifi, on the phone without. */
object Route {
    val known = listOf(
        Preset("FreeLLMAPI", "http://192.168.1.10:3001/v1", "https://github.com/tashfeenahmed/freellmapi", "Gratis, je eigen server", "Free, your own server"),
        Preset("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "https://aistudio.google.com/apikey", "Gratis met je Google-account", "Free with your Google account"),
        Preset("Groq", "https://api.groq.com/openai/v1", "https://console.groq.com/keys", "Heel snel, gratis te proberen", "Very fast, free tier"),
        Preset("OpenRouter", "https://openrouter.ai/api/v1", "https://openrouter.ai/keys", "Veel modellen, ook gratis", "Many models, some free"),
        Preset("Cerebras", "https://api.cerebras.ai/v1", "https://cloud.cerebras.ai", "Heel snel, gratis te proberen", "Very fast, free tier"),
        Preset("Mistral", "https://api.mistral.ai/v1", "https://console.mistral.ai/api-keys", "Uit Europa, gratis te proberen", "European, free tier"),
        Preset("OpenAI", "https://api.openai.com/v1", "https://platform.openai.com/api-keys", "ChatGPT. Betaald", "ChatGPT. Paid"),
        Preset("Anthropic Claude", "https://api.anthropic.com/v1", "https://console.anthropic.com/settings/keys", "Claude. Betaald", "Claude. Paid"),
        Preset("DeepSeek", "https://api.deepseek.com/v1", "https://platform.deepseek.com/api_keys", "Betaald, goedkoop", "Paid, low cost"),
        Preset("Ollama", "http://192.168.1.10:11434/v1", "", "Op een pc in je eigen netwerk", "On a PC in your own network"))

    /** The ticked ones that can be reached now, best first. One that just failed waits at the back until [tired] says otherwise. */
    fun usable(all: List<Source>, l: Link, tired: (String) -> Boolean = { false }): List<Source> = all.filter { s -> s.on && s.url.isNotEmpty() && l.any && if (Pairing.privateHost(s.host)) l.wifi || l.vpn || Pairing.plainAllowed(s.host) && l.net else l.net }.sortedBy { tired(it.id) }

    /** What may answer, in order. [route] is what the user chose; "auto" follows the connection. */
    fun order(route: String, prefer: Prefer, l: Link, mobileToo: Boolean, pcLinked: Boolean, pcOnline: Boolean, online: Boolean, phone: Boolean): List<String> {
        val own = prefer == Prefer.LOCAL || prefer != Prefer.ONLINE && !l.wifi && !mobileToo
        val alone = if (own) listOf("phone", "online") else listOf("online", "phone")
        return (when (route) { "pc", "online", "phone" -> listOf(route); else -> if (pcOnline) listOf("pc") + alone else alone + "pc" }).filter { it == "pc" && pcLinked || it == "online" && online || it == "phone" && phone }
    }

    private val OWN = Regex("\\b(mijn|my|computer|pc|server|laptop|bestand|map|file|folder|onthoud|herinner|remember|project|mail|agenda|skill|container)\\b", RegexOption.IGNORE_CASE)
    /** A short general question needs nothing that only the computer has, so it may take the shortest way. */
    fun light(t: String) = t.length <= 120 && !OWN.containsMatchIn(t)

    /** Completes the address of a service like OpenAI: "192.168.1.10:11434" becomes "http://192.168.1.10:11434/v1". */
    fun address(typed: String): String {
        var s = typed.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models"); if (s.isEmpty() || s.any(Char::isWhitespace)) return s
        if ("://" !in s) s = (if (Pairing.privateHost(s.substringBefore('/').substringBefore(':'))) "http://" else "https://") + s
        return if ('/' in s.substringAfter("://")) s else "$s/v1"
    }

    /** A sensible first model out of what a provider offers; the user can always choose another one. */
    fun suggest(l: List<String>): String {
        val talk = l.filter { !Regex("image|live|audio|guard|vision|preview|exp|embed|realtime|transcri|search|robot|instruct-v0", RegexOption.IGNORE_CASE).containsMatchIn(it) }.ifEmpty { l }
        for (r in listOf("^auto$", "^openrouter/free$", "gemini.*flash$", "gemini.*flash", "small-latest$", "gpt-oss-120b", "70b", ":free$", "^gpt-.*mini$", "haiku", "chat$")) talk.filter { Regex(r).containsMatchIn(it) }.maxOrNull()?.let { return it }
        return talk.firstOrNull() ?: ""
    }
}
