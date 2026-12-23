package nl.jarvis.app.logic


/** The groups of the app launcher, in the order of the screen. */
enum class Kind(val nl: String, val en: String) { SERVER("Serverbeheer", "Server management"), AI("AI", "AI tools"), DEV("Ontwikkelen", "Development"), GAMING("Games", "Gaming"), MEDIA("Media", "Media"), STORAGE("Bestanden en foto's", "Storage"), AUTO("Automatisering", "Automation"), SECURITY("Beveiliging", "Security"), MONITOR("Bewaking", "Monitoring"), WEB("Websites", "Websites"), PERSONAL("Persoonlijk", "Personal");
    fun title(dutch: Boolean) = if (dutch) nl else en
    companion object { fun of(s: String) = entries.firstOrNull { it.name == s } ?: WEB
        /** The categories of ServerDeck. */
        fun deck(s: String) = when (s.uppercase()) { "PHOTOS", "FILES" -> STORAGE; "MEDIA" -> MEDIA; "GAMING" -> GAMING; "AI" -> AI; "AUTOMATION" -> AUTO; "DEVELOPMENT" -> DEV; "MONITORING" -> MONITOR; "SECURITY" -> SECURITY; "SERVER", "NETWORK" -> SERVER; "PRODUCTIVITY" -> PERSONAL; else -> WEB } } }

/** Something on a server that may have a website. [address] is where it listens on the server itself; [local] means that only the server can reach it. */
data class Spot(val name: String, val port: Int, val address: String, val local: Boolean, val container: String = "", val unit: String = "", val process: String = "", val project: String = "", val image: String = "", val kind: Kind = Kind.WEB, val about: String = "", val known: Boolean = false)
/** A name from the settings of a reverse proxy, with the port it leads to when that is written there. */
data class Site(val domain: String, val https: Boolean, val port: Int?, val from: String)
class Found(val name: String, val version: String, val path: String)
/** Everything read from one server at one moment. Nothing in it is guessed: every line comes from a command on the server. */
class Inventory(val os: String, val host: String, val docker: String, val spots: List<Spot>, val sites: List<Site>, val tools: List<Found>, val units: List<String>, val projects: Map<String, List<String>>, val stopped: List<String>, val folders: List<String>, val packages: Int, val addresses: List<String>, val helpers: List<String>)

/**
 * Looks at a server the way ServerDeck does: running containers with published ports and other programs that listen, without installing anything there.
 * Reads only; a file that this user may not read is skipped and never read as root.
 */
object AppScan {
    private val WS = Regex("\\s+")
    /** Databases, mail and file sharing: no website, testing them only costs time. */
    val NOT_WEB = setOf(21, 22, 23, 25, 53, 110, 111, 139, 143, 389, 445, 465, 514, 587, 636, 873, 993, 995, 1433, 1521, 1883, 2049, 3260, 3306, 3389, 5432, 5672, 5900, 6379, 11211, 25565, 27017)
    private val SYSTEM = setOf("systemd", "systemd-resolve", "sshd", "rpcbind", "dhclient", "dhcpcd", "chronyd", "avahi-daemon", "cupsd", "master", "exim4", "containerd", "dockerd", "tailscaled", "named", "dnsmasq", "rpc.statd", "rpc.mountd", "smbd", "nmbd")
    /** Listening ports; without ss and netstat straight from the kernel. */
    const val PORTS = """if command -v ss >/dev/null 2>&1; then ss -tlnpH 2>/dev/null || ss -tlnH 2>/dev/null; elif command -v netstat >/dev/null 2>&1; then netstat -tlnp 2>/dev/null | tail -n +3; else cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | while read -r n l r st x; do [ "${'$'}st" = 0A ] || continue; case "${'$'}{l%:*}" in 0100007F|00000000000000000000000001000000) a=127.0.0.1;; 00000000|00000000000000000000000000000000) a='*';; *) a=other;; esac; echo "LISTEN 0 0 ${'$'}a:${'$'}(printf %d "0x${'$'}{l##*:}") -"; done; fi | head -300"""
    const val SCRIPT = """export LC_ALL=C PATH="${'$'}PATH:${'$'}HOME/.local/bin:${'$'}HOME/bin:${'$'}HOME/.opencode/bin:${'$'}HOME/.npm-global/bin:${'$'}HOME/.cargo/bin:${'$'}HOME/.bun/bin:/usr/local/go/bin:/usr/local/bin:/snap/bin:/opt/homebrew/bin"
for n in "${'$'}HOME"/.nvm/versions/node/*/bin; do [ -d "${'$'}n" ] && PATH="${'$'}PATH:${'$'}n"; done
echo @os; . /etc/os-release 2>/dev/null; echo "${'$'}{PRETTY_NAME:-$(uname -sr)}"; uname -n
echo @docker; if command -v docker >/dev/null 2>&1; then if docker ps -a --format '{{.Names}}|{{.Image}}|{{.State}}|{{.Ports}}|{{.Label "com.docker.compose.project"}}|{{.Label "com.docker.compose.service"}}' 2>/tmp/.jv${'$'}${'$'}; then :; else echo "!$(head -c 200 /tmp/.jv${'$'}${'$'} | tr '\n' ' ')"; fi; rm -f /tmp/.jv${'$'}${'$'}; else echo '!none'; fi
echo @ports; $PORTS
echo @units; systemctl list-units --type=service --state=running --no-legend --plain --no-pager 2>/dev/null | awk '{print ${'$'}1}' | head -200
echo @proxy; for f in /etc/nginx/sites-enabled/* /etc/nginx/conf.d/*.conf; do [ -f "${'$'}f" ] && [ -r "${'$'}f" ] && { echo "#file ${'$'}f"; grep -E '^[[:space:]]*(server_name|listen|proxy_pass|server[[:space:]]*\{)' "${'$'}f" | head -80; }; done; for f in /etc/caddy/Caddyfile /etc/caddy/conf.d/*; do [ -f "${'$'}f" ] && [ -r "${'$'}f" ] && { echo "#caddy ${'$'}f"; grep -vE '^[[:space:]]*#' "${'$'}f" | grep -E '\{|reverse_proxy|^\}' | head -120; }; done
docker ps --format '{{.Names}}|{{.Labels}}' 2>/dev/null | grep -oE '^[^|]+\||Host\(`[^`)]+`\)' | tr '\n' ' ' | sed 's/^/#traefik /' ; echo
echo @tools; for t in git docker node npm python3 php ruby java go cargo gcc make ollama claude opencode codex gemini aider tailscale pass-cli gh code-server cloudflared kubectl ansible terraform ffmpeg psql mysql sqlite3 nginx caddy apache2; do p=$(command -v ${'$'}t 2>/dev/null) || continue; case ${'$'}t in java) v=$(${'$'}t -version 2>&1 | head -1);; go|kubectl) v=$(${'$'}t version 2>/dev/null | head -1);; caddy|tailscale) v=$(${'$'}t version 2>/dev/null </dev/null | head -1);; nginx|apache2) v=$(${'$'}t -v 2>&1 | head -1);; ffmpeg) v=$(${'$'}t -version 2>/dev/null | head -1);; *) v=$(timeout 6 ${'$'}t --version 2>/dev/null </dev/null | head -1);; esac; echo "${'$'}t|${'$'}p|${'$'}v"; done
echo @folders; find "${'$'}HOME" /srv /opt /var/www -maxdepth 3 \( -name node_modules -o -name .cache -o -name proc \) -prune -o \( -name .git -o -name docker-compose.yml -o -name compose.yml -o -name compose.yaml -o -name docker-compose.yaml -o -name package.json \) -print 2>/dev/null | head -80
echo @packages; (dpkg-query -W 2>/dev/null || rpm -qa 2>/dev/null || pacman -Q 2>/dev/null || apk info 2>/dev/null) | wc -l
echo @ips; hostname -I 2>/dev/null; tailscale ip -4 2>/dev/null
echo @end"""

    class Listen(val port: Int, val address: String, val process: String, val local: Boolean)
    private fun loop(a: String) = a.startsWith("127.") || a == "::1" || a == "localhost"
    private fun clean(a: String) = a.removePrefix("[").removeSuffix("]").substringBefore('%').ifEmpty { "*" }
    /** Lines of `ss -tlnp` or `netstat -tlnp`. */
    fun listening(l: List<String>): List<Listen> = l.mapNotNull { x -> val f = x.trim().split(WS); if (f.size < 4) return@mapNotNull null; val a = f[3]; val port = a.substringAfterLast(':').toIntOrNull() ?: return@mapNotNull null; val h = clean(a.substringBeforeLast(':'))
        Listen(port, h, Regex("\\(\\(\"([^\"]+)\"").find(x)?.groupValues?.get(1) ?: Regex("\\d+/(\\S+)").find(x)?.groupValues?.get(1)?.trimEnd(':') ?: "", loop(h)) }.distinctBy { it.port to it.address }
    /** Published ports of a container, such as `0.0.0.0:8080->80/tcp, [::]:8080->80/tcp`. */
    fun published(s: String): List<Pair<Int, String>> = s.split(", ").flatMap { p -> val m = Regex("^(.*):(\\d+)(?:-(\\d+))?->\\d+(?:-\\d+)?/tcp$").find(p.trim()) ?: return@flatMap emptyList(); val h = clean(m.groupValues[1]).let { if (it == ":" || it == "") "::" else it }; val a = m.groupValues[2].toInt(); val b = m.groupValues[3].toIntOrNull() ?: a; (a..minOf(b, a + 50)).map { it to h } }
        .groupBy { it.first }.map { (_, l) -> l.firstOrNull { !loop(it.second) } ?: l.first() }

    fun parse(out: String, sshPort: Int = 22): Inventory? {
        val sec = HashMap<String, MutableList<String>>(); var cur: MutableList<String>? = null
        for (l in out.split('\n')) if (Regex("^@\\w+$").matches(l.trim())) cur = ArrayList<String>().also { sec[l.trim().drop(1)] = it } else if (l.isNotBlank()) cur?.add(l.trim())
        if ("end" !in sec) return null; val os = sec["os"].orEmpty(); val dk = sec["docker"].orEmpty(); val off = dk.firstOrNull { it.startsWith("!") }?.drop(1)?.trim()
        val rows = dk.filter { !it.startsWith("!") }.map { it.split('|') }.filter { it.size >= 6 }; val run = rows.filter { it[2] == "running" }; val spots = ArrayList<Spot>(); val helpers = ArrayList<String>(); val taken = HashSet<Int>()
        for (c in run) { val ports = published(c[3]); taken += ports.map { it.first }; val k = Known.match(c[1]) ?: Known.match(c[0]); val name = Known.container(c[0], c[1], c[4], c[5]); if (k?.web == false) { helpers += name; continue }
            val open = ports.filter { it.first !in NOT_WEB }; if (open.isEmpty()) helpers += name; for ((p, a) in open) spots += Spot(name, p, a, loop(a), c[0], "", "", c[4], c[1], k?.kind ?: Kind.WEB, k?.about.orEmpty(), k != null && k.name.isNotEmpty()) }
        for ((port, l) in listening(sec["ports"].orEmpty()).filter { it.port !in taken && it.port != sshPort && it.port !in NOT_WEB }.groupBy { it.port }) {
            val pr = l.firstOrNull { it.process.isNotEmpty() }?.process.orEmpty(); val k = pr.takeIf { it.isNotEmpty() }?.let { Known.match(it) }; if (k?.web == false || pr in SYSTEM) continue; val open = l.firstOrNull { !it.local }
            // Temporary ports on the server itself are almost always the inside of a program. A lower port stays, also without a name:
            // an ordinary user does not get to see which program it is, and only an address that answers as a website is kept.
            if (open == null && port >= 32768) continue
            spots += Spot(k?.name?.ifEmpty { null } ?: "", port, (open ?: l.first()).address, open == null, "", "", pr, "", "", k?.kind ?: Kind.WEB, k?.about.orEmpty(), k != null && k.name.isNotEmpty())
        }
        val folders = sec["folders"].orEmpty().map { it.substringBeforeLast('/') }.distinct().filter { it.isNotEmpty() }
        val tools = sec["tools"].orEmpty().map { it.split('|', limit = 3) }.filter { it.size == 3 }.map { Found(it[0], Regex("\\d+(\\.\\d+)+\\S*").find(it[2])?.value?.trimEnd(',', ';', ')').orEmpty(), it[1]) }
        return Inventory(os.firstOrNull().orEmpty(), os.getOrNull(1).orEmpty(), off?.let { if (it == "none") "none" else it } ?: "", spots.distinctBy { it.port }, proxies(sec["proxy"].orEmpty()), tools, sec["units"].orEmpty(), rows.filter { it[4].isNotEmpty() }.groupBy({ it[4] }, { it[0] }), rows.filter { it[2] != "running" }.map { it[0] }, folders, sec["packages"]?.firstOrNull()?.trim()?.toIntOrNull() ?: 0, sec["ips"].orEmpty().flatMap { it.split(WS) }.filter { it.isNotEmpty() }.distinct(), helpers.distinct())
    }
    private val DOMAIN = Regex("^[a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?(\\.[a-zA-Z0-9]([a-zA-Z0-9-]*[a-zA-Z0-9])?)+$")
    /** Names from nginx, Caddy and Traefik settings. Wildcards and patterns are left out: there is no address to open. */
    fun proxies(l: List<String>): List<Site> {
        val out = ArrayList<Site>(); var mode = ""; var names = emptyList<String>(); var tls = false; var port: Int? = null; var file = ""
        fun flush() { for (n in names) if (DOMAIN.matches(n)) out += Site(n, tls, port, file); names = emptyList(); tls = false; port = null }
        for (raw in l) { val x = raw.trim(); when {
            x.startsWith("#file ") -> { flush(); mode = "nginx"; file = "nginx" }; x.startsWith("#caddy ") -> { flush(); mode = "caddy"; file = "Caddy" }
            x.startsWith("#traefik ") -> { flush(); mode = ""; for (m in Regex("Host\\(`([^`]+)`\\)").findAll(x)) if (DOMAIN.matches(m.groupValues[1])) out += Site(m.groupValues[1], true, null, "Traefik") }
            mode == "nginx" -> when { x.startsWith("server_name") -> names = x.removePrefix("server_name").trimEnd(';').trim().split(WS); x.startsWith("listen") -> if (Regex("\\b443\\b|\\bssl\\b").containsMatchIn(x)) tls = true; x.startsWith("proxy_pass") -> port = Regex(":(\\d+)").find(x.substringAfter("//"))?.groupValues?.get(1)?.toIntOrNull(); x.startsWith("server") -> flush() }
            mode == "caddy" -> when { x.startsWith("reverse_proxy") -> port = Regex(":(\\d+)").find(x)?.groupValues?.get(1)?.toIntOrNull(); x == "}" && raw.startsWith("}") -> flush(); x.endsWith("{") && names.isEmpty() -> { names = x.dropLast(1).split(',').map { it.trim() }.map { n -> tls = !n.startsWith("http://"); n.removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':') }.filter { it.isNotEmpty() } } } } }
        flush(); return out.groupBy { it.domain }.map { (_, v) -> v.firstOrNull { it.https && it.port != null } ?: v.first().let { a -> Site(a.domain, v.any { it.https }, v.firstNotNullOfOrNull { it.port }, a.from) } }
    }
    /** Which found domain leads to this port. */
    fun domain(sites: List<Site>, port: Int): Site? = sites.filter { it.port == port }.minByOrNull { it.domain.length }

    private val TITLE = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    fun title(html: String): String = TITLE.find(html)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.trim()?.let { s -> listOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&nbsp;" to " ", "&ndash;" to "–", "&mdash;" to "—").fold(s) { a, (k, v) -> a.replace(k, v) } }?.take(60).orEmpty()
    /** The part of a page title that names the program. */
    fun short(title: String) = title.split(" | ", " - ", " – ", " · ", " — ").first().trim()
}

/** Programs that JARVIS recognises by image, process or page title. The list comes from ServerDeck, by the same maker. */
object Known {
    /** [name] is empty for general software such as nginx: use its own name. */
    class Match(val name: String, val kind: Kind, val about: String, val web: Boolean)
    private const val TABLE = """
immich-machine-learning,immich_machine_learning|Immich machine learning|STORAGE|Helper of Immich|noweb
immich|Immich|STORAGE|Photos and videos
photoprism|PhotoPrism|STORAGE|Photos and videos
piwigo|Piwigo|STORAGE|Photo gallery
lychee|Lychee|STORAGE|Photo gallery
librephotos|LibrePhotos|STORAGE|Photos and videos
damselfly|Damselfly|STORAGE|Photo management
jellyfin|Jellyfin|MEDIA|Movies, series and music
jellyseerr|Jellyseerr|MEDIA|Request movies and series
overseerr|Overseerr|MEDIA|Request movies and series
plex,pms-docker|Plex|MEDIA|Movies, series and music
tautulli|Tautulli|MEDIA|Plex statistics
emby|Emby|MEDIA|Movies, series and music
kodi|Kodi|MEDIA|Media center
navidrome|Navidrome|MEDIA|Music streaming
airsonic|Airsonic|MEDIA|Music streaming
funkwhale|Funkwhale|MEDIA|Music streaming
audiobookshelf|Audiobookshelf|MEDIA|Audiobooks and podcasts
kavita|Kavita|MEDIA|Books and comics
komga|Komga|MEDIA|Comics and manga
calibre-web,calibreweb|Calibre-Web|MEDIA|E-books
calibre|Calibre|MEDIA|E-books
sonarr|Sonarr|MEDIA|Series
radarr|Radarr|MEDIA|Movies
lidarr|Lidarr|MEDIA|Music
readarr|Readarr|MEDIA|Books
bazarr|Bazarr|MEDIA|Subtitles
prowlarr|Prowlarr|MEDIA|Indexers
jackett|Jackett|MEDIA|Indexers
flaresolverr|FlareSolverr|MEDIA|Helper service
qbittorrent|qBittorrent|MEDIA|Downloads
transmission|Transmission|MEDIA|Downloads
deluge|Deluge|MEDIA|Downloads
sabnzbd|SABnzbd|MEDIA|Downloads
nzbget|NZBGet|MEDIA|Downloads
metube|MeTube|MEDIA|Video downloads
tubearchivist|Tube Archivist|MEDIA|YouTube archive
invidious|Invidious|MEDIA|YouTube front-end
peertube|PeerTube|MEDIA|Video platform
owncast|Owncast|MEDIA|Live streaming
stash|Stash|MEDIA|Media library
tdarr|Tdarr|MEDIA|Transcoding
ampinstmgr,cubecoders,amp_linux,amp-|AMP|GAMING|Game server panel
minecraft,itzg,mc-server|Minecraft|GAMING|Game server
crafty|Crafty Controller|GAMING|Minecraft panel
pterodactyl|Pterodactyl|GAMING|Game server panel
pelican|Pelican|GAMING|Game server panel
pufferpanel|PufferPanel|GAMING|Game server panel
steamcmd,gameserver,valheim,terraria,factorio,satisfactory,palworld,rust-server,csgo,cs2|Game server|GAMING|Game server|noname
romm|RomM|GAMING|ROM library
open-webui,openwebui|Open WebUI|AI|Chat with local AI
ollama|Ollama|AI|Local AI models
comfyui|ComfyUI|AI|AI images
stable-diffusion,automatic1111|Stable Diffusion|AI|AI images
invokeai|InvokeAI|AI|AI images
fooocus|Fooocus|AI|AI images
localai|LocalAI|AI|Local AI
text-generation|Text Generation|AI|Local AI
flowise|Flowise|AI|AI workflows
langflow|Langflow|AI|AI workflows
librechat|LibreChat|AI|AI chat
anythingllm|AnythingLLM|AI|AI chat with documents
lobe-chat,lobechat|LobeChat|AI|AI chat
opencode|OpenCode|AI|AI coding agent
frigate|Frigate|AI|Camera recorder
home-assistant,homeassistant|Home Assistant|AUTO|Smart home
n8n|n8n|AUTO|Workflow automation
node-red,nodered|Node-RED|AUTO|Flow automation
esphome|ESPHome|AUTO|Smart devices
zigbee2mqtt|Zigbee2MQTT|AUTO|Zigbee devices
zwave-js|Z-Wave JS|AUTO|Z-Wave devices
domoticz|Domoticz|AUTO|Smart home
openhab|openHAB|AUTO|Smart home
homebridge|Homebridge|AUTO|Smart home
huginn|Huginn|AUTO|Agents
activepieces|Activepieces|AUTO|Workflow automation
windmill|Windmill|AUTO|Scripts and workflows
kestra|Kestra|AUTO|Workflow automation
airflow|Airflow|AUTO|Workflow automation
changedetection|changedetection.io|AUTO|Website changes
octoprint|OctoPrint|AUTO|3D printing
code-server,openvscode|VS Code|DEV|Editor in the browser
gitea|Gitea|DEV|Git repositories
forgejo|Forgejo|DEV|Git repositories
gitlab|GitLab|DEV|Git repositories
jupyter|Jupyter|DEV|Notebooks
jenkins|Jenkins|DEV|Build automation
drone|Drone|DEV|Build automation
woodpecker|Woodpecker|DEV|Build automation
verdaccio|Verdaccio|DEV|npm registry
sonarqube|SonarQube|DEV|Code quality
adminer|Adminer|DEV|Database management
phpmyadmin|phpMyAdmin|DEV|Database management
pgadmin|pgAdmin|DEV|Database management
it-tools|IT Tools|DEV|Handy tools
hoppscotch|Hoppscotch|DEV|API testing
coolify|Coolify|DEV|Deployments
registry|Docker Registry|DEV|Container images
portainer/agent,portainer_agent|Portainer agent|SERVER|Helper of Portainer|noweb
portainer|Portainer|SERVER|Docker management
dockge|Dockge|SERVER|Docker Compose management
komodo|Komodo|SERVER|Docker management
yacht|Yacht|SERVER|Docker management
pveproxy,proxmox|Proxmox VE|SERVER|Virtual machines and containers
cockpit|Cockpit|SERVER|Server management
webmin,miniserv|Webmin|SERVER|Server management
openmediavault|openmediavault|SERVER|NAS
truenas|TrueNAS|SERVER|NAS
casaos|CasaOS|SERVER|Home server
watchtower|Watchtower|SERVER|Automatic container updates|noweb
dozzle|Dozzle|SERVER|Container logs
homarr|Homarr|SERVER|Start page
gethomepage,homepage|Homepage|SERVER|Start page
heimdall|Heimdall|SERVER|Start page
dashy|Dashy|SERVER|Start page
organizr|Organizr|SERVER|Start page
flame|Flame|SERVER|Start page
homer|Homer|SERVER|Start page
glance|Glance|SERVER|Start page
guacamole|Guacamole|SERVER|Remote desktop
rustdesk|RustDesk|SERVER|Remote desktop
nextcloud|Nextcloud|STORAGE|Files, calendar and contacts
owncloud|ownCloud|STORAGE|Files
seafile|Seafile|STORAGE|Files
syncthing|Syncthing|STORAGE|File sync
filebrowser|File Browser|STORAGE|Files
pydio|Pydio|STORAGE|Files
minio|MinIO|STORAGE|Object storage
samba,smbd|Samba|STORAGE|Network share|noweb
duplicati|Duplicati|STORAGE|Backups
kopia|Kopia|STORAGE|Backups
borg|Borg|STORAGE|Backups
urbackup|UrBackup|STORAGE|Backups
grafana|Grafana|MONITOR|Dashboards
prometheus|Prometheus|MONITOR|Metrics
uptime-kuma,uptimekuma,uptime_kuma|Uptime Kuma|MONITOR|Uptime monitoring
netdata|Netdata|MONITOR|Live monitoring
glances|Glances|MONITOR|System monitor
zabbix|Zabbix|MONITOR|Monitoring
influxdb|InfluxDB|MONITOR|Time series database
loki|Loki|MONITOR|Logs|noweb
beszel|Beszel|MONITOR|Server monitoring
scrutiny|Scrutiny|MONITOR|Disk health
speedtest|Speedtest Tracker|MONITOR|Internet speed
cadvisor|cAdvisor|MONITOR|Container metrics
healthchecks|Healthchecks|MONITOR|Cron monitoring
gatus|Gatus|MONITOR|Uptime monitoring
vaultwarden|Vaultwarden|SECURITY|Password manager
bitwarden|Bitwarden|SECURITY|Password manager
passbolt|Passbolt|SECURITY|Password manager
authelia|Authelia|SECURITY|Single sign-on
authentik|authentik|SECURITY|Single sign-on
keycloak|Keycloak|SECURITY|Single sign-on
crowdsec|CrowdSec|SECURITY|Intrusion prevention|noweb
fail2ban|Fail2ban|SECURITY|Intrusion prevention|noweb
pihole,pi-hole|Pi-hole|SERVER|Ad blocker and DNS
adguard|AdGuard Home|SERVER|Ad blocker and DNS
technitium|Technitium DNS|SERVER|DNS server
wg-easy|WireGuard Easy|SERVER|VPN
wireguard|WireGuard|SERVER|VPN|noweb
headscale|Headscale|SERVER|VPN control server
tailscale|Tailscale|SERVER|VPN|noweb
nginx-proxy-manager,nginxproxymanager|Nginx Proxy Manager|SERVER|Reverse proxy
whoami|Whoami|DEV|Test page
traefik|Traefik|SERVER|Reverse proxy
caddy|Caddy|SERVER|Web server
cloudflared|Cloudflare Tunnel|SERVER|Tunnel|noweb
unbound|Unbound|SERVER|DNS server|noweb
unifi|UniFi|SERVER|Network management
omada|Omada|SERVER|Network management
opnsense|OPNsense|SERVER|Firewall
librespeed|LibreSpeed|SERVER|Speed test
memos|Memos|PERSONAL|Notes
trilium|Trilium|PERSONAL|Notes
joplin|Joplin|PERSONAL|Notes
silverbullet|SilverBullet|PERSONAL|Notes
outline|Outline|PERSONAL|Wiki
bookstack|BookStack|PERSONAL|Wiki
wikijs,wiki.js,requarks|Wiki.js|PERSONAL|Wiki
hedgedoc|HedgeDoc|PERSONAL|Documents together
paperless|Paperless-ngx|PERSONAL|Documents
stirling|Stirling PDF|PERSONAL|PDF tools
mealie|Mealie|PERSONAL|Recipes
tandoor|Tandoor|PERSONAL|Recipes
grocy|Grocy|PERSONAL|Household
actual|Actual Budget|PERSONAL|Budget
firefly|Firefly III|PERSONAL|Finances
vikunja|Vikunja|PERSONAL|Tasks
planka|Planka|PERSONAL|Task board
wekan|Wekan|PERSONAL|Task board
kanboard|Kanboard|PERSONAL|Task board
wallabag|wallabag|PERSONAL|Read later
linkding|linkding|PERSONAL|Bookmarks
linkwarden|Linkwarden|PERSONAL|Bookmarks
freshrss|FreshRSS|PERSONAL|News feeds
miniflux|Miniflux|PERSONAL|News feeds
searxng,searx|SearXNG|PERSONAL|Private search
excalidraw|Excalidraw|PERSONAL|Drawing
baserow|Baserow|PERSONAL|Databases
nocodb|NocoDB|PERSONAL|Databases
wordpress|WordPress|PERSONAL|Website
ghost|Ghost|PERSONAL|Website
mattermost|Mattermost|PERSONAL|Team chat
rocket.chat,rocketchat|Rocket.Chat|PERSONAL|Team chat
synapse,matrixdotorg|Matrix|PERSONAL|Chat server
jitsi|Jitsi|PERSONAL|Video calls
ntfy|ntfy|PERSONAL|Notifications
gotify|Gotify|PERSONAL|Notifications
umami|Umami|PERSONAL|Website statistics
plausible|Plausible|PERSONAL|Website statistics
matomo|Matomo|PERSONAL|Website statistics
postgres,pgvector,pgvecto,timescale|PostgreSQL|SERVER|Database|noweb
mariadb|MariaDB|SERVER|Database|noweb
mysql|MySQL|SERVER|Database|noweb
mongo|MongoDB|SERVER|Database|noweb
valkey|Valkey|SERVER|Cache|noweb
redis|Redis|SERVER|Cache|noweb
memcached|Memcached|SERVER|Cache|noweb
rabbitmq|RabbitMQ|SERVER|Message queue
mosquitto|Mosquitto|SERVER|MQTT broker|noweb
elasticsearch|Elasticsearch|SERVER|Search engine|noweb
meilisearch|Meilisearch|SERVER|Search engine|noweb
sshd,openssh|SSH|SERVER|Remote login|noweb
nginx|nginx|SERVER|Web server|noname
httpd,apache2|Apache|SERVER|Web server|noname
"""
    private class Row(val keys: List<Regex>, val m: Match)
    private val table by lazy { TABLE.trim().lines().map { l -> val f = l.split('|'); val flags = f.getOrElse(4) { "" }.split(' '); Row(f[0].split(',').map { Regex("(^|[^a-z0-9])" + Regex.escape(it)) }, Match(if ("noname" in flags) "" else f[1], Kind.of(f[2]), f[3], "noweb" !in flags)) } }
    /** The address of a private registry says nothing about the program. */
    private val REGISTRY = Regex("^(localhost|[a-z0-9-]+(\\.[a-z0-9-]+)+)(:\\d+)?/")
    fun match(s: String): Match? { val l = s.lowercase().replace(REGISTRY, ""); return table.firstOrNull { r -> r.keys.any { it.containsMatchIn(l) } }?.m }
    fun title(s: String): Match? = table.firstOrNull { it.m.name.isNotEmpty() && it.m.name.equals(s.trim(), true) }?.m ?: match(s.trim().replace(' ', '-')) ?: match(s)
    fun pretty(s: String): String { val x = s.trim().replace(Regex("[-_]+"), " ").replace(Regex("\\s+"), " ").trim(); return if (x.isEmpty() || x.any { it.isUpperCase() }) x else x.replaceFirstChar { it.uppercase() } }
    fun container(name: String, image: String, project: String, service: String): String = (match(image) ?: match(name))?.name?.ifEmpty { null } ?: service.ifEmpty { null }?.let(::pretty) ?: pretty(name.removePrefix("$project-").removePrefix("${project}_").replace(Regex("[-_]\\d+$"), "")).ifEmpty { name }
}
