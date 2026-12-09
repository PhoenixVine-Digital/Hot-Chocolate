package hc.intellij

import com.intellij.openapi.util.TextRange
import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.PsiReferenceContributor
import com.intellij.psi.PsiReferenceProvider
import com.intellij.psi.PsiReferenceRegistrar
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.ProcessingContext

// Go-to-declaration (Ctrl+B / Ctrl+Click) -- resolves an `IDENT` token to whatever declaration it
// names. The resolution itself is Hot Chocolate now (`src/main/hotc/References.hotc`, asked through `HcRefs`);
// what stays here is what the IDE needs in Kotlin: the reference classes below, the folder and Gradle scope
// discovery (`filesInScope`), and the small tree-walking helpers the rest of the plugin shares.
//
// References are registered on the COMPOSITE host nodes (`REF_EXPR`, `TYPE_REF`, ...), NOT on the
// bare `IDENT` leaf tokens themselves, with each reference's own `rangeInElement` narrowed down to
// just the relevant ident's own span within that host -- found empirically (a throwaway debug
// test) that this SDK's default `LeafPsiElement.getReferences()` does NOT route through
// `ReferenceProvidersRegistry` the way composite `ASTWrapperPsiElement`s do (calling
// `ReferenceProvidersRegistry.getReferencesFromProviders(leafIdent)` directly DOES find a
// registered-on-IDENT reference; `leafIdent.getReferences()` and `PsiFile.findReferenceAt` both
// come back empty for the exact same element), so a contributor pattern matching `IDENT` directly
// silently never fires in practice. Registering on the composite parent instead sidesteps that --
// `PsiFile.findReferenceAt`/`getReferenceAtCaretPosition` walk UP from the clicked leaf through
// its ancestors anyway, so the host node's own (correctly range-scoped) reference is still found.
//
// Deliberately conservative in the SAME direction as the editor's type inference (`TypeInference.hotc`) -- an ambiguous
// or unresolvable name just means Ctrl+B does nothing, never a wrong jump. Lower stakes than a
// false annotator error (a missing reference is just unhelpful, not misleading), but a WRONG jump
// actively misleads, so ambiguous cases still resolve to `null` rather than guessing.
//
// `directChildren`/`declaredName`/`elementsOfType`/`filesInScope`/`implTargetStructName`/`binaryOpText` are the tree-walking
// helpers the rest of the plugin shares; `PsiTree.hotc` binds them for the Hot Chocolate code (type inference, references), which calls them by name.
internal val REFERENCE_HOST_TYPES = com.intellij.psi.tree.TokenSet.create(
    HCElementTypes.REF_EXPR, HCElementTypes.TYPE_REF, HCElementTypes.STRUCT_LIT_EXPR,
    HCElementTypes.STATIC_CALL_EXPR, HCElementTypes.FIELD_ACCESS_EXPR, HCElementTypes.METHOD_CALL_EXPR,
    HCElementTypes.FIELD_INIT, HCElementTypes.CALL_EXPR, HCElementTypes.VARIANT_PATTERN,
)

class HCReferenceContributor : PsiReferenceContributor() {
    override fun registerReferenceProviders(registrar: PsiReferenceRegistrar) {
        registrar.registerReferenceProvider(
            PlatformPatterns.psiElement().withElementType(REFERENCE_HOST_TYPES),
            HCReferenceProvider,
        )
    }
}

private object HCReferenceProvider : PsiReferenceProvider() {
    override fun getReferencesByElement(element: PsiElement, context: ProcessingContext): Array<PsiReference> {
        val file = element.containingFile ?: return PsiReference.EMPTY_ARRAY
        val targets = HcRefs.identTargets(element, file)
        if (targets.isEmpty()) return PsiReference.EMPTY_ARRAY
        // one name with several targets is a call whose arguments do not decide between overloads
        return targets.groupBy({ it.first }, { it.second }).map { (identChild, found) ->
            if (found.size == 1) HCReference(element, identChild, found[0]) else HCOverloadReference(element, identChild, found)
        }.toTypedArray()
    }
}

private class HCReference(host: PsiElement, private val identChild: PsiElement, private val target: PsiElement) :
    PsiReferenceBase<PsiElement>(
        host,
        TextRange(identChild.startOffsetInParent, identChild.startOffsetInParent + identChild.textLength),
    ) {
    override fun resolve(): PsiElement = target

    // Rename (Shift+F6) support -- reuses the exact same "synthesize a fresh `IDENT` leaf via a
    // throwaway parse, then `PsiElement.replace()` it into place" mechanism `HCRenamePsiElement
    // Processor.kt` uses for the declaration side, applied here to `identChild` (the specific
    // sub-span of `element` this reference actually points at -- e.g. the trailing name in a
    // `FIELD_ACCESS_EXPR`, not the whole host node) rather than the whole reference's own
    // `element`.
    override fun handleElementRename(newElementName: String): PsiElement {
        // renaming a set of overloads can reach one call twice
        if (identChild.isValid) replaceIdentLeaf(identChild, newElementName)
        return element
    }

    override fun getVariants(): Array<Any> = emptyArray()
}

// A call that several overloads could take: go-to-declaration offers them all, and it counts as a usage of each.
private class HCOverloadReference(host: PsiElement, private val identChild: PsiElement, private val targets: List<PsiElement>) :
    PsiReferenceBase<PsiElement>(
        host,
        TextRange(identChild.startOffsetInParent, identChild.startOffsetInParent + identChild.textLength),
    ), PsiPolyVariantReference {
    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> =
        targets.map { PsiElementResolveResult(it) }.toTypedArray()

    override fun resolve(): PsiElement? = null

    override fun isReferenceTo(element: PsiElement): Boolean = targets.any { element.manager.areElementsEquivalent(it, element) }

    override fun handleElementRename(newElementName: String): PsiElement {
        if (identChild.isValid) replaceIdentLeaf(identChild, newElementName)
        return element
    }

    override fun getVariants(): Array<Any> = emptyArray()
}

// What `Overloads.hotc` worked out about a file, good until any code changes.
private val KEPT = com.intellij.openapi.util.Key.create<Pair<Long, java.util.concurrent.ConcurrentHashMap<String, Any>>>("hc.overload.kept")

private fun keptFor(file: PsiFile): java.util.concurrent.ConcurrentHashMap<String, Any> {
    val now = com.intellij.psi.util.PsiModificationTracker.getInstance(file.project).modificationCount
    file.getUserData(KEPT)?.let { (stamp, map) -> if (stamp == now) return map }
    val map = java.util.concurrent.ConcurrentHashMap<String, Any>()
    file.putUserData(KEPT, now to map)
    return map
}

internal fun kept(file: PsiFile, key: String): Any? = keptFor(file)[key]

internal fun keep(file: PsiFile, key: String, value: Any) {
    keptFor(file)[key] = value
}

// Whether a declaration is the standard library's: a `stdlib/` folder, or the copy the plugin carries.
internal fun isLibraryElement(element: PsiElement): Boolean {
    val file = element.containingFile ?: return false
    if (file.containingDirectory?.name == "stdlib") return true
    return bundledStdlibFiles(file.project).any { it === file }
}

// A `BINARY_EXPR`'s (or `UNARY_EXPR`'s) own real operator text -- `>>`/`>>>` are never single
// tokens (see `HCPsiParser.shift`'s own header): two/three separate bare `>` `OPERATOR` leaves,
// consumed together and wrapped into ONE `BINARY_EXPR` node at the parser level, but never
// combined into one token/text (the lexer only ever emits single `>` tokens, to keep a generic
// type annotation's own closing `Vec<Vec<Int>>` unambiguous -- see `HCTokenTypes.OPERATORS`'s own
// header). Every call site that used to just take the FIRST `OPERATOR` child's text (naively
// correct for every other operator, since those really are one token) silently read a real `>>`
// as a bare `>` comparison instead -- a genuine, previously-latent bug: `bigA >> 4`'s own inferred
// type came out `Bool` (the comparison-operator branch), not the shift's own real numeric-
// widening result, cascading into a false "type mismatch: expected 'Long', got 'Bool'" the moment
// a `let` declared its result explicitly. Counts consecutive `>` leaves starting at the first
// `OPERATOR` child instead, safe because `shift()`'s own `marker.done(BINARY_EXPR)` closes each
// level immediately after consuming exactly 1/2/3 tokens -- a `BINARY_EXPR`'s direct children
// only ever hold ITS OWN operator sequence, never a nested level's.
internal fun binaryOpText(expr: PsiElement): String? {
    val kids = directChildren(expr)
    val firstOpIdx = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.OPERATOR }
    if (firstOpIdx < 0) return null
    if (kids[firstOpIdx].text != ">") return kids[firstOpIdx].text
    var count = 0
    var i = firstOpIdx
    while (i < kids.size && kids[i].node?.elementType == HCTokenTypes.OPERATOR && kids[i].text == ">") {
        count++
        i++
    }
    return ">".repeat(count)
}

internal fun directChildren(element: PsiElement): List<PsiElement> {
    val out = mutableListOf<PsiElement>()
    var c = element.firstChild
    while (c != null) {
        out.add(c)
        c = c.nextSibling
    }
    return out
}

internal fun declaredName(decl: PsiElement): PsiElement? =
    directChildren(decl).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }

internal fun elementsOfType(root: PsiElement, type: com.intellij.psi.tree.IElementType): List<PsiElement> =
    PsiTreeUtil.collectElements(root) { it.node?.elementType == type }.toList()

// The nearest ancestor directory named `stdlib`, found by walking up from the file's own
// directory -- a real, disclosed heuristic (not a project-config lookup, since this plugin has no
// notion of "where is this project's stdlib") that happens to match this repo's own layout
// (`examples/**/*.hotc` alongside a root-level `stdlib/` -- see `HCRunConfiguration.kt`'s own
// header for the analogous "shell out to this project's own gradlew" assumption). Capped at 8
// levels so a file opened outside any HotChocolate-shaped project just quietly finds nothing
// rather than climbing to filesystem root. First match wins -- real projects have exactly one.
private fun findStdlibDir(file: PsiFile): PsiDirectory? {
    var dir = file.containingDirectory
    var depth = 0
    while (dir != null && depth < 8) {
        dir.findSubdirectory("stdlib")?.let { return it }
        dir = dir.parentDirectory
        depth++
    }
    return null
}

// Current file, every same-directory `.hc`/`.hotc` sibling, and every `.hc`/`.hotc` file in the
// project's `stdlib/` directory (if found) -- widened 2026-09-23 specifically so go-to-definition
// on a stdlib name (`Vec`, `Option`, `Registry`, an `extern class` binding a real JDK type, ...)
// actually resolves: `stdlib/*.hotc` lives outside every example's own directory, so it was never
// reachable through the plain same-directory heuristic below. Same disclosed heuristic as
// `HCAnnotator.collectTopLevelValueNames`'s own header for the same-directory half (real multi-
// file `hc run <dir>` programs share one flat namespace across every file in a directory).
// The files compiled together with [file] from its own tree: the same-directory siblings, or, for a file that declares `module a.b.c;` inside
// directories named like the tail of that path (`selfhost/parser/Parser.hotc` with `module hc.selfhost.parser;`), every `.hotc`/`.hc` file under the
// highest directory that still matches (`selfhost/`). The compiler treats a whole directory tree as one program, so a file such as the parser, whose
// types live in `selfhost/ast`, is only understood next to the rest of its tree.
private val MODULE_DECL = Regex("""^\s*module\s+([A-Za-z_][A-Za-z0-9_.]*)\s*;""", RegexOption.MULTILINE)

internal fun siblingFiles(file: PsiFile): List<PsiFile> {
    val sameDir = file.containingDirectory?.files?.filter { it !== file && it.language == HCLanguage } ?: emptyList()
    val parts = MODULE_DECL.find(file.text)?.groupValues?.get(1)?.split('.') ?: return sameDir
    var dir = file.containingDirectory?.virtualFile ?: return sameDir
    var root = dir
    var i = parts.size - 1
    while (i >= 0 && dir.name == parts[i]) {
        root = dir
        dir = dir.parent ?: break
        i--
    }
    if (root == file.containingDirectory?.virtualFile) return sameDir
    val out = ArrayList<PsiFile>()
    com.intellij.openapi.vfs.VfsUtilCore.iterateChildrenRecursively(root, { it.isDirectory || it.extension == "hotc" || it.extension == "hc" }) { vf ->
        if (!vf.isDirectory) {
            val psi = file.manager.findFile(vf)
            if (psi != null && psi !== file && psi.language == HCLanguage) out.add(psi)
        }
        true
    }
    return out
}

internal fun filesInScope(file: PsiFile): List<PsiFile> = filesInScope(file, true)

// `withBundledStdlib = false` for searches for usages: they look where the person's own code is, not in the plugin's stdlib copy (the HC side calls the one-argument form by reflection)
internal fun filesInScope(file: PsiFile, withBundledStdlib: Boolean): List<PsiFile> {
    val sameDir = siblingFiles(file)
    val stdlibDir = findStdlibDir(file)
    // a project outside this checkout has no `stdlib/` beside it: read the copy the plugin carries instead, so `use vec;` names still complete and resolve
    val stdlib = if (stdlibDir != null) stdlibDir.files.filter { it !== file && it.language == HCLanguage } else if (withBundledStdlib) bundledStdlibFiles(file.project) else emptyList()
    val extra = gradleSourceDirFiles(file).filter { it !== file && sameDir.none { s -> s === it } && stdlib.none { s -> s === it } }
    // the stdlib last: a program's own declaration wins over a library one of the same name, as in the compiler
    return listOf(file) + sameDir + extra + stdlib
}

// The OTHER source files compiled together with `file`: same-directory siblings plus the extra `sourceDirs` roots
// (never the stdlib -- the compiler adds that itself for each `use`). What the compiler front end needs as its
// input set; see `HcFrontEndHost`.
internal fun projectFilesInScope(file: PsiFile): List<PsiFile> {
    val sameDir = siblingFiles(file)
    val extra = gradleSourceDirFiles(file).filter { it !== file && sameDir.none { s -> s === it } }
    return sameDir + extra
}

// **Added 2026-10-07** -- the `hc` Gradle plugin compiles a project from SEVERAL source roots merged
// into one program (`hcCompileMerged1 { sourceDirs file('src/main/hotc'), file('../../.../hotc-mc') }`
// -- the PhoenixEssentials port is exactly this shape: its own `src/main/hotc` plus the shared
// `hotc-mc` binding library living in a different repo). The plain same-directory heuristic above
// can't see across those roots, so every name defined in `hotc-mc` (`ui_button`, `ForgeEvents`, ...)
// was flagged "unresolved". This reads the nearest `build.gradle`/`build.gradle.kts` walking up from
// the file and, ONLY when the file's own directory is one of that `sourceDirs(...)`' roots (so an
// unrelated file under the same project isn't dragged in), adds every `.hc`/`.hotc` file from the
// OTHER roots. Plain text scan (`file('...')`/`file("...")` literals on the `sourceDirs` line(s), with
// `$rootDir`/`${rootDir}`/`${projectDir}` read as the build file's own directory) -- no Gradle model
// is available to a PSI-level check, so anything fancier than literal `file(...)` args is skipped.
private val SOURCE_DIRS_FILE_ARG = Regex("""file\(\s*["']([^"']+)["']\s*\)""")

private fun gradleSourceDirFiles(file: PsiFile): List<PsiFile> {
    val start = file.virtualFile?.parent ?: file.originalFile.virtualFile?.parent ?: return emptyList()
    var dir: com.intellij.openapi.vfs.VirtualFile? = start
    var depth = 0
    while (dir != null && depth < 8) {
        val build = dir.findChild("build.gradle") ?: dir.findChild("build.gradle.kts")
        if (build != null) {
            val text = try { String(build.contentsToByteArray(), Charsets.UTF_8) } catch (e: Exception) { return emptyList() }
            val lines = text.lines().filter { it.contains("sourceDirs") }
            if (lines.isNotEmpty()) {
                // Resolved against the SAME virtual file system as the open file (never `java.io.File` /
                // LocalFileSystem: a project may live in any VFS -- and a light test fixture's is in memory).
                val resolved = lines.flatMap { line -> SOURCE_DIRS_FILE_ARG.findAll(line).map { it.groupValues[1] }.toList() }
                    .mapNotNull { raw ->
                        var cleaned = raw
                        for (token in listOf("\${rootDir}", "\$rootDir", "\${projectDir}", "\$projectDir")) cleaned = cleaned.replace(token, "")
                        com.intellij.openapi.vfs.VfsUtilCore.findRelativeFile(cleaned.trimStart('/'), dir)
                    }.distinct()
                if (resolved.none { it == start }) return emptyList()
                val out = mutableListOf<PsiFile>()
                for (root in resolved) {
                    if (root == start) continue
                    val psiDir = file.manager.findDirectory(root) ?: continue
                    out += psiDir.files.filter { it.language == HCLanguage }
                }
                return out
            }
        }
        dir = dir.parent
        depth++
    }
    return emptyList()
}

internal fun findEnclosingFnDecl(element: PsiElement): PsiElement? {
    var p: PsiElement? = element.parent
    while (p != null) {
        if (p.node?.elementType == HCElementTypes.FN_DECL) return p
        p = p.parent
    }
    return null
}

internal fun implTargetStructName(implDecl: PsiElement): String? {
    val kids = directChildren(implDecl)
    val forIdx = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.KEYWORD && it.text == "for" }
    if (forIdx >= 0) return kids.drop(forIdx + 1).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }?.text
    return kids.firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }?.text
}

internal fun findEnclosingImplTargetStruct(element: PsiElement): String? {
    var p: PsiElement? = element.parent
    while (p != null) {
        if (p.node?.elementType == HCElementTypes.IMPL_DECL) return implTargetStructName(p)
        p = p.parent
    }
    return null
}

// The stdlib sources the plugin jar carries (`/stdlib/<topic>.hotc`, listed in `/stdlib/index.txt`), as read-only syntax trees. They are not real files, so go-to-declaration
// lands in them only as far as a light file allows; completion and name resolution see their names.
private val BUNDLED_STDLIB = com.intellij.openapi.util.Key.create<com.intellij.psi.util.CachedValue<List<PsiFile>>>("hc.bundled.stdlib")

internal fun bundledStdlibFiles(project: com.intellij.openapi.project.Project): List<PsiFile> =
    com.intellij.psi.util.CachedValuesManager.getManager(project).getCachedValue(project, BUNDLED_STDLIB, {
        val loader = HCLanguage::class.java.classLoader
        val names = loader.getResourceAsStream("stdlib/index.txt")?.bufferedReader()?.readText()?.lines()?.filter { it.isNotBlank() } ?: emptyList()
        val files = names.mapNotNull { n ->
            val text = loader.getResourceAsStream("stdlib/$n")?.bufferedReader()?.readText() ?: return@mapNotNull null
            com.intellij.psi.PsiFileFactory.getInstance(project).createFileFromText(n, HCFileType, text)
        }
        com.intellij.psi.util.CachedValueProvider.Result.create(files, com.intellij.openapi.util.ModificationTracker.NEVER_CHANGED)
    }, false)
