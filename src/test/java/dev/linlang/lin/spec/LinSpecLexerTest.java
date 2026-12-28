package dev.linlang.lin.spec;

import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import dev.linlang.lin.lexer.LinTokenTypes;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LinSpecLexerTest {

    private record Tok(IElementType type, String text) {
    }

    private static List<Tok> lex(String src) {
        LinSpecLexer lexer = new LinSpecLexer();
        lexer.start(src, 0, src.length(), 0);
        List<Tok> out = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            out.add(new Tok(lexer.getTokenType(), src.substring(lexer.getTokenStart(), lexer.getTokenEnd())));
            lexer.advance();
        }
        StringBuilder rebuilt = new StringBuilder();
        for (Tok t : out) {
            rebuilt.append(t.text());
        }
        assertEquals("LinSpecLexer must cover full input losslessly", src, rebuilt.toString());
        return out;
    }

    private static List<Tok> lexNonWs(String src) {
        return lex(src).stream().filter(t -> t.type() != TokenType.WHITE_SPACE).toList();
    }

    @Test
    public void specKeywordsAndCapabilities() {
        for (String kw : LinSpecTokenTypes.SPEC_KEYWORDS) {
            List<Tok> toks = lexNonWs(kw);
            assertEquals("Spec keyword " + kw, 1, toks.size());
            assertEquals("Spec keyword type for " + kw, LinSpecTokenTypes.SPEC_KEYWORD, toks.get(0).type());
        }
        for (String cap : LinSpecTokenTypes.SPEC_CAPABILITIES) {
            List<Tok> toks = lexNonWs(cap);
            assertEquals("Spec capability " + cap, 1, toks.size());
            assertEquals("Spec capability type for " + cap, LinSpecTokenTypes.SPEC_CAPABILITY, toks.get(0).type());
        }

        // Regular Lin keywords (other than `unsafe`) and built-in types remain preserved
        assertEquals(LinTokenTypes.KEYWORD, lexNonWs("fun").get(0).type());
        assertEquals(LinTokenTypes.KEYWORD, lexNonWs("struct").get(0).type());
        assertEquals(LinTokenTypes.KEYWORD, lexNonWs("enum").get(0).type());
        assertEquals(LinTokenTypes.KEYWORD, lexNonWs("trait").get(0).type());
        assertEquals(LinTokenTypes.KEYWORD, lexNonWs("import").get(0).type());
        assertEquals(LinTokenTypes.KEYWORD, lexNonWs("match").get(0).type());
        assertEquals(LinTokenTypes.BUILTIN_TYPE, lexNonWs("I64").get(0).type());
        assertEquals(LinTokenTypes.BUILTIN_TYPE, lexNonWs("String").get(0).type());
    }

    @Test
    public void backtickEscapedIdentifiersAreNotReclassified() {
        List<Tok> toks = lexNonWs("`spec` `unsafe` `requires` `alloc`");
        assertEquals(4, toks.size());
        for (Tok t : toks) {
            assertEquals("Backtick ident should stay IDENTIFIER: " + t.text(), LinTokenTypes.IDENTIFIER, t.type());
        }
    }

    @Test
    public void fullSpecContractAndSyntaxHighlighter() {
        String src = """
                spec module pricing

                import std.crypto

                policy {
                    forbid unsafe, alloc, blocking, fs, net, process, threads, gc
                    allow call("std.math.*")
                }

                invariant Order {
                    self.total >= 0
                }

                gen Order {
                    Order { total: 100 }
                }

                machine ConnState for Conn {
                    state Open
                    initial Open
                    terminal Closed
                    init { Open }
                    actions {
                        when Open where self.ready => instantiate Closed
                    }
                }

                fun Order.Apply(coupon: I64) -> I64 {
                    domain { coupon in 0..=100 }
                    requires { coupon >= 0 }
                    ensures(res) { res <= old(self.total) }
                    examples { (10) => 90 }
                }
                """;
        List<Tok> toks = lexNonWs(src);
        assertTrue("Expected 0 BAD_CHARACTER tokens", toks.stream().noneMatch(t -> t.type() == TokenType.BAD_CHARACTER));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_KEYWORD && t.text().equals("spec")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_KEYWORD && t.text().equals("module")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_KEYWORD && t.text().equals("policy")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_KEYWORD && t.text().equals("invariant")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_KEYWORD && t.text().equals("machine")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_KEYWORD && t.text().equals("ensures")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_CAPABILITY && t.text().equals("unsafe")));
        assertTrue(toks.stream().anyMatch(t -> t.type() == LinSpecTokenTypes.SPEC_CAPABILITY && t.text().equals("gc")));

        LinSpecSyntaxHighlighter hl = new LinSpecSyntaxHighlighter();
        TextAttributesKey[] kwKeys = hl.getTokenHighlights(LinSpecTokenTypes.SPEC_KEYWORD);
        TextAttributesKey[] capKeys = hl.getTokenHighlights(LinSpecTokenTypes.SPEC_CAPABILITY);
        TextAttributesKey[] baseKeys = hl.getTokenHighlights(LinTokenTypes.KEYWORD);
        assertTrue(kwKeys.length > 0);
        assertTrue(capKeys.length > 0);
        assertTrue(baseKeys.length > 0);
    }
}
