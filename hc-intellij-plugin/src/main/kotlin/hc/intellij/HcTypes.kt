package hc.intellij

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * The editor's own type inference (the "Explain inferred type" intention, and the agreement test that keeps it honest) is written in
 * Hot Chocolate: `src/main/hotc/TypeInference.hotc`, compiled into `hc.intellij.front.HcFrontEnd` with the rest of the front end. It
 * used to be three Kotlin files (HCTypeInference, HCTypeChecks, HCTypeProvenance). This is all that is left of them on this side:
 * two calls by reflection, which keeps this module free of a compile-time dependency on the HC-compiled classes.
 */
internal object HcTypes {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }

    private val EXPLAIN: Method by lazy {
        FRONT.getMethod("explain_expr_type", PsiElement::class.java, PsiElement::class.java, PsiFile::class.java)
    }

    private val LOCAL_TYPES: Method by lazy {
        FRONT.getMethod("local_var_types", PsiElement::class.java, PsiFile::class.java)
    }

    private fun call(method: Method, vararg args: Any): Any? =
        try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** Why `expr`, inside `fnDecl`, has the type it has: its type and explanation, then each part that contributed, indented. */
    fun explainExprType(expr: PsiElement, fnDecl: PsiElement, file: PsiFile): String = call(EXPLAIN, expr, fnDecl, file) as String

    /** The type of every local of `fnDecl` the editor can tell with certainty (`self`, parameters, lets), by name. */
    @Suppress("UNCHECKED_CAST")
    fun localVarTypes(fnDecl: PsiElement, file: PsiFile): Map<String, String> = call(LOCAL_TYPES, fnDecl, file) as Map<String, String>
}
