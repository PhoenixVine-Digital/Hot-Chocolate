package hc.intellij

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.psi.JavaPsiFacade
import com.intellij.psi.PsiClass
import com.intellij.psi.PsiElement
import com.intellij.psi.search.GlobalSearchScope

// Go to declaration from an `extern` binding into the real Java it names.
//
// An `extern class Item = "net.minecraft.world.item.Item" { fn getDescriptionId(&self) -> String; }` is a hand-written signature for a
// class the compiler never sees the source of. Ctrl+click on the alias name or the quoted binary name opens the Java class; on a member
// name it opens the Java method (the overload with the same parameter count, or every overload when none matches) or field. A USE of an
// extern name still goes to the binding first (the normal reference); from there this takes the next step.
class HCExternGotoHandler : GotoDeclarationHandler {
    override fun getGotoDeclarationTargets(sourceElement: PsiElement?, offset: Int, editor: Editor?): Array<PsiElement>? {
        val leaf = sourceElement ?: return null
        if (leaf.containingFile?.language != HCLanguage) return null
        val decl = leaf.parent ?: return null
        val type = decl.node?.elementType
        val onName = leaf.node?.elementType == HCTokenTypes.IDENT && declaredName(decl) === leaf
        val onBinary = leaf.node?.elementType == HCTokenTypes.STRING && type in CLASS_LIKE
        return when {
            (onName || onBinary) && type in CLASS_LIKE -> classOf(decl)?.let { arrayOf<PsiElement>(it) }
            onName && (type == HCElementTypes.EXTERN_METHOD_DECL || type == HCElementTypes.EXTERN_FIELD_DECL) -> memberTargets(decl, leaf.text)
            else -> null
        }
    }

    override fun getActionText(context: DataContext): String? = null

    private fun binaryName(classDecl: PsiElement): String? {
        val literal = directChildren(classDecl).firstOrNull { it.node?.elementType == HCTokenTypes.STRING } ?: return null
        val text = literal.text
        if (text.length < 2) return null
        return text.substring(1, text.length - 1)
    }

    private fun classOf(classDecl: PsiElement): PsiClass? {
        // a class-like declaration with no binary-name string is a plain HC interface/struct, not an extern binding
        val name = binaryName(classDecl) ?: return null
        // `Outer$Inner` is a binary name; the PSI lookup wants `Outer.Inner`
        return JavaPsiFacade.getInstance(classDecl.project).findClass(name.replace('$', '.'), GlobalSearchScope.allScope(classDecl.project))
    }

    private fun memberTargets(member: PsiElement, name: String): Array<PsiElement>? {
        val owner = member.parent ?: return null
        if (owner.node?.elementType !in CLASS_LIKE) return null
        val cls = classOf(owner) ?: return null
        if (member.node?.elementType == HCElementTypes.EXTERN_FIELD_DECL) {
            val field = cls.findFieldByName(name, true) ?: return null
            return arrayOf(field)
        }
        val overloads = cls.findMethodsByName(name, true)
        if (overloads.isEmpty()) return null
        val declared = elementsOfType(member, HCElementTypes.PARAM).count { declaredName(it)?.text != "self" }
        val exact = overloads.filter { it.parameterList.parametersCount == declared }
        return (if (exact.isNotEmpty()) exact else overloads.toList()).toTypedArray<PsiElement>()
    }

    private companion object {
        val CLASS_LIKE = setOf(HCElementTypes.EXTERN_CLASS_DECL, HCElementTypes.INTERFACE_DECL)
    }
}
