package hc.intellij

import com.intellij.lang.documentation.AbstractDocumentationProvider
import com.intellij.psi.PsiElement

// What a hover says is worked out in Hot Chocolate (`src/main/hotc/DocsOutline.hotc`, asked through `HcOutline`); this file is the provider. It is not real symbol resolution
// (knowing that THIS `foo` is a call to THAT `fn foo` three files away) but a text-scanning heuristic, scoped to the CURRENT file only: for an identifier that's immediately
// followed by `(` or immediately preceded by `struct`/`fn` (i.e. plausibly this identifier's own
// declaration site, or a same-named declaration elsewhere in the file), walk upward from the
// nearest `fn <name>`/`struct <name>` match and collect any contiguous immediately-preceding `///`
// doc-comment lines, same attachment rule the real compiler's own `Ast.kt` `DocComment` uses. A
// real, disclosed limitation: this can surface the WRONG declaration if two same-named symbols
// exist in one file (shadowing, overloads this subset doesn't have anyway) -- acceptable for a
// hover convenience, not something correctness-sensitive code should ever depend on.
class HCDocumentationProvider : AbstractDocumentationProvider() {
    override fun generateDoc(element: PsiElement, originalElement: PsiElement?): String? {
        val text = element.text ?: return null
        keywordDoc(text)?.let { return it }
        return lookupDeclarationDoc(element)
    }

    override fun getQuickNavigateInfo(element: PsiElement, originalElement: PsiElement?): String? {
        val text = element.text ?: return null
        return if (text in HCTokenTypes.KEYWORDS) "keyword <b>$text</b>" else null
    }

    private fun lookupDeclarationDoc(element: PsiElement): String? {
        val file = element.containingFile ?: return null
        return HcOutline.declarationDoc(element.text, file.text)
    }

    private fun keywordDoc(text: String): String? = HcOutline.keywordDoc(text)
}
