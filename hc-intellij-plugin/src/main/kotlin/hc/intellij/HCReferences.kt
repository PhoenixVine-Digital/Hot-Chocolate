package hc.intellij

import com.intellij.openapi.util.TextRange
import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceBase
import com.intellij.psi.PsiReferenceContributor
import com.intellij.psi.PsiReferenceProvider
import com.intellij.psi.PsiReferenceRegistrar
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.ProcessingContext

// Go-to-declaration (Ctrl+B / Ctrl+Click) -- resolves an `IDENT` token to whatever declaration it
// names, dispatching on the shape of the enclosing COMPOSITE node it's a direct child of (see
// `HCPsiParser`'s own `identLed`/`callOrPrimary`/`typeRef` headers for exactly which shape each
// composite has; this file mirrors those shapes rather than re-deriving them).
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
// Deliberately conservative in the SAME direction as `HCAnnotator`/`HCTypeChecks` -- an ambiguous
// or unresolvable name just means Ctrl+B does nothing, never a wrong jump. Lower stakes than a
// false annotator error (a missing reference is just unhelpful, not misleading), but a WRONG jump
// actively misleads, so ambiguous cases still resolve to `null` rather than guessing.
//
// `directChildren`/`declaredName`/`elementsOfType`/`filesInScope` are small, deliberately
// duplicated copies of the same-named helpers in `HCAnnotator.kt`/`HCTypeChecks.kt` -- this
// project's established precedent (see `HCTypeChecks.kt`'s own header) rather than factoring out
// a shared internal module.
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
        val targets = identTargetsFor(element, file)
        if (targets.isEmpty()) return PsiReference.EMPTY_ARRAY
        return targets.map { (identChild, target) -> HCReference(element, identChild, target) }.toTypedArray()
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
        replaceIdentLeaf(identChild, newElementName)
        return element
    }

    override fun getVariants(): Array<Any> = emptyArray()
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
internal fun filesInScope(file: PsiFile): List<PsiFile> {
    val sameDir = file.containingDirectory?.files?.filter { it !== file && it.language == HCLanguage } ?: emptyList()
    val stdlib = findStdlibDir(file)?.files?.filter { it !== file && it.language == HCLanguage } ?: emptyList()
    val extra = gradleSourceDirFiles(file).filter { it !== file && sameDir.none { s -> s === it } && stdlib.none { s -> s === it } }
    return listOf(file) + sameDir + stdlib + extra
}

// The OTHER source files compiled together with `file`: same-directory siblings plus the extra `sourceDirs` roots
// (never the stdlib -- the compiler adds that itself for each `use`). What the compiler front end needs as its
// input set; see `HcFrontEndHost`.
internal fun projectFilesInScope(file: PsiFile): List<PsiFile> {
    val sameDir = file.containingDirectory?.files?.filter { it !== file && it.language == HCLanguage } ?: emptyList()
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

internal fun baseTypeNameOf(typeRef: PsiElement): String? {
    val kids = directChildren(typeRef)
    if (kids.any { it.node?.elementType == HCTokenTypes.LBRACKET }) return null
    return kids.firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }?.text
}

private fun identTargetsFor(element: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
    fun single(ident: PsiElement?, target: PsiElement?): List<Pair<PsiElement, PsiElement>> =
        if (ident != null && target != null) listOf(ident to target) else emptyList()

    return when (element.node?.elementType) {
        HCElementTypes.REF_EXPR -> {
            val ident = directChildren(element).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }
            single(ident, ident?.let { resolveValueRef(it, element, file) })
        }
        HCElementTypes.TYPE_REF -> {
            val ident = directChildren(element).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }
            single(ident, ident?.let { resolveTypeDeclByName(it.text, file) })
        }
        HCElementTypes.STRUCT_LIT_EXPR -> {
            val ident = directChildren(element).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }
            single(ident, ident?.let { resolveStructLitBase(it.text, file) })
        }
        HCElementTypes.STATIC_CALL_EXPR -> staticCallTargets(element, file)
        HCElementTypes.FIELD_ACCESS_EXPR -> fieldAccessTargets(element, file)
        HCElementTypes.METHOD_CALL_EXPR -> methodCallTargets(element, file)
        HCElementTypes.FIELD_INIT -> fieldInitTargets(element, file)
        HCElementTypes.CALL_EXPR -> arenaTargets(element, file)
        HCElementTypes.VARIANT_PATTERN -> variantPatternTargets(element, file)
        else -> emptyList()
    }
}

internal fun isTypeDecl(decl: PsiElement): Boolean = when (decl.node?.elementType) {
    HCElementTypes.STRUCT_DECL, HCElementTypes.ENUM_DECL, HCElementTypes.INTERFACE_DECL, HCElementTypes.EXTERN_CLASS_DECL -> true
    else -> false
}

internal fun resolveTypeDeclByName(name: String, file: PsiFile): PsiElement? {
    for (f in filesInScope(file)) {
        for (decl in directChildren(f)) {
            if (isTypeDecl(decl) && declaredName(decl)?.text == name) return declaredName(decl)
        }
    }
    return null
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

// The declaration whose parameters and locals a bare name can refer to: a fn, a `const fn`, an ECS `system`, or an event `handle` /
// `macro` (whose parameters are written as bare names rather than `PARAM` nodes -- see `findLocalBinding`).
private val BINDING_SCOPES = setOf(
    HCElementTypes.FN_DECL, HCElementTypes.CONST_FN_DECL, HCElementTypes.SYSTEM_DECL, HCElementTypes.HANDLE_DECL,
    HCElementTypes.MACRO_DECL,
)

private fun findEnclosingBindingScope(element: PsiElement): PsiElement? {
    var p: PsiElement? = element.parent
    while (p != null) {
        if (p.node?.elementType in BINDING_SCOPES) return p
        p = p.parent
    }
    return null
}

// Local binding sites inside one `FN_DECL` -- same coverage as `HCAnnotator.collectLocalNames`
// (params incl. `self`, `let`, `for`, `catch`, `match`/`if let` pattern binds, lambda params) but
// keyed to the WINNING declaration site rather than just name membership -- first match wins,
// which is fine for jump-to-declaration even though a real program could in principle have more
// than one same-named candidate (same flow-insensitivity trade-off `collectLocalNames` accepts).
private fun findLocalBinding(fnDecl: PsiElement, name: String): PsiElement? {
    // `handle Event(a, b) { ... }` / `macro m(a, b) { ... }`: parameters are the bare names between the parentheses.
    if (fnDecl.node?.elementType == HCElementTypes.HANDLE_DECL || fnDecl.node?.elementType == HCElementTypes.MACRO_DECL) {
        val kids = directChildren(fnDecl)
        val open = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.LPAREN }
        val close = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.RPAREN }
        if (open >= 0 && close > open) {
            kids.subList(open + 1, close).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT && it.text == name }?.let { return it }
        }
    }
    for (param in elementsOfType(fnDecl, HCElementTypes.PARAM)) {
        val n = declaredName(param); if (n?.text == name) return n
    }
    for (letStmt in elementsOfType(fnDecl, HCElementTypes.LET_STMT)) {
        val n = declaredName(letStmt); if (n?.text == name) return n
    }
    for (forStmt in elementsOfType(fnDecl, HCElementTypes.FOR_STMT)) {
        val n = declaredName(forStmt); if (n?.text == name) return n
    }
    for (parallelStmt in elementsOfType(fnDecl, HCElementTypes.PARALLEL_STMT)) {
        val n = declaredName(parallelStmt); if (n?.text == name) return n
    }
    // `using NAME = EXPR;` -- same shape as `LET_STMT` above, see `HCAnnotator.collectLocalNames`'s
    // own header.
    for (usingStmt in elementsOfType(fnDecl, HCElementTypes.USING_STMT)) {
        val n = declaredName(usingStmt); if (n?.text == name) return n
    }
    // Comprehension bound variable -- see `HCAnnotator.collectLocalNames`'s own header for why
    // `declaredName` (first direct-child `IDENT`) is safe here too.
    for (comp in elementsOfType(fnDecl, HCElementTypes.COMPREHENSION_EXPR)) {
        val n = declaredName(comp); if (n?.text == name) return n
    }
    for (catchClause in elementsOfType(fnDecl, HCElementTypes.CATCH_CLAUSE)) {
        val n = declaredName(catchClause); if (n?.text == name) return n
    }
    for (pattern in elementsOfType(fnDecl, HCElementTypes.VARIANT_PATTERN)) {
        val kids = directChildren(pattern)
        // `{ field: bind }` or `(bind1, bind2)` (positional sugar) -- see `HCAnnotator.
        // collectLocalNames`'s own header for why both delimiters are checked here.
        val openIdx = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.LBRACE || it.node?.elementType == HCTokenTypes.LPAREN }
        if (openIdx < 0) continue
        for (kid in kids.drop(openIdx + 1)) {
            if (kid.node?.elementType == HCTokenTypes.IDENT && kid.text == name) return kid
        }
    }
    for (lambda in elementsOfType(fnDecl, HCElementTypes.LAMBDA_EXPR)) {
        for (kid in directChildren(lambda)) {
            if (kid.node?.elementType == HCTokenTypes.IDENT && kid.text == name) return kid
        }
    }
    return null
}

internal fun resolveTopLevelValue(name: String, file: PsiFile): PsiElement? {
    for (f in filesInScope(file)) {
        for (decl in directChildren(f)) {
            when (decl.node?.elementType) {
                HCElementTypes.FN_DECL, HCElementTypes.CONST_FN_DECL, HCElementTypes.STATIC_DECL, HCElementTypes.CONST_DECL -> {
                    val n = declaredName(decl); if (n?.text == name) return n
                }
                HCElementTypes.ENUM_DECL -> for (variant in directChildren(decl).filter { it.node?.elementType == HCElementTypes.ENUM_VARIANT }) {
                    val n = declaredName(variant); if (n?.text == name) return n
                }
                else -> {}
            }
        }
    }
    return null
}

// A bare `REF_EXPR` -- local binding wins over a same-named top-level declaration (real lexical
// shadowing), same order `HCAnnotator.checkUndefinedReferences` implicitly uses by unioning
// `topLevel + collectLocalNames(fnDecl)`. Also the resolution path for a bare call's own callee
// (`adder(total, a)` -- `adder` is itself a plain `REF_EXPR` wrapped in a `CALL_EXPR`, not a
// separate node shape; a lambda bound to a local, per `HCAnnotatorTest`'s own lambda-binding test,
// resolves correctly here without any `CALL_EXPR`-specific handling at all).
private fun resolveValueRef(ident: PsiElement, refExpr: PsiElement, file: PsiFile): PsiElement? {
    val name = ident.text
    findEnclosingBindingScope(refExpr)?.let { scope -> findLocalBinding(scope, name)?.let { return it } }
    return resolveTopLevelValue(name, file)
}

internal fun findFieldDecl(structName: String, fieldName: String, file: PsiFile): PsiElement? {
    for (f in filesInScope(file)) {
        for (decl in directChildren(f)) {
            if (decl.node?.elementType == HCElementTypes.STRUCT_DECL && declaredName(decl)?.text == structName) {
                for (fieldDecl in directChildren(decl).filter { it.node?.elementType == HCElementTypes.FIELD_DECL }) {
                    val n = declaredName(fieldDecl)
                    if (n?.text == fieldName) return n
                }
            }
        }
    }
    return null
}

internal fun findMethodDecl(structName: String, methodName: String, file: PsiFile): PsiElement? {
    for (f in filesInScope(file)) {
        for (implDecl in directChildren(f).filter { it.node?.elementType == HCElementTypes.IMPL_DECL }) {
            if (implTargetStructName(implDecl) != structName) continue
            for (fnDecl in directChildren(implDecl).filter { it.node?.elementType == HCElementTypes.FN_DECL }) {
                val n = declaredName(fnDecl)
                if (n?.text == methodName) return n
            }
        }
    }
    return null
}

// Fallback for a dot-chain receiver whose own type this pass doesn't know (a chained result, an
// untyped `let`, ...) -- same "unambiguous name across every struct in scope, else give up" rule
// `HCTypeChecks.checkFieldAndMethodAccess` uses for the same reason (see that fn's own header).
private fun findUniqueFieldDecl(fieldName: String, file: PsiFile): PsiElement? {
    val matches = mutableListOf<PsiElement>()
    for (f in filesInScope(file)) {
        for (decl in directChildren(f).filter { it.node?.elementType == HCElementTypes.STRUCT_DECL }) {
            for (fieldDecl in directChildren(decl).filter { it.node?.elementType == HCElementTypes.FIELD_DECL }) {
                val n = declaredName(fieldDecl)
                if (n?.text == fieldName) matches += n
            }
        }
    }
    return matches.singleOrNull()
}

private fun findUniqueMethodDecl(methodName: String, file: PsiFile): PsiElement? {
    val matches = mutableListOf<PsiElement>()
    for (f in filesInScope(file)) {
        for (implDecl in directChildren(f).filter { it.node?.elementType == HCElementTypes.IMPL_DECL }) {
            for (fnDecl in directChildren(implDecl).filter { it.node?.elementType == HCElementTypes.FN_DECL }) {
                val n = declaredName(fnDecl)
                if (n?.text == methodName) matches += n
            }
        }
    }
    return matches.singleOrNull()
}

// The base type name (generics stripped, see `HCTypeChecks.baseTypeName`'s own header for why
// only the base name is safe to use for THIS purpose) of a bare `REF_EXPR` receiver, using the
// SAME explicit-annotation-only, `self`-aware lookup `HCTypeChecks.collectLocalVarTypes` performs
// -- duplicated here rather than shared (see this file's own header).
internal fun receiverBaseType(receiver: PsiElement, fnDecl: PsiElement?, enclosingStruct: String?): String? {
    if (receiver.node?.elementType != HCElementTypes.REF_EXPR || fnDecl == null) return null
    val name = directChildren(receiver).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }?.text ?: return null
    if (name == "self") return enclosingStruct
    val paramList = directChildren(fnDecl).firstOrNull { it.node?.elementType == HCElementTypes.PARAM_LIST }
    for (param in paramList?.let { directChildren(it) }.orEmpty().filter { it.node?.elementType == HCElementTypes.PARAM }) {
        if (declaredName(param)?.text != name) continue
        val typeRef = directChildren(param).firstOrNull { it.node?.elementType == HCElementTypes.TYPE_REF } ?: return null
        return baseTypeNameOf(typeRef)
    }
    for (letStmt in elementsOfType(fnDecl, HCElementTypes.LET_STMT)) {
        if (declaredName(letStmt)?.text != name) continue
        val typeRef = directChildren(letStmt).firstOrNull { it.node?.elementType == HCElementTypes.TYPE_REF } ?: return null
        return baseTypeNameOf(typeRef)
    }
    return null
}

// `recv.field` (dot-chain shape: `[<receiver>, DOT, IDENT]`) vs. `Alias::field` (identLed's own
// `::`-no-call-no-braces branch, shape `[IDENT(alias), COLONCOLON, IDENT(field)]`) -- both parse
// to `FIELD_ACCESS_EXPR`, distinguished by which punctuation token is actually present. The
// static-field-read's OWN field ident is deliberately left unresolved -- it could equally be a
// real extern-class static field (unresolvable from HC source at all) or a bare qualified enum
// variant, and guessing wrong here would actively mislead, unlike simply not jumping.
private fun fieldAccessTargets(fieldAccess: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
    val kids = directChildren(fieldAccess)
    if (kids.any { it.node?.elementType == HCTokenTypes.COLONCOLON }) {
        val aliasIdent = kids.firstOrNull { it.node?.elementType == HCTokenTypes.IDENT } ?: return emptyList()
        val target = resolveTypeDeclByName(aliasIdent.text, file) ?: return emptyList()
        return listOf(aliasIdent to target)
    }
    val dotIdx = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.DOT }
    if (dotIdx < 0) return emptyList()
    val receiver = kids.getOrNull(dotIdx - 1) ?: return emptyList()
    val fieldIdent = kids.getOrNull(dotIdx + 1) ?: return emptyList()
    val fnDecl = findEnclosingFnDecl(fieldAccess)
    val structName = receiverBaseType(receiver, fnDecl, findEnclosingImplTargetStruct(fieldAccess))
    val target = if (structName != null) findFieldDecl(structName, fieldIdent.text, file) else findUniqueFieldDecl(fieldIdent.text, file)
    return if (target != null) listOf(fieldIdent to target) else emptyList()
}

private fun methodCallTargets(methodCall: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
    val kids = directChildren(methodCall)
    val dotIdx = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.DOT }
    if (dotIdx < 0) return emptyList()
    val receiver = kids.getOrNull(dotIdx - 1) ?: return emptyList()
    val methodIdent = kids.getOrNull(dotIdx + 1) ?: return emptyList()
    val fnDecl = findEnclosingFnDecl(methodCall)
    val structName = receiverBaseType(receiver, fnDecl, findEnclosingImplTargetStruct(methodCall))
    var target = if (structName != null) findMethodDecl(structName, methodIdent.text, file) else findUniqueMethodDecl(methodIdent.text, file)
    // not an `impl` method: a method with its own type parameters is hoisted to the function `Struct__method`, and any other
    // `recv.name(..)` falls back to a function called `<struct>_name` (`xs.map(f)` is `vec_map(xs, f)`)
    if (target == null && structName != null) target = findMethodFallbackFn(structName, methodIdent.text, file)
    return if (target != null) listOf(methodIdent to target) else emptyList()
}

// The top-level function a method call falls back to when the type has no such method: `Struct__method` (a generic method hoisted out of
// its `impl`), then `struct_method`. Returns the function's name leaf.
private fun findMethodFallbackFn(structName: String, method: String, file: PsiFile): PsiElement? {
    val candidates = listOf(structName + "__" + method, structName.lowercase() + "_" + method)
    for (candidate in candidates) {
        for (f in filesInScope(file)) {
            for (decl in directChildren(f)) {
                if (decl.node?.elementType == HCElementTypes.FN_DECL && declaredName(decl)?.text == candidate) return declaredName(decl)
            }
        }
    }
    return null
}

// `Alias::method(args)` -- `[IDENT(alias), COLONCOLON, IDENT(method), ARG_LIST]`.
private fun staticCallTargets(staticCall: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
    val idents = directChildren(staticCall).filter { it.node?.elementType == HCTokenTypes.IDENT }
    val aliasIdent = idents.getOrNull(0)
    val methodIdent = idents.getOrNull(1)
    val out = mutableListOf<Pair<PsiElement, PsiElement>>()
    if (aliasIdent != null) resolveTypeDeclByName(aliasIdent.text, file)?.let { out += aliasIdent to it }
    if (aliasIdent != null && methodIdent != null) {
        // an ordinary static fn, else the function a generic struct's static fn was hoisted to (`Box__wrap`)
        val target = findMethodDecl(aliasIdent.text, methodIdent.text, file) ?: findMethodFallbackFn(aliasIdent.text, methodIdent.text, file)
        if (target != null) out += methodIdent to target
    }
    return out
}

// `Name { ... }` / `Base::Variant { ... }` -- resolved as either a struct or a bare enum variant
// name (`Some { v: 1 }`-shaped, unqualified).
private fun resolveStructLitBase(name: String, file: PsiFile): PsiElement? {
    resolveTypeDeclByName(name, file)?.let { return it }
    for (f in filesInScope(file)) {
        for (decl in directChildren(f).filter { it.node?.elementType == HCElementTypes.ENUM_DECL }) {
            for (variant in directChildren(decl).filter { it.node?.elementType == HCElementTypes.ENUM_VARIANT }) {
                val n = declaredName(variant)
                if (n?.text == name) return n
            }
        }
    }
    return null
}

private fun fieldInitTargets(fieldInit: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
    val nameIdent = directChildren(fieldInit).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT } ?: return emptyList()
    val structLit = fieldInit.parent?.takeIf { it.node?.elementType == HCElementTypes.STRUCT_LIT_EXPR } ?: return emptyList()
    val litKids = directChildren(structLit)
    if (litKids.any { it.node?.elementType == HCTokenTypes.COLONCOLON }) return emptyList()
    val structNameIdent = litKids.firstOrNull { it.node?.elementType == HCTokenTypes.IDENT } ?: return emptyList()
    val target = findFieldDecl(structNameIdent.text, nameIdent.text, file) ?: return emptyList()
    return listOf(nameIdent to target)
}

private fun findEnumVariant(enumName: String, variantName: String, file: PsiFile): PsiElement? {
    for (f in filesInScope(file)) {
        for (decl in directChildren(f)) {
            if (decl.node?.elementType != HCElementTypes.ENUM_DECL || declaredName(decl)?.text != enumName) continue
            for (variant in directChildren(decl).filter { it.node?.elementType == HCElementTypes.ENUM_VARIANT }) {
                val n = declaredName(variant)
                if (n?.text == variantName) return n
            }
        }
    }
    return null
}

private fun findUniqueEnumVariant(variantName: String, file: PsiFile): PsiElement? {
    val matches = mutableListOf<PsiElement>()
    for (f in filesInScope(file)) {
        for (decl in directChildren(f).filter { it.node?.elementType == HCElementTypes.ENUM_DECL }) {
            for (variant in directChildren(decl).filter { it.node?.elementType == HCElementTypes.ENUM_VARIANT }) {
                val n = declaredName(variant)
                if (n?.text == variantName) matches += n
            }
        }
    }
    return matches.singleOrNull()
}

// A match arm's own pattern -- `Status::Active` (qualified: first ident is the ENUM name, real
// TYPE reference; second is the variant) or a bare `Active`/`Some { v: 1 }` (unqualified: resolved
// only when the variant name is unambiguous across every enum in scope, same "give up rather than
// guess" rule `findUniqueFieldDecl`/`findUniqueMethodDecl` use for the same reason). `_` (the
// wildcard pattern -- a plain `IDENT` in this lexer, see `HCPsiParser.variantPattern`'s own header)
// naturally resolves to nothing here, same as any other name matching no real variant.
private fun variantPatternTargets(pattern: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
    val kids = directChildren(pattern)
    val firstIdent = kids.firstOrNull { it.node?.elementType == HCTokenTypes.IDENT } ?: return emptyList()
    val colonColonIdx = kids.indexOfFirst { it.node?.elementType == HCTokenTypes.COLONCOLON }
    if (colonColonIdx >= 0) {
        val out = mutableListOf<Pair<PsiElement, PsiElement>>()
        resolveTypeDeclByName(firstIdent.text, file)?.let { out += firstIdent to it }
        val variantIdent = kids.drop(colonColonIdx + 1).firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }
        if (variantIdent != null) findEnumVariant(firstIdent.text, variantIdent.text, file)?.let { out += variantIdent to it }
        return out
    }
    val target = findUniqueEnumVariant(firstIdent.text, file) ?: return emptyList()
    return listOf(firstIdent to target)
}

// `arena Name[count]` -- the only `CALL_EXPR` shape whose own callee isn't a `REF_EXPR` (see
// `HCPsiParser.primary`'s own `arena` branch: `[KEYWORD("arena"), IDENT(structName), LBRACKET,
// <expr>, RBRACKET]`, no `ARG_LIST` at all).
private fun arenaTargets(callExpr: PsiElement, file: PsiFile): List<Pair<PsiElement, PsiElement>> {
    val kids = directChildren(callExpr)
    val isArena = kids.firstOrNull()?.let { it.node?.elementType == HCTokenTypes.KEYWORD && it.text == "arena" } == true
    if (!isArena) return emptyList()
    val structIdent = kids.getOrNull(1)?.takeIf { it.node?.elementType == HCTokenTypes.IDENT } ?: return emptyList()
    val target = resolveTypeDeclByName(structIdent.text, file) ?: return emptyList()
    return listOf(structIdent to target)
}
