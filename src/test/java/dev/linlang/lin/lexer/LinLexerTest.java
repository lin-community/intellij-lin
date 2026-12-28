package dev.linlang.lin.lexer;

import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LinLexerTest {

    private record Tok(IElementType type, String text) {
    }

    private static List<Tok> lex(String src) {
        LinLexer lexer = new LinLexer();
        lexer.start(src, 0, src.length(), 0);
        List<Tok> out = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            out.add(new Tok(lexer.getTokenType(), src.substring(lexer.getTokenStart(), lexer.getTokenEnd())));
            lexer.advance();
        }
        // Invariant: tokens cover entire input contiguously.
        StringBuilder rebuilt = new StringBuilder();
        for (Tok t : out) {
            rebuilt.append(t.text());
        }
        assertEquals("Lexer must cover full input losslessly", src, rebuilt.toString());
        return out;
    }

    private static List<Tok> lexNonWs(String src) {
        return lex(src).stream().filter(t -> t.type() != TokenType.WHITE_SPACE).toList();
    }

    @Test
    public void commentsAllFourFormsAndNesting() {
        List<Tok> toks = lexNonWs("""
                // line comment
                //// also line comment
                /// doc comment
                //! file doc comment
                /* outer /* inner */ still outer */
                let x = 1
                """);
        assertEquals(LinTokenTypes.LINE_COMMENT, toks.get(0).type());
        assertEquals(LinTokenTypes.LINE_COMMENT, toks.get(1).type());
        assertEquals(LinTokenTypes.DOC_COMMENT, toks.get(2).type());
        assertEquals(LinTokenTypes.FILE_DOC_COMMENT, toks.get(3).type());
        assertEquals(LinTokenTypes.BLOCK_COMMENT, toks.get(4).type());
        assertEquals("/* outer /* inner */ still outer */", toks.get(4).text());
        assertEquals(LinTokenTypes.KEYWORD, toks.get(5).type());
        assertEquals("let", toks.get(5).text());
    }

    @Test
    public void keywordsBooleansSpecialsAndUnicode() {
        for (String kw : LinTokenTypes.KEYWORDS) {
            List<Tok> t = lexNonWs(kw);
            assertEquals("Keyword " + kw, 1, t.size());
            assertEquals("Keyword type for " + kw, LinTokenTypes.KEYWORD, t.get(0).type());
        }
        assertEquals(LinTokenTypes.BOOLEAN_LITERAL, lexNonWs("true").get(0).type());
        assertEquals(LinTokenTypes.BOOLEAN_LITERAL, lexNonWs("false").get(0).type());
        assertEquals(LinTokenTypes.SELF_TYPE, lexNonWs("Self").get(0).type());
        assertEquals(LinTokenTypes.BUILD_TARGET, lexNonWs("BuildTarget").get(0).type());
        assertEquals(LinTokenTypes.BUILTIN_TYPE, lexNonWs("I128").get(0).type());
        assertEquals(LinTokenTypes.BUILTIN_TYPE, lexNonWs("U128").get(0).type());
        assertEquals(LinTokenTypes.BUILTIN_TYPE, lexNonWs("F16").get(0).type());

        List<Tok> uni = lexNonWs("排序[I64](列表)");
        assertEquals(LinTokenTypes.IDENTIFIER, uni.get(0).type());
        assertEquals("排序", uni.get(0).text());
        assertEquals(LinTokenTypes.BUILTIN_TYPE, uni.get(2).type());
        assertEquals(LinTokenTypes.IDENTIFIER, uni.get(5).type());
        assertEquals("列表", uni.get(5).text());
    }

    @Test
    public void backtickEscapedIdentifiers() {
        List<Tok> valid = lexNonWs("let `type` = `match`(`fun`, `true`, `Self`, `I64`, `排序`, `foo_1`)");
        assertTrue(valid.stream().noneMatch(t -> t.type() == TokenType.BAD_CHARACTER));
        assertEquals(LinTokenTypes.KEYWORD, valid.get(0).type());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(1).type());
        assertEquals("`type`", valid.get(1).text());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(3).type());
        assertEquals("`match`", valid.get(3).text());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(5).type());
        assertEquals("`fun`", valid.get(5).text());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(7).type());
        assertEquals("`true`", valid.get(7).text());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(9).type());
        assertEquals("`Self`", valid.get(9).text());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(11).type());
        assertEquals("`I64`", valid.get(11).text());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(13).type());
        assertEquals("`排序`", valid.get(13).text());
        assertEquals(LinTokenTypes.IDENTIFIER, valid.get(15).type());
        assertEquals("`foo_1`", valid.get(15).text());

        // Invalid backtick identifiers produce BAD_CHARACTER without swallowing subsequent lines
        assertEquals(TokenType.BAD_CHARACTER, lexNonWs("``").get(0).type());
        assertEquals(TokenType.BAD_CHARACTER, lexNonWs("`123`").get(0).type());
        assertEquals(TokenType.BAD_CHARACTER, lexNonWs("`a b`").get(0).type());

        List<Tok> unterminated = lexNonWs("`unterminated\nlet x = 1");
        assertEquals(TokenType.BAD_CHARACTER, unterminated.get(0).type());
        assertEquals("`", unterminated.get(0).text());
        assertEquals(LinTokenTypes.IDENTIFIER, unterminated.get(1).type());
        assertEquals(LinTokenTypes.KEYWORD, unterminated.get(2).type());
        assertEquals("let", unterminated.get(2).text());
    }

    @Test
    public void stringsRawMultilineNestedInterpolationsAndBytes() {
        List<Tok> nested = lexNonWs("#\"a = $#{b + \"${c}\"}\"#");
        assertTrue(nested.stream().anyMatch(t -> t.type() == LinTokenTypes.INTERP_START && t.text().equals("$#{")));
        assertTrue(nested.stream().anyMatch(t -> t.type() == LinTokenTypes.INTERP_START && t.text().equals("${")));
        assertEquals(2, nested.stream().filter(t -> t.type() == LinTokenTypes.INTERP_END).count());
        assertTrue(nested.stream().noneMatch(t -> t.type() == TokenType.BAD_CHARACTER));

        List<Tok> triple = lexNonWs("#\"\"\"\nline1\n$#{x}\n\"\"\"#");
        assertEquals(LinTokenTypes.STRING_LITERAL, triple.get(0).type());
        assertTrue(triple.get(0).text().startsWith("#\"\"\""));
        assertTrue(triple.stream().anyMatch(t -> t.type() == LinTokenTypes.INTERP_START));
        assertTrue(triple.stream().anyMatch(t -> t.type() == LinTokenTypes.IDENTIFIER && t.text().equals("x")));

        List<Tok> bareDollar = lexNonWs("\"$100 $HOME\"");
        assertTrue(bareDollar.stream().noneMatch(t -> t.type() == LinTokenTypes.INTERP_START));

        List<Tok> escapes = lexNonWs("\"a\\n\\x41\\u{1F600}\"");
        assertEquals(3, escapes.stream().filter(t -> t.type() == LinTokenTypes.STRING_ESCAPE).count());

        List<Tok> bytes = lexNonWs("b\"LIN\\x01${not_interp}\" b'a' 'z' b#\"raw\"#");
        assertTrue(bytes.stream().noneMatch(t -> t.type() == LinTokenTypes.INTERP_START));
        assertTrue(bytes.stream().anyMatch(t -> t.type() == LinTokenTypes.BYTE_STRING_LITERAL));
        assertTrue(bytes.stream().anyMatch(t -> t.type() == LinTokenTypes.BYTE_LITERAL && t.text().equals("b'a'")));
        assertTrue(bytes.stream().anyMatch(t -> t.type() == LinTokenTypes.CHAR_LITERAL && t.text().equals("'z'")));
    }

    @Test
    public void numericLiteralsSuffixesAndRangeBoundaries() {
        assertEquals(LinTokenTypes.INTEGER_LITERAL, lexNonWs("42i128").get(0).type());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, lexNonWs("99u128").get(0).type());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, lexNonWs("0xff_00u16").get(0).type());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, lexNonWs("0b1010_0101u8").get(0).type());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, lexNonWs("0o755u32").get(0).type());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, lexNonWs("7isize").get(0).type());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, lexNonWs("7usize").get(0).type());
        assertEquals(LinTokenTypes.FLOAT_LITERAL, lexNonWs("1f16").get(0).type());
        assertEquals(LinTokenTypes.FLOAT_LITERAL, lexNonWs("1f32").get(0).type());
        assertEquals(LinTokenTypes.FLOAT_LITERAL, lexNonWs("0x1.8p-1f32").get(0).type());

        List<Tok> range = lexNonWs("1..10");
        assertEquals(List.of("1", "..", "10"), range.stream().map(Tok::text).toList());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, range.get(0).type());
        assertEquals(LinTokenTypes.OPERATOR, range.get(1).type());

        List<Tok> rangeEq = lexNonWs("1..=10");
        assertEquals(List.of("1", "..=", "10"), rangeEq.stream().map(Tok::text).toList());

        List<Tok> methodOnInt = lexNonWs("1.ToString()");
        assertEquals(List.of("1", ".", "ToString", "(", ")"), methodOnInt.stream().map(Tok::text).toList());
        assertEquals(LinTokenTypes.INTEGER_LITERAL, methodOnInt.get(0).type());
        assertEquals(LinTokenTypes.DOT, methodOnInt.get(1).type());

        List<Tok> methodOnFloat = lexNonWs("1.0f16.ToString()");
        assertEquals(List.of("1.0f16", ".", "ToString", "(", ")"), methodOnFloat.stream().map(Tok::text).toList());
        assertEquals(LinTokenTypes.FLOAT_LITERAL, methodOnFloat.get(0).type());
    }

    @Test
    public void operatorsAndSyntaxSugar() {
        String ops = "<<= >>= ... ..= .. => == -> -= != <= << <- >= >> && || ?? ?. ?[ += *= /= %= &= |= ^= + - * / % = < > ! & | ^ ~ ? .";
        List<Tok> toks = lexNonWs(ops);
        assertEquals(42, toks.size());
        assertTrue(toks.stream().noneMatch(t -> t.type() == TokenType.BAD_CHARACTER));
    }

    @Test
    public void inlineAsmBlockAndStringInsideAsm() {
        String src = """
                let r = asm (.Pure, var x, out y) {
                loop:
                    mov rax, ${x}
                    .ascii "ok"
                    jmp 1f
                }
                """;
        List<Tok> toks = lexNonWs(src);
        assertTrue(toks.stream().noneMatch(t -> t.type() == TokenType.BAD_CHARACTER));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.ASM_LABEL && t.text().equals("loop:")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.ASM_MNEMONIC && t.text().equals("mov")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.ASM_REGISTER && t.text().equals("rax")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.ASM_DIRECTIVE && t.text().equals(".ascii")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.STRING_LITERAL && t.text().equals("ok")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.ASM_LABEL && t.text().equals("1f")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.INTERP_START && t.text().equals("${")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinTokenTypes.IDENTIFIER && t.text().equals("x")));
    }

    @Test
    public void corpusSmokeTestIfPresent() throws IOException {
        Path[] candidates = new Path[]{
                Paths.get("../lin/core/prelude/prelude.lin"),
                Paths.get("../lin/compiler/tools/llms.lin")
        };
        for (Path p : candidates) {
            if (!Files.isRegularFile(p)) {
                continue;
            }
            String src = Files.readString(p, StandardCharsets.UTF_8);
            List<Tok> toks = lex(src);
            List<Tok> bad = toks.stream().filter(t -> t.type() == TokenType.BAD_CHARACTER).toList();
            assertTrue("Expected 0 BAD_CHARACTER tokens in " + p + " but found: " + bad, bad.isEmpty());
        }
    }
}
