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
        if (flat.size < 4) return emptyList()
        return listOf(TextInsertFix(flat[0] as String, (flat[1] as String).toInt(), flat[2] as String, (flat[3] as String).toInt()))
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
