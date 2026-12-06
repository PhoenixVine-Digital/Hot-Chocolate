package hc.intellij

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

// The call hierarchy (callers and callees), the ECS schedule text and the side-view greying.
class HcHierarchyAndViewsTest : BasePlatformTestCase() {
    private fun nameAtCaret(src: String): com.intellij.psi.PsiElement {
        myFixture.configureByText("t.hotc", src)
        return myFixture.file.findElementAt(myFixture.caretOffset)!!
    }

    fun `test callers of a function are the functions that call it`() {
        val target = nameAtCaret("fn <caret>leaf() {}\nfn a() { leaf(); }\nfn b() { leaf(); leaf(); }\nfn unrelated() {}\n")
        assertEquals(listOf("a", "b"), HcCalls.callers(target).map { it.text })
    }

    fun `test callees of a function are the functions it calls`() {
        val target = nameAtCaret("fn x() {}\nfn y() {}\nfn <caret>top() { x(); y(); x(); }\n")
        assertEquals(listOf("x", "y"), HcCalls.callees(target).map { it.text })
    }

    fun `test the enclosing function of a call is found`() {
        myFixture.configureByText("t.hotc", "fn x() {}\nfn caller() { <caret>x(); }\n")
        val at = myFixture.file.findElementAt(myFixture.caretOffset)!!
        assertEquals("caller", HcCalls.enclosingFn(at)?.text)
    }

    fun `test the schedule text lists systems in run order and marks parallel groups`() {
        myFixture.configureByText(
            "t.hotc",
            "use ecs;\n\ncomponent Pos { x: Int }\ncomponent Vel { v: Int }\ncomponent Hp { h: Int }\n\n" +
                "system Move { fn run(p: &mut Pos, v: &Vel) { p.x = p.x + v.v; } }\nsystem Heal { fn run(h: &mut Hp) { h.h = h.h + 1; } }\n\nfn main() {}\n",
        )
        val text = HcSchedule.compute(myFixture.file)
        assertTrue(text, text.contains("group 0") && text.contains("Move") && text.contains("Heal"))
        assertTrue(text, text.contains("(parallel)"))
    }

    fun `test a program without systems says so`() {
        myFixture.configureByText("t.hotc", "fn main() {}\n")
        assertEquals("This program declares no `system`s.", HcSchedule.compute(myFixture.file))
    }

    private fun greyed(): List<String> =
        myFixture.doHighlighting(HighlightSeverity.INFORMATION)
            .filter { it.forcedTextAttributesKey?.externalName?.contains("NOT_USED") == true }
            .map { myFixture.editor.document.getText(com.intellij.openapi.util.TextRange(it.startOffset, it.endOffset)) }

    fun `test the other sides code is greyed out in a server view`() {
        val src = "@server\nfn host() {}\n\n@client\nfn draw() {}\n\nfn both() {}\n"
        HcSideView.side = "server"
        try {
            myFixture.configureByText("t.hotc", src)
            val g = greyed()
            assertEquals(g.toString(), 1, g.size)
            assertTrue(g.toString(), g[0].contains("draw"))
        } finally {
            HcSideView.side = HcSideView.ALL
        }
    }

    fun `test nothing is greyed out when viewing all sides`() {
        HcSideView.side = HcSideView.ALL
        myFixture.configureByText("t.hotc", "@server\nfn host() {}\n@client\nfn draw() {}\n")
        assertTrue(greyed().isEmpty())
    }

    fun `test the side view cycles through all, server and client`() {
        assertEquals("server", HcSideView.next(HcSideView.ALL))
        assertEquals("client", HcSideView.next("server"))
        assertEquals(HcSideView.ALL, HcSideView.next("client"))
    }

    fun `test the subtypes of an interface are the types that implement it`() {
        val target = nameAtCaret("interface <caret>Shape { fn area(&self) -> Int; }\nstruct Sq { s: Int }\nstruct Circle { r: Int }\nstruct Other { o: Int }\nimpl Shape for Sq { fn area(&self) -> Int { return self.s; } }\nimpl Shape for Circle { fn area(&self) -> Int { return self.r; } }\n")
        assertEquals(listOf("Sq", "Circle"), HcTypeLinks.subtypes(target).map { it.text })
    }

    fun `test the supertypes of a struct are the interfaces it implements`() {
        val target = nameAtCaret("interface Shape { fn area(&self) -> Int; }\ninterface Named { fn name(&self) -> Int; }\nstruct <caret>Sq { s: Int }\nimpl Shape for Sq { fn area(&self) -> Int { return 1; } }\nimpl Named for Sq { fn name(&self) -> Int { return 2; } }\n")
        assertEquals(listOf("Shape", "Named"), HcTypeLinks.supertypes(target).map { it.text })
    }
}
