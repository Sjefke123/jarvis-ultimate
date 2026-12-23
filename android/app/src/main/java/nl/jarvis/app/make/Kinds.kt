package nl.jarvis.app.make

/** What JARVIS can make, with everything that is fixed by us: build scripts, the workflow and which files the AI may write. */
enum class Kind(val id: String, val nl: String, val en: String, val result: String, private val allowed: Regex, val max: Int, val rules: String) {
    ANDROID("android", "Android-app", "Android app", "APK", Regex("app/src/main/(java/[A-Za-z0-9_/]+\\.java|res/(layout|values|drawable|menu|xml|anim|color|values-night|values-nl)/[a-z0-9_]+\\.xml|assets/[A-Za-z0-9_./-]+\\.(txt|json|html|css|js|csv)|AndroidManifest\\.xml)"), 30,
        "Native Android-app in Java 17 met alleen het Android-framework: GEEN AndroidX, Material-bibliotheek, Kotlin, Compose of andere bibliotheken. minSdk 28, targetSdk 35. Bouwbestanden en het icoon (@drawable/ic_launcher) maakt JARVIS. Verplicht: app/src/main/java/%PKGPATH%/MainActivity.java met 'package %PKG%;' en een class MainActivity extends Activity. app/src/main/AndroidManifest.xml is alleen nodig voor rechten, services of extra schermen; zonder package-attribuut, met MainActivity als launcher. Gebruik thema @android:style/Theme.Material of Theme.Material.Light. Laat inhoud niet onder de systeembalken vallen (setOnApplyWindowInsetsListener of android:fitsSystemWindows=\"true\"). Doe netwerk en bestanden nooit op de hoofdthread."),
    PAPER("paper", "Minecraft-plugin", "Minecraft plugin", "JAR", Regex("src/main/(java/[A-Za-z0-9_/]+\\.java|resources/[A-Za-z0-9_./-]+\\.(yml|yaml|json|txt|properties))"), 25,
        "Minecraft-plugin voor Paper %MC% in Java %JAVA% met alleen de Paper-API; bouwbestanden maakt JARVIS. Verplicht: src/main/resources/plugin.yml met name, version, main en api-version: '%API%', en de hoofdklasse in src/main/java/%PKGPATH%/ met 'package %PKG%;' die JavaPlugin uitbreidt. Zet elk commando in plugin.yml onder commands en registreer het in onEnable. Gebruik geen net.minecraft of craftbukkit-klassen."),
    WEB("web", "Website", "Website", "zip", Regex("site/[A-Za-z0-9_./-]+\\.(html|css|js|mjs|json|svg|txt|webmanifest|xml)"), 25,
        "Statische website met gewone HTML, CSS en JavaScript in de map site/. Verplicht: site/index.html. Alleen relatieve verwijzingen naar bestanden die je zelf maakt; geen externe scripts, lettertypen of CDN's. Werkt goed op telefoon en computer."),
    NODE("node", "Node-programma", "Node program", "zip", Regex("[A-Za-z0-9_][A-Za-z0-9_./-]*\\.(js|mjs|cjs|json|md|html|css|txt|svg)"), 30,
        "Programma voor Node.js 22 met zo weinig mogelijk npm-pakketten (liefst geen; geen pakketten met installatiescripts). Verplicht: package.json met name, version, type en scripts.start en scripts.test (\"node --test\"), en minstens één echt testbestand dat eindigt op .test.js of .test.mjs met node:test. Tests gebruiken geen internet en sluiten alles wat ze openen."),
    PYTHON("python", "Python-programma", "Python program", "zip", Regex("[A-Za-z0-9_][A-Za-z0-9_./-]*\\.(py|txt|md|json|toml|html|css|js|csv|sql|ini|cfg)"), 30,
        "Programma voor Python 3.13, liefst alleen met de standaardbibliotheek; anders requirements.txt. Verplicht: main.py en minstens één echt testbestand tests/test_iets.py met unittest, plus een leeg-achtig tests/__init__.py. Tests gebruiken geen internet en vragen geen invoer.");

    fun may(path: String) = allowed.matches(path) && path !in fixed
    /** Paths that only JARVIS writes. */
    val fixed: Set<String> get() = when (this) { ANDROID -> setOf(ICON) + GRADLE + "app/build.gradle.kts"; PAPER -> GRADLE; WEB -> setOf(CHECK); else -> emptySet() } + setOf(FLOW, ".gitignore", "README.md")
    companion object {
        const val FLOW = ".github/workflows/jarvis-build.yml"; const val ICON = "app/src/main/res/drawable/ic_launcher.xml"; const val CHECK = "tools/check-site.mjs"; private val GRADLE = setOf("settings.gradle.kts", "build.gradle.kts", "gradle.properties")
        fun of(id: String?) = entries.firstOrNull { it.id == id }
        /** A clear wish decides at once; otherwise the AI chooses. */
        fun guess(t: String): Kind? = when { Regex("\\b(minecraft|paper|spigot|bukkit)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> PAPER; Regex("\\b(android|apk)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> ANDROID; Regex("\\b(web ?site|webpagina|web ?page|homepage)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> WEB; Regex("\\bpython\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> PYTHON; Regex("\\b(node(\\.?js)?|npm)\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) -> NODE; else -> null }
        /** Recognises a repository that did not come from JARVIS. */
        fun detect(paths: Collection<String>): Kind? = when { paths.any { it.endsWith("src/main/resources/plugin.yml") || it.endsWith("src/main/resources/paper-plugin.yml") } -> PAPER; paths.any { it.endsWith("src/main/AndroidManifest.xml") } -> ANDROID; "package.json" in paths -> NODE; "site/index.html" in paths || "index.html" in paths -> WEB; paths.any { it.endsWith(".py") && !it.contains('/') } -> PYTHON; else -> null }
        fun mc(text: String) = Regex("\\b1\\.(1[89]|2\\d)(\\.\\d{1,2})?\\b").find(text)?.value ?: "1.21.4"
        fun java(mc: String): Int { val p = mc.split('.').map { it.toInt() }; return if (p[1] > 20 || p[1] == 20 && p.getOrElse(2) { 0 } >= 5) 21 else 17 }
    }
}

/** Fixed files. Nothing in here comes from the AI, except the name and the description in the README. */
object Template {
    // Every action is pinned to one exact commit, so a changed tag cannot change what runs.
    private const val CHECKOUT = "actions/checkout@fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09 # v5"
    private const val JAVA = "actions/setup-java@b6effb05e454b25005698d916606bdc6ffcbf961 # v5"
    private const val NODEJS = "actions/setup-node@a0853c24544627f65ddf259abe73b1d18a591444 # v5"
    private const val PY = "actions/setup-python@a26af69be951a213d495a4c3e4e4022e16d87065 # v5.6.0"
    private const val GRADLE = "gradle/actions/setup-gradle@ed408507eac070d1f99cc633dbcf757c94c7933a # v4"
    private const val SDK = "android-actions/setup-android@9fc6c4e9069bf8d3d10b2204b1fb8f6ef7065407 # v3"
    private const val UPLOAD = "actions/upload-artifact@ea165f8d65b6e75b540449e92b4886f43607fa02 # v4"
    const val RESULT = "jarvis-result"

    private fun flow(steps: String, path: String) = """
        |# Vaste bouwopdracht van JARVIS. De AI kan dit bestand niet wijzigen.
        |name: JARVIS build
        |on:
        |  push:
        |  workflow_dispatch:
        |permissions:
        |  contents: read
        |concurrency:
        |  group: jarvis-${'$'}{{ github.ref }}
        |  cancel-in-progress: true
        |jobs:
        |  build:
        |    runs-on: ubuntu-24.04
        |    timeout-minutes: 20
        |    defaults:
        |      run:
        |        shell: bash
        |    steps:
        |      - uses: $CHECKOUT
        |        with:
        |          persist-credentials: false
        |""".trimMargin() + steps.trimMargin() + "\n" + """
        |      - name: Resultaat bewaren
        |        uses: $UPLOAD
        |        with:
        |          name: $RESULT
        |          path: $path
        |          if-no-files-found: error
        |          retention-days: 30
        |""".trimMargin()
    private fun jdk(v: Int) = "      - uses: $JAVA\n        with:\n          distribution: temurin\n          java-version: '$v'\n"
    private const val GRADLE_STEP = "      - uses: $GRADLE\n        with:\n          gradle-version: '8.11.1'\n"
    /** An existing project may bring its own Gradle wrapper; JARVIS projects never have one. */
    private fun gradle(task: String) = "if [ -f gradlew ] && [ -f gradle/wrapper/gradle-wrapper.jar ]; then bash gradlew --no-daemon --console=plain $task; else gradle --no-daemon --console=plain $task; fi"

    fun workflow(k: Kind, java: Int = 21): String = when (k) {
        Kind.ANDROID -> flow(jdk(17) + "      - uses: $SDK\n        with:\n          packages: ''\n" + GRADLE_STEP + """
            |      - name: App bouwen
            |        run: ${gradle("assembleRelease")}""", "\"**/build/outputs/apk/**/*.apk\"")
        Kind.PAPER -> flow(jdk(java) + GRADLE_STEP + """
            |      - name: Plugin bouwen
            |        run: |
            |          mkdir -p out
            |          if [ -f pom.xml ]; then mvn -B -ntp package && cp target/*.jar out/; else ${gradle("build")} && cp build/libs/*.jar out/; fi
            |      - name: Plugin controleren
            |        run: |
            |          for f in out/*.jar; do unzip -Z1 "${'$'}f" | grep -qx -e plugin.yml -e paper-plugin.yml || { echo "error: plugin.yml ontbreekt in ${'$'}f"; exit 1; }; done""", "out/*.jar")
        Kind.WEB -> flow("""
            |      - uses: $NODEJS
            |        with:
            |          node-version: '22'
            |      - name: Website controleren
            |        run: |
            |          dir=site; [ -f site/index.html ] || dir=.
            |          node ${Kind.CHECK} "${'$'}dir"
            |          mkdir -p "${'$'}RUNNER_TEMP/out"
            |          tar -C "${'$'}dir" --exclude=./.git --exclude=./.github --exclude=./tools --exclude=./node_modules -cf - . | tar -C "${'$'}RUNNER_TEMP/out" -xf -""", "\${{ runner.temp }}/out")
        Kind.NODE -> flow("""
            |      - uses: $NODEJS
            |        with:
            |          node-version: '22'
            |      - name: Pakketten ophalen
            |        run: npm install --ignore-scripts --no-audit --no-fund
            |      - name: Code controleren
            |        run: find . -path ./node_modules -prune -o -path ./.git -prune -o -type f \( -name '*.js' -o -name '*.mjs' -o -name '*.cjs' \) -print0 | xargs -0 -r -n1 node --check
            |      - name: Testen
            |        run: npm test""", "|\n            .\n            !node_modules\n            !.git\n            !.github")
        Kind.PYTHON -> flow("""
            |      - uses: $PY
            |        with:
            |          python-version: '3.13'
            |      - name: Pakketten ophalen
            |        run: if [ -f requirements.txt ]; then python -m pip install --disable-pip-version-check -r requirements.txt; fi
            |      - name: Code controleren
            |        run: python -m compileall -q .
            |      - name: Testen
            |        run: python -m unittest discover -v""", "|\n            .\n            !**/__pycache__\n            !.git\n            !.github")
    }

    /** All fixed files for a project that JARVIS started itself. */
    fun files(p: Project): Map<String, String> {
        val k = p.kind!!; val m = LinkedHashMap<String, String>(); m[Kind.FLOW] = workflow(k, Kind.java(p.mc))
        if (p.imported) { if (k == Kind.WEB) m[Kind.CHECK] = SITE_CHECK; return m }
        m[".gitignore"] = "build/\n.gradle/\nnode_modules/\n__pycache__/\n*.apk\n*.jar\nlocal.properties\n"; m["README.md"] = readme(p, k)
        when (k) {
            Kind.ANDROID -> { m["settings.gradle.kts"] = "pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }\ndependencyResolutionManagement { repositories { google(); mavenCentral() } }\nrootProject.name = \"${p.slug}\"\ninclude(\":app\")\n"; m["build.gradle.kts"] = "plugins { id(\"com.android.application\") version \"8.7.3\" apply false }\n"; m["gradle.properties"] = "org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8\nandroid.useAndroidX=false\n"
                m["app/build.gradle.kts"] = "plugins { id(\"com.android.application\") }\nandroid {\n    namespace = \"${p.pkg}\"\n    compileSdk = 35\n    defaultConfig { applicationId = \"${p.pkg}\"; minSdk = 28; targetSdk = 35; versionCode = ${p.version}; versionName = \"1.${p.version}\" }\n    // Niet ondertekend: de telefoon ondertekent met een sleutel die de telefoon nooit verlaat.\n    buildTypes { release { isMinifyEnabled = false } }\n    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }\n    lint { checkReleaseBuilds = false }\n}\n"
                m[Kind.ICON] = ICON_XML; if (MANIFEST !in p.files()) m[MANIFEST] = manifest(p) }
            Kind.PAPER -> { m["settings.gradle.kts"] = "rootProject.name = \"${p.slug}\"\n"; m["gradle.properties"] = "org.gradle.jvmargs=-Xmx1g -Dfile.encoding=UTF-8\n"
                m["build.gradle.kts"] = "plugins { java }\ngroup = \"${p.pkg}\"\nversion = \"1.${p.version}\"\nrepositories { mavenCentral(); maven(\"https://repo.papermc.io/repository/maven-public/\") }\ndependencies { compileOnly(\"io.papermc.paper:paper-api:${p.mc}-R0.1-SNAPSHOT\") }\ntasks.withType<JavaCompile>().configureEach { options.encoding = \"UTF-8\"; options.release.set(${Kind.java(p.mc)}) }\ntasks.jar { archiveFileName.set(\"${p.slug}-1.${p.version}.jar\") }\n" }
            Kind.WEB -> m[Kind.CHECK] = SITE_CHECK
            else -> {}
        }
        return m
    }
    const val MANIFEST = "app/src/main/AndroidManifest.xml"
    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;").replace("'", "\\'").replace("@", "").replace("?", "")
    fun manifest(p: Project) = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n    <application android:label=\"${xml(p.title)}\" android:icon=\"@drawable/ic_launcher\" android:theme=\"@android:style/Theme.Material\" android:allowBackup=\"false\">\n        <activity android:name=\".MainActivity\" android:exported=\"true\">\n            <intent-filter><action android:name=\"android.intent.action.MAIN\"/><category android:name=\"android.intent.category.LAUNCHER\"/></intent-filter>\n        </activity>\n    </application>\n</manifest>\n"
    private fun readme(p: Project, k: Kind) = "# ${p.title}\n\n${p.summary}\n\n" + when (k) { Kind.ANDROID -> "Android-app. Elke push bouwt een APK zonder handtekening via GitHub Actions; JARVIS ondertekent die op de telefoon."; Kind.PAPER -> "Plugin voor Paper ${p.mc}. Zet de JAR in de map `plugins` van je server en start de server opnieuw."; Kind.WEB -> "Website. Open `site/index.html` in een browser of zet de map `site` op je webruimte."; Kind.NODE -> "Nodig: Node.js 22. Starten: `npm install` en daarna `npm start`. Testen: `npm test`."; Kind.PYTHON -> "Nodig: Python 3.13. Starten: `python main.py`" + (if ("requirements.txt" in p.files()) " (eerst `pip install -r requirements.txt`)" else "") + ". Testen: `python -m unittest discover`." } + "\n\nGemaakt met JARVIS.\n"
    private const val ICON_XML = "<vector xmlns:android=\"http://schemas.android.com/apk/res/android\" android:width=\"108dp\" android:height=\"108dp\" android:viewportWidth=\"108\" android:viewportHeight=\"108\">\n    <path android:fillColor=\"#0B110F\" android:pathData=\"M24,0h60a24,24 0,0 1,24 24v60a24,24 0,0 1,-24 24h-60a24,24 0,0 1,-24 -24v-60a24,24 0,0 1,24 -24z\"/>\n    <path android:strokeColor=\"#10B981\" android:strokeWidth=\"7\" android:strokeLineCap=\"round\" android:strokeLineJoin=\"round\" android:pathData=\"M40,34l-18,20l18,20M68,34l18,20l-18,20\"/>\n</vector>\n"
    /** Checks that scripts parse and that every file a page refers to exists. */
    val SITE_CHECK = """
        |// Vaste controle van JARVIS: pagina's, scripts en verwijzingen.
        |import { readdirSync, readFileSync, existsSync, statSync } from 'node:fs';
        |import { join, dirname, resolve, extname, sep } from 'node:path';
        |import { spawnSync } from 'node:child_process';
        |const root = resolve(process.argv[2] ?? 'site'); const skip = new Set(['node_modules', '.git', '.github', 'tools']); const files = [];
        |const walk = d => { for (const e of readdirSync(d, { withFileTypes: true })) if (!skip.has(e.name)) e.isDirectory() ? walk(join(d, e.name)) : files.push(join(d, e.name)); };
        |walk(root); let bad = 0; const fail = (f, m) => { bad++; console.error('error: ' + f.slice(root.length + 1) + ': ' + m); };
        |if (!existsSync(join(root, 'index.html'))) fail(join(root, 'index.html'), 'bestaat niet');
        |for (const f of files) {
        |  const ext = extname(f), text = ['.html', '.css', '.js', '.mjs', '.json'].includes(ext) ? readFileSync(f, 'utf8') : '';
        |  if (ext === '.json') try { JSON.parse(text); } catch (e) { fail(f, e.message); }
        |  if (ext === '.js' || ext === '.mjs') { const r = spawnSync(process.execPath, ['--check', f], { encoding: 'utf8' }); if (r.status) fail(f, r.stderr.split('\n').slice(0, 5).join(' ')); }
        |  const refs = ext === '.html' ? [...text.replace(/<script\b[^>]*>[\s\S]*?<\/script>/gi, m => m.slice(0, m.indexOf('>') + 1)).matchAll(/\b(?:src|href)\s*=\s*["']([^"']+)["']/gi)] : ext === '.css' ? [...text.matchAll(/url\(\s*["']?([^"')]+)["']?\s*\)/gi)] : [];
        |  for (const [, ref] of refs) { if (/^([a-z][a-z0-9+.-]*:|\/\/|#)/i.test(ref)) continue; const clean = decodeURIComponent(ref.split(/[?#]/)[0]); if (!clean) continue; let to = clean.startsWith('/') ? join(root, clean) : resolve(dirname(f), clean); if (to !== root && !to.startsWith(root + sep)) { fail(f, ref + ' ligt buiten de website'); continue; } if (existsSync(to) && statSync(to).isDirectory()) to = join(to, 'index.html'); if (!existsSync(to)) fail(f, ref + ' bestaat niet'); }
        |}
        |if (bad) process.exit(1); console.log(files.length + ' bestanden in orde');
        |""".trimMargin()
}
