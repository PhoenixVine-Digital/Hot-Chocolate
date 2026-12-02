package hc.intellij

import com.intellij.ide.structureView.StructureViewBuilder
import com.intellij.ide.structureView.StructureViewModel
import com.intellij.ide.structureView.StructureViewModelBase
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.lang.PsiStructureViewFactory
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import javax.swing.Icon

// File outline (Ctrl+F12) -- a plain, pure mapping from the real PSI tree to a two-level-deep
// (occasionally three: `impl` block -> its own methods) member list, reusing `declaredName`/
// `implTargetStructName` from `HCReferences.kt` rather than any new resolution logic. Scoped to
// real "members" worth navigating to directly: top-level declarations, plus a struct's own
// fields, an enum's own variants, an interface's own method signatures, and an `impl` block's own
// methods -- individual statements/expressions inside a fn body are deliberately NOT part of the
// outline, matching how e.g. the Java/Kotlin structure views scope themselves to declarations.
class HCStructureViewFactory : PsiStructureViewFactory {
    override fun getStructureViewBuilder(psiFile: PsiFile): StructureViewBuilder =
        object : TreeBasedStructureViewBuilder() {
            override fun createStructureViewModel(editor: Editor?): StructureViewModel =
                HCStructureViewModel(psiFile)
        }
}

private class HCStructureViewModel(psiFile: PsiFile) :
    StructureViewModelBase(psiFile, HCStructureViewElement(psiFile)), StructureViewModel.ElementInfoProvider {
    override fun isAlwaysShowsPlus(element: StructureViewTreeElement) = false
    override fun isAlwaysLeaf(element: StructureViewTreeElement) = (element as? HCStructureViewElement)?.isLeaf() == true
}

// Which members the outline lists under an element, and how each is labelled, is decided in Hot Chocolate (`DocsOutline.hotc`).
private fun childMembersOf(element: PsiElement): List<PsiElement> = HcOutline.children(element)

private fun presentableTextFor(element: PsiElement): String = HcOutline.label(element)

private class HCStructureViewElement(private val element: PsiElement) : StructureViewTreeElement, ItemPresentation {
    fun isLeaf(): Boolean = element !is PsiFile && childMembersOf(element).isEmpty()

    override fun getValue(): Any = element
    override fun getPresentation(): ItemPresentation = this
    override fun getPresentableText(): String = presentableTextFor(element)
    override fun getLocationString(): String? = null
    override fun getIcon(unused: Boolean): Icon? = null
    override fun getChildren(): Array<TreeElement> = childMembersOf(element).map { HCStructureViewElement(it) }.toTypedArray()
    override fun navigate(requestFocus: Boolean) { (element as? com.intellij.pom.Navigatable)?.navigate(requestFocus) }
    override fun canNavigate(): Boolean = (element as? com.intellij.pom.Navigatable)?.canNavigate() == true
    override fun canNavigateToSource(): Boolean = canNavigate()
}
