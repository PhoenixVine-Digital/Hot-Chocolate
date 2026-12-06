package hc.intellij

import com.intellij.testFramework.fixtures.BasePlatformTestCase

// The "Add use" quick fix, the missing-documentation inspection and the run arrow next to `main`.
class HcEditorExtrasTest : BasePlatformTestCase() {
    private fun applyFix(src: String, fixName: String): String {
        myFixture.configureByText("t.hotc", src)
        val fix = myFixture.doHighlighting().firstNotNullOfOrNull { info ->
            var found: com.intellij.codeInsight.intention.IntentionAction? = null
            info.findRegisteredQuickFix<Any?> { desc, _ -> if (desc.action.text == fixName) found = desc.action; null }
            found
        } ?: return fail("expected quick fix '$fixName'").let { "" }
        myFixture.launchAction(fix)
        return myFixture.editor.document.text
    }

    fun `test an unknown stdlib function offers to add its use line`() {
        val out = applyFix("use vec;\nfn main() {\n    let m = hash_map_new(\"a\", 1);\n}\n", "Add 'use collections;'")
        assertTrue(out, out.startsWith("use vec;\nuse collections;\n"))
    }

    fun `test the use fix is not offered for a topic already used`() {
        assertNull(HcCompilerFixes.useFix("use collections;\nfn main() {}\n", "unknown function 'hash_map_new'"))
    }

    fun `test the stdlib index knows which topic declares a name`() {
        assertEquals(listOf("collections"), HcStdlibIndex.topicsFor("hash_map_new"))
    }

    fun `test the missing documentation inspection flags undocumented public declarations only`() {
        myFixture.enableInspections(HCMissingDocInspection::class.java)
        myFixture.configureByText(
            "t.hotc",
            "/// Documented.\npub fn a() {}\n\npub fn b() {}\n\nfn c() {}\n\n/// A point.\npub struct P { x: Int }\n\npub struct Q { x: Int }\n",
        )
        val msgs = myFixture.doHighlighting().mapNotNull { it.description }.filter { it.contains("documentation comment") }
        assertEquals(msgs.toString(), listOf("Public function 'b' has no documentation comment", "Public struct 'Q' has no documentation comment"), msgs.sorted())
    }

    fun `test fn main gets a run arrow in the gutter`() {
        myFixture.configureByText("t.hotc", "fn helper() {}\n\nfn main() {\n}\n")
        val gutters = myFixture.findAllGutters().filter { it.tooltipText?.startsWith("Run") == true }
        assertEquals(1, gutters.size)
    }

    fun `test a struct used as a map key without Eq and Hash offers to derive them`() {
        val out = applyFix("use collections;\n\nstruct Cell { x: Int }\n\nfn main() {\n    let m = hash_map2_new(Cell { x: 1 }, 2);\n    print(m.length());\n}\n", "Derive Eq and Hash for 'Cell'")
        assertTrue(out, out.contains("@derive(Eq, Hash)\nstruct Cell { x: Int }"))
    }

    fun `test the indent size from the code style settings is used by the formatter`() {
        val settings = com.intellij.application.options.CodeStyle.getSettings(project)
        settings.getIndentOptions(HCFileType).apply { INDENT_SIZE = 2 }
        myFixture.configureByText("t.hotc", "fn f() {\nlet x = 1;\n}\n")
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
            com.intellij.psi.codeStyle.CodeStyleManager.getInstance(project).reformat(myFixture.file)
        }
        assertEquals("fn f() {\n  let x = 1;\n}\n", myFixture.editor.document.text)
    }

    // Reformat Code must only ever change white space: the same text without it comes back, and a second reformat changes nothing.
    fun `test reformatting real programs only changes white space and is stable`() {
        val dir = java.io.File("../examples")
        val files = (dir.listFiles { f -> f.name.endsWith(".hotc") } ?: emptyArray()).sortedBy { it.name }.filterIndexed { i, _ -> i % 12 == 0 }
        assertTrue("no examples found at ${dir.absolutePath}", files.isNotEmpty())
        for (f in files) {
            val src = f.readText().replace("\r\n", "\n")
            myFixture.configureByText("t.hotc", src)
            fun reformat() = com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(project) {
                com.intellij.psi.codeStyle.CodeStyleManager.getInstance(project).reformat(myFixture.file)
            }
            reformat()
            val once = myFixture.editor.document.text
            assertEquals(f.name, src.filter { !it.isWhitespace() }, once.filter { !it.isWhitespace() })
            reformat()
            assertEquals(f.name + " (second reformat)", once, myFixture.editor.document.text)
        }
    }

    // The compiler's own sources: `selfhost/parser/Parser.hotc` uses types declared in `selfhost/ast`; the whole tree is one program.
    fun `test a file in a module tree sees the types declared in sibling directories`() {
        myFixture.addFileToProject("selfhost/ast/Ast.hotc", "module hc.selfhost.ast;\n" + "\npub struct Expr { v: Int }\n")
        myFixture.addFileToProject("selfhost/lexer/Lexer.hotc", "module hc.selfhost.lexer;\n" + "\npub struct Token { k: Int }\n")
        val parser = myFixture.addFileToProject("selfhost/parser/Parser.hotc", "module hc.selfhost.parser;\n" + "\npub fn advance(t: Token) -> Expr { return Expr { v: t.k }; }\n")
        myFixture.configureFromExistingVirtualFile(parser.virtualFile)
        val errors = myFixture.doHighlighting().filter { it.severity == com.intellij.lang.annotation.HighlightSeverity.ERROR }.map { it.description }
        assertTrue(errors.toString(), errors.isEmpty())
    }
}
