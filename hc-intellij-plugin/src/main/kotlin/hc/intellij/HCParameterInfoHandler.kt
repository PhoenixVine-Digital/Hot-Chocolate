package hc.intellij

import com.intellij.lang.parameterInfo.CreateParameterInfoContext
import com.intellij.lang.parameterInfo.ParameterInfoHandler
import com.intellij.lang.parameterInfo.ParameterInfoUIContext
import com.intellij.lang.parameterInfo.UpdateParameterInfoContext
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile

// Parameter info popup (Ctrl+P) -- deliberately reuses go-to-declaration's OWN reference
// resolution (`callNode.references`/a `CALL_EXPR`'s own callee `REF_EXPR`'s references) to find
// the callee's real `FN_DECL`, rather than re-deriving signature resolution here: whatever
// `HCReferences.kt` already resolves a call to IS the right callee for this popup too, including
// its receiver-type-aware precision for `METHOD_CALL_EXPR`/`STATIC_CALL_EXPR`.
data class HCParamInfo(val paramTexts: List<String>)

class HCParameterInfoHandler : ParameterInfoHandler<PsiElement, HCParamInfo> {
    override fun findElementForParameterInfo(context: CreateParameterInfoContext): PsiElement? {
        val argList = findArgListAt(context.file, context.offset) ?: return null
        val call = argList.parent ?: return null
        // every overload of the name, or the one declaration the call resolves to
        val overloads = HcOverloads.callMembers(call, context.file)
        val decls = if (overloads.size > 1) overloads else listOfNotNull(resolveCalleeFnDecl(call))
        if (decls.isEmpty()) return null
        context.itemsToShow = decls.map { HCParamInfo(paramTextsOf(it)) }.toTypedArray()
        return argList
    }

    override fun showParameterInfo(element: PsiElement, context: CreateParameterInfoContext) {
        context.showHint(element, element.textRange.startOffset, this)
    }

    override fun findElementForUpdatingParameterInfo(context: UpdateParameterInfoContext): PsiElement? =
        findArgListAt(context.file, context.offset)

    override fun updateParameterInfo(parameterOwner: PsiElement, context: UpdateParameterInfoContext) {
        context.setCurrentParameter(currentArgIndex(parameterOwner, context.offset))
    }

    override fun updateUI(p: HCParamInfo, context: ParameterInfoUIContext) {
        if (p.paramTexts.isEmpty()) {
            context.setupUIComponentPresentation("<no parameters>", -1, -1, context.currentParameterIndex > 0, false, false, context.defaultParameterColor)
            return
        }
        val text = p.paramTexts.joinToString(", ")
        val index = context.currentParameterIndex
        var start = -1
        var end = -1
        if (index in p.paramTexts.indices) {
            start = p.paramTexts.subList(0, index).sumOf { it.length + 2 }
            end = start + p.paramTexts[index].length
        }
        // an overload with too few parameters for the argument being typed is greyed out
        context.setupUIComponentPresentation(text, start, end, index >= p.paramTexts.size, false, false, context.defaultParameterColor)
    }
}

private fun findArgListAt(file: PsiFile, offset: Int): PsiElement? {
    val el = file.findElementAt(offset) ?: file.findElementAt(offset - 1) ?: return null
    return HcEditorAids.argList(el)
}

// A `CALL_EXPR`'s own reference is registered on its callee `REF_EXPR` child, not the `CALL_EXPR`
// node itself (see `HCReferences.kt`'s own `REFERENCE_HOST_TYPES` -- `CALL_EXPR` only carries a
// reference directly for the unrelated `arena Name[count]` shape); `METHOD_CALL_EXPR`/
// `STATIC_CALL_EXPR` carry their own method-name reference directly on the composite itself.
private fun resolveCalleeFnDecl(callNode: PsiElement): PsiElement? {
    val refHost = if (callNode.node?.elementType == HCElementTypes.CALL_EXPR) {
        directChildren(callNode).firstOrNull { it.node?.elementType == HCElementTypes.REF_EXPR } ?: callNode
    } else {
        callNode
    }
    for (ref in refHost.references) {
        val target = ref.resolve() ?: continue
        if (target.parent?.node?.elementType == HCElementTypes.FN_DECL) return target.parent
    }
    return null
}

// `self` excluded (a call site never supplies it) -- the raw `TYPE_REF` text (not `simpleTypeName`) is shown, since a popup benefits from the FULL declared type (`&Foo`, `[Int]`,
// `Vec<T>`, ...). Worked out in Hot Chocolate (`EditorAids.hotc`), as is which argument the caret is in.
private fun paramTextsOf(fnDecl: PsiElement): List<String> = HcEditorAids.paramTexts(fnDecl)

private fun currentArgIndex(argList: PsiElement, offset: Int): Int = HcEditorAids.argIndex(argList, offset)
