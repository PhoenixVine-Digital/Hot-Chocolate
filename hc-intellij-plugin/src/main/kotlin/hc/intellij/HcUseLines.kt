package hc.intellij

// Where and how to add a `use topic;` line, shared by the quick fixes that need one.
object HcUseLines {
    private val USE = Regex("""^use\s+([a-z_0-9]+)\s*;""", RegexOption.MULTILINE)

    // A file with no `use` line at all gets these implicitly (Driver's `resolve_stdlib_modules`). Writing the first `use` turns that off,
    // so a fix that writes the first one has to write these out too, or code that relied on them stops compiling.
    private val PRELUDE = listOf("option", "result", "vec", "registry", "io")

    // (offset, text to insert) that makes `topic` used, or null when it already is.
    fun insertion(text: String, topic: String): Pair<Int, String>? {
        val uses = USE.findAll(text).toList()
        if (uses.any { it.groupValues[1] == topic }) return null
        if (uses.isEmpty()) {
            val lines = (PRELUDE.filter { it != topic } + topic).joinToString("") { "use $it;\n" }
            // after a leading `module ...;` line, if there is one
            val module = Regex("""^module\s+[A-Za-z_0-9.]+\s*;[^\n]*\n?""", RegexOption.MULTILINE).find(text)
            val at = module?.range?.last?.plus(1) ?: 0
            return at to lines
        }
        val at = text.indexOf('\n', uses.last().range.last).let { if (it < 0) text.length else it + 1 }
        val prefix = if (at == text.length && !text.endsWith("\n")) "\n" else ""
        return at to (prefix + "use $topic;\n")
    }
}
