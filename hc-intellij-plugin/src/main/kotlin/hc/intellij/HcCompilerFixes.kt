package hc.intellij

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.lang.annotation.AnnotationBuilder
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile

// Quick fixes for the COMPILER's diagnostics (HcCompilerAnnotator.hotc attaches them through `attach`).
//
// The compiler hands the IDE a message and an exact source range; the fixes here work from just those two things plus the
// file text -- no PSI, no second analysis. Each fix is a single document insertion computed up front, so it is cheap to
// build and trivially undoable. IntelliJ drops an annotation's fixes as soon as the text changes and the file is
// re-annotated, so the offsets are never applied to text they were not computed from.
object HcCompilerFixes {
    // Called from HC: adds every applicable fix for one diagnostic to the annotation under construction.
    @JvmStatic
    fun attach(builder: AnnotationBuilder, text: String, start: Int, end: Int, message: String, hint: String): AnnotationBuilder {
        var b = builder
        for (fix in fixesFor(text, start, end, message, hint)) b = b.withFix(fix)
        return b
    }

    fun fixesFor(text: String, start: Int, end: Int, message: String, hint: String = ""): List<IntentionAction> {
        if (start < 0 || end > text.length || start > end) return emptyList()
        val range = text.substring(start, end)
        val edit = editFor(text, start, range, message, hint) ?: return emptyList()
        return listOf(TextInsertFix(edit.label, edit.offset, edit.text, edit.delete))
    }

    private const val NEWLINE = '\n'

    private class Edit(val label: String, val offset: Int, val text: String, val delete: Int = 0)

    private val MATCH_ENUM = Regex("^match on '([^']+)' is not exhaustive, missing variant '([^']+)'")
    private val MATCH_DYN = Regex("^match on '&dyn ([^']+)' is not exhaustive, missing '([^']+)'")
    private val NO_FIELD = Regex("^struct '([^']+)' has no field '([^']+)'")
    private val NO_METHOD = Regex("^no method '([^']+)' on '([^']+)'")
    private val UNKNOWN_FN = Regex("^unknown function '([^']+)'")
    private val UNUSED_VAR = Regex("^unused variable '([^']+)'")
    private val UNUSED_IMPORT = Regex("^unused import '([^']+)'")
    private val UNUSED_FN = Regex("^unused function '([^']+)'")
    private val MISSING_IMPL = Regex("^missing implementation of '([^']+)' required by interface '([^']+)'")

    private val MOVED = Regex("^use of moved value '([^']+)'")

    private fun editFor(text: String, start: Int, range: String, message: String, hint: String): Edit? {
        MOVED.find(message)?.let { m ->
            val (name) = m.destructured
            return moveFix(text, name, hint)
        }
        MATCH_ENUM.find(message)?.let { m ->
            val (enumName, variant) = m.destructured
            return insertInBlock(text, 0, matchBodyOpen(text, start, range), "$enumName::$variant => {}", "Add missing match arm '$variant'")
        }
        MATCH_DYN.find(message)?.let { m ->
            val (_, struct) = m.destructured
            return insertInBlock(text, 0, matchBodyOpen(text, start, range), "$struct => {}", "Add missing match arm '$struct'")
        }
        NO_FIELD.find(message)?.let { m ->
            val (struct, field) = m.destructured
            val open = blockOpen(text, Regex("""\bstruct\s+${Regex.escape(struct)}\b[^{;]*\{""")) ?: return null
            return insertInBlock(text, 0, open, "$field: Int,", "Add field '$field' to '$struct'")
        }
        NO_METHOD.find(message)?.let { m ->
            val (method, struct) = m.destructured
            val params = (listOf("&self") + argNames(range)).joinToString(", ")
            val stub = "fn $method($params) {}"
            val open = blockOpen(text, Regex("""\bimpl\s+${Regex.escape(struct)}\s*\{"""))
            if (open != null) return insertInBlock(text, 0, open, stub, "Add method '$method' to '$struct'")
            val structOpen = blockOpen(text, Regex("""\bstruct\s+${Regex.escape(struct)}\b[^{;]*\{""")) ?: return null
            val close = matchingBrace(text, structOpen) ?: return null
            return Edit("Add method '$method' to '$struct'", close + 1, "\n\nimpl $struct {\n    $stub\n}")
        }
        UNKNOWN_FN.find(message)?.let { m ->
            val (name) = m.destructured
            val params = argNames(range).joinToString(", ")
            return Edit("Create function '$name'", text.length, (if (text.endsWith("\n")) "\n" else "\n\n") + "fn $name($params) {\n}\n")
        }
        UNUSED_VAR.find(message)?.let { m ->
            val (name) = m.destructured
            return Edit("Rename '$name' to '_$name'", start, "_")
        }
        UNUSED_IMPORT.find(message)?.let { m ->
            val (name) = m.destructured
            // delete the whole `use name;` line, newline included
            val lineStart = text.lastIndexOf(NEWLINE, start - 1) + 1
            var lineEnd = text.indexOf(NEWLINE, start)
            lineEnd = if (lineEnd < 0) text.length else lineEnd + 1
            return Edit("Remove unused import '$name'", lineStart, "", lineEnd - lineStart)
        }
        UNUSED_FN.find(message)?.let { m ->
            val (name) = m.destructured
            return removeFunction(text, start, name)
        }
        MISSING_IMPL.find(message)?.let { m ->
            val (method, iface) = m.destructured
            val open = text.indexOf('{', start)
            if (open < 0) return null
            val sig = interfaceSignature(text, iface, method) ?: "(&self)"
            return insertInBlock(text, start, open - start, "fn $method$sig {}", "Implement '$method'")
        }
        return null
    }

    // Deletes the whole `fn name(...) { ... }` whose NAME is at `start`: from the start of its line (taking the comment and annotation lines
    // directly above it along) through the closing brace and the rest of that line, plus one blank line after so no gap is left behind.
    private fun removeFunction(text: String, start: Int, name: String): Edit? {
        val paramsOpen = text.indexOf('(', start)
        if (paramsOpen < 0) return null
        var depth = 0
        var i = paramsOpen
        while (i < text.length) {
            if (text[i] == '(') depth++
            else if (text[i] == ')') { depth--; if (depth == 0) break }
            i++
        }
        val open = text.indexOf('{', i)
        if (open < 0) return null
        val close = matchingBrace(text, open) ?: return null
        var from = text.lastIndexOf(NEWLINE, start - 1) + 1
        while (from > 0) {
            val prevStart = text.lastIndexOf(NEWLINE, from - 2) + 1
            val prev = text.substring(prevStart, from).trim()
            if (prev.startsWith("//") || prev.startsWith("@")) from = prevStart else break
        }
        var to = text.indexOf(NEWLINE, close)
        to = if (to < 0) text.length else to + 1
        val nextEnd = text.indexOf(NEWLINE, to)
        if (to < text.length && nextEnd >= 0 && text.substring(to, nextEnd).isBlank()) to = nextEnd + 1
        return Edit("Remove unused function '$name'", from, "", to - from)
    }

    // The `{` opening the match body a "not exhaustive" diagnostic is about. The diagnostic's range is either the whole
    // `match` (its body opens inside the range) or just an arm / the scrutinee inside it, in which case the nearest
    // unclosed `{` before the range is the body.
    private fun matchBodyOpen(text: String, start: Int, range: String): Int {
        if (range.trimStart().startsWith("match")) {
            val rel = range.indexOf('{')
            return if (rel < 0) -1 else start + rel
        }
        var depth = 0
        var i = start - 1
        while (i >= 0) {
            when (text[i]) {
                '}' -> depth++
                '{' -> if (depth == 0) return i else depth--
            }
            i--
        }
        return -1
    }

    // The compiler's hint for a moved value is `start:end:context` of the position that moved it. A move into a plain
    // `let`/assignment can be turned into a borrow right there; a move into a by-value fn parameter is fixed by making
    // that parameter a reference (a `&` at the call site would not type-check against a by-value parameter).
    private fun moveFix(text: String, name: String, hint: String): Edit? {
        val parts = hint.split(':', limit = 3)
        if (parts.size < 3) return null
        val at = parts[0].toIntOrNull() ?: return null
        val context = parts[2]
        if (context == "let") return Edit("Borrow '$name' instead of moving it", at, "&")
        if (!context.startsWith("arg|")) return null
        val bits = context.split('|')
        if (bits.size != 3) return null
        val callee = bits[1]
        val index = bits[2].toIntOrNull() ?: return null
        val header = Regex("""\bfn\s+${Regex.escape(callee)}\s*(?:<[^>]*>)?\s*\(""").find(text) ?: return null
        var i = header.range.last + 1
        var depth = 0
        var param = 0
        var paramStart = i
        while (i < text.length) {
            val c = text[i]
            if (c == '(' || c == '[' || c == '<') depth++
            else if (c == ']' || c == '>') depth--
            else if (c == ')') { if (depth == 0) break; depth-- }
            else if (c == ',' && depth == 0) { param++; paramStart = i + 1 }
            if (param == index && c == ':' && depth == 0) {
                var j = i + 1
                while (j < text.length && text[j] == ' ') j++
                if (j < text.length && text[j] == '&') return null
                val paramName = text.substring(paramStart, i).trim()
                return Edit("Take parameter '$paramName' of '$callee' by reference", j, "&")
            }
            i++
        }
        return null
    }

    // Parameter names for a stub standing in for a call: one `argN: Int` per top-level argument in `range` (the call text).
    private fun argNames(range: String): List<String> {
        val open = range.indexOf('(')
        if (open < 0) return emptyList()
        var depth = 0
        var count = 0
        var sawContent = false
        var i = open + 1
        while (i < range.length) {
            val c = range[i]
            when {
                c == '"' -> { i = skipString(range, i); sawContent = true; continue }
                c == '(' || c == '[' || c == '{' -> { depth++; sawContent = true }
                c == ')' || c == ']' || c == '}' -> { if (depth == 0) break; depth-- }
                c == ',' && depth == 0 -> count++
                !c.isWhitespace() -> sawContent = true
            }
            i++
        }
        val n = if (sawContent) count + 1 else 0
        return (0 until n).map { "arg$it: Int" }
    }

    // `(&self, n: Int) -> String` of `fn method(...) -> T;` inside `interface iface { ... }`, taken verbatim.
    private fun interfaceSignature(text: String, iface: String, method: String): String? {
        val open = blockOpen(text, Regex("""\binterface\s+${Regex.escape(iface)}\b[^{;]*\{""")) ?: return null
        val close = matchingBrace(text, open) ?: return null
        val body = text.substring(open + 1, close)
        val m = Regex("""\bfn\s+${Regex.escape(method)}\s*(\([^)]*\)(\s*->\s*[^;{]+?)?)\s*[;{]""").find(body) ?: return null
        return m.groupValues[1].trim()
    }

    // Offset of the `{` that ends the first match of `header` in `text`.
    private fun blockOpen(text: String, header: Regex): Int? = header.find(text)?.let { it.range.last }

    // Insert one line `line` just inside the block opened at `from + openRel` (`openRel` relative to `from`).
    private fun insertInBlock(text: String, from: Int, openRel: Int, line: String, label: String): Edit? {
        if (openRel < 0) return null
        val open = from + openRel
        val close = matchingBrace(text, open) ?: return null
        val lineStart = text.lastIndexOf('\n', close - 1) + 1
        val before = text.substring(lineStart, close)
        return if (before.isBlank()) {
            Edit(label, lineStart, "$before    $line\n")
        } else {
            Edit(label, close, "\n    $line\n")
        }
    }

    // Index of the `}` matching the `{` at `open`, skipping strings and line comments.
    private fun matchingBrace(text: String, open: Int): Int? {
        var depth = 0
        var i = open
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> { i = skipString(text, i); continue }
                c == '/' && i + 1 < text.length && text[i + 1] == '/' -> { while (i < text.length && text[i] != '\n') i++; continue }
                c == '{' -> depth++
                c == '}' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return null
    }

    private fun skipString(text: String, quote: Int): Int {
        var i = quote + 1
        while (i < text.length) {
            if (text[i] == '\\') i += 2
            else if (text[i] == '"') return i + 1
            else i++
        }
        return text.length
    }

    private class TextInsertFix(private val label: String, private val offset: Int, private val insertText: String, private val delete: Int = 0) : IntentionAction {
        override fun getText() = label
        override fun getFamilyName() = "HotChocolate"
        override fun startInWriteAction() = true
        override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?) = file != null
        override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
            val target = file ?: return
            val document = editor?.document ?: PsiDocumentManager.getInstance(project).getDocument(target) ?: return
            if (offset + delete > document.textLength) return
            if (delete > 0) document.replaceString(offset, offset + delete, insertText) else document.insertString(offset, insertText)
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }
}
