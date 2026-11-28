package hc.intellij

import com.intellij.problems.WolfTheProblemSolver
import com.intellij.psi.PsiFile

/**
 * The one piece of Kotlin the compiler-backed annotator needs: the Hot Chocolate front end (compiled from
 * `selfhost/` + `src/main/hotc`) analyzes a SET of source texts as one program, but it has no idea what an IDE
 * project is. This hands it the open file first, followed by every other source file that is compiled together
 * with it -- its siblings in the same directory and the other roots a Gradle `sourceDirs file(...)` merge lists
 * (see [projectFilesInScope]). It deliberately contains no language logic.
 */
object HcFrontEndHost {
    @JvmStatic
    fun sources(file: PsiFile): Array<String> =
        (listOf(file.text) + projectFilesInScope(file).map { it.text }).toTypedArray()

    private val PROBLEM_SOURCE = Any()

    /**
     * The compiler analyzes the open file together with the others, so it also finds errors in those. Only the open file's
     * errors are underlined (the others get their own pass when opened), but a sibling with errors is flagged as a problem
     * file -- red in the project tree, listed under Problems -- and unflagged again once it is clean.
     * `hasErrors[i]` says whether source `i` (as ordered by [sources]; 0 is the open file) has an error.
     */
    /** What the last [markProblems] decided, as (file name -> flagged). Read by the tests: their problem solver is a no-op mock. */
    @Volatile
    var lastProblemDecisions: Map<String, Boolean> = emptyMap()
        private set

    @JvmStatic
    fun markProblems(file: PsiFile, hasErrors: IntArray) {
        val wolf = WolfTheProblemSolver.getInstance(file.project)
        val decisions = LinkedHashMap<String, Boolean>()
        projectFilesInScope(file).forEachIndexed { index, sibling ->
            val vf = sibling.virtualFile ?: return@forEachIndexed
            val flagged = hasErrors.getOrElse(index + 1) { 0 } != 0
            decisions[vf.name] = flagged
            if (flagged) wolf.reportProblemsFromExternalSource(vf, PROBLEM_SOURCE)
            else wolf.clearProblemsFromExternalSource(vf, PROBLEM_SOURCE)
        }
        lastProblemDecisions = decisions
    }
}
