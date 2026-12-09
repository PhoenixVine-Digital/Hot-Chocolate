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

    fun `test the picture dialog clock and arc functions are named`() {
        val src = "extern class I = \"javax.imageio.ImageIO\" auto;\nextern class D = \"java.awt.FileDialog\" auto;\n" +
            "extern class T = \"java.time.LocalTime\" auto;\nextern class M = \"java.lang.Math\" { static fn asin(x: Double) -> Double; static fn acos(x: Float) -> Float; }\n" +
            "fn main() {\n    I::write(a, \"png\", b);\n    let d = D::new(f, \"t\", 0);\n    let t = T::now();\n    print(M::asin(1.0));\n    print(M::acos(f));\n}\n"
        val found = warnings(src).joinToString("\n")
        for (name in listOf("'image_save_png' (use image;)", "'dialog_open_file' (use dialogs;)", "'time_format_local' (use time;)", "'asin' (use math;)", "'acos_float' (use math;)")) {
            assertTrue("$name in $found", found.contains(name))
        }
    }

    // Every function the inspection can name must really be in the module it names.
    fun `test every suggested function exists in its module`() {
        var dir: java.io.File? = java.io.File(".").absoluteFile
        while (dir != null && !java.io.File(dir, "stdlib").isDirectory) dir = dir.parentFile
        val stdlib = java.io.File(dir!!, "stdlib")
        val inspection = HcStdlibSuggestInspection()
        val asked = listOf(
            "java.lang.System" to listOf("nanoTime", "currentTimeMillis", "exit", "getenv", "getProperty"),
            "java.lang.Thread" to listOf("sleep"), "java.lang.Integer" to listOf("parseInt"), "java.lang.Double" to listOf("parseDouble"),
            "javax.imageio.ImageIO" to listOf("write"), "java.awt.FileDialog" to listOf("new"),
            "java.time.LocalTime" to listOf("now"), "java.time.LocalDate" to listOf("now"),
            "java.lang.Math" to listOf("sqrt", "sin", "cos", "tan", "atan2", "pow", "exp", "log", "floor", "ceil", "asin", "acos", "abs", "min", "max"))
        var checked = 0
        for ((javaClass, methods) in asked) for (method in methods) {
            val shapes = listOf(null, listOf("Double"), listOf("Float"), listOf("Int"), listOf("Long"))
            for (params in shapes) {
                val found = inspection.replacementFor(javaClass, method, params) ?: continue
                val source = java.io.File(stdlib, "${found.topic}.hotc").readText()
                assertTrue("${found.function} is not in ${found.topic}", Regex("""pub fn ${found.function}\s*\(""").containsMatchIn(source))
                checked++
            }
        }
        assertTrue("only $checked", checked > 30)
    }

    fun `test adding a use to a file that has some keeps just the one line`() {
        assertEquals(10 to "use mathx;\n", HcUseLines.insertion("use math;\nfn main() {}\n", "mathx"))
        assertNull(HcUseLines.insertion("use mathx;\n", "mathx"))
    }
}
