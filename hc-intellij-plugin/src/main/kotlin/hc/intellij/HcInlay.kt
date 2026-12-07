package hc.intellij

import com.intellij.psi.PsiElement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/** Where argument-name hints go and which signatures they use is worked out in Hot Chocolate: `src/main/hotc/InlayHints.hotc`, compiled into `hc.intellij.front.HcFrontEnd`. By reflection, like [HcRefs]. */
internal object HcInlay {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }
    private val SIGNATURES: Method by lazy { FRONT.getMethod("ih_signatures", String::class.java) }
    private val CALLEE: Method by lazy { FRONT.getMethod("ih_callee", PsiElement::class.java) }
    private val ARG_OFFSETS: Method by lazy { FRONT.getMethod("ih_arg_offsets", PsiElement::class.java, Int::class.javaPrimitiveType!!) }

    private fun call(method: Method, vararg args: Any?): Any? =
        try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** The declared parameter names by function name, for the functions with at least one parameter (the last declaration of a name wins). */
    fun signatures(fileText: String): Map<String, List<String>> {
        val flat = (call(SIGNATURES, fileText) as List<*>).map { it as String }
        val out = LinkedHashMap<String, List<String>>()
        var i = 0
        while (i < flat.size) {
            val count = flat[i + 1].toInt()
            out[flat[i]] = flat.subList(i + 2, i + 2 + count).toList()
            i += 2 + count
        }
        return out
    }

    /** The names with more than one declaration in the file: their parameter names depend on which one a call means. */
    fun overloaded(fileText: String): Set<String> {
        val flat = (call(SIGNATURES, fileText) as List<*>).map { it as String }
        val seen = HashSet<String>()
        val twice = HashSet<String>()
        var i = 0
        while (i < flat.size) {
            if (!seen.add(flat[i])) twice.add(flat[i])
            i += 2 + flat[i + 1].toInt()
        }
        return twice
    }

    /** The name a call calls when its callee is a plain name, else "". */
    fun callee(element: PsiElement): String = call(CALLEE, element) as String

    /** The offsets of the call's first [max] arguments. */
    fun argOffsets(callExpr: PsiElement, max: Int): List<Int> = (call(ARG_OFFSETS, callExpr, max) as List<*>).map { (it as String).toInt() }
}
