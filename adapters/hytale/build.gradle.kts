import java.util.zip.ZipFile

// The Hytale plugin. The server jar is the API: compile-only, never bundled. The game-agnostic core is merged into
// the plugin jar, so server owners install a single file.
val hytaleServerJar = (findProperty("hytaleServerJar") as String?)
    ?: "${System.getenv("APPDATA")}/Hytale/install/release/package/game/latest/Server/HytaleServer.jar"

// CommandDeck's library APIs (conditions, events, loot, bonus, work), compile-only: at run time they come from
// CommandDeck's own jar. Compiled against 1.4.1, the first with loot rules.
// A dev build also takes CommandDeck's 1.4.0+dev builds, which carry 1.4.1's contracts.
val commandDeckJar = (findProperty("commandDeckJar") as String?)
    ?: rootProject.file("../CommandDeck/release/1.4.1/CommandDeck-1.4.1.jar").absolutePath

// CustomAffordances' and Proscenium's APIs (both optional at run time): the mod's newest release, else its ready build.
fun partnerJar(mod: String): Any {
    val dir = rootProject.file("../$mod")
    val release = dir.resolve("release").listFiles { f -> f.isDirectory }?.flatMap { it.listFiles { f -> f.name.endsWith(".jar") }?.toList() ?: emptyList() } ?: emptyList()
    val ready = dir.resolve("playtest/jars").listFiles { f -> f.name.startsWith("$mod-") && f.name.endsWith(".jar") }?.toList() ?: emptyList()
    return (release.ifEmpty { ready }).maxByOrNull { it.lastModified() } ?: dir.resolve("$mod.jar")
}
val customAffordancesJar: Any = (findProperty("customAffordancesJar") as String?) ?: partnerJar("CustomAffordances")
val prosceniumJar: Any = (findProperty("prosceniumJar") as String?) ?: partnerJar("Proscenium")

dependencies {
    "compileOnly"(files(commandDeckJar))
    "compileOnly"(files(customAffordancesJar))
    "compileOnly"(files(prosceniumJar))
    "testImplementation"(files(commandDeckJar))
    "implementation"(project(":core"))
    "implementation"(project(":api"))
    "compileOnly"(files(hytaleServerJar))
    "testImplementation"(files(hytaleServerJar))
}

// The page tests play Field Notes' commands against its layouts and the game's own.
tasks.withType<Test> {
    systemProperty("knowitall.resources", file("src/main/resources").absolutePath)
    systemProperty("knowitall.assets", file(hytaleServerJar).parentFile.resolveSibling("Assets.zip").absolutePath)
    inputs.dir("src/main/resources/Common").withPropertyName("layouts")
    // The game's classes refuse to load with the JVM's own log manager.
    systemProperty("java.util.logging.manager", "com.hypixel.hytale.logger.backend.HytaleLogManager")
}

tasks.named<ProcessResources>("processResources") {
    inputs.property("version", rootProject.version.toString())
    val dev = rootProject.version.toString().contains("dev")
    filesMatching("manifest.json") { expand("version" to rootProject.version.toString(), "commanddeck" to if (dev) ">=1.4.0" else ">=1.4.1") }
}

val pluginJar = tasks.named<Jar>("jar") {
    archiveBaseName.set("KnowItAll")
    destinationDirectory.set(rootProject.layout.buildDirectory.dir("mods"))
    // Other builds' jars go first, a trial release's too: a folder a server loads whole must never hold two
    // copies of one plugin.
    doFirst {
        val keep = archiveFileName.get()
        destinationDirectory.get().asFile.listFiles { f -> f.name.startsWith("KnowItAll-") && f.name.endsWith(".jar") && f.name != keep }
            ?.forEach { it.delete() }
    }
    // A release build skips the record, but an earlier dev build's would still be lying there.
    if (!(rootProject.extra["isReleaseBuild"] as Boolean)) from(rootProject.tasks.named("buildRecord"))
    // Playtest plans (playtest/*.md in the mod folder) ride in dev builds only, where PlaytestGamified finds them.
    from(rootProject.file("LICENSE"))
    if (rootProject.version.toString().contains("dev") && rootProject.file("playtest").isDirectory) {
        inputs.dir(rootProject.file("playtest"))
        from(rootProject.file("playtest")) {
            include("*.md")
            exclude("README.md")
            into("playtest")
        }
    }
    from(project(":core").extensions.getByType<SourceSetContainer>()["main"].output)
    // Test runs only, against a dev build.
    if (!rootProject.version.toString().contains("dev")) exclude("hledjolf/knowitall/hytale/SelfTest*.class")
    from(project(":api").extensions.getByType<SourceSetContainer>()["main"].output)
}

// checkJarContents: the plugin jar holds only KnowItAll's own classes (knowitall.*, hledjolf.knowitall.*), its
// resources and the manifest. Never Hytale classes, tests or sources.
val checkJarContents = tasks.register("checkJarContents") {
    group = "verification"
    description = "Fails if the plugin jar holds anything but KnowItAll's classes, resources and manifest."
    dependsOn(pluginJar)
    val jarFile = pluginJar.flatMap { it.archiveFile }
    inputs.file(jarFile)
    doLast {
        val allowed = listOf(
            Regex("""META-INF/(MANIFEST\.MF)?"""),
            Regex("""manifest\.json"""),
            Regex("""LICENSE"""),
            Regex("""build\.json"""),
            Regex("""playtest/([a-z0-9-]+\.md)?"""),
            Regex("""Common/(UI/(Custom/(KnowItAll/([A-Za-z]+\.ui)?)?)?)?"""),
            Regex("""knowitall/.*"""),
            Regex("""Server/(Languages/(en-US/(knowitall\.lang)?)?)?"""),
            Regex("""Settings/(Hledjolf_KnowItAll\.settings\.json)?"""),
            Regex("""Server/Item/(Items/(KnowItAll/(KnowItAll_[A-Za-z_]+\.json)?)?)?"""),
            Regex("""questgenerator/([a-z0-9-]+\.json)?"""),
            Regex("""hledjolf/"""),
            Regex("""hledjolf/knowitall/.*"""),
        )
        val bad = mutableListOf<String>()
        ZipFile(jarFile.get().asFile).use { z ->
            for (e in z.entries()) {
                if (allowed.none { it.matches(e.name) }) bad.add(e.name)
            }
        }
        if (bad.isNotEmpty()) throw GradleException("Unexpected entries in the plugin jar:\n" + bad.joinToString("\n") { " - $it" })
    }
}
tasks.named("check") { dependsOn(checkJarContents) }
