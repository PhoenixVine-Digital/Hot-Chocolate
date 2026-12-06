package hc.intellij

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.patterns.PlatformPatterns
import com.intellij.util.ProcessingContext

// Basic completion (Ctrl+Space). What to suggest -- by the shape of the completion position's parent: type names after a `:`, a receiver's fields and methods after a `.`,
// otherwise keywords, locals and top-level names -- is worked out in Hot Chocolate (`src/main/hotc/Completion.hotc`, asked through `HcCompletion`); this file turns the answer into
// lookup elements.
class HCCompletionContributor : CompletionContributor() {
    init {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), HCCompletionProvider)
    }
}

private object HCCompletionProvider : CompletionProvider<CompletionParameters>() {
    override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
        val position = parameters.position
        if (position.language != HCLanguage) return
        // `position`/its parse tree live in a throwaway, NON-PHYSICAL copy of the file (with a dummy identifier substituted at the caret) that completion always runs against --
        // `containingFile` on it works fine, but `containingDirectory` comes back `null` (no real `VirtualFile` backs the copy), silently breaking every same-directory
        // sibling-file lookup (`filesInScope`) if used for that. `parameters.originalFile` is the real, physical file instead -- use it for anything file/directory-scoped;
        // `position` itself is still the right tree to read PARSE CONTEXT from (parent shape, enclosing fn, ...).
        for ((text, typeText, style) in HcCompletion.suggestions(position, parameters.originalFile)) {
            var item = LookupElementBuilder.create(text)
            val base = style.removeSuffix("_lib")
            when (base) {
                "keyword" -> item = item.bold()
                "call" -> item = item.withTailText("()", true)
            }
            if (typeText.isNotEmpty()) item = item.withTypeText(typeText, true)
            // The platform shows at most ~500 suggestions when nothing is typed yet, and the stdlib alone has more: rank what the person is likely to want first so it survives the cut.
            val priority = when {
                typeText == "local" -> 100.0
                base == "keyword" -> 60.0
                !style.endsWith("_lib") -> 40.0
                else -> 0.0
            }
            result.addElement(PrioritizedLookupElement.withPriority(item, priority))
        }
    }
}
