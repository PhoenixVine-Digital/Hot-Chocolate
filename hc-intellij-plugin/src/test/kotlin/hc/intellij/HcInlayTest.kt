package hc.intellij

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

// The argument-name hints' logic (`InlayHints.hotc`, asked through `HcInlay`): the declared signatures, the callee of a call, and where each hint goes.
class HcInlayTest : BasePlatformTestCase() {
    fun `test signatures list the parameter names of each function`() {
        val sigs = HcInlay.signatures("fn greet(name: String) {}\nfn add(a: Int, b: Int) -> Int { return a + b; }\nfn none() {}\n")
        assertEquals(listOf("name"), sigs["greet"])
        assertEquals(listOf("a", "b"), sigs["add"])
        assertFalse("a function without parameters is not listed", sigs.containsKey("none"))
    }

    fun `test self is not a hint and nested generics do not split a parameter`() {
        val sigs = HcInlay.signatures("impl P {\n    fn put(&self, key: Map<String, Vec<Int>>, mut n: Int) {}\n}\nfn gen<T>(x: T, &y: Int) {}\n")
        assertEquals(listOf("key", "n"), sigs["put"])
        assertEquals(listOf("x", "y"), sigs["gen"])
    }

    fun `test a later declaration of the same name wins`() {
        val sigs = HcInlay.signatures("fn f(a: Int) {}\nfn f(b: Int, c: Int) {}\n")
        assertEquals(listOf("b", "c"), sigs["f"])
    }

    fun `test a call reports its callee and the offset of each argument`() {
        val src = "fn greet(name: String, n: Int) {}\nfn main() {\n    greet(\"world\", 3);\n}\n"
        myFixture.configureByText("t.hotc", src)
        val call = PsiTreeUtil.collectElements(myFixture.file) { it.node?.elementType == HCElementTypes.CALL_EXPR }.single()
        assertEquals("greet", HcInlay.callee(call))
        assertEquals(listOf(src.indexOf("\"world\""), src.indexOf("3)")), HcInlay.argOffsets(call, 2))
        assertEquals(listOf(src.indexOf("\"world\"")), HcInlay.argOffsets(call, 1))
    }

    fun `test only a plain name is a callee`() {
        myFixture.configureByText("t.hotc", "fn main() {\n    let x = 1 + 2;\n}\n")
        val any: PsiElement = myFixture.file
        assertEquals("", HcInlay.callee(any))
    }
}
