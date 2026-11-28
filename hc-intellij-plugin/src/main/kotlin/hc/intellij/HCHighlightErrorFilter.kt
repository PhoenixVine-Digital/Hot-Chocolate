package hc.intellij

import com.intellij.codeInsight.highlighting.HighlightErrorFilter
import com.intellij.psi.PsiErrorElement

/**
 * Hides the red squiggles for syntax errors found by this plugin's own (hand-written, Kotlin) PSI parser.
 *
 * That parser still builds the tree the navigation features (structure view, references, rename, folding, ...)
 * run on, but it lags the language -- it has repeatedly flagged code the compiler accepts. Syntax and type
 * errors are reported by the compiler itself instead ([hc.intellij.front.HcCompilerAnnotator]), so there is
 * exactly one definition of "this is an error".
 */
class HCHighlightErrorFilter : HighlightErrorFilter() {
    override fun shouldHighlightErrorElement(element: PsiErrorElement): Boolean =
        element.containingFile?.language != HCLanguage
}
