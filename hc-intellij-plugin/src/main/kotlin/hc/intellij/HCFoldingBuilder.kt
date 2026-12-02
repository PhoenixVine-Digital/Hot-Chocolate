package hc.intellij

import com.intellij.lang.ASTNode
import com.intellij.lang.folding.FoldingBuilderEx
import com.intellij.lang.folding.FoldingDescriptor
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement

// Code folding -- two independent kinds of region, both purely structural (no semantic checking
// needed, matching this feature's usual scope in other language plugins):
//   1. Any composite node with a direct `{`/`}` child pair that actually spans multiple lines
//      (`BLOCK`, but also `STRUCT_LIT_EXPR`/`ENUM_DECL`/`IMPL_DECL`/... -- deliberately NOT
//      special-cased per element kind, since "has a brace-delimited body" is the one property
//      that actually matters for folding, and checking it structurally covers every current AND
//      future brace-bodied node the same way) collapses to `{...}`.
//   2. A run of two or more consecutive `//`/`///` comment lines (no blank line or other content
//      between them) collapses together, mirroring how comment-block folding works in most
//      language plugins (Java's own import-block folding is the closest analogue for "several
//      adjacent trivial lines become one line").
class HCFoldingBuilder : FoldingBuilderEx(), DumbAware {
    override fun buildFoldRegions(root: PsiElement, document: Document, quick: Boolean): Array<FoldingDescriptor> {
        if (root.language != HCLanguage) return FoldingDescriptor.EMPTY_ARRAY
        val descriptors = mutableListOf<FoldingDescriptor>()
        // which regions fold (multi-line brace bodies, runs of comment lines) is decided in Hot Chocolate (`Navigation.hotc`)
        for (fold in HcNavigation.braceFolds(root, document.text)) {
            descriptors.add(FoldingDescriptor(fold.element.node!!, com.intellij.openapi.util.TextRange(fold.start, fold.end)))
        }
        for (fold in HcNavigation.commentFolds(root)) {
            descriptors.add(FoldingDescriptor(fold.element.node!!, com.intellij.openapi.util.TextRange(fold.start, fold.end), null, fold.placeholder!!))
        }
        return descriptors.toTypedArray()
    }

    override fun getPlaceholderText(node: ASTNode): String = "{...}"

    override fun isCollapsedByDefault(node: ASTNode): Boolean = false
}
