package hc.intellij

import com.intellij.testFramework.fixtures.BasePlatformTestCase

// What a hover says (`DocsOutline.hotc`, asked through `HcOutline`): keyword help, and a declaration's doc comment found by scanning the file text.
class HcDocumentationTest : BasePlatformTestCase() {
    fun `test a keyword has its help text`() {
        assertEquals("<b>fn</b><br/>Declares a function.", HcOutline.keywordDoc("fn"))
        assertEquals("<b>null</b><br/>Null literal (only valid for nullable `extern class`/`String` types).", HcOutline.keywordDoc("null"))
        assertNull(HcOutline.keywordDoc("banana"))
    }

    fun `test a keyword with braces and quotes keeps its text`() {
        assertEquals(
            "<b>extern</b><br/>Declares a binding to a real JVM class (`extern class Alias = \"binary/Name\" { ... }`).",
            HcOutline.keywordDoc("extern"),
        )
        assertTrue(HcOutline.keywordDoc("finally")!!.contains("a real bytecode-level `finally`"))
    }

    fun `test a declaration shows its contiguous doc comment lines`() {
        val text = "/// not attached\n\n/// Adds two numbers.\n///\n/// Returns the sum.\nfn add(a: Int, b: Int) -> Int { return a + b; }\n"
        assertEquals("<b>fn add</b><br/>Adds two numbers.<br/>&nbsp;<br/>Returns the sum.", HcOutline.declarationDoc("add", text))
    }

    fun `test a declaration without a doc comment is just its header`() {
        assertEquals("<b>struct Point</b>", HcOutline.declarationDoc("Point", "struct Point { x: Int }\n"))
        assertEquals("<b>enum Color</b>", HcOutline.declarationDoc("Color", "enum Color { Red }\n"))
    }

    fun `test only a whole-word declaration matches`() {
        assertNull(HcOutline.declarationDoc("foo", "fn foo2() {}\n"))
        assertNull(HcOutline.declarationDoc("foo", "fn xfoo() {}\n"))
        assertNull(HcOutline.declarationDoc("1x", "fn 1x() {}\n"))
        assertNull(HcOutline.declarationDoc("  ", "fn  () {}\n"))
        assertEquals("<b>fn foo</b>", HcOutline.declarationDoc("foo", "fn foo2() {}\nfn foo() {}\n"))
    }
}
