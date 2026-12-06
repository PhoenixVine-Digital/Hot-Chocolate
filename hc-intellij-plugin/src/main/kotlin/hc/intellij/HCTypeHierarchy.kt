package hc.intellij

import com.intellij.ide.hierarchy.HierarchyBrowser
import com.intellij.ide.hierarchy.HierarchyNodeDescriptor
import com.intellij.ide.hierarchy.HierarchyProvider
import com.intellij.ide.hierarchy.HierarchyTreeStructure
import com.intellij.ide.hierarchy.JavaHierarchyUtil
import com.intellij.ide.hierarchy.TypeHierarchyBrowserBase
import com.intellij.ide.util.treeView.NodeDescriptor
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Comparing
import com.intellij.psi.PsiElement
import com.intellij.psi.search.searches.ReferencesSearch
import java.util.Comparator
import javax.swing.JTree

// Type hierarchy for interfaces and structs, from the `impl Interface for Type` blocks: the subtypes of an interface are the types that implement it,
// the supertypes of a type are the interfaces it implements. A type is identified by its name identifier, like every search in this plugin.
object HcTypeLinks {
    // `impl Trait for Type`: the identifiers that are direct children of the impl header, in order
    private fun headerIdents(impl: PsiElement): List<PsiElement> {
        val out = ArrayList<PsiElement>()
        var c = impl.firstChild
        while (c != null && c.text != "{") {
            if (c.node?.elementType == HCTokenTypes.IDENT) out.add(c)
            c = c.nextSibling
        }
        return out
    }

    private fun filesOf(element: PsiElement): List<com.intellij.psi.PsiFile> {
        val file = element.containingFile ?: return emptyList()
        return listOf(file) + projectFilesInScope(file)
    }

    private fun impls(element: PsiElement): List<List<PsiElement>> =
        filesOf(element).flatMap { f -> com.intellij.psi.util.PsiTreeUtil.collectElements(f) { it.node?.elementType == HCElementTypes.IMPL_DECL }.toList() }
            .map { headerIdents(it) }.filter { it.size >= 2 && it[0].text != "for" }

    // the declaration (its name identifier) of the struct or interface called [name], in the files compiled together with [near]
    private fun declOf(near: PsiElement, name: String): PsiElement? =
        filesOf(near).asSequence().flatMap { f ->
            com.intellij.psi.util.PsiTreeUtil.collectElements(f) { isType(declaredName(it) ?: it) }.asSequence().mapNotNull { declaredName(it) }
        }.firstOrNull { it.text == name }

    /** The types that implement the interface named by [interfaceName]. */
    fun subtypes(interfaceName: PsiElement): List<PsiElement> =
        impls(interfaceName).filter { it[0].text == interfaceName.text }.mapNotNull { declOf(interfaceName, it[1].text) }.distinctBy { it.textOffset }

    /** The interfaces the type named by [typeName] implements. */
    fun supertypes(typeName: PsiElement): List<PsiElement> =
        impls(typeName).filter { it[1].text == typeName.text }.mapNotNull { declOf(typeName, it[0].text) }.distinctBy { it.textOffset }

    fun isType(name: PsiElement): Boolean {
        val t = name.parent?.node?.elementType ?: return false
        return (t == HCElementTypes.STRUCT_DECL || t == HCElementTypes.INTERFACE_DECL) && declaredName(name.parent) === name
    }
}

class HCTypeNode(project: Project, parent: HierarchyNodeDescriptor?, element: PsiElement, isBase: Boolean) : HierarchyNodeDescriptor(project, parent, element, isBase) {
    override fun update(): Boolean {
        val changed = super.update()
        val text = psiElement?.text ?: "?"
        if (myHighlightedText.ending.toString() != text) {
            myHighlightedText = com.intellij.openapi.roots.ui.util.CompositeAppearance()
            myHighlightedText.ending.addText(text)
            return true
        }
        return changed
    }
}

private class HCTypeTreeStructure(project: Project, base: PsiElement, private val subtypes: Boolean) : HierarchyTreeStructure(project, null) {
    init {
        myBaseDescriptor = HCTypeNode(project, null, base, true)
        setBaseElement(myBaseDescriptor)
    }

    override fun buildChildren(descriptor: HierarchyNodeDescriptor): Array<Any> {
        val element = descriptor.psiElement ?: return emptyArray()
        val next = if (subtypes) HcTypeLinks.subtypes(element) else HcTypeLinks.supertypes(element)
        return next.filter { it !== element }.map { HCTypeNode(myProject, descriptor, it, false) }.toTypedArray()
    }
}

class HCTypeHierarchyProvider : HierarchyProvider {
    override fun getTarget(dataContext: DataContext): PsiElement? {
        val editor = CommonDataKeys.EDITOR.getData(dataContext) ?: return null
        val file = CommonDataKeys.PSI_FILE.getData(dataContext) ?: return null
        if (file.language != HCLanguage) return null
        val at = file.findElementAt(editor.caretModel.offset) ?: return null
        val resolved = file.findReferenceAt(editor.caretModel.offset)?.resolve() ?: at
        return resolved.takeIf { HcTypeLinks.isType(it) }
    }

    override fun createHierarchyBrowser(target: PsiElement): HierarchyBrowser = HCTypeHierarchyBrowser(target.project, target)

    override fun browserActivated(hierarchyBrowser: HierarchyBrowser) {
        (hierarchyBrowser as HCTypeHierarchyBrowser).changeView(TypeHierarchyBrowserBase.getSubtypesHierarchyType())
    }
}

class HCTypeHierarchyBrowser(project: Project, element: PsiElement) : TypeHierarchyBrowserBase(project, element) {
    override fun createTrees(trees: MutableMap<in String, in JTree>) {
        trees[TypeHierarchyBrowserBase.getSubtypesHierarchyType()] = createTree(false)
        trees[TypeHierarchyBrowserBase.getSupertypesHierarchyType()] = createTree(false)
    }

    override fun getElementFromDescriptor(descriptor: HierarchyNodeDescriptor): PsiElement? = descriptor.psiElement
    override fun isApplicableElement(element: PsiElement): Boolean = HcTypeLinks.isType(element)
    override fun createHierarchyTreeStructure(typeName: String, psiElement: PsiElement): HierarchyTreeStructure? = when (typeName) {
        TypeHierarchyBrowserBase.getSubtypesHierarchyType() -> HCTypeTreeStructure(myProject, psiElement, true)
        TypeHierarchyBrowserBase.getSupertypesHierarchyType() -> HCTypeTreeStructure(myProject, psiElement, false)
        else -> null
    }

    override fun getComparator(): Comparator<NodeDescriptor<*>> = JavaHierarchyUtil.getComparator(myProject)
    override fun canBeDeleted(psiElement: PsiElement?): Boolean = false
    override fun getQualifiedName(psiElement: PsiElement?): String? = psiElement?.text
    override fun isInterface(psiElement: PsiElement): Boolean = psiElement.parent?.node?.elementType == HCElementTypes.INTERFACE_DECL
    override fun createLegendPanel(): javax.swing.JPanel? = null
}
