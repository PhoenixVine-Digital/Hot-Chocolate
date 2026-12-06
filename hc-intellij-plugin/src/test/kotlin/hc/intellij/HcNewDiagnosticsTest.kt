package hc.intellij

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

// The compiler checks added 2026-12-04 (a `let` whose value is a different kind from its declared type, a result type with no `return`, a type nothing declares)
// as the editor shows them. Each must come through the compiler-backed annotator, on the right line.
class HcNewDiagnosticsTest : BasePlatformTestCase() {
    private fun errors(src: String): List<com.intellij.codeInsight.daemon.impl.HighlightInfo> {
        myFixture.configureByText("t.hotc", src)
        return myFixture.doHighlighting().filter { it.severity == HighlightSeverity.ERROR }
    }

    private fun lineOf(src: String, offset: Int) = src.substring(0, offset).count { it == '\n' } + 1

    fun `test let with a value of another kind is an error on its line`() {
        val src = "fn main() {\n    let x: Int = \"hi\";\n    print(x);\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("cannot assign String to 'x'") == true }
        assertNotNull("got ${errors(src).map { it.description }}", hit)
        assertEquals(2, lineOf(src, hit!!.startOffset))
    }

    fun `test a fn with a result and no return is an error on its declaration`() {
        val src = "struct S { x: Int }\n\nfn f(a: Int) -> Int {\n    print(a);\n}\nfn main() {\n    print(f(1));\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("has no 'return'") == true }
        assertNotNull("got ${errors(src).map { it.description }}", hit)
        assertEquals(3, lineOf(src, hit!!.startOffset))
    }

    fun `test an undeclared type in a signature is an error on its declaration`() {
        val src = "struct A { x: Int }\n\nfn make(n: Int) -> Nope {\n    return A { x: n };\n}\nfn main() {\n    print(make(1));\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("'Nope', which is not declared anywhere") == true }
        assertNotNull("got ${errors(src).map { it.description }}", hit)
        assertEquals(3, lineOf(src, hit!!.startOffset))
    }
}
