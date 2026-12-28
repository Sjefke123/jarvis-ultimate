package nl.jarvis.app.logic

/** How a connector lets you in. */
enum class Auth(val nl: String, val en: String) {
    NONE("Geen account nodig", "No account needed"), KEY("Sleutel", "Key"), LOGIN("Inloggen in de browser", "Sign in with the browser"),
    OWN_APP("Eigen app bij de maker nodig", "Needs your own app at the maker"), ADDRESS("Je eigen adres", "Your own address")
}
/** Where the address comes from. Nothing is listed on a guess. */
enum class Proof(val nl: String, val en: String) { ANSWERED("Antwoordde bij controle", "Answered when checked"), OFFICIAL("Uit officiële plugin", "From an official plugin"), DOCS("Van de maker, niet getest", "From the maker, not tested"), NONE("Geen vast adres", "No fixed address"), REGISTRY("Uit de openbare MCP-lijst, niet gecontroleerd", "From the public MCP list, not checked") }

/** A service that offers its functions to assistants over MCP, the open standard that Claude, ChatGPT and Gemini use too. */
class Plug(val name: String, val url: String, val auth: Auth, val group: String, val author: String, val nl: String, val en: String, val docs: String, val proof: Proof, val keyUrl: String = "") {
    /** A key or a sign-in is required before this may count as connected, even when the list of functions is public. */
    val keyNeeded get() = auth == Auth.KEY || auth == Auth.OWN_APP
}

object Plugs {
    private const val G = "https://developers.google.com/workspace"
    val known = listOf(
        Plug("Gmail", "https://gmailmcp.googleapis.com/mcp/v1", Auth.OWN_APP, "Google", "Google", "Mail lezen, zoeken en klaarzetten", "Read, search and draft mail", G, Proof.ANSWERED),
        Plug("Google Agenda", "https://calendarmcp.googleapis.com/mcp/v1", Auth.OWN_APP, "Google", "Google", "Afspraken bekijken en plannen. De agenda van je telefoon werkt ook zonder dit", "View and plan appointments. Your phone calendar works without this", G, Proof.ANSWERED),
        Plug("Google Drive", "https://drivemcp.googleapis.com/mcp/v1", Auth.OWN_APP, "Google", "Google", "Bestanden zoeken en lezen", "Find and read files", G, Proof.ANSWERED),
        Plug("Google Docs", "https://docsmcp.googleapis.com/mcp/v1", Auth.OWN_APP, "Google", "Google", "Documenten lezen en bewerken", "Read and edit documents", G, Proof.ANSWERED),
        Plug("Google Sheets", "https://sheetsmcp.googleapis.com/mcp/v1", Auth.OWN_APP, "Google", "Google", "Spreadsheets lezen en bewerken", "Read and edit spreadsheets", G, Proof.ANSWERED),
        Plug("Microsoft 365", "", Auth.OWN_APP, "Werk", "Microsoft", "Outlook, Teams en bestanden. Vraagt een adres van je eigen Microsoft-omgeving", "Outlook, Teams and files. Needs an address of your own Microsoft tenant", "https://learn.microsoft.com", Proof.NONE),
        Plug("Notion", "https://mcp.notion.com/mcp", Auth.LOGIN, "Werk", "Notion", "Je pagina's en notities", "Your pages and notes", "https://developers.notion.com", Proof.OFFICIAL),
        Plug("Slack", "https://mcp.slack.com/mcp", Auth.OWN_APP, "Werk", "Slack", "Berichten en kanalen", "Messages and channels", "https://docs.slack.dev", Proof.OFFICIAL),
        Plug("Linear", "https://mcp.linear.app/mcp", Auth.LOGIN, "Werk", "Linear", "Taken en projecten", "Tasks and projects", "https://linear.app/docs", Proof.OFFICIAL),
        Plug("Asana", "https://mcp.asana.com/v2/mcp", Auth.LOGIN, "Werk", "Asana", "Taken en projecten", "Tasks and projects", "https://developers.asana.com", Proof.OFFICIAL),
        Plug("Atlassian", "https://mcp.atlassian.com/v1/mcp", Auth.LOGIN, "Werk", "Atlassian", "Jira en Confluence", "Jira and Confluence", "https://developer.atlassian.com", Proof.OFFICIAL),
        Plug("Intercom", "https://mcp.intercom.com/mcp", Auth.LOGIN, "Werk", "Intercom", "Klantgesprekken", "Customer conversations", "https://developers.intercom.com", Proof.OFFICIAL),
        Plug("Canva", "https://mcp.canva.com/mcp", Auth.LOGIN, "Maken", "Canva", "Ontwerpen zoeken en maken", "Find and make designs", "https://www.canva.dev", Proof.DOCS),
        Plug("Figma", "https://mcp.figma.com/mcp", Auth.LOGIN, "Maken", "Figma", "Ontwerpen bekijken", "View designs", "https://developers.figma.com", Proof.OFFICIAL),
        Plug("GitHub", "https://api.githubcopilot.com/mcp/", Auth.KEY, "Programmeren", "GitHub", "Je repo's, issues en pull requests", "Your repositories, issues and pull requests", "https://docs.github.com", Proof.DOCS, "https://github.com/settings/personal-access-tokens"),
        Plug("Hugging Face", "https://huggingface.co/mcp", Auth.NONE, "Programmeren", "Hugging Face", "AI-modellen en papers zoeken", "Search AI models and papers", "https://huggingface.co/docs", Proof.ANSWERED, "https://huggingface.co/settings/tokens"),
        Plug("Sentry", "https://mcp.sentry.dev/mcp", Auth.LOGIN, "Programmeren", "Sentry", "Fouten in je apps", "Errors in your apps", "https://docs.sentry.io", Proof.DOCS),
        Plug("Stripe", "https://mcp.stripe.com", Auth.KEY, "Programmeren", "Stripe", "Betalingen en klanten", "Payments and customers", "https://docs.stripe.com", Proof.DOCS, "https://dashboard.stripe.com/apikeys"),
        Plug("Amplitude", "https://mcp.amplitude.com/mcp", Auth.LOGIN, "Cijfers", "Amplitude", "Gebruikscijfers", "Product analytics", "https://amplitude.com/docs", Proof.OFFICIAL),
        Plug("Hex", "https://app.hex.tech/mcp", Auth.LOGIN, "Cijfers", "Hex", "Data-analyse", "Data analysis", "https://learn.hex.tech", Proof.OFFICIAL),
        Plug("BigQuery", "https://bigquery.googleapis.com/mcp", Auth.OWN_APP, "Cijfers", "Google", "Vragen aan je database", "Query your data", "https://cloud.google.com/bigquery/docs", Proof.OFFICIAL),
        Plug("DeepWiki", "https://mcp.deepwiki.com/mcp", Auth.NONE, "Programmeren", "Cognition", "Vragen over projecten op GitHub", "Questions about projects on GitHub", "https://docs.devin.ai", Proof.DOCS),
        Plug("Context7", "https://mcp.context7.com/mcp", Auth.NONE, "Programmeren", "Upstash", "Actuele uitleg voor programmeurs", "Current documentation for programmers", "https://context7.com", Proof.DOCS),
        Plug("Cloudflare uitleg", "https://docs.mcp.cloudflare.com/mcp", Auth.NONE, "Programmeren", "Cloudflare", "Uitleg over Cloudflare", "Cloudflare documentation", "https://developers.cloudflare.com", Proof.DOCS),
        Plug("n8n", "", Auth.ADDRESS, "Automatiseren", "n8n", "Je eigen workflows. Zet in n8n de MCP-toegang aan en plak het adres hier", "Your own workflows. Turn on MCP access in n8n and paste the address here", "https://docs.n8n.io", Proof.NONE))

    val groups get() = known.map { it.group }.distinct()
    fun search(q: String, group: String = ""): List<Plug> { val w = q.lowercase().split(' ').filter { it.isNotEmpty() }; return known.filter { p -> (group.isEmpty() || p.group == group) && w.all { it in "${p.name} ${p.nl} ${p.en} ${p.author} ${p.group}".lowercase() } } }
    /** The name the AI sees: letters, digits and underscores, at most 64, and it says which plugin it belongs to. */
    fun toolName(plugin: String, tool: String) = ("plug_" + plugin + "_" + tool).replace(Regex("[^A-Za-z0-9_-]"), "_").take(64)
    /** The messages in an answer: plain JSON, or a stream of "data:" lines. */
    fun messages(type: String, body: String): List<String> = if (!type.contains("event-stream")) listOf(body.trim()).filter { it.isNotEmpty() } else
        body.replace("\r\n", "\n").split("\n\n").map { e -> e.lines().filter { it.startsWith("data:") }.joinToString("\n") { it.removePrefix("data:").removePrefix(" ") } }.filter { it.isNotBlank() }
}
