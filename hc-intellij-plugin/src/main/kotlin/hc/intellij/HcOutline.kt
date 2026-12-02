package hc.intellij

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * What the hover documentation says and which members the file outline lists (and how each is labelled) is worked out in Hot Chocolate: `src/main/hotc/DocsOutline.hotc`,
 * compiled into `hc.intellij.front.HcFrontEnd`. By reflection, like [HcRefs].
 */
internal object HcOutline {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }
    private val KEYWORD_DOC: Method by lazy { FRONT.getMethod("dp_keyword_doc", String::class.java) }
    private val DECLARATION_DOC: Method by lazy { FRONT.getMethod("dp_declaration_doc", String::class.java, String::class.java) }
    private val CHILDREN: Method by lazy { FRONT.methods.first { it.name == "sv_children" } }
    private val LABEL: Method by lazy { FRONT.methods.first { it.name == "sv_label" } }

    // a `Bool` parameter is a boolean or a 0/1 int, depending on the compiler build that produced the front end
    private fun flag(method: Method, index: Int, value: Boolean): Any =
        if (method.parameterTypes[index] == Boolean::class.javaPrimitiveType) value else (if (value) 1 else 0)

    private fun call(method: Method, vararg args: Any?): Any? =
        try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** The documentation of a keyword, or null. */
    fun keywordDoc(word: String): String? = (call(KEYWORD_DOC, word) as String).ifEmpty { null }

    /** The hover for the declaration of [name] found in [fileText], or null. */
    fun declarationDoc(name: String, fileText: String): String? = (call(DECLARATION_DOC, name, fileText) as String).ifEmpty { null }

    /** The outline members under [element]. */
    fun children(element: PsiElement): List<PsiElement> =
        (call(CHILDREN, element, flag(CHILDREN, 1, element is PsiFile)) as List<*>).map { it as PsiElement }

    /** The text the outline shows for [element]. */
    fun label(element: PsiElement): String = call(LABEL, element, flag(LABEL, 1, element is PsiFile), (element as? PsiFile)?.name ?: "") as String
}
