package hc.intellij

import com.intellij.lang.refactoring.InlineHandler
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.usageView.UsageInfo
import com.intellij.util.containers.MultiMap

// Inline Variable (Ctrl+Alt+N) -- the reverse of `HCIntroduceVariableHandler`: replaces every
// usage of a `let`-bound local with its own init expression's text, then removes the `let`
// itself. `InlineHandler` (unlike `SafeDeleteProcessorDelegate`) already handles usage discovery
// FOR you via the platform's own real `ReferencesSearch` machinery (backed by
// `HCReferencesSearcher`, already real) -- `createInliner`'s `Inliner.inlineUsage` is called once
// per usage found that way, so no separate `ReferencesSearch.search` call is needed here at all.
//
// Scoped to `let`-bound locals only for v1 (mirrors Extract Variable's own scope) -- inlining a
// function or a struct field is a substantially different, riskier operation (multi-statement
// bodies, `self`, generics) not attempted here.
class HCInlineHandler : InlineHandler {
    override fun canInlineElement(element: PsiElement): Boolean =
        element.language == HCLanguage && HcHandlers.canInline(element)

    override fun prepareInlineElement(element: PsiElement, editor: Editor?, invokedOnReference: Boolean): InlineHandler.Settings? {
        val letStmt = element.parent ?: return null
        val initExpr = letInitExprOf(letStmt) ?: return null
        // `let h = sequence { ... };` -- refuse to inline. Textually substituting the `sequence
        // { ... }` block's own source at every `h.join()`/`h.cancel()` use site would be wrong TWO
        // ways at once: each inlined copy spawns its OWN new `PhoenixTask` (not the same one every
        // use site is meant to share), and `sequence { ... }.join()` isn't even legal syntax in the
        // first place (`sequence` is a statement-shaped construct, never a value usable with `.`
        // chaining directly -- see `HCPsiParser.letStmt`'s own header for the narrow, dedicated
        // special case that lets it appear here at all).
        if (HcHandlers.isSequence(initExpr)) return null
        return object : InlineHandler.Settings {
            override fun isOnlyOneReferenceToInline(): Boolean = false
        }
    }

    override fun removeDefinition(element: PsiElement, settings: InlineHandler.Settings) {
        element.parent?.delete()
    }

    override fun createInliner(element: PsiElement, settings: InlineHandler.Settings): InlineHandler.Inliner? {
        val letStmt = element.parent ?: return null
        val initExpr = letInitExprOf(letStmt) ?: return null
        val replacementText = if (needsParensWhenInlined(initExpr)) "(${initExpr.text})" else initExpr.text
        return HCInliner(replacementText)
    }
}

// Whether the inlined text needs parentheses (a precedence rule) is decided in Hot Chocolate (`Handlers.hotc`).
private fun needsParensWhenInlined(expr: PsiElement): Boolean = HcHandlers.needsParens(expr)

private class HCInliner(private val replacementText: String) : InlineHandler.Inliner {
    override fun getConflicts(reference: PsiReference, referenced: PsiElement): MultiMap<PsiElement, String> = MultiMap.empty()

    override fun inlineUsage(usage: UsageInfo, referenced: PsiElement) {
        val refElement = usage.element ?: return
        val project = refElement.project
        val file = refElement.containingFile ?: return
        val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
        val range = refElement.textRange
        document.replaceString(range.startOffset, range.endOffset, replacementText)
        PsiDocumentManager.getInstance(project).commitDocument(document)
    }
}

// The initializer of a `let` (its last child that is neither whitespace nor `;`).
private fun letInitExprOf(letStmt: PsiElement): PsiElement? = HcHandlers.letInit(letStmt)
