package hc.intellij

import com.intellij.psi.tree.IElementType

class HCElementType(debugName: String) : IElementType(debugName, HCLanguage)

// NOTE (2026-10-07): the tree builder is no longer Kotlin. Comments throughout this plugin that say
// `HCPsiParser.foo` mean the Hot Chocolate function `pp_foo` in src/main/hotc/PsiParser*.hotc (same grammar, same
// tree shapes; it replaced the Kotlin object `HCPsiParser`).
// Composite (non-leaf) node kinds the real parser (`HCPsiParser`) builds -- mirrors the real
// compiler's own `Ast.kt` node shapes closely enough to navigate by, without being a 1:1 port
// (see `HCPsiParser`'s own header for exactly what's simplified/deferred).
object HCElementTypes {
    @JvmField val MODULE_DECL: IElementType = HCElementType("MODULE_DECL")
    @JvmField val STRUCT_DECL: IElementType = HCElementType("STRUCT_DECL")
    @JvmField val FN_DECL: IElementType = HCElementType("FN_DECL")
    @JvmField val IMPL_DECL: IElementType = HCElementType("IMPL_DECL")
    @JvmField val ENUM_DECL: IElementType = HCElementType("ENUM_DECL")
    @JvmField val ENUM_VARIANT: IElementType = HCElementType("ENUM_VARIANT")
    @JvmField val EXTERN_CLASS_DECL: IElementType = HCElementType("EXTERN_CLASS_DECL")
    @JvmField val EXTERN_METHOD_DECL: IElementType = HCElementType("EXTERN_METHOD_DECL")
    @JvmField val EXTERN_FIELD_DECL: IElementType = HCElementType("EXTERN_FIELD_DECL")
    @JvmField val INTERFACE_DECL: IElementType = HCElementType("INTERFACE_DECL")
    @JvmField val INTERFACE_METHOD_SIG: IElementType = HCElementType("INTERFACE_METHOD_SIG")
    @JvmField val EXTEND_DECL: IElementType = HCElementType("EXTEND_DECL")
    @JvmField val STATIC_DECL: IElementType = HCElementType("STATIC_DECL")
    @JvmField val ANNOTATION: IElementType = HCElementType("ANNOTATION")
    @JvmField val USE_DECL: IElementType = HCElementType("USE_DECL")
    @JvmField val COMPONENT_DECL: IElementType = HCElementType("COMPONENT_DECL")
    @JvmField val RESOURCE_DECL: IElementType = HCElementType("RESOURCE_DECL")
    @JvmField val SYSTEM_DECL: IElementType = HCElementType("SYSTEM_DECL")
    @JvmField val UNIT_DECL: IElementType = HCElementType("UNIT_DECL")
    @JvmField val TYPESTATE_DECL: IElementType = HCElementType("TYPESTATE_DECL")
    @JvmField val STATE_DECL: IElementType = HCElementType("STATE_DECL")
    @JvmField val EVENT_DECL: IElementType = HCElementType("EVENT_DECL")
    @JvmField val HANDLE_DECL: IElementType = HCElementType("HANDLE_DECL")
    // **Added 2026-09-25** -- top-level `state Name { State1 { Event1 -> Target1; ... } ... }`
    // (a state MACHINE -- see `HCPsiParser.stateMachineDecl`'s own header for why this is a
    // different grammar from `STATE_DECL` above, despite sharing the `state` keyword).
    @JvmField val STATE_MACHINE_DECL: IElementType = HCElementType("STATE_MACHINE_DECL")
    @JvmField val STATE_MACHINE_STATE: IElementType = HCElementType("STATE_MACHINE_STATE")
    @JvmField val STATE_TRANSITION: IElementType = HCElementType("STATE_TRANSITION")
    // **Added 2026-09-25** -- `const fn name(...) { ... }` / top-level `const NAME: Type = expr;`
    // (bounded compile-time evaluation -- see `HCPsiParser.constDecl`'s own header).
    @JvmField val CONST_FN_DECL: IElementType = HCElementType("CONST_FN_DECL")
    @JvmField val CONST_DECL: IElementType = HCElementType("CONST_DECL")
    // **Added 2026-09-25** -- `macro name(p1, ...) { ... }` (see `HCPsiParser.macroDecl`'s own
    // header). One node for the declaration; `MACRO_INVOCATION` covers `name!(args)` uniformly at
    // all three real positions (expression/statement/top-level) this plugin doesn't try to tell
    // apart (no macro-kind table -- see that fn's own header for why).
    @JvmField val MACRO_DECL: IElementType = HCElementType("MACRO_DECL")
    @JvmField val MACRO_INVOCATION: IElementType = HCElementType("MACRO_INVOCATION")

    @JvmField val TYPE_PARAM_LIST: IElementType = HCElementType("TYPE_PARAM_LIST")
    @JvmField val PARAM_LIST: IElementType = HCElementType("PARAM_LIST")
    @JvmField val PARAM: IElementType = HCElementType("PARAM")
    @JvmField val FIELD_DECL: IElementType = HCElementType("FIELD_DECL")
    @JvmField val TYPE_REF: IElementType = HCElementType("TYPE_REF")

    @JvmField val BLOCK: IElementType = HCElementType("BLOCK")
    @JvmField val LET_STMT: IElementType = HCElementType("LET_STMT")
    @JvmField val IF_STMT: IElementType = HCElementType("IF_STMT")
    @JvmField val IF_LET_STMT: IElementType = HCElementType("IF_LET_STMT")
    @JvmField val DEV_IF_STMT: IElementType = HCElementType("DEV_IF_STMT")
    @JvmField val WHILE_STMT: IElementType = HCElementType("WHILE_STMT")
    @JvmField val FOR_STMT: IElementType = HCElementType("FOR_STMT")
    @JvmField val MATCH_STMT: IElementType = HCElementType("MATCH_STMT")
    @JvmField val MATCH_ARM: IElementType = HCElementType("MATCH_ARM")
    @JvmField val VARIANT_PATTERN: IElementType = HCElementType("VARIANT_PATTERN")
    @JvmField val RETURN_STMT: IElementType = HCElementType("RETURN_STMT")
    @JvmField val BREAK_STMT: IElementType = HCElementType("BREAK_STMT")
    @JvmField val CONTINUE_STMT: IElementType = HCElementType("CONTINUE_STMT")
    @JvmField val TRY_STMT: IElementType = HCElementType("TRY_STMT")
    @JvmField val CATCH_CLAUSE: IElementType = HCElementType("CATCH_CLAUSE")
    @JvmField val FINALLY_CLAUSE: IElementType = HCElementType("FINALLY_CLAUSE")
    @JvmField val DEFER_STMT: IElementType = HCElementType("DEFER_STMT")
    @JvmField val USING_STMT: IElementType = HCElementType("USING_STMT")
    @JvmField val THROW_STMT: IElementType = HCElementType("THROW_STMT")
    @JvmField val EXPR_STMT: IElementType = HCElementType("EXPR_STMT")
    @JvmField val PARALLEL_STMT: IElementType = HCElementType("PARALLEL_STMT")
    @JvmField val SEQUENCE_STMT: IElementType = HCElementType("SEQUENCE_STMT")

    @JvmField val BINARY_EXPR: IElementType = HCElementType("BINARY_EXPR")
    @JvmField val UNARY_EXPR: IElementType = HCElementType("UNARY_EXPR")
    @JvmField val BORROW_EXPR: IElementType = HCElementType("BORROW_EXPR")
    @JvmField val CAST_EXPR: IElementType = HCElementType("CAST_EXPR")
    @JvmField val INSTANCE_OF_EXPR: IElementType = HCElementType("INSTANCE_OF_EXPR")
    @JvmField val CALL_EXPR: IElementType = HCElementType("CALL_EXPR")
    @JvmField val STATIC_CALL_EXPR: IElementType = HCElementType("STATIC_CALL_EXPR")
    @JvmField val FIELD_ACCESS_EXPR: IElementType = HCElementType("FIELD_ACCESS_EXPR")
    @JvmField val METHOD_CALL_EXPR: IElementType = HCElementType("METHOD_CALL_EXPR")
    @JvmField val INDEX_EXPR: IElementType = HCElementType("INDEX_EXPR")
    @JvmField val SLICE_EXPR: IElementType = HCElementType("SLICE_EXPR")
    @JvmField val ASSIGN_EXPR: IElementType = HCElementType("ASSIGN_EXPR")
    @JvmField val STRUCT_LIT_EXPR: IElementType = HCElementType("STRUCT_LIT_EXPR")
    @JvmField val TRY_OP_EXPR: IElementType = HCElementType("TRY_OP_EXPR")
    @JvmField val SAFE_CALL_EXPR: IElementType = HCElementType("SAFE_CALL_EXPR")
    @JvmField val SAFE_FIELD_ACCESS_EXPR: IElementType = HCElementType("SAFE_FIELD_ACCESS_EXPR")
    @JvmField val ELVIS_EXPR: IElementType = HCElementType("ELVIS_EXPR")
    @JvmField val FIELD_INIT: IElementType = HCElementType("FIELD_INIT")
    @JvmField val ARRAY_LIT_EXPR: IElementType = HCElementType("ARRAY_LIT_EXPR")
    @JvmField val COMPREHENSION_EXPR: IElementType = HCElementType("COMPREHENSION_EXPR")
    @JvmField val IF_EXPR: IElementType = HCElementType("IF_EXPR")
    @JvmField val MATCH_EXPR: IElementType = HCElementType("MATCH_EXPR")
    @JvmField val PAREN_EXPR: IElementType = HCElementType("PAREN_EXPR")
    @JvmField val REF_EXPR: IElementType = HCElementType("REF_EXPR")
    @JvmField val LITERAL_EXPR: IElementType = HCElementType("LITERAL_EXPR")
    @JvmField val STRING_INTERP_EXPR: IElementType = HCElementType("STRING_INTERP_EXPR")
    @JvmField val CLASS_LIT_EXPR: IElementType = HCElementType("CLASS_LIT_EXPR")
    // **Added 2026-09-25** -- an annotation-value-only `class("binary.Name")`/`enum("Binary",
    // "CONST")` (see `HCPsiParser.primary`'s own header) -- a genuinely different concrete syntax
    // from `TypeName.class` above (a call-shaped form taking a `STRING`, not a dot-suffix on a
    // bare type name), kept as its own node type rather than reusing `CLASS_LIT_EXPR` so nothing
    // that inspects that node's own children shape gets confused by the other one's.
    @JvmField val ANN_CLASS_VALUE: IElementType = HCElementType("ANN_CLASS_VALUE")
    @JvmField val ANN_ENUM_VALUE: IElementType = HCElementType("ANN_ENUM_VALUE")

    @JvmField val ARG_LIST: IElementType = HCElementType("ARG_LIST")
    @JvmField val LAMBDA_EXPR: IElementType = HCElementType("LAMBDA_EXPR")
}
