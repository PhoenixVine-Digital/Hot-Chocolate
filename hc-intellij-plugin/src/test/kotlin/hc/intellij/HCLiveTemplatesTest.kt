package hc.intellij

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

// Every live template must expand (with its variables left at their defaults) to code the editor's own parser accepts -- a template that inserts a syntax error is worse than none.
class HcLiveTemplatesTest : BasePlatformTestCase() {
    fun `test every live template expands to source with no syntax error`() {
        val stream = HCLanguage::class.java.getResourceAsStream("/liveTemplates/HotChocolate.xml")!!
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream)
        val templates = doc.getElementsByTagName("template")
        assertTrue("expected the templates to load", templates.length >= 20)
        val bad = ArrayList<String>()
        for (i in 0 until templates.length) {
            val t = templates.item(i) as Element
            var text = t.getAttribute("value")
            val vars = t.getElementsByTagName("variable")
            for (v in 0 until vars.length) {
                val ve = vars.item(v) as Element
                text = text.replace("$" + ve.getAttribute("name") + "$", ve.getAttribute("defaultValue").trim('"'))
            }
            text = text.replace("\$END\$", "")
            // a statement-level template is checked inside a function body, a declaration-level one at the top
            val src = if (text.trimStart().startsWith("fn ") || text.contains("struct ") || text.contains("enum ") || text.contains("interface ") || text.contains("impl ")
                || text.startsWith("event ") || text.startsWith("handle ") || text.startsWith("use ") || text.startsWith("static ") || text.startsWith("@")) text + "\n" else "fn f() {\n$text\n}\n"
            myFixture.configureByText("t.hotc", src)
            val errs = myFixture.doHighlighting().filter { it.severity == com.intellij.lang.annotation.HighlightSeverity.ERROR && it.description?.contains("expected") == true }
            if (errs.isNotEmpty()) bad.add("${t.getAttribute("name")}: ${errs.first().description}")
        }
        assertTrue("templates that expand to a syntax error: $bad", bad.isEmpty())
    }
}
