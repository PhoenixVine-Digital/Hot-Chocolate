package hc.intellij

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/** What basic completion suggests is worked out in Hot Chocolate: `src/main/hotc/Completion.hotc`, compiled into `hc.intellij.front.HcFrontEnd`. By reflection, like [HcRefs]. */
internal object HcCompletion {
    private val COMPLETE: Method by lazy {
        Class.forName("hc.intellij.front.HcFrontEnd").getMethod("cp_complete", PsiElement::class.java, PsiFile::class.java)
    }

    /** (text, type text or "", "keyword" | "call" | "plain") for each suggestion at [position]; [file] is the real file the copy was made from. */
    fun suggestions(position: PsiElement, file: PsiFile): List<Triple<String, String, String>> {
        val flat = try {
            COMPLETE.invoke(null, position, file) as List<*>
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
        return flat.chunked(3).map { (text, typeText, style) -> Triple(text as String, typeText as String, style as String) }
    }
}
