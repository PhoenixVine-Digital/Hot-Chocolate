package hc.intellij

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

// The editor's name resolution (HCReferences.kt -- go to definition, rename, find usages, safe delete) is hand-written
// Kotlin and the compiler's is not, so they can drift: a language change teaches the compiler a new binding form and
// the editor silently stops resolving it (rename then misses uses, which is worse than an error).
//
// This keeps them honest. In every corpus file the COMPILER accepts without a single error, each plain name use must
// either resolve in the editor or be a name the project does not declare itself (stdlib / builtin functions, which the
// editor deliberately does not resolve). A bare name the editor cannot resolve although the file declares it is a
// binding form the editor does not understand.
class HcResolveAgreementTest : BasePlatformTestCase() {
    private fun hcRoot(): File {
        var root: File? = File("").absoluteFile
        while (root != null && !File(root, "examples").isDirectory) root = root.parentFile
        return root ?: error("no HotChocolate checkout (examples dir) above ${File("").absolutePath}")
    }

    private fun corpus(): List<File> {
        val hc = hcRoot()
        return listOf(File(hc, "examples"), File(hc, "stdlib"), File(hc, "selfhost"))
            .flatMap { d -> d.walkTopDown().onEnter { it.name != "bootstrap" }.filter { it.isFile && it.extension == "hotc" }.toList() }
            .sortedBy { it.path }
    }

    // Every name the file itself introduces: fn/struct/enum/let/var/const/static names, parameters, loop and pattern
    // bindings -- anything written as `NAME:` (not `name::<T>`, a call with explicit type arguments) or after one of those keywords, or inside `|a, b|` / `(a, b)` binders.
    private fun declaredNames(text: String): Set<String> {
        val names = HashSet<String>()
        Regex("""\b(?:fn|struct|enum|let|var|const|static|for|using|interface|extern\s+class)\s+(?:mut\s+)?([A-Za-z_][A-Za-z_0-9]*)""").findAll(text).forEach { names.add(it.groupValues[1]) }
        Regex("""([A-Za-z_][A-Za-z_0-9]*)\s*:(?!:)""").findAll(text).forEach { names.add(it.groupValues[1]) }
        Regex("""\|([^|]*)\|""").findAll(text).forEach { m -> Regex("""[A-Za-z_][A-Za-z_0-9]*""").findAll(m.groupValues[1]).forEach { names.add(it.value) } }
        Regex("""\blet\s*\(([^)]*)\)""").findAll(text).forEach { m -> Regex("""[A-Za-z_][A-Za-z_0-9]*""").findAll(m.groupValues[1]).forEach { names.add(it.value) } }
        Regex("""\{\s*([^{}=]*?)\s*\}\s*=""").findAll(text).forEach { m -> Regex("""[A-Za-z_][A-Za-z_0-9]*""").findAll(m.groupValues[1]).forEach { names.add(it.value) } }
        // `fn drop(&mut self)` is a destructor method, not a function: a call `drop(x)` is the builtin, which the editor does not resolve
        names.remove("drop")
        return names
    }

    // The file's code without comments and string contents, which can mention declarations they do not make.
    private fun code(text: String): String {
        val noComments = text.lines().joinToString("\n") { it.substringBefore("//") }
        val sb = StringBuilder()
        var inString = false
        var i = 0
        while (i < noComments.length) {
            val c = noComments[i]
            if (inString && c == '\\') { i += 2; continue }
            if (c == '"') { inString = !inString; sb.append(c) }
            else if (!inString) sb.append(c)
            i++
        }
        // the pipeline operator `|>` is not a lambda parameter bar
        return sb.toString().replace("|>", "  ")
    }

    private class Tally { val failures = StringBuilder(); var clean = 0; var uses = 0; var resolved = 0; var files = 0 }

    // Checks the file currently open in the fixture, if the compiler accepts it. `declared` is every name the program
    // (this file, or this file and the files compiled with it) declares.
    private fun checkOpenFile(name: String, declared: Set<String>, t: Tally) {
        t.files++
        val errors = myFixture.doHighlighting().filter { it.severity == HighlightSeverity.ERROR }
        if (errors.isNotEmpty()) return
        t.clean++
        val file = myFixture.file
        for (ref in PsiTreeUtil.collectElements(file) { it.node?.elementType == HCElementTypes.REF_EXPR }) {
            val ident = ref.firstChild?.takeIf { it.node?.elementType == HCTokenTypes.IDENT } ?: continue
            // annotation arguments (`value: ...`, `hp >= 0` in `@requires`) are not name uses of the code around them
            if (generateSequence(ref.parent) { it.parent }.takeWhile { it !is com.intellij.psi.PsiFile }
                    .any { it.node?.elementType == HCElementTypes.ANNOTATION }) continue
            t.uses++
            val found = ref.references.firstOrNull()
            if (found?.resolve() != null) { t.resolved++; continue }
            // inside generic code the compiler picks an overload per type argument, so there is no one answer: offering the
            // choice is right there, and only there
            if (found is PsiPolyVariantReference && found.multiResolve(false).size > 1 && isInGenericCode(ref)) { t.resolved++; continue }
            if (ident.text !in declared) continue
            val line = file.viewProvider.document?.getLineNumber(ref.textOffset)?.plus(1)
            t.failures.append("${name}:$line  '${ident.text}' is declared in the file but does not resolve\n")
        }
    }

    private fun isInGenericCode(el: PsiElement): Boolean = generateSequence(el.parent) { it.parent }.takeWhile { it !is com.intellij.psi.PsiFile }.any {
        val type = it.node?.elementType
        (type == HCElementTypes.IMPL_DECL && it.text.substringBefore('{').contains('<')) ||
            (type == HCElementTypes.FN_DECL && it.text.substringBefore('(').contains('<'))
    }

    private fun report(label: String, t: Tally) {
        println("HcResolveAgreementTest[$label]: ${t.clean} of ${t.files} files compiler-clean, ${t.uses} name uses, ${t.resolved} resolved")
        assertTrue("the editor cannot resolve names the compiler accepts:" + System.lineSeparator() + t.failures, t.failures.isEmpty())
    }

    fun `test every plain name use the compiler accepts resolves in the editor`() {
        val t = Tally()
        for (f in corpus()) {
            val text = f.readText()
            myFixture.configureByText("t.hotc", text)
            checkOpenFile(f.name, declaredNames(code(text)), t)
        }
        report("compiler repo", t)
    }

    // PhoenixEssentials and hotc-mc are compiled together (a Gradle `sourceDirs` merge), so their names cross files: lay
    // them out in the fixture the same way and let the editor find the other roots through that build file.
    fun `test the Essentials port and hotc-mc resolve across files`() {
        val hc = hcRoot()
        val essentials = File(hc.parentFile.parentFile, "PFT Core/PhoenixEssentials/src/main/hotc")
        val lib = File(hc.parentFile, "hotc-mc")
        if (!essentials.isDirectory || !lib.isDirectory) return
        myFixture.addFileToProject("proj/build.gradle", "hcCompileMerged1 {" + System.lineSeparator() + "    sourceDirs file('src/main/hotc'), file('../lib')" + System.lineSeparator() + "}" + System.lineSeparator())
        val own = essentials.listFiles { f -> f.extension == "hotc" }!!.sortedBy { it.name }
        val libFiles = lib.listFiles { f -> f.extension == "hc" || f.extension == "hotc" }!!.sortedBy { it.name }
        val declared = HashSet<String>()
        val added = own.map { f ->
            declared.addAll(declaredNames(code(f.readText())))
            myFixture.addFileToProject("proj/src/main/hotc/" + f.name, f.readText()).virtualFile
        }
        libFiles.forEach { f ->
            declared.addAll(declaredNames(code(f.readText())))
            myFixture.addFileToProject("lib/" + f.name, f.readText())
        }
        val t = Tally()
        for (vf in added) {
            myFixture.configureFromExistingVirtualFile(vf)
            checkOpenFile(vf.name, declared, t)
        }
        report("Essentials + hotc-mc", t)
    }
}
