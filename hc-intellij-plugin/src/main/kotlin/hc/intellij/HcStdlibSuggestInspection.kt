package hc.intellij

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.PsiFile

// A call through an `extern class` for something the stdlib already does (`Math::sqrt`, `System::nanoTime`, `System::getenv`...) gets a weak
// warning that names the stdlib function. Where the stdlib function is a drop-in (same arguments, same result) the quick fix replaces the
// call and adds the `use` line; where it is not (it takes a fallback, or answers an Option) it only says what to use.
class HcStdlibSuggestInspection : LocalInspectionTool() {
    class Replacement(val function: String, val topic: String, val dropIn: Boolean, val note: String = "")

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = object : PsiElementVisitor() {
        override fun visitFile(file: PsiFile) {
            if (file.language != HCLanguage) return
            if (file.virtualFile?.parent?.name == "stdlib") return // the stdlib's own externs are what the advice points at
            val text = file.text
            val externs = externsOf(text)
            if (externs.isEmpty()) return
            for (call in CALL.findAll(codeOnly(text))) {
                val (alias, method) = call.destructured
                val extern = externs[alias] ?: continue
                val found = replacementFor(extern.javaClass, method, extern.paramTypes(method)) ?: continue
                val range = TextRange(call.range.first, call.range.first + alias.length + 2 + method.length)
                val message = "The stdlib has this: '${found.function}' (use ${found.topic};)" + if (found.note.isEmpty()) "" else " ${found.note}"
                val fix = if (found.dropIn) UseStdlibFix(found.function, found.topic, range.startOffset, range.length) else null
                val fixes = if (fix == null) emptyArray<LocalQuickFix>() else arrayOf<LocalQuickFix>(fix)
                holder.registerProblem(file, message, ProblemHighlightType.WEAK_WARNING, range, *fixes)
            }
        }
    }

    // The text with comments and string literals turned into spaces (same length), so a call written in one is not a call.
    private fun codeOnly(text: String): String =
        COMMENT_OR_STRING.replace(text) { " ".repeat(it.value.length) }

    // One `extern class Alias = "java.class" ...`: what is declared under the name. `body` is null for an `auto` declaration.
    class Extern(val javaClass: String, private val body: String?) {
        // The declared parameter types of the one static `method`, null when there is no single declaration to go by.
        fun paramTypes(method: String): List<String>? {
            if (body == null) return null
            val found = Regex("""static\s+fn\s+$method\s*\(([^)]*)\)""").findAll(body).toList()
            if (found.size != 1) return null
            val inside = found[0].groupValues[1].trim()
            return if (inside.isEmpty()) emptyList() else inside.split(',').map { it.substringAfter(':').trim() }
        }

        val isAuto: Boolean get() = body == null
    }

    private fun externsOf(text: String): Map<String, Extern> {
        val out = LinkedHashMap<String, Extern>()
        for (m in EXTERN.findAll(text)) {
            val body = if (m.groupValues[3] == "auto") null else m.groupValues[4]
            out[m.groupValues[1]] = Extern(m.groupValues[2], body)
        }
        return out
    }

    // `params` is null for an `auto` declaration or an overloaded one: then only a method with a single Java signature is safe to name.
    fun replacementFor(javaClass: String, method: String, params: List<String>?): Replacement? {
        if (javaClass == "java.lang.Math") {
            if (method == "asin" || method == "acos") {
                // `math` has one name for both widths
                if (params == null || params == listOf("Double")) return Replacement(method, "math", true)
                return if (params == listOf("Float")) Replacement("${method}_float", "math", true) else null
            }
            if (method in DOUBLE_ONLY) {
                // these Java methods take only `double`
                return if (params == null || params.all { it == "Double" }) Replacement("${method}_double", "mathx", true)
                else floatMath(method, params)
            }
            // `abs`, `min`, `max` are overloaded in Java: go by what was declared
            if (method in OVERLOADED && params != null && params.isNotEmpty() && params.all { it == "Double" }) return Replacement("${method}_double", "mathx", true)
            if (method in OVERLOADED && params != null && params.isNotEmpty() && params.all { it == "Int" }) return Replacement("${method}_int", "math", true)
            if (method in OVERLOADED && params != null && params.isNotEmpty() && params.all { it == "Float" }) return Replacement("${method}_float", "math", true)
            return null
        }
        if (javaClass == "java.lang.System") {
            return when (method) {
                "nanoTime" -> Replacement("time_now_ns", "time", true)
                "currentTimeMillis" -> Replacement("time_now_ms", "time", true)
                "exit" -> Replacement("cli_exit", "cli", true)
                "getenv" -> Replacement("env_get", "cli", false, "-- it takes a fallback instead of answering null")
                "getProperty" -> Replacement("sys_property", "cli", false, "-- it takes a fallback instead of answering null")
                else -> null
            }
        }
        if (javaClass == "java.lang.Thread" && method == "sleep") return Replacement("time_sleep_ms", "time", params == listOf("Long"))
        if (javaClass == "java.lang.Integer" && method == "parseInt") return Replacement("str_parse_int", "strings", false, "-- it answers an Option instead of throwing")
        if (javaClass == "java.lang.Double" && method == "parseDouble") return Replacement("str_parse_double", "strings", false, "-- it answers an Option instead of throwing")
        if (javaClass == "javax.imageio.ImageIO" && method == "write") return Replacement("image_save_png", "image", false, "-- for a PNG: it takes the pixels instead of a BufferedImage")
        if (javaClass == "java.awt.FileDialog" && method == "new") return Replacement("dialog_open_file", "dialogs", false, "(or dialog_save_file) -- one call that waits and answers an Option")
        if (javaClass == "java.time.LocalTime" && method == "now") return Replacement("time_format_local", "time", false, "-- or time_hour(time_local_ms(time_now_ms())) for the numbers")
        if (javaClass == "java.time.LocalDate" && method == "now") return Replacement("date_today_local", "time", false, "-- it answers the stdlib's Date")
        return null
    }

    private fun floatMath(method: String, params: List<String>): Replacement? {
        if (params.isEmpty() || !params.all { it == "Float" }) return null
        return when (method) {
            "sqrt", "sin", "cos", "tan" -> Replacement("${method}_float", "math", true)
            "pow", "atan2" -> Replacement("${method}_float", "mathx", true)
            "exp" -> Replacement("exp_float", "mathx", true)
            else -> null
        }
    }

    private class UseStdlibFix(private val function: String, private val topic: String, private val offset: Int, private val length: Int) : LocalQuickFix {
        override fun getName() = "Replace with '$function' (use $topic;)"
        override fun getFamilyName() = "Use the stdlib function"
        override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
            val file = descriptor.psiElement.containingFile ?: return
            val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
            if (offset + length > document.textLength) return
            document.replaceString(offset, offset + length, function)
            // the `use` line goes above every call, so it is added after the replacement without moving it first
            HcUseLines.insertion(document.text, topic)?.let { (at, line) -> document.insertString(at, line) }
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }

    private companion object {
        val EXTERN = Regex("""extern\s+class\s+(\w+)\s*=\s*"([^"]+)"\s*(?:(auto)\s*;|\{([^}]*)\})""")
        val COMMENT_OR_STRING = Regex("""//[^\n]*|"(?:\\.|[^"\\\n])*"""")
        val CALL = Regex("""\b(\w+)::(\w+)(?=\s*\()""")
        val DOUBLE_ONLY = setOf("sqrt", "sin", "cos", "tan", "atan2", "pow", "exp", "log", "floor", "ceil")
        val OVERLOADED = setOf("abs", "min", "max")
    }
}
