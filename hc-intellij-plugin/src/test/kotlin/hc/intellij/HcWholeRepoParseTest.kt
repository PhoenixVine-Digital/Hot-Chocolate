package hc.intellij

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

// The editor's parser over every HC source in the repo that is NOT an example (the examples have their own sweep in `HCParserTest`): the stdlib, the self-hosted compiler,
// the Gradle and IntelliJ plugins' own HC sources, and the games next door (Harmonic Foundry, Marshmallow, the Minecraft mods). A `PsiErrorElement` anywhere is a red
// underline in the IDE on code the compiler accepts. (The Marshmallow `template*` folders hold `{{NAME}}` placeholders, not HC.)
class HcWholeRepoParseTest : BasePlatformTestCase() {
    fun `test the rest of the repo's HC sources parse with no syntax errors`() {
        val hc = findUp("stdlib").parentFile          // the HotChocolate folder
        val roots = listOf(
            File(hc, "stdlib"), File(hc, "selfhost"), File(hc, "hc-gradle-plugin/src"), File(hc, "hc-intellij-plugin/src/main/hotc"),
            File(hc, "tools"), File(hc, "net"), File(hc, "minecraft"), File(hc.parentFile, "HarmonicFoundry/src"), File(hc.parentFile, "Marshmallow"),
        ).filter { it.isDirectory }
        val files = roots.flatMap { r ->
            r.walkTopDown().onEnter { it.name != "build" && !it.name.startsWith("template") && it.name != "bootstrap" && !it.name.startsWith("bootstrap") }
                .filter { it.isFile && (it.extension == "hc" || it.extension == "hotc") }.toList()
        }
        assertTrue("expected HC sources outside examples/", files.size > 50)
        val failures = StringBuilder()
        var bad = 0
        for (f in files) {
            val psiFile = PsiFileFactory.getInstance(project).createFileFromText(f.name, HCLanguage, f.readText())
            val errors = PsiTreeUtil.findChildrenOfType(psiFile, PsiErrorElement::class.java)
            if (errors.isNotEmpty()) {
                bad++
                failures.append("${f.path}:\n")
                for (e in errors.take(3)) {
                    val line = psiFile.viewProvider.document?.getLineNumber(e.textOffset)?.plus(1)
                    failures.append("  line $line: ${e.errorDescription} (near '${e.text.take(30)}')\n")
                }
            }
        }
        assertTrue("$bad of ${files.size} files have parse errors:\n$failures", failures.isEmpty())
    }

    private fun findUp(name: String): File {
        var dir: File? = File(".").absoluteFile
        repeat(5) {
            val c = File(dir, name)
            if (c.isDirectory) return c
            dir = dir?.parentFile
        }
        throw IllegalStateException("could not locate $name/")
    }
}
