package hc.intellij

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.daemon.impl.HighlightInfoType
import com.intellij.codeInsight.highlighting.HighlightManager
import com.intellij.codeHighlighting.HighlightDisplayLevel
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.codeInsight.daemon.impl.analysis.HighlightInfoHolder
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.editor.colors.CodeInsightColors
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.ProjectManager
import com.intellij.psi.PsiComment
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace

// `@server` / `@client` code that the chosen side's build leaves out (`--side server|client`), greyed out like unused code. The side being
// viewed is an editor setting (Tools > HotChocolate side view: all -> server -> client -> all ...); "all" greys nothing.
object HcSideView {
    private const val KEY = "hc.side.view"
    const val ALL = ""

    var side: String
        get() = PropertiesComponent.getInstance().getValue(KEY, ALL)
        set(value) = PropertiesComponent.getInstance().setValue(KEY, value, ALL)

    fun next(current: String): String = when (current) { ALL -> "server"; "server" -> "client"; else -> ALL }
}

class HCSideAnnotator : Annotator {
    // An annotation's range may only lie inside the element being annotated, and the greyed item is the annotation's SIBLING, so this works on
    // the whole file (the annotator is called for the file element too).
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !is com.intellij.psi.PsiFile) return
        val view = HcSideView.side
        if (view == HcSideView.ALL) return
        for (annotation in com.intellij.psi.util.PsiTreeUtil.collectElements(element) { it.node?.elementType == HCElementTypes.ANNOTATION }) {
            val name = annotation.text.removePrefix("@").trim()
            if ((name != "server" && name != "client") || name == view) continue
            // the item the annotation belongs to: the next sibling that is not white space, a comment or another annotation
            var item = annotation.nextSibling
            while (item != null && (item is PsiWhiteSpace || item is PsiComment || item.node?.elementType == HCElementTypes.ANNOTATION ||
                    item.node?.elementType == HCTokenTypes.LINE_COMMENT || item.node?.elementType == HCTokenTypes.DOC_COMMENT)) item = item.nextSibling
            val end = item ?: continue
            val range = com.intellij.openapi.util.TextRange(annotation.textRange.startOffset, end.textRange.endOffset)
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                .range(range)
                .textAttributes(CodeInsightColors.NOT_USED_ELEMENT_ATTRIBUTES)
                .create()
        }
    }
}

class HCCycleSideViewAction : AnAction("Cycle HotChocolate Side View (all / server / client)"), DumbAware {
    override fun actionPerformed(e: AnActionEvent) {
        HcSideView.side = HcSideView.next(HcSideView.side)
        for (p in ProjectManager.getInstance().openProjects) DaemonCodeAnalyzer.getInstance(p).restart()
    }

    override fun update(e: AnActionEvent) {
        val label = when (HcSideView.side) { "server" -> "server"; "client" -> "client"; else -> "all" }
        e.presentation.text = "Cycle HotChocolate Side View (now: $label)"
    }
}
