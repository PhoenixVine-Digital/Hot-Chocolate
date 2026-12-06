package hc.intellij

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

// Runs the compiler front end for the open file. The analysis can take seconds on a big directory (the compiler checks the file
// together with all its siblings), so it must NOT run in the platform's plain `Annotator` pass: that holds the read lock and
// freezes the UI as soon as anything wants to write. An ExternalAnnotator collects the texts under the read lock, analyzes with
// no lock at all (and is simply discarded when the file changes meanwhile), and only creates the annotations at the end.
class HcExternalAnnotator : ExternalAnnotator<HcExternalAnnotator.Input, HcExternalAnnotator.Result>() {
    class Input(val file: PsiFile, val sources: Array<String>)
    class Diag(val file: Int, val start: Int, val end: Int, val severity: Int, val message: String, val hint: String)
    class Result(val diags: List<Diag>, val sourceCount: Int)

    override fun collectInformation(file: PsiFile): Input = Input(file, HcFrontEndHost.sources(file))

    override fun doAnnotate(info: Input): Result {
        val flat = try {
            ANALYZE.invoke(null, info.sources as Any) as List<*>
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
        val out = ArrayList<Diag>()
        var i = 0
        while (i + 5 < flat.size) {
            out.add(Diag((flat[i] as String).toInt(), (flat[i + 1] as String).toInt(), (flat[i + 2] as String).toInt(), (flat[i + 3] as String).toInt(), flat[i + 4] as String, flat[i + 5] as String))
            i += 6
        }
        return Result(out, info.sources.size)
    }

    override fun apply(file: PsiFile, result: Result?, holder: AnnotationHolder) {
        if (result == null) return
        val text = file.text
        val hasErrors = IntArray(result.sourceCount)
        for (d in result.diags) {
            // file 0 is this file (the others get their own pass when opened); -1 is a project-level problem that can't be placed in any one
            // file -- shown at the top of this one.
            if (d.file <= 0) {
                var s = d.start
                var e = d.end
                if (s < 0 || e <= s || e > text.length) {
                    s = 0
                    e = if (text.isEmpty()) 0 else 1
                }
                val severity = if (d.severity == 1) HighlightSeverity.WARNING else HighlightSeverity.ERROR
                var b = holder.newAnnotation(severity, d.message).range(TextRange(s, e))
                for (fix in HcCompilerFixes.fixesFor(text, s, e, d.message, d.hint)) b = b.withFix(fix)
                b.create()
            }
            if (d.file > 0 && d.file < hasErrors.size && d.severity == 0) hasErrors[d.file] = 1
        }
        HcFrontEndHost.markProblems(file, hasErrors)
    }

    companion object {
        private val ANALYZE: java.lang.reflect.Method by lazy {
            Class.forName("hc.intellij.front.HcFrontEnd").getMethod("ca_diagnostics", Array<String>::class.java)
        }
    }
}
