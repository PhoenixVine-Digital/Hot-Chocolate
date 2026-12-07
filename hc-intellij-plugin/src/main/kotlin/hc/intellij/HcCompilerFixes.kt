package hc.intellij

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.lang.annotation.AnnotationBuilder
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile

// Quick fixes for the COMPILER's diagnostics (HcCompilerAnnotator.hotc attaches them through `attach`).
//
// The compiler hands the IDE a message and an exact source range; the fixes here work from just those two things plus the
// file text -- no PSI, no second analysis. Each fix is a single document insertion computed up front, so it is cheap to
// build and trivially undoable. IntelliJ drops an annotation's fixes as soon as the text changes and the file is
// re-annotated, so the offsets are never applied to text they were not computed from.
//
// Which edit fixes which diagnostic is worked out in Hot Chocolate (`src/main/hotc/CompilerFixes.hotc`, compiled into
// `hc.intellij.front.HcFrontEnd`); what stays here is the `IntentionAction` that applies it.
object HcCompilerFixes {
    private val FIX: java.lang.reflect.Method by lazy {
        Class.forName("hc.intellij.front.HcFrontEnd").getMethod(
            "fx_fix", String::class.java, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, String::class.java, String::class.java,
        )
    }

    // Called from HC: adds every applicable fix for one diagnostic to the annotation under construction.
    @JvmStatic
    fun attach(builder: AnnotationBuilder, text: String, start: Int, end: Int, message: String, hint: String): AnnotationBuilder {
        var b = builder
        for (fix in fixesFor(text, start, end, message, hint)) b = b.withFix(fix)
        return b
    }

    fun fixesFor(text: String, start: Int, end: Int, message: String, hint: String = ""): List<IntentionAction> {
        val flat = try {
            FIX.invoke(null, text, start, end, message, hint) as List<*>
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
        val fixes = ArrayList<IntentionAction>()
        if (flat.size >= 4) fixes.add(TextInsertFix(flat[0] as String, (flat[1] as String).toInt(), flat[2] as String, (flat[3] as String).toInt()))
        useFix(text, message)?.let { fixes.add(0, it) }
        externFix(text, message)?.let { fixes.add(it) }
        return fixes
    }

    // "unknown function 'hash_map_new'" (or an unknown struct/type) in a file that lists its `use` lines: when exactly one stdlib topic declares the name
    // and the file does not use it yet, offer to add `use topic;` after the last `use` line (or at the top).
    private val UNKNOWN = Regex("""^unknown (?:function|struct or enum variant|extern class or struct|struct|type|variable) '([A-Za-z_][A-Za-z0-9_]*)'""")

    fun useFix(text: String, message: String): IntentionAction? {
        val name = UNKNOWN.find(message)?.groupValues?.get(1) ?: return null
        val topics = HcStdlibIndex.topicsFor(name).distinct()
        if (topics.size != 1) return null
        val topic = topics[0]
        val (at, lines) = HcUseLines.insertion(text, topic) ?: return null
        return TextInsertFix("Add 'use $topic;'", at, lines)
    }

    // "unknown struct 'Random'" and the like, when a JDK class of that name exists: offer an `auto` extern declaration for it (the compiler writes the
    // real members when it reads the file). Only when exactly one common package has such a class, and the file does not declare the name already.
    private val JDK_PACKAGES = listOf("java.lang", "java.util", "java.io", "java.nio.file", "java.nio", "java.util.function", "java.util.concurrent", "java.util.concurrent.atomic", "java.time", "java.net", "java.math", "java.util.regex", "java.nio.charset")

    fun jdkClassesNamed(name: String): List<String> =
        JDK_PACKAGES.map { "$it.$name" }.filter { try { Class.forName(it, false, ClassLoader.getSystemClassLoader()); true } catch (e: Throwable) { false } }

    fun externFix(text: String, message: String): IntentionAction? {
        val name = UNKNOWN.find(message)?.groupValues?.get(1) ?: return null
        if (name[0] !in 'A'..'Z') return null
        if (Regex("""extern\s+(class|interface)\s+$name""").containsMatchIn(text)) return null
        val found = jdkClassesNamed(name)
        if (found.size != 1) return null
        val line = "extern class $name = \"${found[0]}\" auto;\n"
        val externs = Regex("""^(pub\s+)?extern\s+(class|interface)\s""", RegexOption.MULTILINE).findAll(text).toList()
        val uses = Regex("""^use\s+([a-z_0-9]+)\s*;""", RegexOption.MULTILINE).findAll(text).toList()
        val lastDecl = externs.lastOrNull()?.range?.first ?: uses.lastOrNull()?.range?.last
        val anchor = if (lastDecl == null) 0 else text.indexOf('\n', lastDecl).let { i -> if (i < 0) text.length else i + 1 }
        val prefix = if (anchor == text.length && anchor > 0 && !text.endsWith("\n")) "\n" else ""
        return TextInsertFix("Declare '$name' with an auto extern (${found[0]})", anchor, prefix + line)
    }

    private class TextInsertFix(private val label: String, private val offset: Int, private val insertText: String, private val delete: Int = 0) : IntentionAction {
        override fun getText() = label
        override fun getFamilyName() = "HotChocolate"
        override fun startInWriteAction() = true
        override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?) = file != null
        override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
            val target = file ?: return
            val document = editor?.document ?: PsiDocumentManager.getInstance(project).getDocument(target) ?: return
            if (offset + delete > document.textLength) return
            if (delete > 0) document.replaceString(offset, offset + delete, insertText) else document.insertString(offset, insertText)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }
}
