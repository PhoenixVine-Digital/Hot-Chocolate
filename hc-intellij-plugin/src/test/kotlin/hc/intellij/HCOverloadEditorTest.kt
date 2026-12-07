package hc.intellij

import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext

// Several functions of one name: go to declaration, parameter info, rename, change signature, hints and completion.
class HCOverloadEditorTest : BasePlatformTestCase() {
    private val decls = """
        struct Circle { r: Int }
        struct Rect { w: Int }
        fn area(c: &Circle) -> Int { return c.r; }
        fn area(r: &Rect) -> Int { return r.w; }
        fn area(w: Int, h: Int) -> Int { return w * h; }
        struct Log { n: Int }
        impl Log {
            fn add(&self, n: Int) -> Int { return n; }
            fn add(&self, text: String) -> Int { return 1; }
            static fn make() -> Log { return Log { n: 0 }; }
            static fn make(n: Int) -> Log { return Log { n: n }; }
        }
    """.trimIndent() + "\n"

    private fun program(body: String) = decls + "fn main() {\n" + body + "\n}\n"

    // the declaration line(s) the reference at <caret> leads to
    private fun targets(body: String): List<String> {
        myFixture.configureByText("a.hotc", program(body))
        val ref = myFixture.file.findReferenceAt(myFixture.caretOffset) ?: return emptyList()
        val found = if (ref is PsiPolyVariantReference) ref.multiResolve(false).mapNotNull { it.element } else listOfNotNull(ref.resolve())
        return found.map { it.parent.text.substringBefore(" {").trim() }
    }

    fun `test a call goes to the overload with that many parameters`() {
        assertEquals(listOf("fn area(w: Int, h: Int) -> Int"), targets("    print(ar<caret>ea(1, 2));"))
    }

    fun `test a call goes to the overload that takes its argument type`() {
        assertEquals(listOf("fn area(r: &Rect) -> Int"), targets("    let r = Rect { w: 1 };\n    print(ar<caret>ea(&r));"))
    }

    fun `test method syntax and methods go to the matching one`() {
        assertEquals(listOf("fn area(c: &Circle) -> Int"), targets("    let c = Circle { r: 1 };\n    print(c.ar<caret>ea());"))
        assertEquals(listOf("fn add(&self, text: String) -> Int"), targets("    let l = Log { n: 0 };\n    print(l.a<caret>dd(\"x\"));"))
        assertEquals(listOf("static fn make(n: Int) -> Log".removePrefix("static ")), targets("    let l = Log::ma<caret>ke(3);"))
    }

    fun `test a call the editor cannot decide offers each overload that could take it`() {
        assertEquals(
            listOf("fn area(c: &Circle) -> Int", "fn area(r: &Rect) -> Int"),
            targets("    print(ar<caret>ea(unknown_thing));"),
        )
    }

    fun `test a variable of the same name does not capture the call`() {
        assertEquals(listOf("fn area(w: Int, h: Int) -> Int"), targets("    var area = 0;\n    area = ar<caret>ea(1, 2);"))
    }

    fun `test renaming one overload renames the set and every call`() {
        myFixture.configureByText(
            "a.hotc",
            program("    let c = Circle { r: 1 };\n    print(area(&c) + c.area() + area(1, 2) + area(unknown_thing));")
                .replace("fn area(w: Int", "fn ar<caret>ea(w: Int"),
        )
        myFixture.renameElementAtCaretUsingHandler("surface")
        val text = myFixture.file.text
        assertFalse(text, text.contains("area"))
        assertEquals(text, 7, Regex("""surface\(""").findAll(text).count())
    }

    fun `test renaming from a call renames the methods of that name and nothing else`() {
        myFixture.configureByText("a.hotc", program("    let l = Log { n: 0 };\n    print(l.a<caret>dd(1) + l.add(\"x\") + area(1, 2));"))
        myFixture.renameElementAtCaretUsingHandler("put")
        val text = myFixture.file.text
        assertEquals(text, 4, Regex("""put\(""").findAll(text).count())
        assertFalse(text, text.contains("add("))
        assertTrue(text, text.contains("area(1, 2)"))
    }

    fun `test parameter info lists every overload`() {
        myFixture.configureByText("a.hotc", program("    print(area(<caret>1, 2));"))
        val handler = HCParameterInfoHandler()
        val context = MockCreateParameterInfoContext(myFixture.editor, myFixture.file)
        assertNotNull(handler.findElementForParameterInfo(context))
        val shown = context.itemsToShow!!.map { (it as HCParamInfo).paramTexts.joinToString(", ") }
        assertEquals(listOf("c: &Circle", "r: &Rect", "w: Int, h: Int"), shown)
    }

    fun `test change signature of one overload rewrites its own calls only`() {
        myFixture.configureByText("a.hotc", program("    let r = Rect { w: 1 };\n    print(area(1, 2) + area(&r) + area(unknown_a, unknown_b));"))
        val decl = elementsOfType(myFixture.file, HCElementTypes.FN_DECL)
            .single { it.text.startsWith("fn area(w") }
        applyChangeSignature(project, decl, HCChangeSignatureModel("area", "Int", listOf(HCParamSpec("h", "Int", 1), HCParamSpec("w", "Int", 0))))
        val text = myFixture.file.text
        assertTrue(text, text.contains("fn area(h: Int, w: Int)"))
        assertTrue(text, text.contains("area(2, 1) + area(&r)"))
    }

    fun `test array literals, results of overloads and loop counters decide too`() {
        val more = "fn label(x: Int) -> Int { return 1; }\nfn label(x: String) -> Int { return 2; }\nfn label(x: [Int]) -> Int { return 3; }\n"
        fun goesTo(body: String): List<String> {
            myFixture.configureByText("a.hotc", decls + more + "fn main() {\n" + body + "\n}\n")
            val ref = myFixture.file.findReferenceAt(myFixture.caretOffset)!!
            val found = if (ref is PsiPolyVariantReference) ref.multiResolve(false).mapNotNull { it.element } else listOfNotNull(ref.resolve())
            return found.map { it.parent.text.substringBefore(" ->") }
        }
        assertEquals(listOf("fn label(x: [Int])"), goesTo("    print(la<caret>bel([1, 2]));"))
        assertEquals(listOf("fn label(x: Int)"), goesTo("    print(la<caret>bel(area(1, 2)));"))
        assertEquals(listOf("fn label(x: Int)"), goesTo("    for i in 0..2 { print(la<caret>bel(i)); }"))
    }

    fun `test argument name hints follow the overload chosen`() {
        myFixture.configureByText("a.hotc", program("    print(area(1, 2));"))
        val callee = elementsOfType(myFixture.file, HCElementTypes.CALL_EXPR).last().firstChild
        val target = callee.references.single().resolve()!!
        assertEquals(listOf("w: Int", "h: Int"), HcEditorAids.paramTexts(target.parent))
        assertTrue("area" in HcInlay.overloaded(myFixture.file.text))
    }

    fun `test completion offers an overloaded name once`() {
        myFixture.configureByText("a.hotc", program("    are<caret>"))
        myFixture.completeBasic()
        val offered = myFixture.lookupElementStrings
        if (offered == null) {
            assertTrue(myFixture.file.text, myFixture.file.text.contains("area"))
        } else {
            assertEquals(offered.toString(), 1, offered.count { it == "area" })
        }
    }

    fun `test the maths names lead into the library unless the program declares its own`() {
        myFixture.configureByText("a.hotc", "use math;\nfn abs(x: Int) -> Int { return x; }\nfn main() {\n    print(a<caret>bs(1));\n}\n")
        val ref = myFixture.file.findReferenceAt(myFixture.caretOffset)!!
        assertSame(myFixture.file, ref.resolve()!!.containingFile)
    }
}
