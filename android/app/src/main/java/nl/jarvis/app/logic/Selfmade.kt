package nl.jarvis.app.logic

/** When JARVIS makes a skill by itself, and which of those may be put in without a question. */
object Selfmade {
    private val I = RegexOption.IGNORE_CASE
    /** Skills with only these rights can't reach passwords, servers, contacts, the memory or the home network. */
    private val FREE = setOf("ai.use", "memory.write", "system.info", "net.fetch", "phone.control", "notify")
    fun free(perms: List<String>, secrets: Int) = secrets == 0 && perms.all { it in FREE } && !("net.fetch" in perms && "phone.control" in perms)
    private val CANT = Regex("\\bik kan (?:dat|dit|die|deze|je|jouw|geen|helaas|nog|op dit moment|momenteel|zelf)?\\b[^.?!]{0,70}\\b(?:niet|geen)\\b|\\b(?:dat|dit) kan ik (?:helaas |nog |zelf |nu )?niet\\b|\\bik heb (?:helaas )?geen (?:toegang|functie|mogelijkheid|manier)\\b|\\bik ben niet in staat\\b|\\bi (?:can't|cannot|can not|am unable to|'m unable to|don't have (?:access|a way|the ability))\\b|\\bi(?:'m| am) not able to\\b", I)
    private val REFUSED = Regex("\\b(?:illegaal|strafbaar|gevaarlijk|schadelijk|niet toegestaan|privacy van anderen|zelfmoord|113|112|arts|dokter|illegal|dangerous|harmful|not allowed)\\b", I)
    /** A question about facts, people or feelings gets no skill; a job to be done does. */
    private val JOB = Regex("^(?:(?:hey |hé |ok )?jarvis[ ,]+)?(?:(?:kun|kan|wil|zou) (?:je|jij) |can you |please )?(?:maak|zoek|haal|reken|bereken|zet|toon|laat|geef|houd|hou|tel|vertaal|controleer|check|volg|lees|open|speel|stuur|meld|waarschuw|herinner|sorteer|kies|start|stop|make|find|get|calculate|show|give|track|count|translate|check|follow|read|play|warn|remind|convert|zeg)\\b", I)
    fun wanted(asked: String, answer: String) = asked.length in 8..300 && JOB.containsMatchIn(asked.trim()) && CANT.containsMatchIn(answer) && !REFUSED.containsMatchIn(answer) && Look.ask(asked) == Look.Ask.NONE
    /** The whole sentence means "no, I don't want that skill". */
    fun no(s: String) = Regex("^(?:(?:hey |hé )?jarvis[ ,]+)?(?:nee(?: ?,? ?(?:dank je|bedankt|stop|niet doen|hoeft niet))?|stop(?: maar| ermee| dat| met die skill)?|klaar|hoeft niet|laat maar|niet doen|(?:verwijder|weg met) (?:die|deze|de) skill|no|stop it|never ?mind|don'?t|remove (?:that|the) skill)[ .!]*$", I).matches(s.trim())
}
