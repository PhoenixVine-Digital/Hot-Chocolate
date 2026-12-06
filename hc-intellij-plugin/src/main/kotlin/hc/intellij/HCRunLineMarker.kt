package hc.intellij

import com.intellij.execution.lineMarker.ExecutorAction
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

// The green run arrow in the gutter next to `fn main`, using the file-level run configuration the producer already makes.
class HCRunLineMarker : RunLineMarkerContributor() {
    override fun getInfo(element: PsiElement): Info? {
        if (element.node?.elementType != HCTokenTypes.IDENT) return null
        val decl = element.parent ?: return null
        if (decl.node?.elementType != HCElementTypes.FN_DECL) return null
        if (declaredName(decl) !== element || element.text != "main") return null
        val actions = ExecutorAction.getActions(0)
        return Info(AllIcons.RunConfigurations.TestState.Run, { "Run '${element.containingFile.name}'" }, *actions)
    }
}
