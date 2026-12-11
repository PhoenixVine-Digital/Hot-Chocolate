package hc.intellij

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

// The IntelliJ-facing annotator is written in Hot Chocolate (src/main/hotc/HcCompilerAnnotator.hotc) and
// backed by the compiler's own front end. These tests drive it through the real highlighting pipeline and
// match on the COMPILER's wording ("unknown variable"), which the legacy Kotlin annotator never uses
// ("unresolved reference"), so a pass proves the diagnostics came from the compiler.
class HcCompilerAnnotatorTest : BasePlatformTestCase() {
    private fun errors(src: String): List<com.intellij.codeInsight.daemon.impl.HighlightInfo> {
        myFixture.configureByText("t.hotc", src)
        return myFixture.doHighlighting().filter { it.severity == HighlightSeverity.ERROR }
    }

    fun `test type error is underlined at exactly the offending expression`() {
        val src = "fn f() -> Int {\n    return missing_name + 1;\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("unknown variable 'missing_name'") == true }
        assertNotNull("expected the compiler's own 'unknown variable' error, got: ${errors(src).map { it.description }}", hit)
        // exactly the identifier -- not the statement, not the `+ 1`
        assertEquals("missing_name", src.substring(hit!!.startOffset, hit.endOffset))
    }

    fun `test a wrong argument is underlined on the argument itself`() {
        val src = "fn take(v: [Int]) -> Int { return v.length; }\nfn main() {\n    let r = take(\"text\");\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("argument 1 to 'take'") == true }
        assertNotNull("expected an argument error, got: ${errors(src).map { it.description }}", hit)
        assertEquals("\"text\"", src.substring(hit!!.startOffset, hit.endOffset))
    }

    fun `test a moved value is underlined at the use that moved it`() {
        val src = "fn take(v: [Int]) -> Int { return v.length; }\nfn main() {\n    let n = [1, 2];\n    let a = take(n);\n    let b = take(n);\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("use of moved value 'n'") == true }
        assertNotNull("expected a move error, got: ${errors(src).map { it.description }}", hit)
        assertEquals("n", src.substring(hit!!.startOffset, hit.endOffset))
        assertEquals(src.lastIndexOf("take(n)") + "take(".length, hit.startOffset)
    }

    fun `test move error is reported by the compiler`() {
        val src = "fn take(v: [Int]) -> Int { return v.length; }\nfn main() {\n    let n = [1, 2];\n    let a = take(n);\n    let b = take(n);\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("expected a move error, got $msgs", msgs.any { it.contains("use of moved value 'n'") })
    }

    fun `test parse error is positioned on the offending token`() {
        val src = "fn broken( {\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("expected a name") == true }
        assertNotNull("expected a parse error, got ${errors(src).map { it.description }}", hit)
        assertEquals(src.indexOf("{"), hit!!.startOffset)
    }

    // A method called like one of Java's final ones would build and then stop the program as it starts: the editor marks the name.
    fun `test a method named like a final Java method is underlined on its name`() {
        val src = "struct Door { opened: Int }\nimpl Door {\n    fn wait(&self) { print(\"w\"); }\n    fn notify(&self) -> Bool { return true; }\n}\nfn main() {}\n"
        val hits = errors(src).filter { it.description?.contains("cannot be called that") == true }
        assertEquals("expected one error, got ${errors(src).map { it.description }}", 1, hits.size)
        assertTrue(hits[0].description!!.contains("'Door.wait'"))
        assertEquals("wait", src.substring(hits[0].startOffset, hits[0].endOffset))
        assertEquals(src.indexOf("fn wait") + 3, hits[0].startOffset)
    }

    fun `test valid program with stdlib use has no compiler errors`() {
        val src = "use vec;\nfn main() {\n    var xs = vec_of(1);\n    xs.push(2);\n    print(\"{xs.length()}\");\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.none { it.contains("unknown") || it.contains("moved") })
    }

    // The compiler accepts `state`/`event`/`handle`/`open` as ordinary identifiers (soft keywords). The LEGACY
    // Kotlin parser still rejects them -- exactly the lag this front end replaces -- so this asserts only
    // that the COMPILER-sourced annotator stays quiet (its parse errors read "unexpected token ...", the
    // legacy parser's read "expected ...").
    fun `test soft keywords as identifiers produce no compiler diagnostics`() {
        val src = "fn f(state: Int, event: Int, handle: Int, open: Int) -> Int {\n    return state + event + handle + open;\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("the compiler flagged valid code: $msgs", msgs.none { it.contains("unexpected token") || it.contains("unknown variable") })
    }

    private fun errorsOf(vf: com.intellij.openapi.vfs.VirtualFile): List<String> {
        myFixture.configureFromExistingVirtualFile(vf)
        return myFixture.doHighlighting().filter { it.severity == HighlightSeverity.ERROR }.mapNotNull { it.description }
    }

    // The compiler analyzes the open file TOGETHER with its siblings (one flat namespace per compile).
    fun `test names declared in a sibling file resolve`() {
        myFixture.addFileToProject("sib/b.hotc", "pub fn helper() -> Int { return 1; }\n")
        val vf = myFixture.addFileToProject("sib/a.hotc", "fn f() -> Int { return helper(); }\n").virtualFile
        val msgs = errorsOf(vf)
        assertTrue("unexpected error(s): $msgs", msgs.none { it.contains("unknown") })
    }

    // ... and with the other roots a Gradle `sourceDirs file(...)` merge lists (PhoenixEssentials + hotc-mc).
    fun `test names from other gradle sourceDirs roots resolve`() {
        myFixture.addFileToProject("proj/build.gradle", "hcCompileMerged1 {\n    sourceDirs file('src/main/hotc'), file('../lib')\n}\n")
        myFixture.addFileToProject("lib/helper.hotc", "pub fn lib_helper() -> Int { return 1; }\n")
        val vf = myFixture.addFileToProject("proj/src/main/hotc/a.hotc", "fn f() -> Int { return lib_helper(); }\n").virtualFile
        val msgs = errorsOf(vf)
        assertTrue("unexpected error(s): $msgs", msgs.none { it.contains("unknown") })
    }

    fun `test a root that is not listed in sourceDirs is not pulled in`() {
        myFixture.addFileToProject("proj2/build.gradle", "hcCompileMerged1 {\n    sourceDirs file('src/main/hotc')\n}\n")
        myFixture.addFileToProject("lib2/helper.hotc", "pub fn lib_helper2() -> Int { return 1; }\n")
        val vf = myFixture.addFileToProject("proj2/src/main/hotc/a.hotc", "fn f() -> Int { return lib_helper2(); }\n").virtualFile
        val msgs = errorsOf(vf)
        assertTrue("expected the compiler's unknown-name error, got: $msgs", msgs.any { it.contains("lib_helper2") })
    }

    // ---- quick fixes on the compiler's diagnostics (HcCompilerFixes) ----
    private fun applyFix(src: String, fixName: String): String {
        myFixture.configureByText("t.hotc", src)
        val errors = myFixture.doHighlighting().filter { it.severity == HighlightSeverity.ERROR }
        // intentions are offered at the caret, so stand on each error in turn
        for (e in errors) {
            myFixture.editor.caretModel.moveToOffset(e.startOffset)
            val fix = myFixture.getAvailableIntention(fixName) ?: continue
            myFixture.launchAction(fix)
            return myFixture.editor.document.text
        }
        fail("expected quick fix '$fixName'; errors: ${errors.map { it.description }}")
        return ""
    }

    fun `test create function from an unknown call`() {
        val out = applyFix("fn main() {\n    helper(1, 2);\n}\n", "Create function 'helper'")
        assertTrue(out, out.contains("fn helper(arg0: Int, arg1: Int) {"))
    }

    fun `test add the missing match arm`() {
        val src = "enum Color { Red, Green, Blue }\nfn f(c: Color) -> Int {\n    match c {\n        Color::Red => { return 1; }\n        Color::Green => { return 2; }\n    }\n    return 0;\n}\n"
        val out = applyFix(src, "Add missing match arm 'Blue'")
        assertTrue(out, out.contains("        Color::Blue => {}\n    }"))
    }

    fun `test add the missing struct field`() {
        val src = "struct P { x: Int }\nfn f(p: P) -> Int {\n    return p.y;\n}\n"
        val out = applyFix(src, "Add field 'y' to 'P'")
        assertTrue(out, out.contains("struct P { x: Int\n    y: Int,\n}") || out.contains("y: Int,"))
    }

    fun `test implement the missing interface method`() {
        val src = "interface Greeter {\n    fn greet(&self) -> String;\n    fn shout(&self, n: Int) -> String;\n}\nstruct P { n: String }\nimpl Greeter for P {\n    fn greet(&self) -> String { return self.n; }\n}\n"
        val out = applyFix(src, "Implement 'shout'")
        assertTrue(out, out.contains("    fn shout(&self, n: Int) -> String {}\n}"))
    }

    fun `test add a method that does not exist`() {
        val src = "struct P { n: Int }\nimpl P {\n    fn get(&self) -> Int { return self.n; }\n}\nfn main() {\n    let p = P { n: 1 };\n    p.bump(3);\n}\n"
        val out = applyFix(src, "Add method 'bump' to 'P'")
        assertTrue(out, out.contains("fn bump(&self, arg0: Int) {}"))
    }

    fun `test add a method to a struct that has no impl block creates one`() {
        val src = "struct P { n: Int }\nfn main() {\n    let p = P { n: 1 };\n    p.bump(3, 4);\n}\n"
        val out = applyFix(src, "Add method 'bump' to 'P'")
        assertTrue(out, out.contains("struct P { n: Int }\n\nimpl P {\n    fn bump(&self, arg0: Int, arg1: Int) {}\n}"))
    }

    // The older library files (hotc-mc) use the `.hc` extension; if the editor does not treat them as Hot Chocolate they
    // silently drop out of the compile set and every extern class they declare looks unknown.
    fun `test names declared in an hc extension sibling resolve`() {
        myFixture.addFileToProject("ext/lib.hc", "pub fn from_hc_file() -> Int { return 1; }\n")
        val vf = myFixture.addFileToProject("ext/a.hotc", "fn f() -> Int { return from_hc_file(); }\n").virtualFile
        val msgs = errorsOf(vf)
        assertTrue("unexpected error(s): $msgs", msgs.none { it.contains("unknown") })
    }

    // ---- warnings (the compiler's unused-variable pass) ----
    private fun warnings(src: String): List<com.intellij.codeInsight.daemon.impl.HighlightInfo> {
        myFixture.configureByText("t.hotc", src)
        return myFixture.doHighlighting().filter { it.severity == HighlightSeverity.WARNING }
    }

    fun `test an unused variable is a warning on the variable name`() {
        val src = "fn main() {\n    let used = 1;\n    let leftover = 2;\n    print(\"{used}\");\n}\n"
        val hit = warnings(src).firstOrNull { it.description == "unused variable 'leftover'" }
        assertNotNull("expected an unused-variable warning, got ${warnings(src).map { it.description }}", hit)
        assertEquals("leftover", src.substring(hit!!.startOffset, hit.endOffset))
        assertTrue("an unused variable must not be an error", errors(src).isEmpty())
    }

    fun `test used and underscore variables are not warned about`() {
        val src = "fn main() {\n    let used = 1;\n    let _ignored = 2;\n    var total = 0;\n    total = total + used;\n    print(\"{total}\");\n}\n"
        assertTrue(warnings(src).map { it.description }.toString(), warnings(src).isEmpty())
    }

    fun `test prefix an unused variable with an underscore`() {
        val src = "fn main() {\n    let leftover = 2;\n}\n"
        myFixture.configureByText("t.hotc", src)
        myFixture.doHighlighting()
        myFixture.editor.caretModel.moveToOffset(src.indexOf("leftover"))
        val fix = myFixture.getAvailableIntention("Rename 'leftover' to '_leftover'")
        assertNotNull("available: ${myFixture.availableIntentions.map { it.text }}", fix)
        myFixture.launchAction(fix!!)
        assertEquals("fn main() {\n    let _leftover = 2;\n}\n", myFixture.editor.document.text)
    }

    fun `test remove an unused import deletes its whole line`() {
        val src = "use strings;\nuse json;\nfn main() {\n    print(str_starts_with(\"a\", \"a\"));\n}\n"
        myFixture.configureByText("t.hotc", src)
        myFixture.doHighlighting()
        myFixture.editor.caretModel.moveToOffset(src.indexOf("json"))
        val fix = myFixture.getAvailableIntention("Remove unused import 'json'")
        assertNotNull("available: ${myFixture.availableIntentions.map { it.text }}", fix)
        myFixture.launchAction(fix!!)
        assertEquals("use strings;\nfn main() {\n    print(str_starts_with(\"a\", \"a\"));\n}\n", myFixture.editor.document.text)
    }

    fun `test remove an unused function deletes it with its comment and the blank line after`() {
        val src = "// helper nobody calls\nfn leftover(a: Int) -> Int {\n    if a > 0 { return a; }\n    return 0;\n}\n\nfn main() {\n    print(1);\n}\n"
        myFixture.configureByText("t.hotc", src)
        myFixture.doHighlighting()
        myFixture.editor.caretModel.moveToOffset(src.indexOf("leftover"))
        val fix = myFixture.getAvailableIntention("Remove unused function 'leftover'")
        assertNotNull("available: ${myFixture.availableIntentions.map { it.text }}", fix)
        myFixture.launchAction(fix!!)
        assertEquals("fn main() {\n    print(1);\n}\n", myFixture.editor.document.text)
    }

    fun `test a generic method call resolves to its hoisted function and a stdlib style call to its underscore function`() {
        val src = "struct Stack<T> { items: Vec<T> }\nfn Stack__map_all<T, U>(self: &Stack<T>) -> Int { return 0; }\nfn stack_size(s: &Stack<Int>) -> Int { return 1; }\nfn f(s: Stack<Int>) {\n    let a = s.map_all::<String>();\n    let b = s.size();\n}\n"
        myFixture.configureByText("t.hotc", src)
        for ((callName, fnName) in listOf("map_all" to "Stack__map_all", "size" to "stack_size")) {
            val offset = myFixture.file.text.indexOf(".$callName") + 2
            val ref = myFixture.file.findReferenceAt(offset)
            assertNotNull("no reference on $callName", ref)
            val target = ref!!.resolve()
            assertEquals(fnName, target?.text)
        }
    }

    // ---- move-checker quick fixes ----
    fun `test a value moved into a by-value parameter offers to take it by reference`() {
        val src = "fn take(v: [Int]) -> Int { return v.length; }\n" + "fn main() {\n    let n = [1, 2];\n    let a = take(n);\n    let b = take(n);\n}\n"
        val out = applyFix(src, "Take parameter 'v' of 'take' by reference")
        assertTrue(out, out.startsWith("fn take(v: &[Int]) -> Int"))
    }

    fun `test a value moved by a let offers to borrow it instead`() {
        val src = "fn main() {\n    let m = [3];\n    let c = m;\n    let d = m;\n}\n"
        val out = applyFix(src, "Borrow 'm' instead of moving it")
        assertTrue(out, out.contains("let c = &m;"))
    }

    fun `test the strings topic and new vec helpers are known to the compiler`() {
        val src = "use strings;" + System.lineSeparator() + "fn main() {" + System.lineSeparator() +
            "    let parts = str_split(\"a,b\", \",\");" + System.lineSeparator() +
            "    print(str_join(&parts, \"-\"));" + System.lineSeparator() +
            "    var nums = vec_of(1);" + System.lineSeparator() +
            "    nums.reverse();" + System.lineSeparator() + "}" + System.lineSeparator()
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test the fs topic and empty collections are known to the compiler`() {
        val nl = System.lineSeparator()
        val src = "use fs;" + nl + "use collections;" + nl + "fn main() {" + nl +
            "    let name = path_file_name(path_join(\"a\", \"b.txt\"));" + nl +
            "    var seen = hash_set_empty();" + nl +
            "    seen.add(name);" + nl +
            "    print(seen.is_empty());" + nl +
            "    match fs_read_file(name) {" + nl +
            "        Ok { value } => { print(value); }" + nl +
            "        Err { error } => { print(error); }" + nl +
            "    }" + nl + "}" + nl
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test the format and time topics are known to the compiler`() {
        val nl = System.lineSeparator()
        val src = "use format;" + nl + "use time;" + nl + "fn main() {" + nl +
            "    print(fmt_fixed(3.14159, 2));" + nl +
            "    print(fmt_thousands(1234567L));" + nl +
            "    print(time_format_utc(time_now_ms(), \"yyyy-MM-dd\"));" + nl +
            "    let w = stopwatch_start();" + nl +
            "    print(w.elapsed_ms());" + nl + "}" + nl
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test the vecops topic accepts lambdas and Ord`() {
        val nl = System.lineSeparator()
        val src = "use vecops;" + nl + "struct Item { price: Int }" + nl +
            "impl Ord for Item {" + nl + "    fn compare(&self, other: &Item) -> Int { return self.price - other.price; }" + nl + "}" + nl +
            "fn main() {" + nl +
            "    var xs = vec_of(5);" + nl +
            "    let big = vec_filter_ints(&xs, |x| x > 10);" + nl +
            "    print(vec_join_ints(&big, \",\"));" + nl +
            "    var items = vec_of(Item { price: 3 });" + nl +
            "    let sorted = vec_sort(items);" + nl + "}" + nl
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test code after a return is an unreachable warning on that line`() {
        val src = "fn f() -> Int {" + System.lineSeparator() + "    return 1;" + System.lineSeparator() + "    print(2);" + System.lineSeparator() + "}" + System.lineSeparator()
        val hit = warnings(src).firstOrNull { it.description == "unreachable code" }
        assertNotNull("expected an unreachable-code warning, got ${warnings(src).map { it.description }}", hit)
        // offsets are positions in the editor's text, whose line endings the fixture normalizes
        assertEquals("print(2);", myFixture.file.text.substring(hit!!.startOffset, hit.endOffset))
        assertTrue("it must not be an error", errors(src).isEmpty())
    }

    fun `test a return inside an if does not make the rest unreachable`() {
        val src = "fn f(n: Int) -> Int {" + System.lineSeparator() + "    if n > 0 {" + System.lineSeparator() + "        return 1;" + System.lineSeparator() + "    }" + System.lineSeparator() + "    return 0;" + System.lineSeparator() + "}" + System.lineSeparator()
        assertTrue(warnings(src).map { it.description }.toString(), warnings(src).none { it.description == "unreachable code" })
    }

    fun `test a private function nothing calls is an unused warning but pub and called ones are not`() {
        val nl = System.lineSeparator()
        val src = "fn leftover() -> Int { return 1; }" + nl + "fn used() -> Int { return 2; }" + nl + "pub fn exported() -> Int { return 3; }" + nl +
            "fn main() {" + nl + "    print(used() + exported());" + nl + "}" + nl
        val hits = warnings(src).filter { it.description?.startsWith("unused function") == true }
        assertEquals(hits.map { it.description }.toString(), 1, hits.size)
        assertEquals("unused function 'leftover'", hits[0].description)
        assertEquals("leftover", myFixture.file.text.substring(hits[0].startOffset, hits[0].endOffset))
    }

    fun `test a use line whose topic is never mentioned is an unused import warning`() {
        val nl = System.lineSeparator()
        val src = "use json;" + nl + "use strings;" + nl + "fn main() {" + nl + "    print(str_starts_with(\"hi\", \"h\"));" + nl + "}" + nl
        val hits = warnings(src).filter { it.description?.startsWith("unused import") == true }
        assertEquals(hits.map { it.description }.toString(), listOf("unused import 'json'"), hits.map { it.description })
        assertEquals("json", myFixture.file.text.substring(hits[0].startOffset, hits[0].endOffset))
    }

    fun `test a static that calls into Minecraft is a warning but a plain Java one is not`() {
        val nl = System.lineSeparator()
        val src = "extern class JObj = \"java.lang.Object\" {}" + nl +
            "extern class Registries = \"net.minecraft.core.registries.BuiltInRegistries\" {" + nl + "    static ITEM: JObj;" + nl + "}" + nl +
            "extern class Plain = \"java.util.ArrayList\" {" + nl + "    fn new() -> Self;" + nl + "}" + nl +
            "static EAGER: JObj = Registries::ITEM;" + nl + "static NAMES: Plain = Plain::new();" + nl + "fn main() {" + nl + "    print(1);" + nl + "}" + nl
        val hits = warnings(src).filter { it.description?.startsWith("static '") == true }
        assertEquals(hits.map { it.description }.toString(), 1, hits.size)
        assertTrue(hits[0].description!!.contains("'EAGER'"))
        assertEquals("EAGER", myFixture.file.text.substring(hits[0].startOffset, hits[0].endOffset))
    }

    fun `test a keyword can be a method name`() {
        val nl = System.lineSeparator()
        val src = "struct Gadget { n: Int }" + nl + "impl Gadget {" + nl + "    fn use(&self) -> Int { return self.n; }" + nl + "    fn match(&self, x: Int) -> Int { return x; }" + nl + "}" + nl +
            "fn main() {" + nl + "    let g = Gadget { n: 1 };" + nl + "    print(g.use() + g.match(2));" + nl + "}" + nl
        assertTrue("unexpected error(s): ${errors(src).map { it.description }}", errors(src).isEmpty())
    }

    fun `test a method can have its own type parameters`() {
        val nl = System.lineSeparator()
        val src = "interface Fn1<A, R> {" + nl + "    fn call(&self, a: A) -> R;" + nl + "}" + nl +
            "struct Stack<T> { items: Vec<T> }" + nl +
            "impl Stack<T> {" + nl + "    fn map<U>(&self, f: &dyn Fn1<T, U>) -> Stack<U> {" + nl +
            "        var out = Vec<U> { data: [], len: 0 };" + nl + "        return Stack<U> { items: out };" + nl + "    }" + nl + "}" + nl +
            "fn main() {" + nl + "    var v = vec_of(1);" + nl + "    let s = Stack<Int> { items: v };" + nl +
            "    let d = s.map(|x| x * 2);" + nl + "    print(d.items.length());" + nl + "}" + nl
        assertTrue("unexpected error(s): ${errors(src).map { it.description }}", errors(src).isEmpty())
    }

    fun `test method style calls fall back to type_method functions`() {
        val nl = System.lineSeparator()
        val src = "use vecops;" + nl + "fn main() {" + nl + "    let xs = vec_of(1);" + nl + "    let ys = xs.map(|x| x * 2);" + nl + "    print(ys.length());" + nl + "}" + nl
        assertTrue("unexpected error(s): ${errors(src).map { it.description }}", errors(src).isEmpty())
    }

    // ---- errors in other files ----
    fun `test a sibling file with an error is flagged as a problem file and unflagged when fixed`() {
        val sibling = myFixture.addFileToProject("pp/b.hotc", "fn broken() -> Int { return missing_name; }\n")
        val open = myFixture.addFileToProject("pp/a.hotc", "fn fine() -> Int { return 1; }\n").virtualFile
        // (the unit-test environment's problem solver is a no-op mock, so check what the annotator told it to do)
        myFixture.configureFromExistingVirtualFile(open)
        myFixture.doHighlighting()
        assertEquals(mapOf("b.hotc" to true), HcFrontEndHost.lastProblemDecisions)
        com.intellij.openapi.application.WriteAction.run<RuntimeException> {
            com.intellij.openapi.vfs.VfsUtil.saveText(sibling.virtualFile, "fn broken() -> Int { return 1; }\n")
        }
        myFixture.doHighlighting()
        assertEquals(mapOf("b.hotc" to false), HcFrontEndHost.lastProblemDecisions)
    }

    fun `test generic interfaces and lambdas with inferred result types are accepted`() {
        val nl = System.lineSeparator()
        val src = "interface Fn1<A, R> {" + nl + "    fn call(&self, a: A) -> R;" + nl + "}" + nl +
            "fn vec_map<T, U>(v: &Vec<T>, f: &dyn Fn1<T, U>) -> Vec<U> {" + nl +
            "    var out = Vec<U> { data: [], len: 0 };" + nl +
            "    var i = 0;" + nl +
            "    while i < v.length() {" + nl + "        out.push(f.call(v.get(i)));" + nl + "        i = i + 1;" + nl + "    }" + nl +
            "    return out;" + nl + "}" + nl +
            "struct Doubler {}" + nl +
            "impl Fn1<Int, Int> for Doubler {" + nl + "    fn call(&self, a: Int) -> Int { return a * 2; }" + nl + "}" + nl +
            "fn main() {" + nl +
            "    var xs = vec_of(1);" + nl +
            "    let ys = vec_map(&xs, |x| x + 1);" + nl +
            "    let d = Doubler {};" + nl +
            "    let zs = vec_map(&xs, &d);" + nl +
            "    print(ys.length() + zs.length());" + nl + "}" + nl
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test a generic interface impl that misses a method is reported`() {
        val nl = System.lineSeparator()
        val src = "interface Fn1<A, R> {" + nl + "    fn call(&self, a: A) -> R;" + nl + "}" + nl +
            "struct Bad {}" + nl + "impl Fn1<Int, Int> for Bad {" + nl + "}" + nl
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("expected the missing method to be reported, got $msgs", msgs.any { it.contains("missing implementation of 'call' required by interface 'Fn1\$Int\$Int'") })
    }

    fun `test Duration and Instant mix only the ways that make sense`() {
        val nl = System.lineSeparator()
        val ok = "use time;" + nl + "fn main() {" + nl +
            "    let start = instant_now();" + nl +
            "    let took = instant_now() - start;" + nl +
            "    if took > duration_seconds(2L) { print(took.format()); }" + nl +
            "    let deadline = start + duration_minutes(5L);" + nl +
            "    print(deadline < start);" + nl + "}" + nl
        assertTrue("unexpected error(s): ${errors(ok).map { it.description }}", errors(ok).isEmpty())
        val bad = "use time;" + nl + "fn main() {" + nl + "    let t = instant_now();" + nl + "    let u = t + t;" + nl + "}" + nl
        assertTrue(errors(bad).map { it.description }.toString(), errors(bad).any { it.description?.contains("expects Duration, got Instant") == true })
    }

    fun `test the pipeline operator is accepted`() {
        val nl = System.lineSeparator()
        val src = "fn double(x: Int) -> Int { return x * 2; }" + nl + "fn add(a: Int, b: Int) -> Int { return a + b; }" + nl +
            "fn main() {" + nl + "    print(1 |> add(2) |> double());" + nl + "    print(5 |> double);" + nl + "}" + nl
        assertTrue("unexpected error(s): ${errors(src).map { it.description }}", errors(src).isEmpty())
        val bad = "fn main() {" + nl + "    print(1 |> 2);" + nl + "}" + nl
        assertTrue(errors(bad).map { it.description }.toString(), errors(bad).any { it.description?.contains("'|>'") == true })
    }

    fun `test overloaded functions and methods are accepted and a call no member takes is reported`() {
        val nl = System.lineSeparator()
        val decls = "struct S { n: Int }" + nl +
            "impl S {" + nl + "    fn get_it(&self) -> Int { return self.n; }" + nl + "    fn get_it(&self, a: Int) -> Int { return a; }" + nl + "}" + nl +
            "fn show(x: Int) -> String { return \"i\"; }" + nl + "fn show(x: String) -> String { return x; }" + nl
        val ok = decls + "fn main() {" + nl + "    let s = S { n: 1 };" + nl + "    print(s.get_it() + s.get_it(2));" + nl + "    print(show(1) + show(\"a\"));" + nl + "}" + nl
        assertTrue("unexpected error(s): ${errors(ok).map { it.description }}", errors(ok).isEmpty())
        val bad = decls + "fn main() {" + nl + "    print(show(true));" + nl + "}" + nl
        val msgs = errors(bad).mapNotNull { it.description }
        assertTrue(msgs.toString(), msgs.any { it.contains("no 'show' takes (Bool)") })
    }

    fun `test the one-name maths functions are accepted, convert nothing and step aside for the program's own`() {
        val ok = "use math;\nfn main() {\n    print(abs(-1) + max(2, 3));\n    print(sqrt(2.0));\n}\n"
        assertTrue("unexpected error(s): ${errors(ok).map { it.description }}", errors(ok).isEmpty())
        val own = "use math;\nfn abs(x: Int) -> String { return \"mine\"; }\nfn main() {\n    print(abs(1));\n}\n"
        assertTrue("unexpected error(s): ${errors(own).map { it.description }}", errors(own).isEmpty())
        val msgs = errors("use math;\nfn main() {\n    print(sqrt(2));\n}\n").mapNotNull { it.description }
        assertTrue(msgs.toString(), msgs.any { it.contains("no 'sqrt' takes (Int)") })
    }

    fun `test a wrong struct and a function that does not fit the receiver are flagged`() {
        val src = "struct A { n: Int }\nstruct B { n: Int }\nfn twice(n: Int) -> Int { return n * 2; }\nfn make() -> A { return B { n: 1 }; }\nfn main() {\n    print(true.twice());\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue(msgs.toString(), msgs.any { it.contains("cannot return B") })
        assertTrue(msgs.toString(), msgs.any { it.contains("takes Int first") })
    }

    fun `test an error in one member of an overload set is flagged on the file that declares it`() {
        myFixture.addFileToProject("ov/b.hotc", "fn pick(x: String) -> Int { return missing_name; }\n")
        val open = myFixture.addFileToProject("ov/a.hotc", "fn pick(x: Int) -> Int { return x; }\n").virtualFile
        myFixture.configureFromExistingVirtualFile(open)
        val found = myFixture.doHighlighting().filter { it.severity == com.intellij.lang.annotation.HighlightSeverity.ERROR }
        assertTrue("the open file has no mistake: ${found.map { it.description }}", found.isEmpty())
        assertEquals(mapOf("b.hotc" to true), HcFrontEndHost.lastProblemDecisions)
    }

    fun `test the json topic is known to the compiler`() {
        val nl = System.lineSeparator()
        val src = "use json;" + nl + "fn main() {" + nl +
            "    let doc = json_object();" + nl + "    json_set(&doc, \"n\", json_int(1));" + nl +
            "    match json_parse(json_to_string(&doc)) {" + nl +
            "        Ok { value } => { print(json_as_int(&json_get_or_null(&value, \"n\"), 0)); }" + nl +
            "        Err { error } => { print(error); }" + nl + "    }" + nl + "}" + nl
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test own self consumes the receiver and the later use is underlined`() {
        val src = "struct A { n: Int }\nstruct B { n: Int }\nimpl A {\n    fn next(own self) -> B { return B { n: self.n }; }\n    fn peek(&self) -> Int { return self.n; }\n}\n" +
            "fn main() {\n    let a = A { n: 1 };\n    let p = a.peek();\n    let b = a.next();\n    let q = a.peek();\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("use of moved value 'a'") == true }
        assertNotNull("expected a move error after 'own self', got ${errors(src).map { it.description }}", hit)
        assertEquals("a", src.substring(hit!!.startOffset, hit.endOffset))
        assertEquals(src.lastIndexOf("a.peek()"), hit.startOffset)
        // the borrowing call before the consuming one is fine
        assertEquals(1, errors(src).count { it.description?.contains("moved") == true })
    }

    fun `test a phantom generic impl is accepted`() {
        val ok = "struct Loading { }\nstruct Ready { }\nstruct Tex<S> { path: String }\n" +
            "impl Tex<Loading> {\n    fn poll(own self) -> Tex<Ready> { return Tex<Ready> { path: self.path }; }\n}\n" +
            "impl Tex<Ready> {\n    fn draw(&self) -> String { return self.path; }\n}\n" +
            "fn main() {\n    let t = Tex<Loading> { path: \"a\" };\n    let r = t.poll();\n    let s = r.draw();\n}\n"
        assertEquals("no errors expected, got ${errors(ok).map { it.description }}", 0, errors(ok).size)
    }

    fun `test a method from another instantiation is underlined on the call`() {
        val src = "struct Loading { }\nstruct Ready { }\nstruct Tex<S> { path: String }\n" +
            "impl Tex<Loading> {\n    fn poll(&self) -> Tex<Ready> { return Tex<Ready> { path: self.path }; }\n}\n" +
            "impl Tex<Ready> {\n    fn draw(&self) -> String { return self.path; }\n}\n" +
            "fn main() {\n    let t = Tex<Loading> { path: \"a\" };\n    let s = t.draw();\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("no method 'draw' on 'Tex<Loading>'") == true }
        assertNotNull("expected the per-instantiation error, got ${errors(src).map { it.description }}", hit)
    }

    fun `test a per-instantiation impl in another file than its struct still applies to its instantiation only`() {
        myFixture.addFileToProject("ph/types.hotc", "pub struct Loading { }\npub struct Ready { }\npub struct Tex<S> { path: String }\n")
        myFixture.addFileToProject("ph/impls.hotc",
            "impl Tex<Loading> {\n    fn poll(&self) -> Tex<Ready> { return Tex<Ready> { path: self.path }; }\n}\n" +
                "impl Tex<Ready> {\n    fn draw(&self) -> String { return self.path; }\n}\n")
        val vf = myFixture.addFileToProject("ph/main.hotc",
            "fn main() {\n    let t = Tex<Loading> { path: \"a\" };\n    let s = t.draw();\n}\n").virtualFile
        val msgs = errorsOf(vf)
        assertTrue("expected the per-instantiation error, got: $msgs", msgs.any { it.contains("no method 'draw'") })
    }

    fun `test a static of another instantiation is reported`() {
        val src = "struct Loading { }\nstruct Ready { }\nstruct Tex<S> { path: String }\n" +
            "impl Tex<Ready> {\n    static fn blank() -> Tex<Ready> { return Tex<Ready> { path: \"b\" }; }\n}\n" +
            "fn main() {\n    let ok = Tex::<Ready>::blank();\n    let bad = Tex::<Loading>::blank();\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("expected an error for the Loading static, got $msgs", msgs.any { it.contains("blank") })
        assertEquals(1, msgs.count { it.contains("blank") })
    }

    // Language conveniences of 2026-12 (see examples/compiler_fixes.hotc): the editor must neither underline them nor show a syntax error.
    fun `test two strings can be ordered with less-than and greater-than`() {
        val src = "fn main() {\n    let a = \"apple\" < \"pear\";\n    let b = \"pear\" >= \"fig\";\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test the regex and trimming string methods are known`() {
        val src = "fn main() {\n    let a = \"a1\".matches(\"[a-z][0-9]\");\n    let b = \"a1\".replaceAll(\"[0-9]\", \"#\");\n" +
            "    let c = \" x \".strip();\n    let d = \" \".isBlank();\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test a static call on a generic type with its arguments written out has no errors`() {
        val src = "struct Stack<T> { items: [T] }\nimpl Stack<T> {\n    static fn make() -> Stack<T> { return Stack<T> { items: [] }; }\n}\n" +
            "fn main() {\n    let s = Stack<Int>::make();\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
        // and the syntax tree has no error marker either
        val psi = myFixture.file
        val bad = com.intellij.psi.util.PsiTreeUtil.findChildrenOfType(psi, com.intellij.psi.PsiErrorElement::class.java)
        assertTrue("syntax error(s): ${bad.map { it.errorDescription }}", bad.isEmpty())
    }

    fun `test a whole number too big for Int says to write an L`() {
        val src = "fn main() {\n    let big = 3000000000;\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("expected the too-big message, got $msgs", msgs.any { it.contains("too big for an Int") && it.contains("3000000000L") })
    }

    fun `test an auto extern gives the real members and no errors`() {
        val src = "extern class Random = \"java.util.Random\" auto;\n" + "fn main() {\n    let r = Random::new(42L);\n    print(r.nextInt(100));\n}\n"
        val msgs = errors(src).mapNotNull { it.description }
        assertTrue("unexpected error(s): $msgs", msgs.isEmpty())
    }

    fun `test a wrong member on an auto extern is underlined where it is written`() {
        val src = "extern class Random = \"java.util.Random\" auto;\n" + "fn main() {\n    let r = Random::new(42L);\n    print(r.nextBanana(100));\n}\n"
        val hit = errors(src).firstOrNull { it.description?.contains("nextBanana") == true }
        assertNotNull("expected an unknown-method error, got ${errors(src).map { it.description }}", hit)
        assertTrue(src.substring(hit!!.startOffset, hit.endOffset).contains("nextBanana"))
    }

    fun `test an unknown JDK class name offers an auto extern`() {
        val src = "fn main() {\n    let r = Random::new(1L);\n}\n"
        myFixture.configureByText("t.hotc", src)
        myFixture.doHighlighting()
        myFixture.editor.caretModel.moveToOffset(src.indexOf("Random"))
        val fix = myFixture.getAvailableIntention("Declare 'Random' with an auto extern (java.util.Random)")
        assertNotNull("available: ${myFixture.availableIntentions.map { it.text }}", fix)
        myFixture.launchAction(fix!!)
        assertTrue(myFixture.editor.document.text.startsWith("extern class Random = \"java.util.Random\" auto;\n"))
    }

    // The editor's own lexer and parser must see the file's characters only: the compiler's `auto` expansion appends text, and an editor
    // tree longer than the document corrupts the file for everything that follows.
    fun `test an auto extern file has a tree exactly as long as its text and no syntax errors`() {
        val src = "extern class Random = \"java.util.Random\" auto;\nfn main() {\n    let r = Random::new(1L);\n}\n"
        val file = myFixture.configureByText("t.hotc", src)
        assertEquals(src.length, file.node.textLength)
        assertEquals(src, file.node.text)
        assertNull(com.intellij.psi.util.PsiTreeUtil.findChildOfType(file, com.intellij.psi.PsiErrorElement::class.java))
    }

    // checking a generic body must not leave the error location inside it
    fun `test an error after a generic call is underlined on the caller's line`() {
        val src = "fn id<T>(v: T) -> T {\n    return v;\n}\n" + "struct Box<T> { v: T }\nimpl Box<T> {\n    fn get(&self) -> T {\n        return self.v;\n    }\n}\n" +
            "fn main() {\n    let a: String = id(5);\n    let b = Box<Int> { v: 1 };\n    let c: String = b.get();\n}\n"
        val found = errors(src)
        for (name in listOf("a", "c")) {
            val hit = found.firstOrNull { it.description?.contains("to '$name' of declared type String") == true }
            assertNotNull("expected a mismatch for '$name', got ${found.map { it.description }}", hit)
            val line = myFixture.editor.document.getLineNumber(hit!!.startOffset)
            assertEquals(src.substring(0, src.indexOf("let $name:")).count { it == '\n' }, line)
        }
    }
}
