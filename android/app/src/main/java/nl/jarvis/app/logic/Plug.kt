package nl.jarvis.app.logic

/** A service that offers its functions to assistants over MCP, the same open standard that Claude and ChatGPT use. */
class Plug(val name: String, val url: String, val keyNeeded: Boolean, val nl: String, val en: String, val keyUrl: String = "")

object Plugs {
    val known = listOf(
        Plug("Hugging Face", "https://huggingface.co/mcp", false, "AI-modellen en papers zoeken", "Search AI models and papers", "https://huggingface.co/settings/tokens"),
        Plug("Notion", "https://mcp.notion.com/mcp", false, "Je pagina's en notities", "Your pages and notes"),
        Plug("Linear", "https://mcp.linear.app/mcp", false, "Taken en projecten", "Tasks and projects"),
        Plug("Sentry", "https://mcp.sentry.dev/mcp", false, "Fouten in je apps", "Errors in your apps"),
        Plug("Stripe", "https://mcp.stripe.com", true, "Betalingen en klanten", "Payments and customers", "https://dashboard.stripe.com/apikeys"),
        Plug("Cloudflare uitleg", "https://docs.mcp.cloudflare.com/mcp", false, "Uitleg over Cloudflare", "Cloudflare documentation"),
        Plug("GitHub", "https://api.githubcopilot.com/mcp/", true, "Je repo's, issues en pull requests", "Your repositories, issues and pull requests", "https://github.com/settings/personal-access-tokens"),
        Plug("DeepWiki", "https://mcp.deepwiki.com/mcp", false, "Vragen over projecten op GitHub", "Questions about projects on GitHub"),
        Plug("Context7", "https://mcp.context7.com/mcp", false, "Actuele uitleg voor programmeurs", "Current documentation for programmers"))

    /** The name the AI sees: letters, digits and underscores, at most 64, and it says which plugin it belongs to. */
    fun toolName(plugin: String, tool: String) = ("plug_" + plugin + "_" + tool).replace(Regex("[^A-Za-z0-9_-]"), "_").take(64)
    /** The messages in an answer: plain JSON, or a stream of "data:" lines. */
    fun messages(type: String, body: String): List<String> = if (!type.contains("event-stream")) listOf(body.trim()).filter { it.isNotEmpty() } else
        body.replace("\r\n", "\n").split("\n\n").map { e -> e.lines().filter { it.startsWith("data:") }.joinToString("\n") { it.removePrefix("data:").removePrefix(" ") } }.filter { it.isNotBlank() }
}
