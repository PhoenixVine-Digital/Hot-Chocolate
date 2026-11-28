package hc.intellij

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File

// The editor infers the type of an unannotated `let` itself (HCTypeInference.kt) for hover, completion and parameter
// info, in Kotlin, separately from the compiler's checker. This keeps the two from drifting apart: in every corpus
// file the compiler accepts, write each type the editor inferred back into the source (`let x = e;` becomes
// `let x: T = e;`) and ask the compiler again. If the compiler rejects the annotated file, the editor's idea of that
// expression's type is not the compiler's.
class HcTypeInferenceAgreementTest : BasePlatformTestCase() {
    private val primitives = setOf("Int", "Long", "Double", "Float", "Bool", "String", "Char", "Byte", "Short")

    private fun corpus(): List<File> {
        var root: File? = File("").absoluteFile
        while (root != null && !File(root, "examples").isDirectory) root = root.parentFile
        val hc = root ?: error("no HotChocolate checkout (examples dir) above ${File("").absolutePath}")
        return File(hc, "examples").walkTopDown().filter { it.isFile && it.extension == "hotc" }.sortedBy { it.path }.toList()
    }

    private var lastError = ""

    private fun accepted(text: String): Boolean {
        myFixture.configureByText("t.hotc", text)
        val errors = myFixture.doHighlighting().filter { it.severity == HighlightSeverity.ERROR }
        lastError = errors.firstOrNull()?.description ?: ""
        return errors.isEmpty()
    }

    private class Edit(val offset: Int, val type: String, val line: Int, val name: String)

    // (offset just after the let's name, inferred type) for every unannotated simple `let name = ...;` whose type the
    // editor decided on and whose name is bound only once in its fn (shadowing would make the name -> type map ambiguous).
    private fun inferredLets(): List<Edit> {
        val file = myFixture.file
        val document = file.viewProvider.document!!
        val ctx = HCTypeContext(file, collectTopLevelFnSigs(file), collectStructMethodSigs(file))
        val userTypes = PsiTreeUtil.collectElements(file) {
            (it.node?.elementType == HCElementTypes.STRUCT_DECL || it.node?.elementType == HCElementTypes.ENUM_DECL) &&
                !it.text.substringBefore('{').contains('<')
        }.mapNotNull { declaredName(it)?.text }.toSet()
        val edits = ArrayList<Edit>()
        for (fnDecl in PsiTreeUtil.collectElements(file) { it.node?.elementType == HCElementTypes.FN_DECL }) {
            val enclosing = fnDecl.parent?.takeIf { it.node?.elementType == HCElementTypes.IMPL_DECL }?.let { implTargetStructName(it) }
            val types = collectLocalVarTypes(fnDecl, enclosing, ctx)
            val lets = elementsOfType(fnDecl, HCElementTypes.LET_STMT)
            val counts = lets.mapNotNull { declaredName(it)?.text }.groupingBy { it }.eachCount()
            for (let in lets) {
                val nameEl = declaredName(let) ?: continue
                val name = nameEl.text
                if (counts[name] != 1) continue
                if (directChildren(let).any { it.node?.elementType == HCElementTypes.TYPE_REF }) continue
                val after = file.text.substring(nameEl.textRange.endOffset).trimStart()
                if (!after.startsWith("=") || after.startsWith("==")) continue
                val t = types[name] ?: continue
                if (t !in primitives && t !in userTypes) continue
                edits.add(Edit(nameEl.textRange.endOffset, t, document.getLineNumber(nameEl.textOffset) + 1, name))
            }
        }
        return edits
    }

    private fun annotate(text: String, edits: List<Edit>): String {
        val sb = StringBuilder(text)
        for (e in edits.sortedByDescending { it.offset }) sb.insert(e.offset, ": " + e.type)
        return sb.toString()
    }

    fun `test every type the editor infers is accepted by the compiler`() {
        val failures = StringBuilder()
        var files = 0
        var lets = 0
        for (f in corpus()) {
            if (!accepted(f.readText())) continue
            // the fixture normalizes line endings, and the edit offsets are positions in the normalized text
            val text = myFixture.file.text
            files++
            val edits = inferredLets()
            if (edits.isEmpty()) continue
            lets += edits.size
            if (accepted(annotate(text, edits))) continue
            // something disagrees; find which lets, one at a time
            for (e in edits) {
                if (!accepted(annotate(text, listOf(e)))) {
                    failures.append("${f.name}:${e.line}  editor infers '${e.type}' for '${e.name}', the compiler says: $lastError" + System.lineSeparator())
                }
            }
        }
        println("HcTypeInferenceAgreementTest: $lets inferred lets in $files compiler-clean files")
        assertTrue("the editor's inferred types disagree with the compiler:" + System.lineSeparator() + failures, failures.isEmpty())
    }
}
