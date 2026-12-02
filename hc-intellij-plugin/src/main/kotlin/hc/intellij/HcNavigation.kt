package hc.intellij

import com.intellij.psi.PsiElement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Which declarations Go to Symbol lists, which regions fold and which expressions a postfix template can wrap are decided in Hot Chocolate: `src/main/hotc/Navigation.hotc`,
 * compiled into `hc.intellij.front.HcFrontEnd`. By reflection, like [HcRefs].
 */
internal object HcNavigation {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }
    private val SYMBOLS: Method by lazy { FRONT.getMethod("nv_symbols", PsiElement::class.java) }
    private val BRACE_FOLDS: Method by lazy { FRONT.getMethod("nv_brace_folds", PsiElement::class.java, String::class.java) }
    private val COMMENT_FOLDS: Method by lazy { FRONT.getMethod("nv_comment_folds", PsiElement::class.java) }
    private val POSTFIX: Method by lazy { FRONT.getMethod("nv_postfix_candidates", PsiElement::class.java) }

    private fun call(method: Method, vararg args: Any?): List<*> =
        try {
            method.invoke(null, *args) as List<*>
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    class Symbol(val name: PsiElement, val decl: PsiElement, val kind: String)
    class Fold(val element: PsiElement, val start: Int, val end: Int, val placeholder: String?)

    /** The declarations of [file] worth jumping to by name. */
    fun symbols(file: PsiElement): List<Symbol> =
        call(SYMBOLS, file).chunked(3).map { (name, decl, kind) -> Symbol(name as PsiElement, decl as PsiElement, kind as String) }

    /** The multi-line brace regions under [root] ([text] is the whole file's text). */
    fun braceFolds(root: PsiElement, text: String): List<Fold> =
        call(BRACE_FOLDS, root, text).chunked(3).map { (el, start, end) -> Fold(el as PsiElement, (start as String).toInt(), (end as String).toInt(), null) }

    /** The runs of two or more consecutive comment lines under [root]. */
    fun commentFolds(root: PsiElement): List<Fold> =
        call(COMMENT_FOLDS, root).chunked(4).map { (el, start, end, text) ->
            Fold(el as PsiElement, (start as String).toInt(), (end as String).toInt(), text as String)
        }

    /** The expressions around [context] a postfix template can wrap, innermost first. */
    fun postfixCandidates(context: PsiElement): List<PsiElement> = call(POSTFIX, context).map { it as PsiElement }
}
