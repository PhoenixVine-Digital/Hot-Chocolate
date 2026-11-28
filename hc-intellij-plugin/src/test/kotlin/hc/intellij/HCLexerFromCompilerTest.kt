package hc.intellij

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The editor lexer is an adapter over the COMPILER's lexer (HCLexer -> hc.intellij.front.HcFrontEnd.ide_tokenize),
// so these pin the behaviours that only exist because of that: soft keywords, the compiler's real keyword set,
// full coverage with trivia, true offsets inside interpolation, and error tolerance.
class HCLexerFromCompilerTest {
    private fun tokens(text: String): List<Triple<IElementType, Int, Int>> {
        val lexer = HCLexer()
        lexer.start(text, 0, text.length, 0)
        val out = mutableListOf<Triple<IElementType, Int, Int>>()
        while (true) {
            val t = lexer.tokenType ?: break
            out.add(Triple(t, lexer.tokenStart, lexer.tokenEnd))
            lexer.advance()
        }
        return out
    }

    private fun typeOf(text: String, word: String): IElementType {
        val at = text.indexOf(word)
        return tokens(text).first { it.second == at }.first
    }

    @Test
    fun `soft keywords are identifiers unless they introduce a declaration`() {
        val src = "fn f(state: Int, event: Int, handle: Int, open: Int) {}"
        assertEquals(HCTokenTypes.IDENT, typeOf(src, "state"))
        assertEquals(HCTokenTypes.IDENT, typeOf(src, "event"))
        assertEquals(HCTokenTypes.IDENT, typeOf(src, "handle"))
        assertEquals(HCTokenTypes.IDENT, typeOf(src, "open"))
        // ... and keywords where they start a declaration
        assertEquals(HCTokenTypes.KEYWORD, typeOf("state Door { }", "state"))
        assertEquals(HCTokenTypes.KEYWORD, typeOf("pub open module m;", "open"))
    }

    @Test
    fun `every keyword the compiler has is a keyword here`() {
        // `defer`, `using`, `macro`, `typestate` ... were added to the compiler long after the hand-kept list was written
        for (kw in listOf("defer x;", "using f = g;", "macro m(a) { a }", "const NAME: Int = 1;", "parallel for x in xs {}")) {
            assertEquals(HCTokenTypes.KEYWORD, typeOf(kw, kw.substringBefore(' ')), kw)
        }
    }

    @Test
    fun `tokens cover the whole text without gaps, trivia included`() {
        val src = "fn  main() { // hi\n    let x = 1;  /// doc\n}\n"
        val toks = tokens(src)
        var at = 0
        for ((_, s, e) in toks) {
            assertEquals(at, s, "gap or overlap at $s in: $src")
            at = e
        }
        assertEquals(src.length, at)
        assertTrue(toks.any { it.first == HCTokenTypes.LINE_COMMENT })
        assertTrue(toks.any { it.first == HCTokenTypes.DOC_COMMENT })
        assertTrue(toks.any { it.first == TokenType.WHITE_SPACE })
    }

    @Test
    fun `embedded interpolation tokens carry their true offsets`() {
        val src = "let s = \"a {count + 1} b\";"
        val toks = tokens(src)
        val ident = toks.first { it.first == HCTokenTypes.IDENT && src.substring(it.second, it.third) == "count" }
        assertEquals(src.indexOf("count"), ident.second)
        val one = toks.first { it.first == HCTokenTypes.INT }
        assertEquals(src.indexOf("1}"), one.second)
        assertTrue(toks.any { it.first == HCTokenTypes.ISTRING_BEGIN })
        assertTrue(toks.any { it.first == HCTokenTypes.ISTRING_END })
    }

    @Test
    fun `an unterminated string stays a string and lexing continues on the next line`() {
        val src = "let a = \"oops\nlet b = 2;\n"
        val toks = tokens(src)
        assertEquals(HCTokenTypes.STRING, toks.first { it.second == src.indexOf('"') }.first)
        assertTrue(toks.any { it.first == HCTokenTypes.INT && it.second == src.indexOf('2') })
        assertTrue(toks.none { it.first == HCTokenTypes.BAD_CHARACTER })
    }

    @Test
    fun `an unknown character becomes a BAD token and lexing resumes after the line`() {
        val src = "let a = 1;\n\u0001\u0001\nlet b = 2;\n"
        val toks = tokens(src)
        assertTrue(toks.any { it.first == HCTokenTypes.BAD_CHARACTER })
        assertTrue(toks.any { it.first == HCTokenTypes.INT && it.second == src.indexOf('2') })
    }
}
