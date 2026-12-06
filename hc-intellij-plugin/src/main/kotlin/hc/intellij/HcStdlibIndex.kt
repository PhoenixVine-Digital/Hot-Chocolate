package hc.intellij

// Which stdlib topic declares a public name: read from the `stdlib/*.hotc` files bundled with the plugin (they are in the
// plugin jar next to the compiler, or in the working directory under test). Used by the "Add 'use topic;'" quick fix.
object HcStdlibIndex {
    private val DECL = Regex("""^pub (?:fn|struct|enum|interface|static|extern class)\s+([A-Za-z_][A-Za-z0-9_]*)""", RegexOption.MULTILINE)

    // name -> topics that declare it (a few names exist in more than one)
    val byName: Map<String, List<String>> by lazy { build() }

    fun topicsFor(name: String): List<String> = byName[name] ?: emptyList()

    private fun topicFiles(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        // the compiler reads the same files as class-path resources (`/stdlib/option.hotc`), so find the folder through one of them
        val url = HcStdlibIndex::class.java.classLoader.getResource("stdlib/option.hotc") ?: return out
        if (url.protocol == "jar") {
            val jarPath = url.path.substringBefore("!").removePrefix("file:")
            java.util.zip.ZipFile(java.io.File(java.net.URI("file:$jarPath"))).use { zip ->
                for (e in zip.entries()) {
                    if (e.name.startsWith("stdlib/") && e.name.endsWith(".hotc")) {
                        out.add(e.name.removePrefix("stdlib/").removeSuffix(".hotc") to zip.getInputStream(e).bufferedReader().readText())
                    }
                }
            }
        } else if (url.protocol == "file") {
            java.io.File(url.toURI()).parentFile.listFiles { f -> f.name.endsWith(".hotc") }?.forEach { out.add(it.name.removeSuffix(".hotc") to it.readText()) }
        }
        return out
    }

    private fun build(): Map<String, List<String>> {
        val map = HashMap<String, MutableList<String>>()
        for ((topic, text) in topicFiles()) {
            for (m in DECL.findAll(text)) map.getOrPut(m.groupValues[1]) { ArrayList() }.add(topic)
        }
        return map
    }
}
