package hc.intellij

import com.intellij.ide.hierarchy.CallHierarchyBrowserBase
import com.intellij.ide.hierarchy.HierarchyBrowser
import com.intellij.ide.hierarchy.HierarchyNodeDescriptor
import com.intellij.ide.hierarchy.HierarchyProvider
import com.intellij.ide.hierarchy.HierarchyTreeStructure
import com.intellij.ide.hierarchy.JavaHierarchyUtil
import com.intellij.ide.hierarchy.call.CallHierarchyNodeDescriptor
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.ide.util.treeView.NodeDescriptor
import java.util.Comparator
import javax.swing.JTree

// Call hierarchy for functions and methods: who calls this one (callers), and what does it call (callees). Both are answered with the
// plugin's own reference search and resolution, so they see exactly what Find Usages and Go to Declaration see. A function is identified
// by the identifier that names it (the target every search in this plugin starts from).
object HcCalls {
    /** The name identifier of the function or method declaration that contains [element], or null at the top level. */
    fun enclosingFn(element: PsiElement): PsiElement? {
        var cur: PsiElement? = element
        while (cur != null && cur.node?.elementType != HCElementTypes.FN_DECL) cur = cur.parent
        return cur?.let { declaredName(it) }
    }

    /** The name identifiers of the functions that call the function named by [fnName] (each once). */
    fun callers(fnName: PsiElement): List<PsiElement> {
        val out = LinkedHashMap<Int, PsiElement>()
        for (ref in ReferencesSearch.search(fnName).findAll()) {
            val caller = enclosingFn(ref.element) ?: continue
            out.putIfAbsent(caller.textOffset, caller)
        }
        return out.values.sortedBy { it.textOffset }
    }

    /** The name identifiers of the functions the function named by [fnName] calls (each once). */
    fun callees(fnName: PsiElement): List<PsiElement> {
        val decl = fnName.parent ?: return emptyList()
        val file = decl.containingFile ?: return emptyList()
        val out = LinkedHashMap<Int, PsiElement>()
        PsiTreeUtil.processElements(decl) { leaf ->
            if (leaf.node?.elementType == HCTokenTypes.IDENT && leaf !== fnName) {
                val target = file.findReferenceAt(leaf.textOffset)?.resolve()
                if (target != null && target.parent?.node?.elementType == HCElementTypes.FN_DECL && declaredName(target.parent) === target) {
                    out.putIfAbsent(target.textOffset, target)
                }
            }
            true
        }
        return out.values.toList()
    }
}

private class HCCallTreeStructure(project: Project, base: PsiElement, private val callers: Boolean) : HierarchyTreeStructure(project, null) {
    init {
        myBaseDescriptor = CallHierarchyNodeDescriptor(project, null, base, true, false)
        setBaseElement(myBaseDescriptor)
    }

    override fun buildChildren(descriptor: HierarchyNodeDescriptor): Array<Any> {
        val element = descriptor.psiElement ?: return emptyArray()
        val seen = generateSequence(descriptor.parentDescriptor) { it.parentDescriptor }.mapNotNull { (it as? HierarchyNodeDescriptor)?.psiElement }.toList()
        val next = if (callers) HcCalls.callers(element) else HcCalls.callees(element)
        return next.filter { n -> seen.none { it === n } && n !== element }
            .map { CallHierarchyNodeDescriptor(myProject, descriptor, it, false, false) }
            .toTypedArray()
    }
}

class HCCallHierarchyProvider : HierarchyProvider {
    override fun getTarget(dataContext: DataContext): PsiElement? {
        val project = CommonDataKeys.PROJECT.getData(dataContext) ?: return null
        val editor = CommonDataKeys.EDITOR.getData(dataContext)
        val file = CommonDataKeys.PSI_FILE.getData(dataContext) ?: return null
        if (file.language != HCLanguage || editor == null) return null
        val at = file.findElementAt(editor.caretModel.offset) ?: return null
        // on a call: the function it names; inside a function: that function
        val resolved = file.findReferenceAt(editor.caretModel.offset)?.resolve()
        if (resolved != null && resolved.parent?.node?.elementType == HCElementTypes.FN_DECL) return resolved
        return HcCalls.enclosingFn(at)
    }

    override fun createHierarchyBrowser(target: PsiElement): HierarchyBrowser = HCCallHierarchyBrowser(target.project, target)

    override fun browserActivated(hierarchyBrowser: HierarchyBrowser) {
        (hierarchyBrowser as HCCallHierarchyBrowser).changeView(CallHierarchyBrowserBase.getCallerType())
    }
}

class HCCallHierarchyBrowser(project: Project, method: PsiElement) : CallHierarchyBrowserBase(project, method) {
    override fun createTrees(trees: MutableMap<in String, in JTree>) {
        trees[CallHierarchyBrowserBase.getCalleeType()] = createTree(false)
        trees[CallHierarchyBrowserBase.getCallerType()] = createTree(false)
    }

    override fun getElementFromDescriptor(descriptor: HierarchyNodeDescriptor): PsiElement? = descriptor.psiElement

    override fun isApplicableElement(element: PsiElement): Boolean =
        element.parent?.node?.elementType == HCElementTypes.FN_DECL && declaredName(element.parent) === element

    override fun createHierarchyTreeStructure(type: String, psiElement: PsiElement): HierarchyTreeStructure? = when (type) {
        CallHierarchyBrowserBase.getCallerType() -> HCCallTreeStructure(myProject, psiElement, true)
        CallHierarchyBrowserBase.getCalleeType() -> HCCallTreeStructure(myProject, psiElement, false)
        else -> null
    }

    override fun getComparator(): Comparator<NodeDescriptor<*>> = JavaHierarchyUtil.getComparator(myProject)
}
