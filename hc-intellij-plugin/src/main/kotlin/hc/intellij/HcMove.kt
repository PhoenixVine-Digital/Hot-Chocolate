package hc.intellij

import com.intellij.psi.PsiElement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Which text Move Declaration copies and cuts is worked out in Hot Chocolate: `src/main/hotc/MoveDeclaration.hotc`, compiled into `hc.intellij.front.HcFrontEnd`.
 * This is the Kotlin side of it, by reflection like [HcRefs].
 */
internal object HcMove {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }
    private val DECL_SPAN: Method by lazy { FRONT.getMethod("md_decl_span", PsiElement::class.java) }
    private val SEPARATOR: Method by lazy { FRONT.getMethod("md_separator", String::class.java) }

    private fun call(method: Method, vararg args: Any?): Any? =
        try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** (cut start, cut end, paste start, paste end) for the top-level declaration. */
    fun declSpan(decl: PsiElement): List<Int> = (call(DECL_SPAN, decl) as List<*>).map { (it as String).toInt() }

    /** What goes between the destination file's existing text and the moved declaration. */
    fun separator(destText: String): String = call(SEPARATOR, destText) as String
}
