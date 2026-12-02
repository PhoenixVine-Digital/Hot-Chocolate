package hc.intellij

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * What a name in the editor refers to (go-to-declaration, rename, find usages) is worked out in Hot Chocolate: `src/main/hotc/References.hotc`, compiled into
 * `hc.intellij.front.HcFrontEnd` with the rest of the front end. It used to be ~400 lines in `HCReferences.kt`. This is the Kotlin side of it: two calls by reflection, which
 * keeps this module free of a compile-time dependency on the HC-compiled classes.
 */
internal object HcRefs {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }

    private val IDENT_TARGETS: Method by lazy { FRONT.getMethod("ident_targets", PsiElement::class.java, PsiFile::class.java) }

    private val RECEIVER_BASE_TYPE: Method by lazy {
        FRONT.getMethod("receiver_base_type", PsiElement::class.java, PsiElement::class.java, String::class.java)
    }

    private fun call(method: Method, vararg args: Any?): Any? =
        try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** For each name written in the reference host node `host` that resolves: the name, and the name it resolves to. */
    fun identTargets(host: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
        val flat = call(IDENT_TARGETS, host, file) as List<*>
        return flat.chunked(2).map { (ident, target) -> (ident as PsiElement) to (target as PsiElement) }
    }

    /** The base type name of a bare receiver (`self`, or a parameter or `let` whose type is written), or null: what completion needs for `recv.<caret>`. */
    fun receiverBaseType(receiver: PsiElement, fnDecl: PsiElement?, enclosingStruct: String?): String? =
        call(RECEIVER_BASE_TYPE, receiver, fnDecl, enclosingStruct) as String?
}
