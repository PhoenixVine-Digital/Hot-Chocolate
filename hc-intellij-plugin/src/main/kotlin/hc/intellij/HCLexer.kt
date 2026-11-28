package hc.intellij

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import java.lang.reflect.Method

/**
 * The editor lexer -- a thin adapter over the compiler's OWN lexer.
 *
 * The tokens come from `hc.intellij.front.HcFrontEnd.ide_tokenize` (src/main/hotc/IdeLexer.hotc), which runs the
 * real compiler `Lexer` (keywords, soft keywords, literal forms and operators are exactly the compiler's) and adds
 * what an editor needs on top: whitespace/comment trivia, error tolerance and interpolated strings with true
 * offsets. This class only maps the category names that function returns to this plugin's token types, so there
 * is no keyword list or lexing rule left here to fall behind the language.
 *
 * Stateless: the whole requested range is lexed on [start] (the editor only restarts at token boundaries, and
 * [getState] is always 0, as it was before).
 */
class HCLexer : LexerBase() {
    private class Tok(val type: IElementType, val start: Int, val end: Int)

    private lateinit var buffer: CharSequence
    private var bufferEnd: Int = 0
    private var tokens: List<Tok> = emptyList()
    private var index: Int = 0

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        this.buffer = buffer
        this.bufferEnd = endOffset
        this.tokens = tokenize(buffer.subSequence(startOffset, endOffset).toString(), startOffset, endOffset)
        this.index = 0
    }

    override fun getState(): Int = 0
    override fun getTokenType(): IElementType? = tokens.getOrNull(index)?.type
    override fun getTokenStart(): Int = tokens.getOrNull(index)?.start ?: bufferEnd
    override fun getTokenEnd(): Int = tokens.getOrNull(index)?.end ?: bufferEnd
    override fun getBufferSequence(): CharSequence = buffer
    override fun getBufferEnd(): Int = bufferEnd
    override fun advance() {
        if (index < tokens.size) index++
    }

    private fun tokenize(text: String, base: Int, endOffset: Int): List<Tok> {
        if (text.isEmpty()) return emptyList()
        val raw: Array<String> = try {
            @Suppress("UNCHECKED_CAST")
            TOKENIZE.invoke(null, text) as Array<String>
        } catch (e: Throwable) {
            System.err.println("HCLexer: front end failed: $e"); e.cause?.printStackTrace()
            // The front end is unavailable or crashed: degrade to one unhighlighted token rather than break the editor.
            return listOf(Tok(TokenType.BAD_CHARACTER, base, endOffset))
        }
        val out = ArrayList<Tok>(raw.size)
        var covered = base
        for (entry in raw) {
            val parts = entry.split(' ')
            if (parts.size != 3) continue
            val start = base + parts[1].toInt()
            val end = base + parts[2].toInt()
            if (end <= start || start < covered) continue
            // never leave a hole: the editor requires the tokens to cover the whole range
            if (start > covered) out.add(Tok(TokenType.WHITE_SPACE, covered, start))
            out.add(Tok(typeOf(parts[0]), start, end))
            covered = end
        }
        if (covered < endOffset) out.add(Tok(TokenType.WHITE_SPACE, covered, endOffset))
        return out
    }

    private fun typeOf(category: String): IElementType = when (category) {
        "WHITE_SPACE" -> TokenType.WHITE_SPACE
        "BAD_CHARACTER" -> HCTokenTypes.BAD_CHARACTER
        "NULL" -> HCTokenTypes.NULL_KW
        else -> BY_NAME[category] ?: HCTokenTypes.OPERATOR
    }

    private companion object {
        /** `HcFrontEnd.ide_tokenize(String): String[]`, looked up once. Reflection keeps this module free of a compile-time dependency on the HC-compiled classes. */
        val TOKENIZE: Method by lazy {
            Class.forName("hc.intellij.front.HcFrontEnd").getMethod("ide_tokenize", String::class.java)
        }

        val BY_NAME: Map<String, IElementType> = with(HCTokenTypes) {
            mapOf(
                "IDENT" to IDENT, "INT" to INT, "LONG" to LONG, "CHAR" to CHAR, "FLOAT" to FLOAT, "DOUBLE" to DOUBLE,
                "STRING" to STRING, "ISTRING_BEGIN" to ISTRING_BEGIN, "ISTRING_PART" to ISTRING_PART,
                "ISTRING_END" to ISTRING_END, "DOC_COMMENT" to DOC_COMMENT, "LINE_COMMENT" to LINE_COMMENT,
                "KEYWORD" to KEYWORD, "TRUE" to TRUE, "FALSE" to FALSE,
                "LPAREN" to LPAREN, "RPAREN" to RPAREN, "LBRACE" to LBRACE, "RBRACE" to RBRACE,
                "LBRACKET" to LBRACKET, "RBRACKET" to RBRACKET, "COMMA" to COMMA, "COLON" to COLON,
                "COLONCOLON" to COLONCOLON, "ARROW" to ARROW, "FATARROW" to FATARROW, "SEMI" to SEMI, "DOT" to DOT,
                "DOTDOT" to DOTDOT, "DOTDOTEQ" to DOTDOTEQ, "AT" to AT, "OPERATOR" to OPERATOR,
            )
        }
    }
}
