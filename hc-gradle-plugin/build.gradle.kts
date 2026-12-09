// The `hc` Gradle plugin. It is written in Hot Chocolate (`src/main/hc/HotChocolatePlugin.hotc`) and compiled here by the compiler's own checked-in bootstrap
// (`../selfhost/bootstrap`), so there is no Kotlin or Java source in it: `compileHc` below runs that compiler on it, with the Gradle API on the compiler's `--classpath` so the
// `extern` declarations are checked against the real Gradle classes, and the classes it writes are this module's main output (what `java-gradle-plugin` packages and publishes).
plugins {
    `java-gradle-plugin`
}

// Same reasoning as the root build.gradle.kts -- without this, this subproject falls back to
// Gradle's own defaults (group = the root project's name, version = "unspecified") instead of
// whatever JitPack passed via `-Pgroup`/`-Pversion`.
group = (findProperty("group") as String?) ?: "hc"
// the one version number is in the VERSION file at the top of the repository (JitPack passes the tag with -Pversion instead).
// With nothing passed, Gradle reports the property as "unspecified", not as missing.
version = (findProperty("version") as String?)?.takeIf { it != "unspecified" } ?: file("../VERSION").readText().trim()

repositories {
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    // only for the compiler's `--classpath` below (it reflects over the real Gradle classes); the plugin itself runs inside Gradle, which has them
    compileOnly(localGroovy())
}

// The compiler: the bootstrap seed and the ASM jars it needs.
val hcCompiler by configurations.creating
dependencies {
    hcCompiler("org.ow2.asm:asm:9.7")
    hcCompiler("org.ow2.asm:asm-util:9.7")
    hcCompiler(files("../selfhost/bootstrap"))
}

val hcWork = layout.buildDirectory.dir("hc-compile")
val hcClasses = layout.buildDirectory.dir("hc-classes")

val compileHc = tasks.register<JavaExec>("compileHc") {
    group = "build"
    description = "Compiles the plugin (src/main/hc) with the Hot Chocolate compiler"
    val sourceDir = layout.projectDirectory.dir("src/main/hc")
    inputs.dir(sourceDir)
    inputs.dir(layout.projectDirectory.dir("../selfhost/bootstrap"))
    inputs.dir(layout.projectDirectory.dir("../stdlib"))
    outputs.dir(hcWork)
    classpath = hcCompiler
    mainClass.set("SelfhostCLI")
    workingDir = hcWork.get().asFile
    doFirst {
        // the compiler reads the standard library as `stdlib/<topic>.hotc` beside its working folder, and writes every class there
        delete(hcWork)
        hcWork.get().asFile.mkdirs()
        copy {
            from(layout.projectDirectory.dir("../stdlib"))
            into(hcWork.get().dir("stdlib"))
        }
        args("--classpath", configurations.compileClasspath.get().files.joinToString(File.pathSeparator), sourceDir.asFile.absolutePath)
    }
}

// Only the classes are the plugin (not the stdlib sources the compile copied beside them).
val collectHcClasses = tasks.register<Sync>("collectHcClasses") {
    dependsOn(compileHc)
    from(hcWork) { include("**/*.class") }
    into(hcClasses)
}
sourceSets.main {
    output.dir(mapOf("builtBy" to collectHcClasses), hcClasses)
}

gradlePlugin {
    plugins {
        create("hotChocolate") {
            id = "hc"
            implementationClass = "hc.gradle.HotChocolatePlugin"
        }
    }
}

// Deliberately NOT trying to silence Gradle's "Multiple publications ... will overwrite each
// other" warning here (java-gradle-plugin's own "pluginMaven" publication vs. one JitPack
// injects for the same coordinates) -- two different fix attempts were tried and reverted after
// real JitPack builds (not just local ones) showed each one traded the cosmetic warning for an
// actual regression:
//   1. Applying `maven-publish` explicitly (so JitPack's own early probe sees
//      `publishToMavenLocal` already exists) does silence the warning, but that probe result is
//      also what triggers the *fallback* codepath in JitPack's own build script that correctly
//      packages every module for serving -- skip the fallback and it silently serves only the
//      root project's artifacts, dropping this module's jar/pom entirely from what's published.
//   2. Keeping the fallback active and instead giving "pluginMaven" a distinct artifactId (via
//      `pluginManager.withPlugin("maven-publish") { ... }`, to dodge the actual coordinate
//      collision) fails outright on JitPack specifically: whatever applies `maven-publish` in
//      that fallback path isn't `java-gradle-plugin`'s own internal application, so
//      "pluginMaven" doesn't exist yet when the hook fires -- "Publication with name
//      'pluginMaven' not found", a hard build failure, strictly worse than the warning.
// The warning is real but non-fatal (the build still succeeds, both modules still get
// correctly served under it -- verified via an actual JitPack build.log). Leaving it alone is
// the working state; both silencing attempts are documented here so they aren't retried blind.

// Applies to the compile above too: Gradle's own JDK is what runs it.
java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(17))
    }
}
