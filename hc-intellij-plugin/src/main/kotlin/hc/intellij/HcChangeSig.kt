package hc.intellij

import com.intellij.psi.PsiElement
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * The text Change Signature writes is worked out in Hot Chocolate: `src/main/hotc/ChangeSignature.hotc`, compiled into `hc.intellij.front.HcFrontEnd`. This is the Kotlin side of
 * it, by reflection like [HcRefs].
 */
internal object HcChangeSig {
    private val FRONT: Class<*> by lazy { Class.forName("hc.intellij.front.HcFrontEnd") }

    private fun method(name: String, vararg types: Class<*>): Method = FRONT.getMethod(name, *types)

    private val INITIAL_MODEL by lazy { method("cs_initial_model", PsiElement::class.java) }
    private val PARAM_NAME by lazy { method("cs_param_name", PsiElement::class.java, Int::class.javaPrimitiveType!!) }
    private val SIGNATURE_EDIT by lazy {
        method(
            "cs_signature_edit", PsiElement::class.java, Array<String>::class.java, Array<String>::class.java,
            Int::class.javaPrimitiveType!!, String::class.java,
        )
    }
    private val ARG_LIST by lazy { method("cs_arg_list", PsiElement::class.java) }
    private val CALL_ARGS by lazy {
        method("cs_call_args", PsiElement::class.java, IntArray::class.java, Int::class.javaPrimitiveType!!)
    }

    private fun call(method: Method, vararg args: Any?): Any? =
        try {
            method.invoke(null, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }

    /** The function as the dialog first shows it. */
    fun initialModel(fnDecl: PsiElement): HCChangeSignatureModel {
        val flat = (call(INITIAL_MODEL, fnDecl) as List<*>).map { it as String }
        val params = flat.drop(2).chunked(2).mapIndexed { idx, (name, type) -> HCParamSpec(name, type, idx) }
        return HCChangeSignatureModel(flat[0], flat[1].ifEmpty { null }, params)
    }

    /** The name of the parameter (not counting `self`) at [index], or null. */
    fun paramName(fnDecl: PsiElement, index: Int): PsiElement? = call(PARAM_NAME, fnDecl, index) as PsiElement?

    /** (start offset, end offset, replacement) for the declaration's parameter list and return type. */
    fun signatureEdit(fnDecl: PsiElement, model: HCChangeSignatureModel): Triple<Int, Int, String>? {
        val flat = call(
            SIGNATURE_EDIT, fnDecl, model.params.map { it.name }.toTypedArray(), model.params.map { it.type }.toTypedArray(),
            model.params.size, model.returnType.orEmpty(),
        ) as List<*>
        if (flat.size < 3) return null
        return Triple((flat[0] as String).toInt(), (flat[1] as String).toInt(), flat[2] as String)
    }

    /** The call's argument list for a reference to the function, or null if it is not in a call. */
    fun argList(refElement: PsiElement): PsiElement? = call(ARG_LIST, refElement) as PsiElement?

    /** The text between the call's parentheses after the change. */
    fun callArgs(argList: PsiElement, model: HCChangeSignatureModel): String =
        call(CALL_ARGS, argList, IntArray(model.params.size) { model.params[it].originalIndex ?: -1 }, model.params.size) as String
}
