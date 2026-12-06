package hc.intellij

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiWhiteSpace

// The editor side of `hc doc --check`: a `pub fn` or `pub struct` with no `///` comment directly above it. Off by default (a project
// opts in under Settings > Editor > Inspections > HotChocolate), reported on the name as a weak warning.
class HCMissingDocInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = object : PsiElementVisitor() {
        override fun visitElement(element: PsiElement) {
            val type = element.node?.elementType
            if (type != HCElementTypes.FN_DECL && type != HCElementTypes.STRUCT_DECL) return
            if (element.parent?.node?.elementType == HCElementTypes.IMPL_DECL) return // impl methods are not counted (as in `hc doc --check`)
            if (!isPublic(element)) return
            if (hasDocComment(element)) return
            val name = declaredName(element) ?: return
            val what = if (type == HCElementTypes.FN_DECL) "function" else "struct"
            holder.registerProblem(name, "Public $what '${name.text}' has no documentation comment", ProblemHighlightType.WEAK_WARNING)
        }
    }

    private fun isPublic(decl: PsiElement): Boolean {
        if (decl.text.startsWith("pub ")) return true
        var prev = decl.prevSibling
        while (prev is PsiWhiteSpace) prev = prev.prevSibling
        return prev?.text == "pub"
    }

    private fun hasDocComment(decl: PsiElement): Boolean {
        var prev = decl.prevSibling
        // skip `pub`, annotations and blank space between the doc comment and the declaration
        while (prev != null && (prev is PsiWhiteSpace || prev.text == "pub" || prev.node?.elementType == HCElementTypes.ANNOTATION)) prev = prev.prevSibling
        return prev?.node?.elementType == HCTokenTypes.DOC_COMMENT
    }
}
