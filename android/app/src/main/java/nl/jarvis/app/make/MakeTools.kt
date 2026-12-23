package nl.jarvis.app.make

import nl.jarvis.app.App
import nl.jarvis.app.net.*
import org.json.JSONArray
import org.json.JSONObject

/** One tool for the AI; same fields as the tools in device/Tools.kt. */
class AiTool(val name: String, val nl: String, val en: String, val desc: String, val params: JSONObject, val required: List<String>, val permission: String, val run: (JSONObject) -> Any)

/**
 * Making apps and reading GitHub from a conversation. Nothing here puts code on GitHub or installs anything:
 * that always needs a tap from the user on the project page.
 */
object MakeTools {
    private fun p(vararg x: Triple<String, String, String>) = JSONObject().apply { for ((n, t, d) in x) put(n, obj("type" to t, "description" to d)) }
    fun list(app: App): List<AiTool> { val m = { Makes.of(app) }; fun t(a: String, b: String) = if (app.nl) a else b
        fun find(q: String): Project { val l = m().list(); return l.firstOrNull { it.id == q } ?: l.firstOrNull { it.title.equals(q, true) || it.slug == Project.slug(q) } ?: l.firstOrNull { it.title.contains(q, true) } ?: throw ApiError(404, t("Er is geen project “$q”.", "There is no project “$q”.")) }
        fun view(x: Project) = obj("id" to x.id, "name" to x.title, "kind" to (x.kind?.id ?: ""), "summary" to x.summary, "state" to x.step.name.lowercase(), "status" to x.status, "error" to x.error, "repo" to x.repo, "built" to (x.step == Step.DONE && x.resultFile != null), "result" to x.result)
        return listOf(
            AiTool("app_make", "App of plugin maken", "Make app or plugin", "Laat JARVIS op de telefoon een app, Minecraft-plugin, website of programma maken. Schrijft de bestanden op de achtergrond; de gebruiker moet daarna zelf toestemming geven om te bouwen via GitHub. Zeg dus nooit dat het al klaar is.", p(Triple("description", "string", "Volledige beschrijving van wat het moet doen"), Triple("kind", "string", "android, paper, web, node of python; leeg laten voor automatisch")), listOf("description"), "act") { a -> val x = m().create(a.getString("description"), Kind.of(a.s("kind"))); t("Ik ben begonnen (project ${x.id}). Je krijgt een seintje als de bestanden klaarstaan om te bekijken, onder Meer → Apps maken.", "I have started (project ${x.id}). You will hear from me when the files are ready to look at, under More → Make apps.") },
            AiTool("app_projects", "Gemaakte apps bekijken", "List made apps", "Welke apps en plugins JARVIS op deze telefoon maakt of gemaakt heeft, met de echte stand.", p(), listOf(), "read") { JSONArray(m().list().take(20).map(::view)) },
            AiTool("app_change", "App aanpassen", "Change app", "Pas een eerder gemaakt project aan. De gebruiker keurt de nieuwe versie daarna zelf goed.", p(Triple("project", "string", "Naam of id van het project"), Triple("change", "string", "Wat er anders moet")), listOf("project", "change"), "act") { a -> val x = find(a.getString("project")); if (m().busy(x)) throw ApiError(409, t("${x.title} is nog bezig: ${x.status}", "${x.title} is still busy: ${x.status}")); m().change(x, a.getString("change")); t("Ik pas ${x.title} aan.", "I am changing ${x.title}.") },
            AiTool("github_repos", "GitHub-repo's bekijken", "List GitHub repositories", "Repo's van de gebruiker op GitHub, nieuwste eerst. Alleen als GitHub gekoppeld is.", p(Triple("query", "string", "Zoekwoord, mag leeg zijn")), listOf(), "read") { a -> val g = m().hub() ?: throw ApiError(0, t("GitHub is niet gekoppeld. Dat kan bij Meer → GitHub.", "GitHub is not linked. You can do that under More → GitHub.")); val q = a.s("query"); JSONArray(g.repos().filter { q.isEmpty() || it.full.contains(q, true) || it.about.contains(q, true) }.take(30).map { obj("name" to it.full, "private" to it.private, "description" to it.about, "pushed" to it.pushed) }) })
    }
}
