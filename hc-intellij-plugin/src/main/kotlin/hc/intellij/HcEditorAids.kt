package hc.intellij

import com.intellij.psi.PsiElement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Which statements a Surround With selection covers, and what a call's parameters look like for the parameter-info popup, are worked out in Hot Chocolate:
 * `src/main/hotc/EditorAids.hotc`, compiled into `hc.intellij.front.HcFrontEnd`. By reflection, like [HcRefs].
 */
internal object HcEditorAids {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }
    private val STATEMENTS: Method by lazy { FRONT.getMethod("ea_statements", PsiElement::class.java, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!) }
    private val ARG_LIST: Method by lazy { FRONT.getMethod("ea_arg_list", PsiElement::class.java) }
    private val PARAM_TEXTS: Method by lazy { FRONT.getMethod("ea_param_texts", PsiElement::class.java) }
    private val ARG_INDEX: Method by lazy { FRONT.getMethod("ea_arg_index", PsiElement::class.java, Int::class.javaPrimitiveType!!) }

    private fun call(method: Method, vararg args: Any?): Any? =
        try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** The statements the selection [start]..[end] covers; [startEl] is the leaf at [start]. */
    fun statements(startEl: PsiElement, start: Int, end: Int): List<PsiElement> =
        (call(STATEMENTS, startEl, start, end) as List<*>).map { it as PsiElement }

    /** The argument list around [el], or null. */
    fun argList(el: PsiElement): PsiElement? = call(ARG_LIST, el) as PsiElement?

    /** The function's parameters as `name: Type`, without `self`. */
    fun paramTexts(fnDecl: PsiElement): List<String> = (call(PARAM_TEXTS, fnDecl) as List<*>).map { it as String }

    /** Which argument of the list the caret at [offset] is in. */
    fun argIndex(argList: PsiElement, offset: Int): Int = call(ARG_INDEX, argList, offset) as Int
}
