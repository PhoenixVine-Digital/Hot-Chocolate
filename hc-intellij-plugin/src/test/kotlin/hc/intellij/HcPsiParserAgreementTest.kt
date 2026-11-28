package hc.intellij

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.lang.reflect.InvocationTargetException

// The syntax-tree parser (src/main/hotc/PsiParser*.hotc) and the compiler's own AST parser are two parsers for one
// grammar. This keeps them from drifting apart: every source file in the corpus that the COMPILER accepts must
// produce a syntax tree with no error markers. When the language gains syntax the tree parser doesn't know, this
// goes red in the compiler repo (instead of an editor silently showing a half-built tree).
//
// (When the tree parser replaced the old Kotlin one it was proven equivalent first: both parsed 258 sources of this
// corpus into node-for-node identical trees, error markers included.)
class HcPsiParserAgreementTest : BasePlatformTestCase() {
    private fun compilerAccepts(text: String): Boolean {
        val parse = Class.forName("hc.intellij.front.HcFrontEnd").getMethod("parse_source_string", String::class.java)
        return try {
            parse.invoke(null, text)
            true
        } catch (e: InvocationTargetException) {
            false
        }
    }

    private fun corpus(): List<File> {
        var root: File? = File("").absoluteFile
        while (root != null && !File(root, "examples").isDirectory) root = root.parentFile
        val hc = root ?: error("no HotChocolate checkout (examples dir) above ${File("").absolutePath}")
        val dirs = listOf(
            File(hc, "examples"), File(hc, "stdlib"), File(hc, "selfhost"), File(hc, "hc-intellij-plugin/src/main/hotc"),
            File(hc.parentFile, "hotc-mc"), File(hc.parentFile.parentFile, "PFT Core/PhoenixEssentials/src/main/hotc"),
        )
        return dirs.filter { it.isDirectory }
            .flatMap { d -> d.walkTopDown().onEnter { it.name != "bootstrap" }.filter { it.isFile && (it.extension == "hc" || it.extension == "hotc") }.toList() }
            .sortedBy { it.path }
    }

    fun `test every source the compiler accepts gets an error-free syntax tree`() {
        val failures = StringBuilder()
        var checked = 0
        var accepted = 0
        for (f in corpus()) {
            checked++
            val text = f.readText()
            if (!compilerAccepts(text)) continue
            accepted++
            val psi = PsiFileFactory.getInstance(project).createFileFromText(f.name, HCLanguage, text)
            val errors = PsiTreeUtil.findChildrenOfType(psi, PsiErrorElement::class.java)
            if (errors.isNotEmpty()) {
                failures.append("${f.path}:\n")
                for (e in errors.take(5)) {
                    val line = psi.viewProvider.document?.getLineNumber(e.textOffset)?.plus(1)
                    failures.append("  line $line: ${e.errorDescription} (near '${e.text.take(30)}')\n")
                }
            }
        }
        println("HcPsiParserAgreementTest: $accepted of $checked sources accepted by the compiler")
        assertTrue("corpus unreachable ($checked sources)", checked >= 100)
        assertTrue("the compiler accepts these but the syntax-tree parser reports errors:\n$failures", failures.isEmpty())
    }

    fun `test trailing-block call sugar parses`() {
        val src = "fn main() {\n    reg.register(\"a\") { return 1; };\n    reg.ping { return 2; };\n    if x.enabled { go(); }\n}\n"
        val psi = PsiFileFactory.getInstance(project).createFileFromText("t.hotc", HCLanguage, src)
        assertTrue("unexpected syntax error(s)", PsiTreeUtil.findChildrenOfType(psi, PsiErrorElement::class.java).isEmpty())
    }
}
