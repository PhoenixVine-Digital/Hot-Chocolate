package hc.intellij

import com.intellij.psi.tree.IElementType

// Mirrors the real compiler's own `Token.kt` `TokType` enum closely (same names, same keyword
// set) so anyone cross-referencing the two isn't surprised -- deliberately NOT identical, though:
// string interpolation (`ISTRING_BEGIN`/`ISTRING_PART`/`ISTRING_END`) is collapsed into a single
// STRING token here rather than lexed as an embedded-expression stream. That's a real, disclosed
// scope cut for this first pass -- syntax highlighting/formatting/tooltips don't need to actually
// parse the interpolated expression, just recognize the literal as one colored region; splitting
// it out only matters once real PSI-based navigation/refactoring is on the table.
class HCTokenType(debugName: String) : IElementType(debugName, HCLanguage)

object HCTokenTypes {
    @JvmField val IDENT: IElementType = HCTokenType("IDENT")
    @JvmField val INT: IElementType = HCTokenType("INT")
    @JvmField val LONG: IElementType = HCTokenType("LONG")
    @JvmField val CHAR: IElementType = HCTokenType("CHAR")
    @JvmField val FLOAT: IElementType = HCTokenType("FLOAT")
    @JvmField val DOUBLE: IElementType = HCTokenType("DOUBLE")
    @JvmField val STRING: IElementType = HCTokenType("STRING")
    // A non-interpolated string literal (no `{...}`) is still a single `STRING` token, unchanged.
    // An interpolated one (`"a {x} b"`) instead lexes as `ISTRING_BEGIN` (the opening quote),
    // `ISTRING_PART` (each literal segment, possibly zero-length between two adjacent `{...}`s --
    // see `HCLexer`'s own header for why a zero-length segment is simply never emitted rather than
    // becoming an empty token), the embedded expression's own real tokens (recursively lexed,
    // reusing `LBRACE`/`RBRACE` for the delimiting braces themselves), and `ISTRING_END` (the
    // closing quote) -- mirrors the real compiler's own `Lexer.kt` token shape (same three marker
    // names), which returns a `List<Token>` per string scan rather than emitting them one at a
    // time the way this `LexerBase`-constrained lexer has to.
    @JvmField val ISTRING_BEGIN: IElementType = HCTokenType("ISTRING_BEGIN")
    @JvmField val ISTRING_PART: IElementType = HCTokenType("ISTRING_PART")
    @JvmField val ISTRING_END: IElementType = HCTokenType("ISTRING_END")
    @JvmField val DOC_COMMENT: IElementType = HCTokenType("DOC_COMMENT")
    @JvmField val LINE_COMMENT: IElementType = HCTokenType("LINE_COMMENT")
    @JvmField val KEYWORD: IElementType = HCTokenType("KEYWORD")
    @JvmField val LPAREN: IElementType = HCTokenType("LPAREN")
    @JvmField val RPAREN: IElementType = HCTokenType("RPAREN")
    @JvmField val LBRACE: IElementType = HCTokenType("LBRACE")
    @JvmField val RBRACE: IElementType = HCTokenType("RBRACE")
    @JvmField val LBRACKET: IElementType = HCTokenType("LBRACKET")
    @JvmField val RBRACKET: IElementType = HCTokenType("RBRACKET")
    @JvmField val COMMA: IElementType = HCTokenType("COMMA")
    @JvmField val COLON: IElementType = HCTokenType("COLON")
    @JvmField val COLONCOLON: IElementType = HCTokenType("COLONCOLON")
    @JvmField val ARROW: IElementType = HCTokenType("ARROW")
    @JvmField val FATARROW: IElementType = HCTokenType("FATARROW")
    @JvmField val SEMI: IElementType = HCTokenType("SEMI")
    @JvmField val DOT: IElementType = HCTokenType("DOT")
    @JvmField val DOTDOT: IElementType = HCTokenType("DOTDOT")
    @JvmField val DOTDOTEQ: IElementType = HCTokenType("DOTDOTEQ")
    @JvmField val OPERATOR: IElementType = HCTokenType("OPERATOR")
    @JvmField val AT: IElementType = HCTokenType("AT")
    @JvmField val BAD_CHARACTER: IElementType = HCTokenType("BAD_CHARACTER")

    // Real reserved keywords -- see `Token.kt`'s own list. `true`/`false`/`null` are kept
    // separate (`BOOLEAN`/`NULL_KW`) purely so the highlighter can color them like literals
    // instead of plain control-flow keywords, matching how most language plugins treat them.
    @JvmField val TRUE: IElementType = HCTokenType("TRUE")
    @JvmField val FALSE: IElementType = HCTokenType("FALSE")
    @JvmField val NULL_KW: IElementType = HCTokenType("NULL")

    val KEYWORDS: Set<String> = setOf(
        "fn", "struct", "let", "var", "if", "else", "while", "for", "in", "return", "impl", "mut",
        "arena", "interface", "dyn", "enum", "match", "by", "sealed", "extern", "class", "module",
        "pub", "open", "extend", "static", "as", "try", "catch", "throw", "extends", "override",
        "is", "break", "continue", "dev",
        // **Fixed 2026-09-11** -- `use`/`component`/`system` are real reserved keywords in the
        // actual compiler (`Lexer.hotc`'s own `kw.register("use", USE)`/`("component",
        // COMPONENT)`/`("system", SYSTEM)`), but this plugin's own lexer never learned them --
        // every `use <topic>;` import and every ECS `component`/`system` declaration (both real,
        // load-bearing language features, not fringe syntax) tokenized as a plain `IDENT`, fell
        // through `HCPsiParser`'s own top-level dispatch with no matching branch, and got
        // flagged as a real parse error in the IDE for code the actual compiler accepts cleanly.
        "use", "component", "system",
        // `resource Name { ... }` -- a real reserved keyword too (`Lexer.hotc`'s own `kw.register
        // ("resource", RESOURCE)`), added alongside the compiler's own resource-injection feature.
        "resource",
        // **Fixed 2026-09-23** -- `unit`/`parallel`/`sequence`/`typestate`/`state`/`event`/
        // `handle` are all real reserved keywords in the actual compiler (`Lexer.hotc`'s own
        // `kw.register` calls for each), added across several recent language features (units-
        // as-types, `parallel for`, `sequence` coroutines, `typestate`, events/signals) that this
        // plugin's lexer never learned -- every real use of any of them tokenized as a plain
        // `IDENT`, producing the same false "unexpected token" flagging `use`/`component`/
        // `system` had before the earlier fix right above.
        "unit", "parallel", "sequence", "typestate", "state", "event", "handle",
        // **Fixed 2026-09-25** -- `priv` (`priv struct`/`priv enum`/`priv interface`, a minimal
        // import/visibility system -- `Parser.hotc`'s own `is_priv`/`private_type_names` header)
        // and `const` (`const fn`/top-level `const NAME: Type = expr;`, bounded compile-time
        // evaluation -- `Parser.hotc`'s own `CONST`/`const_fns` header). `macro` is deliberately
        // NOT added here yet -- see `HCPsiParser.kt`'s own header for why that one's a much
        // bigger, separate follow-up.
        "priv", "const",
        // **Fixed 2026-09-25** -- `macro` (`macro name(p1, ...) { ... }`, invoked `name!(args)` --
        // see `HCPsiParser.macroDecl`'s own header for the real grammar/scope this closes).
        "macro",
        // **Fixed 2026-09-29** -- `finally` is a real reserved keyword (`Lexer.hotc`'s own
        // `kw.register("finally", FINALLY)`), missing from this list entirely -- every real `try {
        // } finally { }` (no `catch` at all) tokenized `finally` as a plain `IDENT`, and
        // `HCPsiParser.tryStmt` never even looked for it, producing real "expected ';'" squiggles
        // for code the real compiler accepts (`examples/finally.hotc`/`defer_using.hotc`, both
        // real, disclosed pre-existing gaps this plugin never caught up on until now).
        "finally",
        // **Fixed 2026-09-29** -- `defer`/`using` (`Lexer.hotc`'s own `kw.register` calls for
        // both), the whole resource-cleanup feature (`IDEAS.md`'s own "`defer`/`using` for
        // resource cleanup" entry) -- entirely unknown to this plugin until now, same as `finally`
        // right above (`examples/defer_using.hotc` uses both).
        "defer", "using",
    )

    val SYMBOLS: Map<String, IElementType> = mapOf(
        "(" to LPAREN, ")" to RPAREN, "{" to LBRACE, "}" to RBRACE, "[" to LBRACKET, "]" to RBRACKET,
        "," to COMMA, "::" to COLONCOLON, ":" to COLON, "->" to ARROW, "=>" to FATARROW, ";" to SEMI,
        "..=" to DOTDOTEQ, ".." to DOTDOT, "." to DOT, "@" to AT,
    )

    // Multi-char operators must be tried before their single-char prefix (`==` before `=`, `&&`
    // before `&`, ...) -- `HCLexer` walks this list in order for exactly that reason.
    //
    // **Fixed 2026-09-23** -- added `^` (bitwise XOR) and `<<` (left shift). `>>`/`>>>` (right
    // shift) deliberately do NOT get their own multi-char entries here, mirroring the real
    // compiler's own `Lexer.hotc` `LTLT` header exactly: a lone `>` still has to close one level
    // of a nested generic type annotation (`Vec<Vec<Int>>`), so merging two/three consecutive
    // `>`s at the LEXER level would break that. `<<` has no such ambiguity (real type syntax never
    // opens two angle brackets back-to-back without an identifier between them), so it's real,
    // its own token here -- same asymmetry the real compiler's own `Lexer.hotc` makes. `HCPsi
    // Parser.shift`'s own header covers how `>>`/`>>>` get assembled instead, at the PARSER level.
    val OPERATORS: List<String> = listOf(
        "==", "!=", "<=", ">=", "&&", "||", "<<", "+=", "-=", "*=", "/=", "%=", "+", "-", "*", "/", "%", "=", "<", ">", "!", "&",
        "|", "^", "?",
    )
}
