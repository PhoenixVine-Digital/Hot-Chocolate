package hc.intellij

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.util.PsiTreeUtil

// The first slice of real TYPE checking (as opposed to `HCAnnotator`'s earlier name-resolution-
// only checks) -- deliberately narrow, chosen specifically to stay safe without a real type
// inferencer: argument COUNTS (no type inference needed at all, just counting -- see this file's
// own header on each check for why each is precise or deliberately conservative), plus type
// mismatches ONLY where both sides are confidently known (an explicit `let x: T = ...` type
// annotation, a literal's own unambiguous type, or a param's own explicit declared type) --
// arrays, generics, `dyn`, interfaces, and extern classes are all deliberately skipped (returns
// `null` = "unknown, don't guess" from `simpleTypeName`) rather than risking a wrong call on real,
// valid code. A real, disclosed follow-up: this is nowhere near the real compiler's own
// `Checker.kt` (no generics resolution, no interface/superclass method lookup, no flow-sensitive
// narrowing, no inference for anything but a literal or an explicitly-typed name) -- it only ever
// flags something when it's genuinely confident, same principle `HCAnnotator`'s own undefined-
// reference check already established.
internal data class HCFnSig(val paramTypes: List<String?>, val retType: String?, val nameAnchor: PsiElement)

// `directChildren`/`elementsOfType`/`declaredName` reused from `HCReferences.kt` (widened to
// `internal` specifically for this kind of cross-file reuse once a fourth file -- the completion
// contributor -- needed the exact same tree-walking primitives; see that file's own header).

// Only a BARE type name (`Int`, `Foo`, optionally `&`-prefixed/`?`-suffixed/`dyn`-qualified) --
// arrays (`[T]`) and generics (`Vec<T>`) return `null` (unknown, skip) rather than attempting
// element-wise/type-argument comparison this pass doesn't do.
internal fun simpleTypeName(typeRef: PsiElement): String? {
    val kids = directChildren(typeRef)
    if (kids.any { it.node?.elementType == HCTokenTypes.LBRACKET }) return null
    if (kids.any { it.node?.elementType == HCTokenTypes.OPERATOR && it.text == "<" }) return null
    // `&dyn Interface` accepts ANY struct implementing that interface, not just one exact type --
    // comparing a concrete struct literal's own type name against the interface name directly
    // would be a real, false type-mismatch (found via the real-example sweep: `examples/battle/
    // main.hotc`'s `let first: &dyn Enemy = &Goblin { };` -- a real, valid upcast). This file's
    // own original header already claimed `dyn` was skipped; it wasn't actually implemented until
    // this fix.
    if (kids.any { it.node?.elementType == HCTokenTypes.KEYWORD && it.text == "dyn" }) return null
    return kids.firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }?.text
}

// Like `simpleTypeName`, but returns the BASE name for a generic type too (`Box<Int>` -> "Box"),
// discarding the type argument rather than bailing to `null`. Arrays still return `null` -- there's
// no meaningful "base name" for `[T]` the way there is for `Box<T>`. Used ONLY where a plain NAME
// lookup matters (receiver-type resolution in `collectLocalVarTypes`, to unlock field/method-access
// checking on generic-typed locals) -- NEVER where exact type equality matters (arg-type-mismatch,
// let-type-mismatch), since `Box<Int>` and `Box<String>` are NOT the same type even though they
// share a base name.
internal fun baseTypeName(typeRef: PsiElement): String? {
    val kids = directChildren(typeRef)
    if (kids.any { it.node?.elementType == HCTokenTypes.LBRACKET }) return null
    return kids.firstOrNull { it.node?.elementType == HCTokenTypes.IDENT }?.text
}

// A literal's own type is always unambiguous -- the one case this whole file can be fully
// confident about without any annotation to lean on. `NULL_KW` is deliberately excluded (only
// meaningful against a nullable `extern class`/`String` type, which `simpleTypeName` doesn't
// resolve nullability for anyway).
internal fun literalExprType(expr: PsiElement): String? {
    if (expr.node?.elementType != HCElementTypes.LITERAL_EXPR) return null
    return when (expr.firstChild?.node?.elementType) {
        HCTokenTypes.INT -> "Int"
        HCTokenTypes.LONG -> "Long"
        HCTokenTypes.FLOAT -> "Float"
        HCTokenTypes.DOUBLE -> "Double"
        HCTokenTypes.STRING -> "String"
        HCTokenTypes.CHAR -> "Char"
        HCTokenTypes.TRUE, HCTokenTypes.FALSE -> "Bool"
        else -> null
    }
}

// A declaration's OWN (first, direct-child) `TYPE_PARAM_LIST` -- for `FN_DECL`, that's a generic
// fn's own `<T>` (`fn identity<T>(x: T) -> T`); for `IMPL_DECL`, that's the impl BLOCK's own
// introduced params (`impl<T> Box<T> { }`'s FIRST `<T>`, not the second one instantiating `Box`'s
// own generic argument -- `firstOrNull` picks it correctly since it appears first in the token
// stream). Names collected here are placeholders, NOT real types -- see `fnSigOf`'s own header
// for why a param/return type that's just a bare type parameter name must be treated as
// "unknown," not compared against a literal's real type as if `T` were some actual struct.
private fun ownTypeParamNames(decl: PsiElement): Set<String> {
    val tpl = directChildren(decl).firstOrNull { it.node?.elementType == HCElementTypes.TYPE_PARAM_LIST } ?: return emptySet()
    return directChildren(tpl).filter { it.node?.elementType == HCTokenTypes.IDENT }.map { it.text }.toSet()
}

// `paramList`'s own params, `self` excluded (call sites never pass it explicitly) -- the
// RESULT LIST LENGTH is the real, unconditionally-trustworthy part (argument-count checks use
// it directly); each element's TYPE is `null` whenever that param's own declared type isn't a
// `simpleTypeName` (array/generic) OR is itself one of `genericParams` (a bare type-parameter
// placeholder, e.g. `value: T` inside `struct Box<T>` -- real, but not a literal type name a
// value's own type could ever be compared against), so a type-mismatch check naturally skips
// exactly those.
private fun paramTypesOf(paramList: PsiElement, genericParams: Set<String>): List<String?> {
    val out = mutableListOf<String?>()
    for (param in directChildren(paramList).filter { it.node?.elementType == HCElementTypes.PARAM }) {
        if (declaredName(param)?.text == "self") continue
        val typeRef = directChildren(param).firstOrNull { it.node?.elementType == HCElementTypes.TYPE_REF }
        val name = typeRef?.let { simpleTypeName(it) }
        out.add(if (name != null && name in genericParams) null else name)
    }
    return out
}

// `extraGenericParams` -- the ENCLOSING `impl`'s own type params (`impl<T> Box<T> { fn get(&self)
// -> T { ... } }`'s `T`), passed in by `collectStructMethodSigs` since a method itself doesn't
// carry that context. Unioned with the fn/method's OWN type params (`ownTypeParamNames(fnDecl)`,
// handling a directly-generic fn like `fn identity<T>(x: T) -> T` with no extra plumbing needed
// at the call site at all) -- see `paramTypesOf`'s own header for why a name in this set becomes
// `null` rather than a literal type name.
private fun fnSigOf(fnDecl: PsiElement, extraGenericParams: Set<String> = emptySet()): HCFnSig? {
    val nameAnchor = declaredName(fnDecl) ?: return null
    val paramList = directChildren(fnDecl).firstOrNull { it.node?.elementType == HCElementTypes.PARAM_LIST } ?: return null
    val genericParams = ownTypeParamNames(fnDecl) + extraGenericParams
    val retTypeRef = directChildren(fnDecl).firstOrNull { it.node?.elementType == HCElementTypes.TYPE_REF }
    val retTypeRaw = retTypeRef?.let { simpleTypeName(it) } ?: "Unit"
    val retType = if (retTypeRaw in genericParams) null else retTypeRaw
    return HCFnSig(paramTypesOf(paramList, genericParams), retType, nameAnchor)
}

// `implTargetStructName` reused from `HCReferences.kt` (widened to `internal`, same reasoning as
// `directChildren`/`declaredName`/`elementsOfType` above).

// `filesInScope` reused from `HCReferences.kt` (see `HCAnnotator.collectTopLevelValueNames`'s own
// header for why this scope is real, not hypothetical: one shared flat namespace per directory).

// `HCFnSig.nameAnchor` is a real `PsiElement` (reference-equality only, never `equals` across two
// separately-parsed occurrences even for byte-identical source) -- signature AGREEMENT across
// files is judged on `(paramTypes, retType)` alone, same "differing shape under the same name is
// ambiguous, don't guess" reasoning `collectAgreeing`'s own header lays out.
private fun sigsAgree(a: HCFnSig, b: HCFnSig) = a.paramTypes == b.paramTypes && a.retType == b.retType

// `@item("name", "WrapperType", "CastType")` rewrites the fn into a registry wrapper -- its callers
// see `WrapperType`, not the declared `-> T` (see `Parser.hotc`'s `item_registration_fns`), so its
// source signature is not a usable call signature. Same backward sibling walk as `precedingDeriveTraits`.
private fun hasPrecedingDirective(decl: PsiElement, name: String): Boolean {
    var prev = decl.prevSibling
    while (prev != null) {
        val et = prev.node?.elementType
        when {
            prev is PsiWhiteSpace -> {}
            et == HCTokenTypes.KEYWORD && (prev.text == "pub" || prev.text == "open" || prev.text == "priv") -> {}
            et == HCElementTypes.ANNOTATION -> if (directChildren(prev).getOrNull(1)?.text == name) return true
            else -> return false
        }
        prev = prev.prevSibling
    }
    return false
}

internal fun collectTopLevelFnSigs(file: PsiFile): Map<String, HCFnSig> {
    val seen = mutableMapOf<String, MutableList<HCFnSig>>()
    for (f in filesInScope(file)) {
        for (fnDecl in directChildren(f).filter { it.node?.elementType == HCElementTypes.FN_DECL }) {
            if (hasPrecedingDirective(fnDecl, "item")) continue
            val sig = fnSigOf(fnDecl) ?: continue
            seen.getOrPut(sig.nameAnchor.text) { mutableListOf() }.add(sig)
        }
    }
    return seen.filterValues { sigs -> sigs.all { sigsAgree(it, sigs[0]) } }.mapValues { it.value[0] }
}

// `Pair<structName, HCFnSig>` per method name -- lets `STATIC_CALL_EXPR` (which names its struct
// explicitly) resolve precisely, while `METHOD_CALL_EXPR` (no receiver-type inference at all --
// same disclosed limitation `HCInlayHintsProvider` already has) only resolves when a name is
// UNAMBIGUOUS across every struct in scope. Entries are further deduped per `(structName,
// methodName)` -- same cross-file ambiguity concern `collectAgreeing`'s own header covers, scoped
// down here since the struct name itself already narrows most accidental collisions.
// `@derive(Eq, Hash, Snapshot)` on a `struct` -- the trait names it lists (see `Parser.hotc`'s own
// `derive_impls` header for the real synthesized signatures this mirrors). Walks BACKWARD through
// preceding siblings the same way `HCAnnotator.nextSignificantSibling` walks FORWARD (an
// `ANNOTATION`/`pub`/`open`/`priv`/whitespace sibling never breaks the scan; anything else does),
// since `leadingAnnotations` (see that fn's own header) makes every `@...` its own separate
// sibling node, never a child of the declaration it precedes.
private fun precedingDeriveTraits(structDecl: PsiElement): List<String> {
    var prev = structDecl.prevSibling
    while (prev != null) {
        val et = prev.node?.elementType
        when {
            prev is PsiWhiteSpace -> {}
            et == HCTokenTypes.KEYWORD && (prev.text == "pub" || prev.text == "open" || prev.text == "priv") -> {}
            et == HCElementTypes.ANNOTATION -> {
                if (directChildren(prev).getOrNull(1)?.text == "derive") {
                    return directChildren(prev).filter { it.node?.elementType == HCElementTypes.REF_EXPR }.mapNotNull { declaredName(it)?.text }
                }
            }
            else -> return emptyList()
        }
        prev = prev.prevSibling
    }
    return emptyList()
}

internal fun collectStructMethodSigs(file: PsiFile): Map<String, List<Pair<String, HCFnSig>>> {
    val seen = mutableMapOf<Pair<String, String>, MutableList<HCFnSig>>()
    for (f in filesInScope(file)) {
        for (implDecl in directChildren(f).filter { it.node?.elementType == HCElementTypes.IMPL_DECL }) {
            val structName = implTargetStructName(implDecl) ?: continue
            val implGenericParams = ownTypeParamNames(implDecl)
            for (fnDecl in directChildren(implDecl).filter { it.node?.elementType == HCElementTypes.FN_DECL }) {
                val sig = fnSigOf(fnDecl, implGenericParams) ?: continue
                seen.getOrPut(structName to sig.nameAnchor.text) { mutableListOf() }.add(sig)
            }
        }
        // Real signatures `Parser.hotc`'s own `derive_impls` synthesizes, field by field, into a
        // real `impl Eq for Name`/`impl Hashable for Name`/plain `impl Name` block -- never
        // present as source `FN_DECL`s anywhere, so the loop above can't find them. `nameAnchor`
        // reuses the struct's own declared-name token (there's no real per-method token to point
        // at) -- fine for this checker's own purposes (arg-count/type matching), which only ever
        // reads `nameAnchor.text` for the "every occurrence agrees" cross-file key, never its
        // position for anything derive-specific.
        for (structDecl in directChildren(f).filter { it.node?.elementType == HCElementTypes.STRUCT_DECL }) {
            val structName = declaredName(structDecl)?.text ?: continue
            val traits = precedingDeriveTraits(structDecl)
            if (traits.isEmpty()) continue
            val anchor = declaredName(structDecl) ?: continue
            if ("Eq" in traits) {
                seen.getOrPut(structName to "equals") { mutableListOf() }.add(HCFnSig(listOf(structName), "Bool", anchor))
            }
            if ("Hash" in traits) {
                seen.getOrPut(structName to "hash_key") { mutableListOf() }.add(HCFnSig(emptyList(), "Int", anchor))
            }
            if ("Snapshot" in traits) {
                seen.getOrPut(structName to "snapshot") { mutableListOf() }.add(HCFnSig(emptyList(), structName, anchor))
                seen.getOrPut(structName to "restore") { mutableListOf() }.add(HCFnSig(listOf(structName), "Unit", anchor))
            }
        }
    }
    val out = mutableMapOf<String, MutableList<Pair<String, HCFnSig>>>()
    for ((key, sigs) in seen) {
        if (sigs.all { sigsAgree(it, sigs[0]) }) {
            out.getOrPut(key.second) { mutableListOf() }.add(key.first to sigs[0])
        }
    }
    return out
}

internal fun enumDeclByName(name: String, file: PsiFile): PsiElement? {
    for (f in filesInScope(file)) {
        for (decl in directChildren(f)) {
            if (decl.node?.elementType == HCElementTypes.ENUM_DECL && declaredName(decl)?.text == name) return decl
        }
    }
    return null
}

// The last non-whitespace, non-`;` child of a `LET_STMT` -- see `HCPsiParser.letStmt`'s own shape
// (`[KEYWORD, IDENT(name), (COLON, TYPE_REF)?, OPERATOR("="), <init expr>, SEMI]`): the init
// expression is unconditionally the last real child regardless of whether an explicit type
// annotation is present, so no positional guessing based on which shape it is is needed.
internal fun letInitExprOf(letStmt: PsiElement): PsiElement? =
    directChildren(letStmt).lastOrNull { it !is PsiWhiteSpace && it.node?.elementType != HCTokenTypes.SEMI }

// The type of every local in `fnDecl` this pass can determine -- `self` -> the enclosing `impl`
// block's own target struct; a `PARAM`'s own EXPLICIT `TYPE_REF`; and, now, a `LET_STMT` WITHOUT
// an explicit type gets its type INFERRED from its own init expression (`HCTypeInference.kt`'s
// own `inferExprType`) instead of being silently skipped the way earlier versions of this
// function did. Processed in DOCUMENT ORDER so a later `let`'s inferred type can depend on an
// earlier one already being in `out` (`let a = 1; let b = a + 1;`) -- a forward reference (a `let`
// depending on one declared LATER) simply won't resolve, same as it wouldn't at runtime either.
internal fun collectLocalVarTypes(fnDecl: PsiElement, enclosingStruct: String?, ctx: HCTypeContext): Map<String, String> {
    val out = mutableMapOf<String, String>()
    enclosingStruct?.let { out["self"] = it }
    val paramList = directChildren(fnDecl).firstOrNull { it.node?.elementType == HCElementTypes.PARAM_LIST }
    for (param in paramList?.let { directChildren(it) }.orEmpty().filter { it.node?.elementType == HCElementTypes.PARAM }) {
        val name = declaredName(param)?.text ?: continue
        if (name == "self") continue
        val typeRef = directChildren(param).firstOrNull { it.node?.elementType == HCElementTypes.TYPE_REF } ?: continue
        baseTypeName(typeRef)?.let { out[name] = it }
    }
    for (letStmt in elementsOfType(fnDecl, HCElementTypes.LET_STMT)) {
        val name = declaredName(letStmt)?.text ?: continue
        val typeRef = directChildren(letStmt).firstOrNull { it.node?.elementType == HCElementTypes.TYPE_REF }
        val explicit = typeRef?.let { baseTypeName(it) }
        if (explicit != null) {
            out[name] = explicit
            continue
        }
        val inferred = letInitExprOf(letStmt)?.let { inferExprType(it, out, ctx) }
        if (inferred != null) out[name] = inferred
    }
    return out
}

// Collects every (name, value) occurrence seen, then keeps a name only when EVERY occurrence
// agrees -- the "immediate containing directory" sibling scope (`filesInScope`) is a real, useful
// heuristic for a genuine multi-file sub-project (`examples/multifile/`, `examples/registries/`,
// `examples/battle/`), but `examples/` itself is also full of many UNRELATED single-file programs
// that happen to share one flat folder purely for repo organization -- two of them declaring an
// unrelated `Item` with different fields is real, not hypothetical (found via this file's own
// real-example sweep: `inventory_system.hotc`'s `Item` and `stress_test.hotc`'s `Item` share a
// name and nothing else). Silently letting the LAST file checked win would make one or the
// other's real, correct code start failing depending on iteration order -- ambiguous same-name-
// different-shape is exactly the "don't guess" case every other check in this file already
// treats the same way (`METHOD_CALL_EXPR` resolution, `HCInlayHintsProvider`'s own disclosed
// no-overload-resolution limitation).
private fun <T> collectAgreeing(entries: Sequence<Pair<String, T>>): Map<String, T> {
    val seen = mutableMapOf<String, MutableList<T>>()
    for ((name, value) in entries) seen.getOrPut(name) { mutableListOf() }.add(value)
    return seen.filterValues { it.distinct().size == 1 }.mapValues { it.value.first() }
}

// Field name -> declared field set, for every plain struct AND every enum variant (both use
// `FIELD_DECL` children -- `ENUM_VARIANT`'s own field list is parsed by the exact same
// `fieldList` helper `STRUCT_DECL` uses, see `HCPsiParser`'s own header) across the file+sibling
// scope. One flat map keyed by bare name -- a `STRUCT_LIT_EXPR` (`identLed`'s own header) can
// name either kind and the two namespaces are already required to be disjoint (`HCAnnotator`'s
// own "Duplicate variant/struct name" check), so no kind tag is needed to look one up safely.
private fun collectFieldSets(file: PsiFile): Map<String, Set<String>> {
    fun fieldsOf(owner: PsiElement) = directChildren(owner)
        .filter { it.node?.elementType == HCElementTypes.FIELD_DECL }
        .mapNotNull { declaredName(it)?.text }
        .toSet()
    val entries = sequence {
        for (f in filesInScope(file)) {
            for (structDecl in directChildren(f).filter { it.node?.elementType == HCElementTypes.STRUCT_DECL }) {
                declaredName(structDecl)?.text?.let { yield(it to fieldsOf(structDecl)) }
            }
            for (enumDecl in directChildren(f).filter { it.node?.elementType == HCElementTypes.ENUM_DECL }) {
                for (variant in directChildren(enumDecl).filter { it.node?.elementType == HCElementTypes.ENUM_VARIANT }) {
                    declaredName(variant)?.text?.let { yield(it to fieldsOf(variant)) }
                }
            }
        }
    }
    return collectAgreeing(entries)
}

