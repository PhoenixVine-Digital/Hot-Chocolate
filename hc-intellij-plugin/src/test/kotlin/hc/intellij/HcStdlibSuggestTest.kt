package hc.intellij

import com.intellij.testFramework.fixtures.BasePlatformTestCase

// The "the stdlib already does this" inspection: what it names, what its quick fix writes, and what it leaves alone.
class HcStdlibSuggestTest : BasePlatformTestCase() {
    private fun warnings(src: String): List<String> {
        myFixture.enableInspections(HcStdlibSuggestInspection::class.java)
        myFixture.configureByText("t.hotc", src)
        return myFixture.doHighlighting().mapNotNull { it.description }.filter { it.startsWith("The stdlib has this") }
    }

    fun `test a drop in call is replaced and the use lines keep the prelude`() {
        val src = "extern class M = \"java.lang.Math\" { static fn sqrt(x: Double) -> Double; }\nfn main() {\n    print(M::sq<caret>rt(16.0));\n}\n"
        assertEquals(1, warnings(src).size)
        myFixture.launchAction(myFixture.findSingleIntention("Replace with 'sqrt_double' (use mathx;)"))
        val text = myFixture.editor.document.text
        assertTrue(text, text.contains("print(sqrt_double(16.0));"))
        assertTrue(text, text.startsWith("use option;\nuse result;\nuse vec;\nuse registry;\nuse io;\nuse mathx;\n"))
    }

    fun `test the declared types pick the float or the int function`() {
        val src = "extern class M = \"java.lang.Math\" { static fn sin(x: Float) -> Float; static fn max(a: Int, b: Int) -> Int; }\nfn main() {\n    print(M::sin(1.0 as Float));\n    print(M::max(1, 2));\n}\n"
        val found = warnings(src)
        assertTrue(found.toString(), found.any { it.contains("'sin_float'") })
        assertTrue(found.toString(), found.any { it.contains("'max_int'") })
    }

    fun `test a call that is not a drop in is only described`() {
        val src = "extern class S = \"java.lang.System\" { static fn getenv(n: String) -> String?; }\nfn main() {\n    let v = S::getenv(\"A\");\n}\n"
        val found = warnings(src)
        assertTrue(found.toString(), found.single().contains("env_get") && found.single().contains("fallback"))
    }

    fun `test other classes comments and unknown methods are left alone`() {
        val src = "extern class M = \"java.lang.Math\" auto;\nextern class O = \"java.util.Objects\" auto;\nfn main() {\n    // M::sqrt(2.0)\n    print(M::max(1, 2));\n    print(O::hash(1));\n}\n"
        assertEquals(emptyList<String>(), warnings(src))
    }

    fun `test adding a use to a file that has some keeps just the one line`() {
        assertEquals(10 to "use mathx;\n", HcUseLines.insertion("use math;\nfn main() {}\n", "mathx"))
        assertNull(HcUseLines.insertion("use mathx;\n", "mathx"))
    }
}
