package hc.intellij

import com.intellij.psi.PsiElement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * The small decisions the refactorings make about the syntax tree (which node is the expression to extract, whether an inlined expression needs parentheses, which comma goes
 * with a deleted item, whether a name is a declaration) are made in Hot Chocolate: `src/main/hotc/Handlers.hotc`, compiled into `hc.intellij.front.HcFrontEnd`. This is the
 * Kotlin side of it, by reflection like [HcRefs].
 */
internal object HcHandlers {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }
    private val methods = HashMap<String, Method>()

    private fun call(name: String, vararg args: Any?): Any? {
        val method = methods.getOrPut(name) {
            FRONT.methods.first { it.name == name && it.parameterCount == args.size }
        }
        return try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    private fun element(name: String, vararg args: Any?): PsiElement? = call(name, *args) as PsiElement?
    // a `Bool` HC returns comes back as a Boolean or as 0/1, depending on the compiler build that produced the front end
    private fun truth(v: Any?): Boolean = if (v is Boolean) v else (v as Number).toInt() != 0
    private fun flag(name: String, el: PsiElement): Boolean = truth(call(name, el))

    /** The expression for a selection from [start] to [end]; [startEl] is the leaf at [start]. */
    fun exprForSelection(startEl: PsiElement, start: Int, end: Int): PsiElement? = element("hd_expr_for_selection", startEl, start, end)
    fun exprAtCaret(el: PsiElement): PsiElement? = element("hd_expr_at_caret", el)
    fun enclosingStatement(expr: PsiElement): PsiElement? = element("hd_enclosing_statement", expr)

    fun canInline(el: PsiElement): Boolean = flag("hd_can_inline", el)
    fun letInit(letStmt: PsiElement): PsiElement? = element("hd_let_init", letStmt)
    fun needsParens(expr: PsiElement): Boolean = flag("hd_needs_parens", expr)
    fun isSequence(expr: PsiElement): Boolean = flag("hd_is_sequence", expr)

    fun adjacentComma(el: PsiElement): PsiElement? = element("hd_adjacent_comma", el)
    fun isCommaMember(el: PsiElement): Boolean = flag("hd_is_comma_member", el)
    fun isDeletable(el: PsiElement): Boolean = flag("hd_is_deletable", el)

    fun isDeclarationAnchor(ident: PsiElement): Boolean = flag("hd_is_declaration_anchor", ident)
    fun isIdentifier(name: String): Boolean = truth(call("hd_is_identifier", name))
}
