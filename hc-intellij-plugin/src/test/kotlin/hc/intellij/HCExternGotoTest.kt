package hc.intellij

import com.intellij.psi.PsiClass
import com.intellij.psi.PsiField
import com.intellij.psi.PsiMethod
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase

class HCExternGotoTest : LightJavaCodeInsightFixtureTestCase() {
    private val src = """
        extern class JStr = "demo.Text" {
            fn length(&self) -> Int;
            fn substring(&self, from: Int, to: Int) -> String;
            static CASE_INSENSITIVE_ORDER: JStr;
        }
        fn main() {}
    """.trimIndent() + "\n"

    private fun targetsAt(marker: String): List<com.intellij.psi.PsiElement> {
        myFixture.addClass("package demo; public class Text { public static final Text CASE_INSENSITIVE_ORDER = null; public int length() { return 0; } public String substring(int a) { return null; } public String substring(int a, int b) { return null; } }")
        myFixture.configureByText("t.hotc", src)
        val offset = src.indexOf(marker)
        val leaf = myFixture.file.findElementAt(offset)
        return HCExternGotoHandler().getGotoDeclarationTargets(leaf, offset, myFixture.editor)?.toList() ?: emptyList()
    }

    fun `test the alias name goes to the Java class`() {
        val t = targetsAt("JStr =")
        assertEquals(t.toString(), 1, t.size)
        assertEquals("demo.Text", (t[0] as PsiClass).qualifiedName)
    }

    fun `test the quoted binary name goes to the Java class`() {
        val t = targetsAt("demo.Text")
        assertEquals("demo.Text", (t.single() as PsiClass).qualifiedName)
    }

    fun `test a method name goes to the overload with the same parameter count`() {
        val t = targetsAt("substring")
        assertEquals(t.toString(), 1, t.size)
        val m = t[0] as PsiMethod
        assertEquals("substring", m.name)
        assertEquals(2, m.parameterList.parametersCount)
    }

    fun `test a field name goes to the Java field`() {
        val t = targetsAt("CASE_INSENSITIVE_ORDER")
        assertEquals("CASE_INSENSITIVE_ORDER", (t.single() as PsiField).name)
    }

    fun `test an ordinary name is left alone`() {
        assertTrue(targetsAt("main").isEmpty())
    }
}
