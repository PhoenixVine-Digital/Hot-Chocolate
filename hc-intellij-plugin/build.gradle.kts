plugins {
    kotlin("jvm") version "1.9.24"
    id("org.jetbrains.intellij.platform") version "2.1.0"
}

group = (findProperty("group") as String?) ?: "hc"
// the one version number is in the VERSION file at the top of the repository (JitPack passes the tag with -Pversion instead).
// With nothing passed, Gradle reports the property as "unspecified", not as missing.
version = (findProperty("version") as String?)?.takeIf { it != "unspecified" } ?: file("../VERSION").readText().trim()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity("2023.3.6")
        instrumentationTools()
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
        // LightJavaCodeInsightFixtureTestCase, for tests that need real Java classes (go-to-definition into `extern` bindings)
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Plugin.Java)
        // Needed for the Debug configuration: HotChocolate compiles to real JVM bytecode and runs
        // under a real `java` process, so debugging it IS a real Java/JDWP debugging session --
        // `RemoteConnection`/`RemoteState`/`PositionManager` (this plugin's own hook for mapping a
        // JVM class+line back to `.hotc` source) all live in the bundled Java plugin, not the base
        // platform, the same dependency Kotlin/Groovy/Scala's own plugins take for the identical
        // reason (reusing the platform's already-correct JVM debugger rather than writing a raw
        // JDWP client from scratch).
        bundledPlugin("com.intellij.java")
    }
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("org.junit.vintage:junit-vintage-engine:5.10.2")
}

tasks.test {
    useJUnitPlatform()
    // one line per finished test with its time, so a slow one shows while the run is still going (`-PslowTests=10` prints only tests over 10 seconds)
    val slowSeconds = (project.findProperty("slowTests") as String?)?.toDouble() ?: 0.0
    afterTest(KotlinClosure2<TestDescriptor, TestResult, Unit>({ d, r ->
        val secs = (r.endTime - r.startTime) / 1000.0
        if (secs >= slowSeconds) println("TESTTIME %7.1fs %s > %s".format(secs, d.className?.substringAfterLast('.'), d.name))
    }))
}

intellijPlatform {
    pluginConfiguration {
        id.set("com.hotchocolate.intellij")
        name.set("HotChocolate")
        version.set(project.version.toString())
        description.set("Syntax highlighting, formatting, and quick documentation for the HotChocolate (.hotc) language.")
        vendor {
            name.set("HotChocolate")
        }
        ideaVersion {
            sinceBuild.set("233")
            // Explicit EMPTY string, not just an omitted call -- the Gradle plugin's own
            // `patchPluginXml` task defaults `untilBuild` to "<sinceBuild major>.*" (233.*) when
            // this is left unset entirely, which is what caused BOTH real install failures so
            // far: first a stale hardcoded "252.*" rejecting a 253 IDE, then this same
            // auto-defaulted "233.*" rejecting the exact same 253 IDE from the other direction.
            // An explicit empty string is what actually tells the platform "no upper bound" --
            // nothing this plugin does (lexer-only highlighting/formatting, a hand-rolled
            // `PsiBuilder` parser, text-scanning tooltips/hints) leans on internal platform API
            // shapes that tend to break across releases the way real inspection/intention APIs
            // sometimes do, so there's no principled upper bound to set at all.
            untilBuild.set("")
        }
    }
}

kotlin {
    jvmToolchain(17)
}

// ---------------------------------------------------------------------------------------------------------
// The compiler front end, in the plugin.
//
// The plugin used to carry its own hand-written Kotlin lexer / parser / checker, which lagged the language
// (valid code flagged as errors). Instead the IDE now asks the REAL compiler front end what is wrong:
// `selfhost/` (lexer, parser, checker, `Analyze.hotc`'s non-throwing `analyze_sources`) is compiled by the
// checked-in bootstrap compiler TOGETHER with `src/main/hotc` (the IntelliJ-facing glue, itself written in
// Hot Chocolate -- `HcCompilerAnnotator` implements the platform's `Annotator` interface directly) into one
// set of classes under the package `hc.intellij.front`, bundled into the plugin jar together with the stdlib
// sources the front end reads when a program says `use ...;` (`Driver.hotc`'s `read_source_file` falls back
// to the classpath when there is no `./stdlib` on disk -- the IDE's working directory is not a checkout).
// ---------------------------------------------------------------------------------------------------------
val hcRoot = rootProject.projectDir
val hcFrontEndDir = layout.buildDirectory.dir("hc-frontend")

val hcCompilerRuntime by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}
dependencies {
    hcCompilerRuntime("org.ow2.asm:asm:9.7")
    hcCompilerRuntime("org.ow2.asm:asm-util:9.7")
    // The compiled front end contains the compiler's class-file writer, which links against ASM -- so the classes
    // that hold it cannot even be inspected reflectively without ASM on the classpath. Bundle it with the plugin
    // (the plugin class loader prefers its own libraries) instead of relying on whatever the IDE happens to ship.
    implementation("org.ow2.asm:asm:9.7")
    implementation("org.ow2.asm:asm-util:9.7")
}

val stageHcFrontEndSources = tasks.register<Sync>("stageHcFrontEndSources") {
    into(hcFrontEndDir.map { it.dir("stage/HcFrontEnd") })
    from(hcRoot.resolve("selfhost")) {
        include("Driver*.hotc", "Analyze.hotc", "ast/**", "types/**", "lexer/**", "parser/**", "checker/**", "codegen/**")
    }
    from("src/main/hotc")
}

val stageHcFrontEndStdlib = tasks.register<Sync>("stageHcFrontEndStdlib") {
    from(hcRoot.resolve("stdlib")) { include("*.hotc") }
    into(hcFrontEndDir.map { it.dir("classes/stdlib") })
    // the list of topics, for the editor to read the bundled stdlib back out of the jar (a jar cannot be listed like a folder)
    doLast {
        val dir = hcFrontEndDir.get().dir("classes/stdlib").asFile
        File(dir, "index.txt").writeText(dir.listFiles { f -> f.name.endsWith(".hotc") }!!.map { it.name }.sorted().joinToString("\n"))
    }
}

val buildHcFrontEnd = tasks.register<JavaExec>("buildHcFrontEnd") {
    group = "build"
    description = "Compiles the Hot Chocolate compiler front end + the IntelliJ glue (src/main/hotc) into hc.intellij.front."
    dependsOn(stageHcFrontEndSources, stageHcFrontEndStdlib)
    classpath = files(hcRoot.resolve("selfhost/bootstrap"), hcCompilerRuntime)
    mainClass.set("SelfhostCLI")
    workingDir = hcFrontEndDir.get().dir("classes").asFile
    args("--package", "hc.intellij.front", hcFrontEndDir.get().dir("stage/HcFrontEnd").asFile.absolutePath)
    // Declared so Gradle re-runs the compile when the front-end sources, the stdlib or the bootstrap compiler change
    // (a task with outputs but no inputs would be considered up to date forever).
    inputs.dir(hcFrontEndDir.map { it.dir("stage/HcFrontEnd") })
    inputs.dir(hcFrontEndDir.map { it.dir("classes/stdlib") })
    inputs.dir(hcRoot.resolve("selfhost/bootstrap"))
    outputs.dir(hcFrontEndDir.map { it.dir("classes") })
    doFirst { workingDir.mkdirs() }
}

sourceSets.main {
    output.dir(mapOf("builtBy" to buildHcFrontEnd), hcFrontEndDir.map { it.dir("classes") })
}
