package hc.intellij

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/** Which declarations share a name as overloads is worked out in Hot Chocolate: `src/main/hotc/Overloads.hotc`, compiled into `hc.intellij.front.HcFrontEnd`. By reflection, like [HcRefs]. */
internal object HcOverloads {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }
    private val CALL_MEMBERS: Method by lazy { FRONT.getMethod("ov_call_members", PsiElement::class.java, PsiFile::class.java) }
    private val SIBLINGS: Method by lazy { FRONT.getMethod("ov_siblings", PsiElement::class.java, PsiFile::class.java) }

    private fun call(method: Method, vararg args: Any?): List<PsiElement> =
        try {
            (method.invoke(null, *args) as List<*>).map { it as PsiElement }
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** Every function a call node could be naming, before its arguments are looked at. */
    fun callMembers(callNode: PsiElement, file: PsiFile): List<PsiElement> = call(CALL_MEMBERS, callNode, file)

    /** The other names in the overload set of the function whose name is [nameIdent]. */
    fun siblings(nameIdent: PsiElement, file: PsiFile): List<PsiElement> = call(SIBLINGS, nameIdent, file)
}
