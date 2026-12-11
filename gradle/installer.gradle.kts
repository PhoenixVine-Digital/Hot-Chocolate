// `./gradlew packageMsi` makes an installer for HotChocolate itself: build/installer/HotChocolate-<version>.msi. It installs for the whole machine (Windows asks for an
// administrator), into `Program Files\HotChocolate` unless another folder is chosen, the way a Java kit does: the compiler and the standard library (both in hotchocolate.jar), a Java runtime of its own (so Java need not be installed), and a `hotc` command
// that is added to the system PATH (`hotc run hello.hotc` in a new terminal). It is listed in Windows' Apps list and installing a newer one replaces it.
//
// Each run raises the build number (kept in `msi-build-number.txt` here, not in git), so the installer is a newer version of the one installed. Needs the WiX Toolset 3
// (`winget install WiXToolset.WiXToolset`, once) and a JDK with jpackage and jlink.
//
// It also carries what a game project's Gradle build needs, so no checkout of this repository is needed to build one: `app/lib` (the compiler's jars, which is the plugin's
// `compilerHome`), `app/gradle/package.gradle.kts` (what makes a game's .exe and zip) and `app/repo` (a Maven repository holding the `hc` Gradle plugin, which the project's `settings.gradle.kts` names). `HOTCHOCOLATE_HOME` is set to the `app` folder.

val installerDir = layout.buildDirectory.dir("installer")
val pluginRepo = layout.buildDirectory.dir("installer-repo")
val pluginVersion = "0.1.0"

// The Gradle plugin is published into a folder from here, and only when this installer is being made: the plugin's own build file is also built by JitPack, which breaks if
// `maven-publish` is applied there (see the note in hc-gradle-plugin/build.gradle.kts).
val makingInstaller = gradle.startParameter.taskNames.any { it == "packageMsi" || it.endsWith(":packageMsi") }
if (makingInstaller) {
    project(":hc-gradle-plugin").apply(plugin = "maven-publish")
    // (the plugin's own build takes its version from a property that is "unspecified" in a plain build: a games' settings names this one)
    project(":hc-gradle-plugin").afterEvaluate { group = "hc"; version = pluginVersion }
    project(":hc-gradle-plugin").extensions.configure<PublishingExtension> {
        repositories { maven { name = "installer"; url = uri(pluginRepo) } }
    }
}

tasks.register("packageMsi") {
    group = "distribution"
    description = "Makes an installer (.msi, for the whole machine) with the compiler, its own Java and the hotc command"
    dependsOn("installDist")
    if (makingInstaller) dependsOn(":hc-gradle-plugin:publishAllPublicationsToInstallerRepository")
    doLast {
        if (!System.getProperty("os.name").lowercase().contains("win")) throw GradleException("packageMsi makes a Windows installer: run it on Windows")
        val javaHome = File(System.getProperty("java.home"))
        val jpackage = File(javaHome, "bin/jpackage.exe")
        val jlink = File(javaHome, "bin/jlink.exe")
        if (!jpackage.exists() || !jlink.exists()) throw GradleException("jpackage and jlink were not found in $javaHome: build with a JDK (17 or newer)")

        val counter = layout.projectDirectory.file("msi-build-number.txt").asFile
        val build = (if (counter.exists()) counter.readText().trim().toIntOrNull() ?: 0 else 0) + 1
        // major.minor from the VERSION file; the last number is the build counter, so each installer is newer than the one before
        val msiVersion = rootProject.file("VERSION").readText().trim().split(".").take(2).joinToString(".") + ".$build"

        val work = temporaryDir
        work.deleteRecursively()
        work.mkdirs()
        fun run(args: List<String>, what: String): String {
            val proc = ProcessBuilder(args).redirectErrorStream(true).start()
            val text = proc.inputStream.bufferedReader().readText()
            if (proc.waitFor() != 0) throw GradleException("$what failed: $text")
            return text
        }

        // the program: the jars (the compiler, which carries the standard library) and the `hotc` command beside them
        val input = File(work, "in")
        input.mkdirs()
        layout.buildDirectory.dir("install/hotchocolate/lib").get().asFile.listFiles { f -> f.name.endsWith(".jar") }!!.forEach { it.copyTo(File(input, it.name)) }
        File(input, "hotc-shell.cmd").writeText(
            listOf(
                "@echo off",
                "title HotChocolate",
                "set \"PATH=%~dp0;%PATH%\"",
                "echo HotChocolate %*",
                "echo.",
                "call \"%~dp0hotc.cmd\" --help",
                "echo.", ""
            ).joinToString("\r\n")
        )
        File(input, "hotc.cmd").writeText(
            listOf(
                "@echo off",
                "rem HotChocolate on the command line: hotc run <file or folder>. It uses the Java that came with it, whatever else is installed.",
                "setlocal",
                "set \"HC_APP=%~dp0\"",
                "set \"HC_ROOT=%HC_APP%..\"",
                "set \"PATH=%HC_ROOT%\\runtime\\bin;%PATH%\"",
                "if \"%~1\"==\"\" goto usage",
                "\"%HC_ROOT%\\runtime\\bin\\java.exe\" -cp \"%HC_APP%*\" SelfhostCLI %*",
                "exit /b %ERRORLEVEL%",
                ":usage",
                "\"%HC_ROOT%\\runtime\\bin\\java.exe\" -cp \"%HC_APP%*\" SelfhostCLI --help",
                "exit /b 0", ""
            ).joinToString("\r\n")
        )
        val libDir = File(input, "lib")
        libDir.mkdirs()
        input.listFiles { f -> f.name.endsWith(".jar") }!!.forEach { it.copyTo(File(libDir, it.name)) }
        pluginRepo.get().asFile.copyRecursively(File(input, "repo"), true)
        File(input, "gradle").mkdirs()
        layout.projectDirectory.file("gradle/package.gradle.kts").asFile.copyTo(File(input, "gradle/package.gradle.kts"))
        // the license goes with the program; the installer's license page shows it and the runtime exception together
        val licenseText = File(work, "license.txt")
        licenseText.writeText(rootProject.file("LICENSE-EXCEPTION.md").readText() + "\n\n" + rootProject.file("LICENSE").readText())
        for (name in listOf("LICENSE", "LICENSE-EXCEPTION.md", "TRADEMARKS.md")) rootProject.file(name).copyTo(File(input, name))
        File(input, "version.txt").writeText("version=$msiVersion\nplugin=$pluginVersion\nsource=${projectDir.absolutePath.replace('\\', '/')}\n")

        // the Java: everything of the standard library, as programs may use any of it through `extern`
        val jre = File(work, "jre")
        run(listOf(jlink.absolutePath, "--add-modules", "java.se,jdk.unsupported,jdk.jfr", "--output", jre.absolutePath, "--strip-debug", "--no-header-files", "--no-man-pages", "--compress=2"), "jlink")

        val out = installerDir.get().asFile
        out.mkdirs()
        out.listFiles { f -> f.name.endsWith(".msi") }?.forEach { it.delete() }
        val uuid = java.util.UUID.nameUUIDFromBytes("PhoenixVineDigital:HotChocolate".toByteArray()).toString()
        fun jpackageArgs(vararg more: String) = listOf(
            jpackage.absolutePath, "--type", "msi", "--input", input.absolutePath, "--main-jar", "hotchocolate.jar", "--main-class", "SelfhostCLI",
            "--name", "HotChocolate", "--description", "HotChocolate: the language, its compiler and its standard library", "--win-console",
            "--runtime-image", jre.absolutePath, "--app-version", msiVersion, "--win-dir-chooser", "--win-upgrade-uuid", uuid,
            // what Windows shows in its Apps list and in the program file's properties
            "--vendor", "PhoenixVine Digital", "--copyright", "Copyright (c) 2026 Connor Smith",
            "--icon", rootProject.file("assets/logo.ico").absolutePath, "--license-file", licenseText.absolutePath,
            "--about-url", "https://github.com/PhoenixVine-Digital/Hot-Chocolate",
            "--win-help-url", "https://github.com/PhoenixVine-Digital/Hot-Chocolate/blob/HEAD/docs/TUTORIAL.md"
        ) + more.toList()

        // jpackage's installer has no PATH entry: make its definition once, add one (a component that appends the program's `app` folder to the system PATH), and make it again with that
        val temp1 = File(work, "temp1")
        run(jpackageArgs("--temp", temp1.absolutePath, "--dest", File(work, "first").absolutePath), "jpackage")
        val wxs = File(temp1, "config/main.wxs").readText()
        val component = """    <DirectoryRef Id="TARGETDIR">
      <Component Id="HcCommandLine" Guid="7d1a8c52-3f0b-4e55-8c7a-1b2f6a9d4e10">
        <RegistryValue Root="HKLM" Key="Software\PhoenixVineDigital\HotChocolate" Name="installed" Type="integer" Value="1" KeyPath="yes"/>
        <Environment Id="HcPathEntry" Name="PATH" Value="[INSTALLDIR]app" Action="set" Part="last" Permanent="no" System="yes"/>
        <Environment Id="HcHomeEntry" Name="HOTCHOCOLATE_HOME" Value="[INSTALLDIR]app" Action="set" Permanent="no" System="yes"/>
      </Component>
    </DirectoryRef>

"""
        val menu = """    <DirectoryRef Id="TARGETDIR">
      <Directory Id="ProgramMenuFolder">
        <Directory Id="HcMenuDir" Name="Hot Chocolate">
          <Component Id="HcMenuShortcut" Guid="3c9e5a17-8d24-4b6f-a1d0-6e7f2b4c9a58">
            <Shortcut Id="HcShortcut" Name="Hot Chocolate command prompt" Description="A command prompt with the hotc command ready" Target="[SystemFolder]cmd.exe" Arguments="/k &quot;[INSTALLDIR]app\hotc-shell.cmd&quot;" WorkingDirectory="PersonalFolder" Icon="JpARPPRODUCTICON"/>
            <RemoveFolder Id="HcMenuDirRemove" On="uninstall"/>
            <RegistryValue Root="HKCU" Key="Software\PhoenixVineDigital\HotChocolate" Name="menu" Type="integer" Value="1" KeyPath="yes"/>
          </Component>
        </Directory>
      </Directory>
    </DirectoryRef>

"""
        val feature = "    <Feature Id=\"DefaultFeature\""
        val files = "      <ComponentGroupRef Id=\"Files\"/>"
        if (!wxs.contains(feature) || !wxs.contains(files)) throw GradleException("this jpackage makes an installer definition the PATH entry does not fit: check installer.gradle.kts")
        val resources = File(work, "res")
        resources.mkdirs()
        File(resources, "main.wxs").writeText(wxs.replace(feature, component + menu + feature).replace(files, files + "\n      <ComponentRef Id=\"HcCommandLine\"/>\n      <ComponentRef Id=\"HcMenuShortcut\"/>"))
        run(jpackageArgs("--resource-dir", resources.absolutePath, "--temp", File(work, "temp2").absolutePath, "--dest", out.absolutePath), "jpackage (the installer; it needs the WiX Toolset 3: winget install WiXToolset.WiXToolset)")

        counter.writeText("$build")
        logger.lifecycle("installer: ${File(out, "HotChocolate-$msiVersion.msi")}")
    }
}
