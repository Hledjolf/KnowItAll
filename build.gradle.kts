// KnowItAll: a game-agnostic core plus one adapter per game (MOD-FOLDER-STANDARD.md, "The core and adapter split").
// core/ is plain Java compiled for Java 17; adapters/hytale/ is the Hytale plugin on Java 25.
plugins { base }

val releaseVersion = "1.0.3"

// ---- Dev build version.
// An unreleased build is <releaseVersion>+dev.<commit count>, worked out from git when the build runs; nothing is
// stored. The commit, whether it's dirty, and the build time go in build.json inside the jar. Outside a git
// checkout the version is <releaseVersion>+dev.
// Dirty means uncommitted changes to tracked files; untracked files don't count, nor two that aren't in the jar:
// the playtest notes' ready line, and docs/commands.json.
val isReleaseBuild = hasProperty("releaseBuild")
fun git(vararg args: String): String? = try {
    val p = ProcessBuilder("git", *args).directory(rootDir).redirectErrorStream(false).start()
    val out = p.inputStream.bufferedReader().readText().trim()
    if (p.waitFor() == 0) out else null
} catch (e: Exception) { null }
val devCount = git("rev-list", "--count", "HEAD")
val devCommit = git("rev-parse", "--short", "HEAD")
val devDirty = git("status", "--porcelain", "--untracked-files=no", "--", ".", ":(exclude)PLAY" + "TEST.md", ":(exclude)docs/commands.json")
    ?.isNotEmpty() ?: false
version = if (isReleaseBuild) releaseVersion else if (devCount == null) "$releaseVersion+dev" else "$releaseVersion+dev.$devCount"
extra["isReleaseBuild"] = isReleaseBuild
extra["devDirty"] = devDirty
extra["devCommit"] = devCommit
extra["jarVersion"] = version.toString()
fun jsonText(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
// The build record without its tests; the ready step adds them to the frozen copy.
fun buildRecordText(tests: String?) = "{\"version\": ${jsonText(version.toString())}, \"commit\": ${jsonText(devCommit ?: "unknown")}, " +
    "\"dirty\": $devDirty, \"built\": ${jsonText(java.time.OffsetDateTime.now().withNano(0).toString())}" +
    (if (tests != null) ", \"tests\": $tests" else "") + "}\n"
extra["buildRecordText"] = { tests: String? -> buildRecordText(tests) }
val buildRecord = tasks.register("buildRecord") {
    description = "Writes build.json (version, commit, dirty, built) for the dev jar."
    val out = layout.buildDirectory.dir("build-record")
    inputs.property("version", version.toString())
    inputs.property("commit", devCommit ?: "unknown")
    inputs.property("dirty", devDirty)
    outputs.dir(out)
    onlyIf { !isReleaseBuild }
    doLast { out.get().file("build.json").asFile.writeText(buildRecordText(null)) }
}
// ---- end of the dev build version block

subprojects {
    if (path == ":probe") return@subprojects
    version = rootProject.version
    apply(plugin = "java")
    repositories { mavenCentral() }

    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(25))
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all,-serial", "-Werror"))
    }

    dependencies {
        "testImplementation"("org.junit.jupiter:junit-jupiter:5.11.4")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher:1.11.4")
    }
    tasks.withType<Test> {
        useJUnitPlatform()
        systemProperty("knowitall.tests", rootProject.file("tests").absolutePath)
        // The ecosystem's reference data, beside this folder, for conformance cases (skipped when it isn't there).
        systemProperty("knowitall.reference", (rootProject.findProperty("referenceDir") as String?)
            ?: rootProject.file("../UtilityModEcosystem/reference/hytale/generated").absolutePath)
        inputs.files(rootProject.fileTree("tests"), rootProject.fileTree("docs/examples")).withPropertyName("testCases")
        testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
}

// ---------------------------------------------------------------------------------------------------------
// checkAdapterBoundary: core/ is game-agnostic and keeps to the portable subset (MOD-FOLDER-STANDARD.md): no game
// API, no reflection; main code imports only knowitall.*, the api (hledjolf.knowitall.api.*), java.lang and java.util (not java.util.concurrent,
// java.util.regex or java.util.Random), and makes no hidden regex calls.
// ---------------------------------------------------------------------------------------------------------
val checkAdapterBoundary = tasks.register("checkAdapterBoundary") {
    group = "verification"
    description = "Fails if any file under core/ uses a game API, reflection or a class off the allow-list."
    val sources = fileTree("core") { include("**/*.java"); exclude("build/**") } + fileTree("api") { include("**/*.java"); exclude("build/**") }
    val main = fileTree("core/src/main") { include("**/*.java") } + fileTree("api/src/main") { include("**/*.java") }
    inputs.files(sources)
    val root = projectDir
    doLast {
        val banned = listOf("com.hypixel", "java.lang.reflect", "getDeclaredField", "getDeclaredMethod", "Class.forName")
        val offenders = sources.files.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> banned.any { l.contains(it) } }
                .map { (i, l) -> " - ${f.relativeTo(root)}:${i + 1}: ${l.trim()}" }
        }
        val outside = Regex("""\bjava\.(?!util\.|lang\.)[a-z]+|\bjavax?\.util\.(concurrent|regex)\b|\bjava\.util\.(Random|Scanner)\b|\bjava\.math\b""")
        val importLine = Regex("""^import\s+(static\s+)?([\w.]+)""")
        val regexCalls = Regex("""\.(matches|split|replaceAll|replaceFirst)\(|\bPattern\.""")
        val allowed = main.files.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) ->
                val imp = importLine.find(l.trim())?.groupValues?.get(2)
                (imp != null && !imp.startsWith("knowitall.") && !imp.startsWith("hledjolf.knowitall.api.") && !imp.startsWith("java.util.") && !imp.startsWith("java.lang."))
                    || outside.containsMatchIn(l) || regexCalls.containsMatchIn(l)
            }.map { (i, l) -> " - ${f.relativeTo(root)}:${i + 1}: ${l.trim()}" }
        }
        val all = offenders + allowed
        if (all.isNotEmpty()) throw GradleException("Game API, reflection or a class off the allow-list in core:\n" + all.joinToString("\n"))
    }
}

// checkAdapterIsolation: an adapter depends on core, never on another adapter (MOD-FOLDER-STANDARD.md,
// "Several games in one mod").
val checkAdapterIsolation = tasks.register("checkAdapterIsolation") {
    group = "verification"
    description = "Fails if an adapter's build names another adapter."
    val scripts = fileTree("adapters") { include("*/build.gradle.kts") }
    inputs.files(scripts)
    doLast {
        val bad = scripts.files.flatMap { f ->
            val own = f.parentFile.name
            Regex("""project\(":adapters:([\w-]+)"\)""").findAll(f.readText()).map { it.groupValues[1] }
                .filter { it != own }.map { " - adapters/$own depends on adapters/$it" }.toList()
        }
        if (bad.isNotEmpty()) throw GradleException("Adapters depending on other adapters:\n" + bad.joinToString("\n"))
    }
}
tasks.named("check") { dependsOn(checkAdapterBoundary, checkAdapterIsolation) }
project(":core").tasks.named("check") { dependsOn(checkAdapterBoundary) }
project(":core").tasks.named("compileJava") { dependsOn(checkAdapterBoundary) }

evaluationDependsOn(":adapters:hytale")
val hytaleJar = project(":adapters:hytale").tasks.named<Jar>("jar")

// ---------------------------------------------------------------------------------------------------------
// What's published: the sources that build and install the mod, and the formats other mods use. Everything else here
// stays private. checkNoPrivateRefs fails if a published file names the author, a path on the build machine, the private
// material or a message id; its words are put together from parts, so this file doesn't match itself.
// ---------------------------------------------------------------------------------------------------------
val publishedRoots = listOf("api/src/main", "core/src/main", "adapters/hytale/src/main", "gradle", "docs/examples")
val publishedFiles = listOf("build.gradle.kts", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat", "api/build.gradle.kts",
    "core/build.gradle.kts", "adapters/hytale/build.gradle.kts", "LICENSE", "README.md", "CHANGELOG.md", ".gitattributes", "docs/SIDECAR.md", "docs/API.md")
/** The self-test: dev builds only. */
fun unpublished(path: String) = path.substringAfterLast('/').startsWith("SelfTest")
fun publishedSet(): List<File> = publishedFiles.map { File(projectDir, it) }.filter { it.isFile } +
    publishedRoots.flatMap { r -> File(projectDir, r).walkTopDown().filter { it.isFile && !unpublished(it.invariantSeparatorsPath) }.toList() }

val checkNoPrivateRefs = tasks.register("checkNoPrivateRefs") {
    group = "verification"
    description = "Fails if a published file names the author, a local path, the private notes or a message id."
    doLast {
        val words = listOf(Regex("""\b""" + "J" + """im\b""", RegexOption.IGNORE_CASE), Regex("lue" + "bke", RegexOption.IGNORE_CASE),
            Regex("""[A-Z]:[\\/](Tools|Users|GitHubRepos)"""), Regex("""\b""" + "com" + """ms[\\/]"""), Regex("""\b""" + "des" + """ign[\\/]"""),
            Regex("CLA" + """UDE\.md"""), Regex("PLAY" + """TEST\.md"""), Regex("""\b[A-Z]{2,3}-[DCU]?C?[0-9]{2,3}\b"""))
        val textExt = setOf("java", "json", "md", "txt", "kts", "properties", "ui", "lang", "bat", "")
        val hits = publishedSet().filter { it.extension.lowercase() in textExt }.flatMap { f ->
            f.readLines(Charsets.UTF_8).withIndex().filter { (_, l) -> words.any { it.containsMatchIn(l) } }
                .map { (i, l) -> " - ${f.relativeTo(projectDir).invariantSeparatorsPath}:${i + 1}: ${l.trim().take(160)}" }
        }
        if (hits.isNotEmpty()) throw GradleException("Published files name private material (${hits.size}):\n" + hits.joinToString("\n"))
    }
}
tasks.named("check") { dependsOn(checkNoPrivateRefs) }

// exportPublic: copies the published set to build/public/, the tree the public repository is made from.
tasks.register<Sync>("exportPublic") {
    group = "distribution"
    description = "Copies only the published files to build/public/ (the public repository's tree)."
    dependsOn(checkNoPrivateRefs)
    into(layout.buildDirectory.dir("public"))
    from(projectDir) {
        include(publishedFiles)
        publishedRoots.forEach { include("$it/**") }
        exclude { unpublished(it.name) }
    }
    from(projectDir) {
        include(".gitignore-public")
        rename { ".gitignore" }
    }
    // Gradle leaves .gitattributes out of copies by default, so it's copied by hand.
    val target = layout.buildDirectory.dir("public")
    doLast { File(projectDir, ".gitattributes").copyTo(target.get().file(".gitattributes").asFile, overwrite = true) }
}

// ---------------------------------------------------------------------------------------------------------
// release: `gradlew --no-daemon release` runs the build again as version <releaseVersion> (no +dev), runs check on it,
// verifies the jar, and puts the upload files into release/<version>/: the jar, and a zip with the jar, README.md, LICENSE
// and CHANGELOG.md. -PreleaseTo=<folder> puts them elsewhere, to try it out.
// ---------------------------------------------------------------------------------------------------------
tasks.register<GradleBuild>("release") {
    group = "distribution"
    description = "Builds and checks version $releaseVersion and puts the jar and the zip in release/$releaseVersion/."
    dir = projectDir
    tasks = listOf("check", "releaseFiles")
    startParameter.projectProperties = gradle.startParameter.projectProperties + mapOf("releaseBuild" to "true")
}
val releaseDir = file((findProperty("releaseTo") as String?) ?: "release/$releaseVersion")

// checkReleaseJar: the jar says the release version, carries the license, and has nothing of development in it.
val checkReleaseJar = tasks.register("checkReleaseJar") {
    group = "verification"
    description = "Fails if the release jar has the wrong version, no LICENSE, or development files."
    dependsOn(hytaleJar)
    val jarFile = hytaleJar.flatMap { it.archiveFile }
    val expected = version.toString()
    doLast {
        if (!isReleaseBuild) throw GradleException("checkReleaseJar runs only in a release build (gradlew release)")
        java.util.zip.ZipFile(jarFile.get().asFile).use { zf ->
            val names = zf.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
            for (n in listOf("LICENSE", "manifest.json", "knowitall/vanilla.json", "hledjolf/knowitall/hytale/KnowItAllPlugin.class", "hledjolf/knowitall/api/KnowItAll.class")) {
                if (n !in names) throw GradleException("The release jar has no $n")
            }
            val extra = names.filter { it.startsWith("playtest/") || it == "build.json" || unpublished(it) }
            if (extra.isNotEmpty()) throw GradleException("The release jar has development files:\n" + extra.joinToString("\n") { " - $it" })
            val manifest = zf.getInputStream(zf.getEntry("manifest.json")).readBytes().toString(Charsets.UTF_8)
            if (!Regex(""""Version"\s*:\s*"${Regex.escape(expected)}"""").containsMatchIn(manifest)) throw GradleException("manifest.json does not say Version $expected")
        }
    }
}
val releaseZip = tasks.register<Zip>("releaseZip") {
    dependsOn(checkReleaseJar)
    archiveFileName.set("KnowItAll-$version.zip")
    destinationDirectory.set(releaseDir)
    from(hytaleJar)
    from(layout.projectDirectory) { include("README.md", "LICENSE", "CHANGELOG.md") }
}
tasks.register<Copy>("releaseFiles") {
    group = "distribution"
    description = "Copies the checked release jar and makes the zip. Run through gradlew release."
    dependsOn(checkReleaseJar, releaseZip)
    mustRunAfter("check")
    from(hytaleJar)
    into(releaseDir)
}

val privateSteps = file("tools/private.gradle.kts")
if (privateSteps.isFile) apply(from = privateSteps)
