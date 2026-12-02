package hc.intellij

import com.intellij.psi.PsiElement
import com.intellij.testFramework.fixtures.BasePlatformTestCase

// A `Bool` in a Hot Chocolate function's signature is a real JVM `boolean` (descriptor `Z`), not an `int`: what a Java or Kotlin caller, or reflection, expects.
class HcBoolBoundaryTest : BasePlatformTestCase() {
    private val front = Class.forName("hc.intellij.front.HcFrontEnd")

    fun `test a function returning Bool is a boolean method`() {
        val m = front.getMethod("hd_can_inline", PsiElement::class.java)
        assertEquals(java.lang.Boolean.TYPE, m.returnType)
    }

    fun `test a Bool parameter is a boolean parameter`() {
        val m = front.methods.first { it.name == "sv_label" }
        assertEquals(java.lang.Boolean.TYPE, m.parameterTypes[1])
    }

    fun `test the bridges get a real Boolean back`() {
        myFixture.configureByText("t.hotc", "fn f() {\n    let x = 1;\n}\n")
        val ident = com.intellij.psi.util.PsiTreeUtil.collectElements(myFixture.file) { it.node?.elementType == HCTokenTypes.IDENT && it.text == "x" }.single()
        val raw = front.getMethod("hd_can_inline", PsiElement::class.java).invoke(null, ident)
        assertTrue("expected a Boolean, got ${raw?.javaClass}", raw is Boolean)
        assertEquals(true, raw)
    }
}
