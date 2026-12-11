// Packaging a game: `./gradlew packageGame` makes a folder a player can run (and `./gradlew dist` a zip of it) under build/package.
//
// In the game's build.gradle.kts, after the `application` plugin and its dependencies:
//
//     extra["gameTitle"] = "Harmonic Foundry"
//     extra["gameVersion"] = (findProperty("gameVersion") as String?) ?: "0.1.0"      // ./gradlew dist -PgameVersion=1.0.0
//     apply(from = "../HotChocolate/gradle/package.gradle.kts")
//
// On Windows, `./gradlew distExe` makes a real program instead: build/package/<Title>-<version>-windows.zip holding a folder with `<Title>.exe` (with an icon, `extra["gameIcon"]`:
// a .ico file) that runs the game with the Java it carries. See `relaunch_in_app_dir` in the `crash` module for how the .exe starts the game in its own folder. Needs the bundled
// runtime (not -PbundleJre=false) and a JDK with jpackage.
//
// The folder holds `lib` (the game and its libraries), `assets`, a launcher for Windows (`<Title>.bat`) and for Linux and macOS (`<Title>.sh`) that start the game from its own
// folder and, if it stops with an error, say so and point at `crash.log`, a `version.txt` (version, git commit, time: what `build_info()` of the `crash` module reads) and a short
// README.txt. Unless `-PbundleJre=false` it also holds `jre`, a small Java runtime made from the JDK that builds it with only the modules the game needs, so the player needs
// no Java. The libraries are the ones for the machine that builds the package (see the LWJGL natives in the game's build file): a Windows package is made on Windows.

import java.time.Instant

val gameTitle = extra["gameTitle"] as String
val gameVersion = extra["gameVersion"] as String
val launcherName = gameTitle.replace(" ", "")
val bundleJre = (findProperty("bundleJre") as String?) != "false"
val packageRoot = layout.buildDirectory.dir("package")
val folderName = "$launcherName-$gameVersion"
val folderDir = packageRoot.map { it.dir(folderName) }
val appName = project.name

val packageCopy = tasks.register("packageCopy", Copy::class.java) {
    dependsOn("installDist")
    into(folderDir)
    from(layout.buildDirectory.dir("install/$appName/lib")) { into("lib") }
    from(layout.projectDirectory.dir("assets")) { into("assets") }
    doFirst { delete(folderDir) }
}

val packageGame = tasks.register("packageGame") {
    group = "distribution"
    description = "Makes a folder to run the game from (launchers, libraries, assets, version, and a small Java runtime)"
    dependsOn(packageCopy)
    doLast {
        val dir = folderDir.get().asFile
        val app = project.extensions.getByType(JavaApplication::class.java)
        val mainClass = app.mainClass.get()
        val jvmArgs = app.applicationDefaultJvmArgs.filter { !it.contains("startOnFirstThread") }.joinToString(" ")

        var commit = "unknown"
        try {
            val p = ProcessBuilder("git", "rev-parse", "--short", "HEAD").directory(projectDir).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            if (p.waitFor() == 0 && out.isNotEmpty()) commit = out
        } catch (e: Exception) {
        }
        File(dir, "version.txt").writeText("version=$gameVersion\ncommit=$commit\nbuilt=${Instant.now()}\nsource=${projectDir.absolutePath.replace('\\', '/')}\n")

        File(dir, "$launcherName.bat").writeText(
            listOf(
                "@echo off", "setlocal", "cd /d \"%~dp0\"",
                "set \"JAVA=java\"",
                "if exist \"jre\\bin\\java.exe\" set \"JAVA=jre\\bin\\java.exe\"",
                "\"%JAVA%\" $jvmArgs -cp \"lib\\*\" $mainClass %*",
                "set CODE=%ERRORLEVEL%",
                "if not \"%CODE%\"==\"0\" (",
                "  echo.",
                "  echo $gameTitle stopped with an error ^(code %CODE%^).",
                "  if exist crash.log echo Details are in crash.log in this folder: please send it.",
                "  if not defined GAME_NO_PAUSE pause",
                ")",
                "exit /b %CODE%", ""
            ).joinToString("\r\n")
        )
        val sh = File(dir, "$launcherName.sh")
        sh.writeText(
            listOf(
                "#!/bin/sh", "cd \"$(dirname \"$0\")\" || exit 1",
                "JAVA=java", "[ -x jre/bin/java ] && JAVA=jre/bin/java",
                "EXTRA=\"\"", "[ \"$(uname)\" = \"Darwin\" ] && EXTRA=\"-XstartOnFirstThread\"",
                "\"\$JAVA\" \$EXTRA $jvmArgs -cp \"lib/*\" $mainClass \"\$@\"",
                "CODE=\$?",
                "if [ \$CODE -ne 0 ]; then",
                "  echo \"$gameTitle stopped with an error (code \$CODE).\"",
                "  [ -f crash.log ] && echo \"Details are in crash.log in this folder: please send it.\"",
                "fi",
                "exit \$CODE", ""
            ).joinToString("\n")
        )
        sh.setExecutable(true)

        File(dir, "README.txt").writeText(
            "$gameTitle $gameVersion\n\n" +
                "Run $launcherName.bat (Windows) or $launcherName.sh (Linux, macOS) from this folder.\n" +
                (if (bundleJre) "A Java runtime is included (the jre folder); nothing else needs installing.\n" else "Java 17 or newer must be installed.\n") +
                "Saves and settings are written in the saves folder here. If the game stops with an error it writes crash.log here: please send that file.\n"
        )

        if (bundleJre) {
            val javaHome = File(System.getProperty("java.home"))
            val exe = if (System.getProperty("os.name").lowercase().contains("win")) ".exe" else ""
            val jlink = File(javaHome, "bin/jlink$exe")
            val jdeps = File(javaHome, "bin/jdeps$exe")
            if (!jlink.exists() || !jdeps.exists()) throw GradleException("-PbundleJre needs a JDK (jlink and jdeps) to build with: ${javaHome}; use -PbundleJre=false for a package that needs Java installed")
            val jars = File(dir, "lib").listFiles { f -> f.name.endsWith(".jar") }!!.map { it.absolutePath }
            val deps = ProcessBuilder(listOf(jdeps.absolutePath, "--multi-release", "17", "--ignore-missing-deps", "--print-module-deps") + jars).redirectErrorStream(true).start()
            val depText = deps.inputStream.bufferedReader().readText().trim().lines().last()
            if (deps.waitFor() != 0) throw GradleException("jdeps failed: $depText")
            // https needs this one with many servers (Java 21 and older), and jdeps cannot see that it does
            val https = listOf("jdk.crypto.ec").filter { File(javaHome, "jmods/$it.jmod").exists() }
            val modules = (depText.split(",") + listOf("java.base", "java.desktop", "java.logging", "java.management", "jdk.unsupported") + https).filter { it.isNotBlank() }.toSortedSet().joinToString(",")
            val jreDir = File(dir, "jre")
            if (jreDir.exists()) jreDir.deleteRecursively()
            val link = ProcessBuilder(jlink.absolutePath, "--add-modules", modules, "--output", jreDir.absolutePath, "--strip-debug", "--no-header-files", "--no-man-pages", "--compress=2")
                .redirectErrorStream(true).start()
            val linkText = link.inputStream.bufferedReader().readText()
            if (link.waitFor() != 0) throw GradleException("jlink failed: $linkText")
            logger.lifecycle("runtime: $modules")
        }
        logger.lifecycle("packaged $gameTitle $gameVersion in ${dir}")
    }
}

val packageZip = tasks.register("packageZip", Zip::class.java) {
    group = "distribution"
    description = "A zip of the packaged game folder"
    dependsOn(packageGame)
    from(folderDir) { into(folderName) }
    destinationDirectory.set(packageRoot)
    archiveFileName.set("$folderName.zip")
    eachFile {
        if (name.endsWith(".sh") || path.contains("/jre/bin/") || path.contains("/jre/lib/jspawnhelper")) permissions { unix("rwxr-xr-x") }
    }
}

tasks.register("dist") {
    group = "distribution"
    description = "The game packaged as a zip: build/package/<Title>-<version>.zip"
    dependsOn(packageZip)
}

// ---- a Windows program ----

val exeRoot = packageRoot.map { it.dir("exe") }

// Who made it, for the .exe's properties and Windows' Apps list: `extra["gameVendor"]`, `extra["gameCopyright"]` (and, for the installer, `gameDescription` and `gameAboutUrl`).
fun programInfo(): List<String> {
    val info = mutableListOf<String>()
    (project.extra.properties["gameVendor"] as String?)?.let { info.addAll(listOf("--vendor", it)) }
    (project.extra.properties["gameCopyright"] as String?)?.let { info.addAll(listOf("--copyright", it)) }
    return info
}

val packageExe = tasks.register("packageExe") {
    group = "distribution"
    description = "Makes <Title>.exe with the game, its assets and its own Java (Windows; needs a JDK with jpackage)"
    dependsOn(packageGame)
    doLast {
        if (!System.getProperty("os.name").lowercase().contains("win")) throw GradleException("packageExe makes a Windows program: run it on Windows")
        if (!bundleJre) throw GradleException("packageExe needs the bundled Java runtime: do not use -PbundleJre=false")
        val folder = folderDir.get().asFile
        val app = project.extensions.getByType(JavaApplication::class.java)
        val jpackage = File(System.getProperty("java.home"), "bin/jpackage.exe")
        if (!jpackage.exists()) throw GradleException("jpackage was not found in ${System.getProperty("java.home")}: build with a JDK (17 or newer)")
        // jpackage copies the whole of its input folder next to the jars: the libraries, the assets and the version
        val input = File(temporaryDir, "input")
        if (input.exists()) input.deleteRecursively()
        input.mkdirs()
        File(folder, "lib").listFiles { f -> f.name.endsWith(".jar") }!!.forEach { it.copyTo(File(input, it.name)) }
        File(folder, "assets").copyRecursively(File(input, "assets"))
        File(folder, "version.txt").copyTo(File(input, "version.txt"))
        // `extra["bundleHotChocolate"] = true` (the Marshmallow editor): the installed program carries HotChocolate too, in `hc` (the layout of the HotChocolate installer: `lib` with the
        // compiler's jars, `repo` with the `hc` Gradle plugin, `gradle/package.gradle.kts`, `version.txt`), so the projects it makes build with nothing else installed
        if (project.extra.properties["bundleHotChocolate"] == true) {
            val hcDir = (project.extra.properties["hotChocolateDir"] as String?)?.let { File(it) } ?: layout.projectDirectory.dir("../HotChocolate").asFile
            val hcLib = File(hcDir, "build/install/hotchocolate/lib")
            val hcRepo = File(hcDir, "build/installer-repo")
            val pluginDirs = File(hcRepo, "hc/hc-gradle-plugin").listFiles { f -> f.isDirectory }
            if (!File(hcLib, "hotchocolate.jar").exists()) throw GradleException("bundling HotChocolate: ${hcLib} has no hotchocolate.jar (run ./gradlew installDist in $hcDir)")
            if (pluginDirs == null || pluginDirs.isEmpty()) throw GradleException("bundling HotChocolate: the Gradle plugin repository $hcRepo is missing (run ./gradlew packageMsi once in $hcDir, which publishes it)")
            val hcOut = File(input, "hc")
            File(hcOut, "lib").mkdirs()
            hcLib.listFiles { f -> f.name.endsWith(".jar") }!!.forEach { it.copyTo(File(hcOut, "lib/${it.name}")) }
            hcRepo.copyRecursively(File(hcOut, "repo"), true)
            File(hcOut, "gradle").mkdirs()
            File(hcDir, "gradle/package.gradle.kts").copyTo(File(hcOut, "gradle/package.gradle.kts"))
            File(hcOut, "version.txt").writeText("version=bundled\nplugin=${pluginDirs.map { it.name }.sorted().last()}\n")
            // the `hotc` command (the installer puts this folder on the user's PATH): it runs the bundled compiler with the program's own Java, whatever else is installed
            File(hcOut, "hotc.cmd").writeText(
                listOf(
                    "@echo off",
                    "rem HotChocolate on the command line: hotc run <file or folder>. It uses the Java that came with $gameTitle.",
                    "setlocal",
                    "set \"HC_HOME=%~dp0\"",
                    "set \"HC_JAVA=%HC_HOME%..\\..\\runtime\\bin\\java.exe\"",
                    "if not exist \"%HC_JAVA%\" set \"HC_JAVA=java\"",
                    "if \"%~1\"==\"\" goto usage",
                    "\"%HC_JAVA%\" -cp \"%HC_HOME%lib\\*\" SelfhostCLI %*",
                    "exit /b %ERRORLEVEL%",
                    ":usage",
                    "\"%HC_JAVA%\" -cp \"%HC_HOME%lib\\*\" SelfhostCLI --help",
                    "exit /b 0", ""
                ).joinToString("\r\n")
            )
        }
        val dest = exeRoot.get().asFile
        if (dest.exists()) dest.deleteRecursively()
        dest.mkdirs()
        val numeric = gameVersion.takeWhile { it.isDigit() || it == '.' }.ifEmpty { "1.0" }
        val args = mutableListOf(
            jpackage.absolutePath, "--type", "app-image", "--name", gameTitle, "--input", input.absolutePath,
            "--main-jar", "$appName.jar", "--main-class", app.mainClass.get(), "--dest", dest.absolutePath,
            "--runtime-image", File(folder, "jre").absolutePath, "--app-version", numeric,
            "--description", (project.extra.properties["gameDescription"] as String?) ?: gameTitle,
            "--java-options", "-Dgame.relaunch=1", "--java-options", "-Dgame.appdir=\$APPDIR"
        )
        args.addAll(programInfo())
        (project.extra.properties["gameIcon"] as String?)?.let { icon ->
            val iconFile = layout.projectDirectory.file(icon).asFile
            if (iconFile.exists()) { args.add("--icon"); args.add(iconFile.absolutePath) }
        }
        val proc = ProcessBuilder(args).redirectErrorStream(true).start()
        val text = proc.inputStream.bufferedReader().readText()
        if (proc.waitFor() != 0) throw GradleException("jpackage failed: $text")
        File(dest, "$gameTitle/README.txt").writeText(
            listOf(
                "$gameTitle $gameVersion", "",
                "Run \"$gameTitle.exe\". Nothing else needs installing (Java is included).",
                "Windows may say it does not know the program (SmartScreen): choose More info, then Run anyway.",
                "Saves and settings are written in the app folder next to this file. If the game stops with an error it says so, and writes crash.log in the app folder: please send that file.", ""
            ).joinToString("\r\n")
        )
        logger.lifecycle("program: ${File(dest, "$gameTitle/$gameTitle.exe")}")
    }
}

// `./gradlew packageMsi` makes a Windows installer, build/package/msi/<Title>-<version>.msi, installed for the current user only (no administrator needed: into
// %LOCALAPPDATA%\<Title>, with a Start menu entry, a desktop shortcut and an entry in Windows' Apps list). Each run raises the build number (kept in `msi-build-number.txt` in the
// game's folder: keep it out of git), so the installer is a newer version of the one installed and installing it replaces that one. Needs the WiX Toolset 3 (`winget install WiXToolset.WiXToolset`).
val packageMsi = tasks.register("packageMsi") {
    group = "distribution"
    description = "Makes an installer (.msi, for the current user) for the Windows program"
    dependsOn(packageExe)
    doLast {
        val jpackage = File(System.getProperty("java.home"), "bin/jpackage.exe")
        val counter = layout.projectDirectory.file("msi-build-number.txt").asFile
        val build = (if (counter.exists()) counter.readText().trim().toIntOrNull() ?: 0 else 0) + 1
        val parts = gameVersion.takeWhile { it.isDigit() || it == '.' }.split('.').filter { it.isNotEmpty() }
        val numeric = (parts + listOf("0", "0")).take(2).joinToString(".")
        val msiVersion = "$numeric.$build"
        val uuid = (project.extra.properties["gameUpgradeUuid"] as String?) ?: java.util.UUID.nameUUIDFromBytes("PhoenixVineDigital:$gameTitle".toByteArray()).toString()
        val dest = packageRoot.get().dir("msi").asFile
        dest.mkdirs()
        dest.listFiles { f -> f.name.endsWith(".msi") }?.forEach { it.delete() }
        val image = File(exeRoot.get().asFile, gameTitle)
        // (the version the installed program reports, with the build number)
        val versionFile = File(image, "app/version.txt")
        versionFile.writeText(versionFile.readText().replace(Regex("(?m)^version=.*$"), "version=$msiVersion"))
        val more = programInfo().toMutableList()
        more.addAll(listOf("--description", (project.extra.properties["gameDescription"] as String?) ?: gameTitle))
        (project.extra.properties["gameAboutUrl"] as String?)?.let { more.addAll(listOf("--about-url", it)) }
        (project.extra.properties["gameIcon"] as String?)?.let { icon ->
            val iconFile = layout.projectDirectory.file(icon).asFile
            if (iconFile.exists()) more.addAll(listOf("--icon", iconFile.absolutePath))
        }
        val args = listOf(
            jpackage.absolutePath, "--type", "msi", "--app-image", image.absolutePath, "--name", gameTitle, "--app-version", msiVersion,
            "--dest", dest.absolutePath, "--win-per-user-install", "--win-menu", "--win-menu-group", gameTitle, "--win-shortcut", "--win-upgrade-uuid", uuid
        ) + more
        fun makeMsi(more: List<String>) {
            val proc = ProcessBuilder(args + more).redirectErrorStream(true).start()
            val text = proc.inputStream.bufferedReader().readText()
            if (proc.waitFor() != 0) throw GradleException("jpackage could not make the installer (it needs the WiX Toolset 3: winget install WiXToolset.WiXToolset): $text")
        }
        if (File(image, "app/hc/hotc.cmd").exists()) {
            // the program carries HotChocolate: the installer adds its `app\hc` folder (with the `hotc` command) to the user's PATH. jpackage has no such option: make its installer
            // definition once, add a component that appends the folder to PATH, and make the installer again with that definition
            val temp1 = File(temporaryDir, "temp1")
            val temp2 = File(temporaryDir, "temp2")
            if (temp1.exists()) temp1.deleteRecursively()
            if (temp2.exists()) temp2.deleteRecursively()
            makeMsi(listOf("--temp", temp1.absolutePath))
            File(dest, "$gameTitle-$msiVersion.msi").delete()
            val wxs = File(temp1, "config/main.wxs").readText()
            val component = """    <DirectoryRef Id="TARGETDIR">
      <Component Id="HotcCommandLine" Guid="b4e2d7a1-6c35-4f08-9a1e-5d3c8b7f2e64">
        <RegistryValue Root="HKCU" Key="Software\PhoenixVineDigital\${gameTitle}" Name="hotc" Type="integer" Value="1" KeyPath="yes"/>
        <Environment Id="HotcPathEntry" Name="PATH" Value="[INSTALLDIR]app\hc" Action="set" Part="last" Permanent="no" System="no"/>
      </Component>
    </DirectoryRef>

"""
            val feature = "    <Feature Id=\"DefaultFeature\""
            val files = "      <ComponentGroupRef Id=\"Files\"/>"
            if (!wxs.contains(feature) || !wxs.contains(files)) throw GradleException("this jpackage makes an installer definition the PATH entry does not fit: check package.gradle.kts")
            val resources = File(temporaryDir, "res")
            resources.mkdirs()
            File(resources, "main.wxs").writeText(wxs.replace(feature, component + feature).replace(files, files + "\n      <ComponentRef Id=\"HotcCommandLine\"/>"))
            makeMsi(listOf("--resource-dir", resources.absolutePath, "--temp", temp2.absolutePath))
        } else makeMsi(listOf())
        counter.writeText("$build")
        logger.lifecycle("installer: ${File(dest, "$gameTitle-$msiVersion.msi")}")
    }
}

val packageExeZip = tasks.register("packageExeZip", Zip::class.java) {
    group = "distribution"
    description = "A zip of the Windows program folder"
    dependsOn(packageExe)
    from(exeRoot)
    destinationDirectory.set(packageRoot)
    archiveFileName.set("$folderName-windows.zip")
}

tasks.register("distExe") {
    group = "distribution"
    description = "The game as a Windows program in a zip: build/package/<Title>-<version>-windows.zip"
    dependsOn(packageExeZip)
}
