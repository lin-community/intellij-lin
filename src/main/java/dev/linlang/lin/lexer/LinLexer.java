package dev.linlang.lin.lexer;

import com.intellij.lexer.LexerBase;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hand-written stateful lexer covering Lin 0.21.0 / 0.22.0:
 * <ul>
 *   <li>Four comment forms: {@code //}, {@code ///} (excluding {@code ////}), {@code //!}, nested {@code /* ... *\/}</li>
 *   <li>30 reserved keywords, booleans, {@code Self}, {@code BuildTarget}, built-in types, Unicode UAX #31 and backtick-escaped identifiers</li>
 *   <li>Extended raw/multiline strings ({@code #"..."#}, {@code ##"..."##}, {@code #"""..."""#}) with nested interpolations</li>
 *   <li>Byte/char literals ({@code '...'}, {@code b'...'}, {@code b"..."}, {@code b#"..."#})</li>
 *   <li>Decimal/hex/bin/oct literals with {@code _} and suffixes {@code i8..i128/isize/u8..u128/usize/f16/f32/f64}, hex floats</li>
 *   <li>All 42 operators longest-match first (preserving {@code 1..10} and {@code 1.ToString()})</li>
 *   <li>Phase 2 inline {@code asm (...) { ... }} blocks with {@code ${ident}} placeholders, directives, labels, registers, mnemonics</li>
 * </ul>
 */
public final class LinLexer extends LexerBase {

    private static final int MODE_NORMAL = 0;
    private static final int MODE_STRING = 1;
    private static final int MODE_INTERP = 2;
    private static final int MODE_BLOCK_COMMENT = 3;
    private static final int MODE_ASM_EXPECT = 4;
    private static final int MODE_ASM_HEADER = 5;
    private static final int MODE_ASM_BLOCK = 6;
    private static final int MODE_ASM_INTERP = 7;

    private static final Set<String> ASM_DIRECTIVES = Set.of(
            ".byte", ".hword", ".2byte", ".short", ".word", ".4byte", ".long",
            ".quad", ".8byte", ".dword", ".ascii", ".asciz", ".string",
            ".align", ".balign", ".p2align", ".globl", ".global", ".section",
            ".text", ".data", ".rodata", ".bss", ".intel_syntax", ".att_syntax",
            ".option", ".insn", ".cfi_startproc", ".cfi_endproc"
    );

    private static final Set<String> ASM_REGISTERS = Set.of(
            // x86 / x86_64
            "rax", "rbx", "rcx", "rdx", "rsi", "rdi", "rbp", "rsp", "rip",
            "eax", "ebx", "ecx", "edx", "esi", "edi", "ebp", "esp", "eip",
            "ax", "bx", "cx", "dx", "si", "di", "bp", "sp",
            "al", "bl", "cl", "dl", "ah", "bh", "ch", "dh", "sil", "dil", "bpl", "spl",
            "r8", "r9", "r10", "r11", "r12", "r13", "r14", "r15",
            "r8d", "r9d", "r10d", "r11d", "r12d", "r13d", "r14d", "r15d",
            "r8w", "r9w", "r10w", "r11w", "r12w", "r13w", "r14w", "r15w",
            "r8b", "r9b", "r10b", "r11b", "r12b", "r13b", "r14b", "r15b",
            "eflags", "rflags", "cs", "ds", "es", "fs", "gs", "ss",
            "cr0", "cr2", "cr3", "cr4", "cr8", "dr0", "dr1", "dr2", "dr3", "dr6", "dr7",
            // AArch64
            "xzr", "wzr", "wsp", "lr", "fp", "pc", "nzcv", "fpsr", "fpcr",
            // RISC-V / LoongArch common
            "zero", "ra", "gp", "tp", "u0"
    );

    private static final String[] THREE_CHAR_OPS = {"<<=", ">>=", "...", "..="};
    private static final String[] TWO_CHAR_OPS = {
            "..", "=>", "==", "->", "-=", "!=", "<=", "<<", "<-", ">=", ">>",
            "&&", "||", "??", "?.", "?[", "+=", "*=", "/=", "%=", "&=", "|=", "^="
    };
    private static final String[] FLOAT_SUFFIXES = {"f16", "f32", "f64"};
    private static final String[] INT_SUFFIXES = {
            "i128", "u128", "isize", "usize", "i64", "u64", "i32", "u32", "i16", "u16", "i8", "u8"
    };

    private record Frame(int mode, int hashCount, boolean triple, boolean bytes, int depth, boolean lineStart) {
    }

    private record StateSnapshot(List<Frame> frames) {
        static final StateSnapshot NORMAL = new StateSnapshot(List.of());
    }

    private static final ConcurrentHashMap<StateSnapshot, Integer> STATE_TO_ID = new ConcurrentHashMap<>();
    private static final List<StateSnapshot> ID_TO_STATE = new ArrayList<>();

    static {
        ID_TO_STATE.add(StateSnapshot.NORMAL);
        STATE_TO_ID.put(StateSnapshot.NORMAL, 0);
    }

    private static int internState(List<Frame> frames) {
        if (frames.isEmpty()) {
            return 0;
        }
        StateSnapshot snap = new StateSnapshot(List.copyOf(frames));
        Integer existing = STATE_TO_ID.get(snap);
        if (existing != null) {
            return existing;
        }
        synchronized (ID_TO_STATE) {
            existing = STATE_TO_ID.get(snap);
            if (existing != null) {
                return existing;
            }
            int id = ID_TO_STATE.size();
            ID_TO_STATE.add(snap);
            STATE_TO_ID.put(snap, id);
            return id;
        }
    }

    private static List<Frame> decodeState(int state) {
        if (state == 0) {
            return new ArrayList<>();
        }
        synchronized (ID_TO_STATE) {
            if (state >= 0 && state < ID_TO_STATE.size()) {
                return new ArrayList<>(ID_TO_STATE.get(state).frames());
            }
        }
        return new ArrayList<>();
    }

    private CharSequence buffer = "";
    private int endOffset = 0;
    private int tokenStart = 0;
    private int tokenEnd = 0;
    private @Nullable IElementType tokenType = null;
    private List<Frame> stack = new ArrayList<>();

    @Override
    public void start(@NotNull CharSequence buffer, int startOffset, int endOffset, int initialState) {
        this.buffer = buffer;
        this.endOffset = endOffset;
        this.tokenStart = startOffset;
        this.tokenEnd = startOffset;
        this.stack = decodeState(initialState);
        advance();
    }

    @Override
    public int getState() {
        return internState(stack);
    }

    @Override
    public @Nullable IElementType getTokenType() {
        return tokenType;
    }

    @Override
    public int getTokenStart() {
        return tokenStart;
    }

    @Override
    public int getTokenEnd() {
        return tokenEnd;
    }

    @Override
    public @NotNull CharSequence getBufferSequence() {
        return buffer;
    }

    @Override
    public int getBufferEnd() {
        return endOffset;
    }

    private Frame top() {
        return stack.isEmpty() ? null : stack.get(stack.size() - 1);
    }

    private void pop() {
        if (!stack.isEmpty()) {
            stack.remove(stack.size() - 1);
        }
    }

    private void setTop(Frame f) {
        stack.set(stack.size() - 1, f);
    }

    @Override
    public void advance() {
        tokenStart = tokenEnd;
        if (tokenStart >= endOffset) {
            tokenType = null;
            return;
        }

        Frame f = top();
        if (f == null || f.mode == MODE_NORMAL || f.mode == MODE_INTERP || f.mode == MODE_ASM_EXPECT || f.mode == MODE_ASM_HEADER) {
            lexNormal(f);
            return;
        }
        switch (f.mode) {
            case MODE_BLOCK_COMMENT -> lexBlockComment(f);
            case MODE_STRING -> lexStringBody(f);
            case MODE_ASM_BLOCK -> lexAsmBlock(f);
            case MODE_ASM_INTERP -> lexAsmInterp(f);
            default -> lexNormal(f);
        }
    }

    private void lexNormal(@Nullable Frame f) {
        char c = buffer.charAt(tokenStart);

        // Whitespace
        if (isWhitespace(c)) {
            int p = tokenStart + 1;
            while (p < endOffset && isWhitespace(buffer.charAt(p))) {
                p++;
            }
            tokenEnd = p;
            tokenType = TokenType.WHITE_SPACE;
            return;
        }

        // Comments
        if (c == '/' && tokenStart + 1 < endOffset) {
            char next = buffer.charAt(tokenStart + 1);
            if (next == '/') {
                int p = tokenStart + 2;
                while (p < endOffset && buffer.charAt(p) != '\n' && buffer.charAt(p) != '\r') {
                    p++;
                }
                tokenEnd = p;
                if (tokenStart + 2 < endOffset && buffer.charAt(tokenStart + 2) == '!') {
                    tokenType = LinTokenTypes.FILE_DOC_COMMENT;
                } else if (tokenStart + 2 < endOffset
                        && buffer.charAt(tokenStart + 2) == '/'
                        && (tokenStart + 3 >= endOffset || buffer.charAt(tokenStart + 3) != '/')) {
                    tokenType = LinTokenTypes.DOC_COMMENT;
                } else {
                    tokenType = LinTokenTypes.LINE_COMMENT;
                }
                return;
            }
            if (next == '*') {
                int p = tokenStart + 2;
                int depth = 1;
                while (p < endOffset) {
                    char ch = buffer.charAt(p);
                    if (ch == '/' && p + 1 < endOffset && buffer.charAt(p + 1) == '*') {
                        depth++;
                        p += 2;
                        continue;
                    }
                    if (ch == '*' && p + 1 < endOffset && buffer.charAt(p + 1) == '/') {
                        depth--;
                        p += 2;
                        if (depth <= 0) {
                            break;
                        }
                        continue;
                    }
                    p++;
                }
                if (depth > 0) {
                    stack.add(new Frame(MODE_BLOCK_COMMENT, 0, false, false, depth, false));
                }
                tokenEnd = p;
                tokenType = LinTokenTypes.BLOCK_COMMENT;
                return;
            }
        }

        // Transition out of MODE_ASM_EXPECT if next non-ws/comment token isn't '(' or '{'
        if (f != null && f.mode == MODE_ASM_EXPECT) {
            if (c == '(') {
                tokenEnd = tokenStart + 1;
                tokenType = LinTokenTypes.LPAREN;
                setTop(new Frame(MODE_ASM_HEADER, 0, false, false, 1, false));
                return;
            }
            if (c == '{') {
                tokenEnd = tokenStart + 1;
                tokenType = LinTokenTypes.LBRACE;
                setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, 1, true));
                return;
            }
            pop();
            f = top();
        }

        // Track parens in asm(...) header
        if (f != null && f.mode == MODE_ASM_HEADER) {
            if (c == '(') {
                setTop(new Frame(MODE_ASM_HEADER, 0, false, false, f.depth + 1, false));
                tokenEnd = tokenStart + 1;
                tokenType = LinTokenTypes.LPAREN;
                return;
            }
            if (c == ')') {
                if (f.depth <= 1) {
                    setTop(new Frame(MODE_ASM_EXPECT, 0, false, false, 0, false));
                } else {
                    setTop(new Frame(MODE_ASM_HEADER, 0, false, false, f.depth - 1, false));
                }
                tokenEnd = tokenStart + 1;
                tokenType = LinTokenTypes.RPAREN;
                return;
            }
        }

        // Handle braces for MODE_INTERP
        if (f != null && f.mode == MODE_INTERP) {
            if (c == '{') {
                setTop(new Frame(MODE_INTERP, 0, false, false, f.depth + 1, false));
                tokenEnd = tokenStart + 1;
                tokenType = LinTokenTypes.LBRACE;
                return;
            }
            if (c == '}') {
                if (f.depth <= 0) {
                    pop();
                    tokenEnd = tokenStart + 1;
                    tokenType = LinTokenTypes.INTERP_END;
                    return;
                } else {
                    setTop(new Frame(MODE_INTERP, 0, false, false, f.depth - 1, false));
                    tokenEnd = tokenStart + 1;
                    tokenType = LinTokenTypes.RBRACE;
                    return;
                }
            }
        }

        // Byte char / byte string / raw byte string: b'...', b"...", b#"..."#, b#"""..."""#
        if (c == 'b' && tokenStart + 1 < endOffset) {
            char next = buffer.charAt(tokenStart + 1);
            if (next == '\'') {
                lexCharOrByteLiteral(true);
                return;
            }
            if (next == '"') {
                boolean triple = startsWithTripleQuote(tokenStart + 1);
                if (!triple) {
                    tokenEnd = tokenStart + 2;
                    stack.add(new Frame(MODE_STRING, 0, false, true, 0, false));
                    tokenType = LinTokenTypes.BYTE_STRING_LITERAL;
                    return;
                }
            }
            if (next == '#') {
                int hc = countHashes(tokenStart + 1);
                int qPos = tokenStart + 1 + hc;
                if (qPos < endOffset && buffer.charAt(qPos) == '"') {
                    boolean triple = startsWithTripleQuote(qPos);
                    if (!triple) {
                        tokenEnd = qPos + 1;
                        stack.add(new Frame(MODE_STRING, hc, false, true, 0, false));
                        tokenType = LinTokenTypes.BYTE_STRING_LITERAL;
                        return;
                    }
                }
            }
        }

        // Raw string: #"..."#, ##"..."##, #"""..."""#
        if (c == '#') {
            int hc = countHashes(tokenStart);
            int qPos = tokenStart + hc;
            if (qPos < endOffset && buffer.charAt(qPos) == '"') {
                boolean triple = startsWithTripleQuote(qPos);
                tokenEnd = qPos + (triple ? 3 : 1);
                stack.add(new Frame(MODE_STRING, hc, triple, false, 0, false));
                tokenType = LinTokenTypes.STRING_LITERAL;
                return;
            }
            tokenEnd = tokenStart + 1;
            tokenType = TokenType.BAD_CHARACTER;
            return;
        }

        // String literal: "..." or """..."""
        if (c == '"') {
            boolean triple = startsWithTripleQuote(tokenStart);
            tokenEnd = tokenStart + (triple ? 3 : 1);
            stack.add(new Frame(MODE_STRING, 0, triple, false, 0, false));
            tokenType = LinTokenTypes.STRING_LITERAL;
            return;
        }

        // Char literal: '...'
        if (c == '\'') {
            lexCharOrByteLiteral(false);
            return;
        }

        // Backtick-escaped identifier: `type`, `match`, etc. (Lin 0.22.0)
        if (c == '`') {
            lexBacktickIdentifier();
            return;
        }

        // Numbers
        if (isAsciiDigit(c)) {
            lexNumber();
            return;
        }

        // Identifiers & keywords (including Unicode UAX #31)
        int cp = Character.codePointAt(buffer, tokenStart);
        if (isIdentStart(cp)) {
            int p = tokenStart + Character.charCount(cp);
            while (p < endOffset) {
                int nextCp = Character.codePointAt(buffer, p);
                if (!isIdentCont(nextCp)) {
                    break;
                }
                p += Character.charCount(nextCp);
            }
            tokenEnd = p;
            String word = buffer.subSequence(tokenStart, tokenEnd).toString();
            if ("true".equals(word) || "false".equals(word)) {
                tokenType = LinTokenTypes.BOOLEAN_LITERAL;
            } else if ("Self".equals(word)) {
                tokenType = LinTokenTypes.SELF_TYPE;
            } else if ("BuildTarget".equals(word)) {
                tokenType = LinTokenTypes.BUILD_TARGET;
            } else if (LinTokenTypes.KEYWORDS.contains(word)) {
                tokenType = LinTokenTypes.KEYWORD;
                if ("asm".equals(word) && (f == null || f.mode == MODE_NORMAL || f.mode == MODE_INTERP)) {
                    stack.add(new Frame(MODE_ASM_EXPECT, 0, false, false, 0, false));
                }
            } else if (LinTokenTypes.BUILTIN_TYPES.contains(word)) {
                tokenType = LinTokenTypes.BUILTIN_TYPE;
            } else {
                tokenType = LinTokenTypes.IDENTIFIER;
            }
            return;
        }

        // Three-char operators
        for (String op : THREE_CHAR_OPS) {
            if (matches(tokenStart, op)) {
                tokenEnd = tokenStart + op.length();
                tokenType = LinTokenTypes.OPERATOR;
                return;
            }
        }

        // Two-char operators
        for (String op : TWO_CHAR_OPS) {
            if (matches(tokenStart, op)) {
                tokenEnd = tokenStart + op.length();
                tokenType = LinTokenTypes.OPERATOR;
                return;
            }
        }

        // Single-char punctuation and operators
        tokenEnd = tokenStart + 1;
        switch (c) {
            case '{' -> tokenType = LinTokenTypes.LBRACE;
            case '}' -> tokenType = LinTokenTypes.RBRACE;
            case '(' -> tokenType = LinTokenTypes.LPAREN;
            case ')' -> tokenType = LinTokenTypes.RPAREN;
            case '[' -> tokenType = LinTokenTypes.LBRACKET;
            case ']' -> tokenType = LinTokenTypes.RBRACKET;
            case '.' -> tokenType = LinTokenTypes.DOT;
            case ',' -> tokenType = LinTokenTypes.COMMA;
            case ':' -> tokenType = LinTokenTypes.COLON;
            case ';' -> tokenType = LinTokenTypes.SEMICOLON;
            case '@' -> tokenType = LinTokenTypes.AT;
            case '+', '-', '*', '/', '%', '=', '<', '>', '!', '&', '|', '^', '~', '?' ->
                    tokenType = LinTokenTypes.OPERATOR;
            default -> {
                int len = Character.charCount(cp);
                tokenEnd = Math.min(endOffset, tokenStart + len);
                tokenType = TokenType.BAD_CHARACTER;
            }
        }
    }

    private void lexBlockComment(Frame f) {
        int p = tokenStart;
        int depth = f.depth;
        while (p < endOffset) {
            char c = buffer.charAt(p);
            if (c == '/' && p + 1 < endOffset && buffer.charAt(p + 1) == '*') {
                depth++;
                p += 2;
                continue;
            }
            if (c == '*' && p + 1 < endOffset && buffer.charAt(p + 1) == '/') {
                depth--;
                p += 2;
                if (depth <= 0) {
                    pop();
                    tokenEnd = p;
                    tokenType = LinTokenTypes.BLOCK_COMMENT;
                    return;
                }
                continue;
            }
            p++;
        }
        setTop(new Frame(MODE_BLOCK_COMMENT, 0, false, false, depth, false));
        tokenEnd = p;
        tokenType = LinTokenTypes.BLOCK_COMMENT;
    }

    private void lexStringBody(Frame f) {
        IElementType bodyType = f.bytes ? LinTokenTypes.BYTE_STRING_LITERAL : LinTokenTypes.STRING_LITERAL;
        char c = buffer.charAt(tokenStart);

        // Newline terminates single-line unhashed strings/byte-strings to prevent runaway highlighting.
        if (!f.triple && (!f.bytes || f.hashCount == 0) && (c == '\n' || c == '\r')) {
            pop();
            int p = tokenStart + 1;
            if (c == '\r' && p < endOffset && buffer.charAt(p) == '\n') {
                p++;
            }
            tokenEnd = p;
            tokenType = TokenType.WHITE_SPACE;
            return;
        }

        // Closing delimiter check
        if (c == '"') {
            if (f.triple) {
                if (matches(tokenStart, "\"\"\"") && matchesHashes(tokenStart + 3, f.hashCount)) {
                    tokenEnd = tokenStart + 3 + f.hashCount;
                    pop();
                    tokenType = bodyType;
                    return;
                }
            } else {
                if (matchesHashes(tokenStart + 1, f.hashCount)) {
                    tokenEnd = tokenStart + 1 + f.hashCount;
                    pop();
                    tokenType = bodyType;
                    return;
                }
            }
        }

        // Escape sequence: `\` + hashCount `#` + escape code
        if (c == '\\' && matchesHashes(tokenStart + 1, f.hashCount)) {
            int escStart = tokenStart + 1 + f.hashCount;
            if (escStart < endOffset) {
                char e = buffer.charAt(escStart);
                if (e == 'n' || e == 'r' || e == 't' || e == '\\' || e == '"' || e == '\'' || e == '$' || e == '0') {
                    tokenEnd = escStart + 1;
                    tokenType = LinTokenTypes.STRING_ESCAPE;
                    return;
                }
                if (e == 'x' && escStart + 2 < endOffset
                        && isHexDigit(buffer.charAt(escStart + 1))
                        && isHexDigit(buffer.charAt(escStart + 2))) {
                    tokenEnd = escStart + 3;
                    tokenType = LinTokenTypes.STRING_ESCAPE;
                    return;
                }
                if (!f.bytes && e == 'u' && escStart + 1 < endOffset && buffer.charAt(escStart + 1) == '{') {
                    int q = escStart + 2;
                    int digits = 0;
                    while (q < endOffset && digits < 6 && isHexDigit(buffer.charAt(q))) {
                        q++;
                        digits++;
                    }
                    if (digits > 0 && q < endOffset && buffer.charAt(q) == '}') {
                        tokenEnd = q + 1;
                        tokenType = LinTokenTypes.STRING_ESCAPE;
                        return;
                    }
                }
                if (f.triple && (e == ' ' || e == '\t' || e == '\r' || e == '\n')) {
                    int q = escStart;
                    while (q < endOffset && (buffer.charAt(q) == ' ' || buffer.charAt(q) == '\t')) {
                        q++;
                    }
                    if (q < endOffset && (buffer.charAt(q) == '\n' || buffer.charAt(q) == '\r')) {
                        tokenEnd = q;
                        tokenType = LinTokenTypes.STRING_ESCAPE;
                        return;
                    }
                }
            }
        }

        // Interpolation start: `$` + hashCount `#` + `{` (not supported in byte strings)
        if (!f.bytes && c == '$' && matchesHashes(tokenStart + 1, f.hashCount)) {
            int bracePos = tokenStart + 1 + f.hashCount;
            if (bracePos < endOffset && buffer.charAt(bracePos) == '{') {
                tokenEnd = bracePos + 1;
                stack.add(new Frame(MODE_INTERP, 0, false, false, 0, false));
                tokenType = LinTokenTypes.INTERP_START;
                return;
            }
        }

        // Consume regular string content up to next delimiter/escape/interpolation/newline
        int p = tokenStart + 1;
        while (p < endOffset) {
            char ch = buffer.charAt(p);
            if (ch == '"') {
                break;
            }
            if (ch == '\\' && matchesHashes(p + 1, f.hashCount)) {
                break;
            }
            if (!f.bytes && ch == '$' && matchesHashes(p + 1, f.hashCount)
                    && p + 1 + f.hashCount < endOffset
                    && buffer.charAt(p + 1 + f.hashCount) == '{') {
                break;
            }
            if (!f.triple && (!f.bytes || f.hashCount == 0) && (ch == '\n' || ch == '\r')) {
                break;
            }
            p++;
        }
        tokenEnd = p;
        tokenType = bodyType;
    }

    private void lexCharOrByteLiteral(boolean isByte) {
        int p = isByte ? tokenStart + 2 : tokenStart + 1;
        if (p >= endOffset) {
            tokenEnd = endOffset;
            tokenType = TokenType.BAD_CHARACTER;
            return;
        }
        char first = buffer.charAt(p);
        if (first == '\n' || first == '\r') {
            tokenEnd = p;
            tokenType = TokenType.BAD_CHARACTER;
            return;
        }
        if (first == '\\' && p + 1 < endOffset) {
            char esc = buffer.charAt(p + 1);
            if (esc == 'x' && p + 3 < endOffset) {
                p += 4;
            } else if (!isByte && esc == 'u' && p + 2 < endOffset && buffer.charAt(p + 2) == '{') {
                int q = p + 3;
                while (q < endOffset && isHexDigit(buffer.charAt(q))) {
                    q++;
                }
                if (q < endOffset && buffer.charAt(q) == '}') {
                    p = q + 1;
                } else {
                    tokenEnd = q;
                    tokenType = TokenType.BAD_CHARACTER;
                    return;
                }
            } else {
                p += 2;
            }
        } else {
            int cp = Character.codePointAt(buffer, p);
            p += Character.charCount(cp);
        }
        if (p < endOffset && buffer.charAt(p) == '\'') {
            tokenEnd = p + 1;
            tokenType = isByte ? LinTokenTypes.BYTE_LITERAL : LinTokenTypes.CHAR_LITERAL;
        } else {
            tokenEnd = Math.min(endOffset, p);
            tokenType = TokenType.BAD_CHARACTER;
        }
    }

    private void lexBacktickIdentifier() {
        int p = tokenStart + 1;
        while (p < endOffset) {
            char ch = buffer.charAt(p);
            if (ch == '`' || ch == '\n' || ch == '\r') {
                break;
            }
            p++;
        }
        if (p >= endOffset || buffer.charAt(p) != '`') {
            // Unterminated backtick on this line: emit single BAD_CHARACTER to avoid swallowing the line.
            tokenEnd = tokenStart + 1;
            tokenType = TokenType.BAD_CHARACTER;
            return;
        }
        int innerStart = tokenStart + 1;
        int innerEnd = p;
        tokenEnd = p + 1;
        if (innerStart >= innerEnd) {
            tokenType = TokenType.BAD_CHARACTER;
            return;
        }
        int firstCp = Character.codePointAt(buffer, innerStart);
        if (!isIdentStart(firstCp)) {
            tokenType = TokenType.BAD_CHARACTER;
            return;
        }
        int q = innerStart + Character.charCount(firstCp);
        while (q < innerEnd) {
            int cp = Character.codePointAt(buffer, q);
            if (!isIdentCont(cp)) {
                tokenType = TokenType.BAD_CHARACTER;
                return;
            }
            q += Character.charCount(cp);
        }
        tokenType = LinTokenTypes.IDENTIFIER;
    }

    private void lexNumber() {
        int p = tokenStart;
        boolean isHex = false;
        boolean isFloat = false;

        if (buffer.charAt(p) == '0' && p + 1 < endOffset) {
            char prefix = buffer.charAt(p + 1);
            if (prefix == 'x') {
                isHex = true;
                p += 2;
                while (p < endOffset && (isHexDigit(buffer.charAt(p)) || buffer.charAt(p) == '_')) {
                    p++;
                }
                // Hex float: requires binary exponent p/P
                if (p < endOffset && buffer.charAt(p) == '.' && p + 1 < endOffset && isHexDigit(buffer.charAt(p + 1))) {
                    int fracEnd = p + 1;
                    while (fracEnd < endOffset && (isHexDigit(buffer.charAt(fracEnd)) || buffer.charAt(fracEnd) == '_')) {
                        fracEnd++;
                    }
                    if (fracEnd < endOffset && (buffer.charAt(fracEnd) == 'p' || buffer.charAt(fracEnd) == 'P')) {
                        p = fracEnd;
                        isFloat = true;
                    }
                }
                if (p < endOffset && (buffer.charAt(p) == 'p' || buffer.charAt(p) == 'P')) {
                    isFloat = true;
                    p++;
                    if (p < endOffset && (buffer.charAt(p) == '+' || buffer.charAt(p) == '-')) {
                        p++;
                    }
                    while (p < endOffset && (isAsciiDigit(buffer.charAt(p)) || buffer.charAt(p) == '_')) {
                        p++;
                    }
                }
            } else if (prefix == 'b') {
                p += 2;
                while (p < endOffset && (buffer.charAt(p) == '0' || buffer.charAt(p) == '1' || buffer.charAt(p) == '_')) {
                    p++;
                }
            } else if (prefix == 'o') {
                p += 2;
                while (p < endOffset && ((buffer.charAt(p) >= '0' && buffer.charAt(p) <= '7') || buffer.charAt(p) == '_')) {
                    p++;
                }
            } else {
                p = scanDecimalDigits(p);
            }
        } else {
            p = scanDecimalDigits(p);
        }

        if (!isHex && !isFloat && p == scanDecimalDigits(tokenStart)) {
            // Decimal fraction: ONLY consume `.` when followed immediately by an ASCII digit
            // (so `1..10` and `1.ToString()` split cleanly).
            if (p < endOffset && buffer.charAt(p) == '.' && p + 1 < endOffset && isAsciiDigit(buffer.charAt(p + 1))) {
                isFloat = true;
                p = scanDecimalDigits(p + 1);
            }
            if (p < endOffset && (buffer.charAt(p) == 'e' || buffer.charAt(p) == 'E')) {
                int exp = p + 1;
                if (exp < endOffset && (buffer.charAt(exp) == '+' || buffer.charAt(exp) == '-')) {
                    exp++;
                }
                if (exp < endOffset && isAsciiDigit(buffer.charAt(exp))) {
                    isFloat = true;
                    p = scanDecimalDigits(exp);
                }
            }
        }

        // Numeric type suffixes
        if (isFloat) {
            for (String sfx : FLOAT_SUFFIXES) {
                if (matchesWordSuffix(p, sfx)) {
                    p += sfx.length();
                    break;
                }
            }
            tokenEnd = p;
            tokenType = LinTokenTypes.FLOAT_LITERAL;
            return;
        }

        boolean isDecimal = tokenStart + 1 >= endOffset
                || !(buffer.charAt(tokenStart) == '0'
                && (buffer.charAt(tokenStart + 1) == 'x'
                || buffer.charAt(tokenStart + 1) == 'b'
                || buffer.charAt(tokenStart + 1) == 'o'));
        if (isDecimal) {
            for (String sfx : FLOAT_SUFFIXES) {
                if (matchesWordSuffix(p, sfx)) {
                    tokenEnd = p + sfx.length();
                    tokenType = LinTokenTypes.FLOAT_LITERAL;
                    return;
                }
            }
        }

        for (String sfx : INT_SUFFIXES) {
            if (matchesWordSuffix(p, sfx)) {
                p += sfx.length();
                break;
            }
        }
        tokenEnd = p;
        tokenType = LinTokenTypes.INTEGER_LITERAL;
    }

    private void lexAsmBlock(Frame f) {
        char c = buffer.charAt(tokenStart);

        if (c == '\n' || c == '\r') {
            int p = tokenStart + 1;
            while (p < endOffset && (buffer.charAt(p) == '\n' || buffer.charAt(p) == '\r')) {
                p++;
            }
            setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, true));
            tokenEnd = p;
            tokenType = TokenType.WHITE_SPACE;
            return;
        }
        if (c == ' ' || c == '\t') {
            int p = tokenStart + 1;
            while (p < endOffset && (buffer.charAt(p) == ' ' || buffer.charAt(p) == '\t')) {
                p++;
            }
            tokenEnd = p;
            tokenType = TokenType.WHITE_SPACE;
            return;
        }
        if (c == '/' && tokenStart + 1 < endOffset) {
            char next = buffer.charAt(tokenStart + 1);
            if (next == '/') {
                int p = tokenStart + 2;
                while (p < endOffset && buffer.charAt(p) != '\n' && buffer.charAt(p) != '\r') {
                    p++;
                }
                tokenEnd = p;
                tokenType = LinTokenTypes.LINE_COMMENT;
                return;
            }
            if (next == '*') {
                tokenEnd = tokenStart + 2;
                stack.add(new Frame(MODE_BLOCK_COMMENT, 0, false, false, 1, false));
                tokenType = LinTokenTypes.BLOCK_COMMENT;
                return;
            }
        }
        if (c == '{') {
            setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth + 1, true));
            tokenEnd = tokenStart + 1;
            tokenType = LinTokenTypes.LBRACE;
            return;
        }
        if (c == '}') {
            if (f.depth <= 1) {
                pop();
            } else {
                setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth - 1, false));
            }
            tokenEnd = tokenStart + 1;
            tokenType = LinTokenTypes.RBRACE;
            return;
        }
        if (c == ';') {
            setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, true));
            tokenEnd = tokenStart + 1;
            tokenType = LinTokenTypes.SEMICOLON;
            return;
        }
        if (c == '"') {
            tokenEnd = tokenStart + 1;
            stack.add(new Frame(MODE_STRING, 0, false, false, 0, false));
            tokenType = LinTokenTypes.STRING_LITERAL;
            return;
        }
        // Placeholder: `${ident}`
        if (c == '$' && tokenStart + 1 < endOffset && buffer.charAt(tokenStart + 1) == '{') {
            tokenEnd = tokenStart + 2;
            stack.add(new Frame(MODE_ASM_INTERP, 0, false, false, 0, false));
            tokenType = LinTokenTypes.INTERP_START;
            return;
        }
        // Register starting with `$` (RISC-V/LoongArch) or `%` (AT&T x86)
        if ((c == '$' || c == '%') && tokenStart + 1 < endOffset && isAsciiLetter(buffer.charAt(tokenStart + 1))) {
            int p = tokenStart + 2;
            while (p < endOffset && isAsciiAlnum(buffer.charAt(p))) {
                p++;
            }
            setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, false));
            tokenEnd = p;
            tokenType = LinTokenTypes.ASM_REGISTER;
            return;
        }
        // Directive `.byte`, `.align`, `.section`, ...
        if (c == '.' && tokenStart + 1 < endOffset && isAsciiLetter(buffer.charAt(tokenStart + 1))) {
            int p = tokenStart + 2;
            while (p < endOffset && (isAsciiAlnum(buffer.charAt(p)) || buffer.charAt(p) == '_')) {
                p++;
            }
            String word = buffer.subSequence(tokenStart, p).toString();
            setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, false));
            tokenEnd = p;
            if (p < endOffset && buffer.charAt(p) == ':') {
                tokenType = LinTokenTypes.ASM_LABEL;
            } else if (ASM_DIRECTIVES.contains(word)) {
                tokenType = LinTokenTypes.ASM_DIRECTIVE;
            } else {
                tokenType = LinTokenTypes.ASM_TEXT;
            }
            return;
        }
        // Immediate numbers `#0x10`, `-4`, `0b101`, `123` or local labels `1:` / `1b` / `1f`
        if (c == '#' || isAsciiDigit(c)) {
            int p = c == '#' ? tokenStart + 1 : tokenStart;
            if (p < endOffset && buffer.charAt(p) == '-') {
                p++;
            }
            if (p < endOffset && isAsciiDigit(buffer.charAt(p))) {
                int numStart = p;
                if (buffer.charAt(p) == '0' && p + 1 < endOffset
                        && (buffer.charAt(p + 1) == 'x' || buffer.charAt(p + 1) == 'X'
                        || buffer.charAt(p + 1) == 'b' || buffer.charAt(p + 1) == 'B'
                        || buffer.charAt(p + 1) == 'o' || buffer.charAt(p + 1) == 'O')) {
                    p += 2;
                    while (p < endOffset && (isHexDigit(buffer.charAt(p)) || buffer.charAt(p) == '_')) {
                        p++;
                    }
                } else {
                    while (p < endOffset && isAsciiDigit(buffer.charAt(p))) {
                        p++;
                    }
                }
                if (c != '#' && p < endOffset && (buffer.charAt(p) == 'b' || buffer.charAt(p) == 'f')
                        && (p + 1 >= endOffset || !isAsciiAlnum(buffer.charAt(p + 1)))) {
                    tokenEnd = p + 1;
                    tokenType = LinTokenTypes.ASM_LABEL;
                } else if (c != '#' && p < endOffset && buffer.charAt(p) == ':' && numStart == tokenStart) {
                    tokenEnd = p + 1;
                    tokenType = LinTokenTypes.ASM_LABEL;
                } else {
                    tokenEnd = p;
                    tokenType = LinTokenTypes.ASM_NUMBER;
                }
                setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, false));
                return;
            }
        }
        // Identifiers: label (`foo:`), mnemonic (at start of line/after `;`), register, or plain asm text
        if (isAsciiLetter(c) || c == '_') {
            int p = tokenStart + 1;
            while (p < endOffset && (isAsciiAlnum(buffer.charAt(p)) || buffer.charAt(p) == '_' || buffer.charAt(p) == '.')) {
                p++;
            }
            if (p < endOffset && buffer.charAt(p) == ':') {
                tokenEnd = p + 1;
                tokenType = LinTokenTypes.ASM_LABEL;
                setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, true));
                return;
            }
            String word = buffer.subSequence(tokenStart, p).toString();
            tokenEnd = p;
            if (f.lineStart) {
                tokenType = LinTokenTypes.ASM_MNEMONIC;
            } else if (isAsmRegister(word)) {
                tokenType = LinTokenTypes.ASM_REGISTER;
            } else {
                tokenType = LinTokenTypes.ASM_TEXT;
            }
            setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, false));
            return;
        }
        setTop(new Frame(MODE_ASM_BLOCK, 0, false, false, f.depth, false));
        tokenEnd = tokenStart + 1;
        tokenType = LinTokenTypes.ASM_TEXT;
    }

    private void lexAsmInterp(Frame f) {
        char c = buffer.charAt(tokenStart);
        if (isWhitespace(c)) {
            int p = tokenStart + 1;
            while (p < endOffset && isWhitespace(buffer.charAt(p))) {
                p++;
            }
            tokenEnd = p;
            tokenType = TokenType.WHITE_SPACE;
            return;
        }
        if (c == '}') {
            pop();
            tokenEnd = tokenStart + 1;
            tokenType = LinTokenTypes.INTERP_END;
            return;
        }
        int cp = Character.codePointAt(buffer, tokenStart);
        if (isIdentStart(cp)) {
            int p = tokenStart + Character.charCount(cp);
            while (p < endOffset) {
                int nextCp = Character.codePointAt(buffer, p);
                if (!isIdentCont(nextCp)) {
                    break;
                }
                p += Character.charCount(nextCp);
            }
            tokenEnd = p;
            tokenType = LinTokenTypes.IDENTIFIER;
            return;
        }
        tokenEnd = tokenStart + 1;
        tokenType = TokenType.BAD_CHARACTER;
    }

    private static boolean isAsmRegister(String word) {
        if (ASM_REGISTERS.contains(word)) {
            return true;
        }
        int len = word.length();
        if (len >= 2 && len <= 3) {
            char first = word.charAt(0);
            if ((first == 'x' || first == 'w' || first == 'a' || first == 't' || first == 's'
                    || first == 'f' || first == 'v' || first == 'q' || first == 'd' || first == 'h' || first == 'b')
                    && isDigits(word, 1, len)) {
                int idx = Integer.parseInt(word.substring(1));
                return idx <= 31;
            }
        }
        if ((word.startsWith("xmm") || word.startsWith("ymm") || word.startsWith("zmm"))
                && len >= 4 && len <= 5 && isDigits(word, 3, len)) {
            return Integer.parseInt(word.substring(3)) <= 31;
        }
        return false;
    }

    private static boolean isDigits(String s, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!isAsciiDigit(s.charAt(i))) {
                return false;
            }
        }
        return from < to;
    }

    private int scanDecimalDigits(int start) {
        int p = start;
        while (p < endOffset && (isAsciiDigit(buffer.charAt(p)) || buffer.charAt(p) == '_')) {
            p++;
        }
        return p;
    }

    private int countHashes(int start) {
        int p = start;
        while (p < endOffset && buffer.charAt(p) == '#') {
            p++;
        }
        return p - start;
    }

    private boolean matchesHashes(int pos, int count) {
        if (count == 0) {
            return true;
        }
        if (pos + count > endOffset) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            if (buffer.charAt(pos + i) != '#') {
                return false;
            }
        }
        return true;
    }

    private boolean startsWithTripleQuote(int pos) {
        return pos + 2 < endOffset
                && buffer.charAt(pos) == '"'
                && buffer.charAt(pos + 1) == '"'
                && buffer.charAt(pos + 2) == '"';
    }

    private boolean matches(int pos, String s) {
        int len = s.length();
        if (pos + len > endOffset) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            if (buffer.charAt(pos + i) != s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private boolean matchesWordSuffix(int pos, String sfx) {
        if (!matches(pos, sfx)) {
            return false;
        }
        int after = pos + sfx.length();
        if (after >= endOffset) {
            return true;
        }
        int cp = Character.codePointAt(buffer, after);
        return !isIdentCont(cp);
    }

    private static boolean isWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static boolean isAsciiAlnum(char c) {
        return isAsciiLetter(c) || isAsciiDigit(c);
    }

    private static boolean isHexDigit(char c) {
        return isAsciiDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    public static boolean isIdentStart(int cp) {
        if (cp == '_' || (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z')) {
            return true;
        }
        return cp > 127 && Character.isUnicodeIdentifierStart(cp);
    }

    public static boolean isIdentCont(int cp) {
        if (cp == '_' || (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') || (cp >= '0' && cp <= '9')) {
            return true;
        }
        return cp > 127 && Character.isUnicodeIdentifierPart(cp);
    }
}
