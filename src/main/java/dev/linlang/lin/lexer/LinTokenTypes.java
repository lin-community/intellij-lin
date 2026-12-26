package dev.linlang.lin.lexer;

import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.tree.TokenSet;

import java.util.Set;

public final class LinTokenTypes {

    // Comments
    public static final IElementType LINE_COMMENT = new LinTokenType("LINE_COMMENT");
    public static final IElementType DOC_COMMENT = new LinTokenType("DOC_COMMENT");
    public static final IElementType FILE_DOC_COMMENT = new LinTokenType("FILE_DOC_COMMENT");
    public static final IElementType BLOCK_COMMENT = new LinTokenType("BLOCK_COMMENT");

    // Keywords & Identifiers
    public static final IElementType KEYWORD = new LinTokenType("KEYWORD");
    public static final IElementType BOOLEAN_LITERAL = new LinTokenType("BOOLEAN_LITERAL");
    public static final IElementType SELF_TYPE = new LinTokenType("SELF_TYPE");
    public static final IElementType BUILD_TARGET = new LinTokenType("BUILD_TARGET");
    public static final IElementType BUILTIN_TYPE = new LinTokenType("BUILTIN_TYPE");
    public static final IElementType IDENTIFIER = new LinTokenType("IDENTIFIER");

    // Literals
    public static final IElementType INTEGER_LITERAL = new LinTokenType("INTEGER_LITERAL");
    public static final IElementType FLOAT_LITERAL = new LinTokenType("FLOAT_LITERAL");
    public static final IElementType CHAR_LITERAL = new LinTokenType("CHAR_LITERAL");
    public static final IElementType BYTE_LITERAL = new LinTokenType("BYTE_LITERAL");
    public static final IElementType STRING_LITERAL = new LinTokenType("STRING_LITERAL");
    public static final IElementType STRING_ESCAPE = new LinTokenType("STRING_ESCAPE");
    public static final IElementType INTERP_START = new LinTokenType("INTERP_START");
    public static final IElementType INTERP_END = new LinTokenType("INTERP_END");
    public static final IElementType BYTE_STRING_LITERAL = new LinTokenType("BYTE_STRING_LITERAL");

    // Operators & Punctuation
    public static final IElementType OPERATOR = new LinTokenType("OPERATOR");
    public static final IElementType LBRACE = new LinTokenType("LBRACE");
    public static final IElementType RBRACE = new LinTokenType("RBRACE");
    public static final IElementType LPAREN = new LinTokenType("LPAREN");
    public static final IElementType RPAREN = new LinTokenType("RPAREN");
    public static final IElementType LBRACKET = new LinTokenType("LBRACKET");
    public static final IElementType RBRACKET = new LinTokenType("RBRACKET");
    public static final IElementType DOT = new LinTokenType("DOT");
    public static final IElementType COMMA = new LinTokenType("COMMA");
    public static final IElementType COLON = new LinTokenType("COLON");
    public static final IElementType SEMICOLON = new LinTokenType("SEMICOLON");
    public static final IElementType AT = new LinTokenType("AT");

    // Inline assembly
    public static final IElementType ASM_DIRECTIVE = new LinTokenType("ASM_DIRECTIVE");
    public static final IElementType ASM_REGISTER = new LinTokenType("ASM_REGISTER");
    public static final IElementType ASM_MNEMONIC = new LinTokenType("ASM_MNEMONIC");
    public static final IElementType ASM_LABEL = new LinTokenType("ASM_LABEL");
    public static final IElementType ASM_NUMBER = new LinTokenType("ASM_NUMBER");
    public static final IElementType ASM_TEXT = new LinTokenType("ASM_TEXT");

    // Composite PSI elements
    public static final IElementType BLOCK = new LinElementType("BLOCK");
    public static final IElementType PAREN_GROUP = new LinElementType("PAREN_GROUP");
    public static final IElementType BRACKET_GROUP = new LinElementType("BRACKET_GROUP");
    public static final IElementType IMPORT_DECL = new LinElementType("IMPORT_DECL");

    public static final TokenSet WHITESPACES = TokenSet.create(TokenType.WHITE_SPACE);
    public static final TokenSet COMMENTS = TokenSet.create(
            LINE_COMMENT, DOC_COMMENT, FILE_DOC_COMMENT, BLOCK_COMMENT
    );
    public static final TokenSet STRINGS = TokenSet.create(
            STRING_LITERAL, STRING_ESCAPE, BYTE_STRING_LITERAL, CHAR_LITERAL, BYTE_LITERAL
    );

    /** All 30 reserved keywords from Lin 0.21.0 spec §2.4. */
    public static final Set<String> KEYWORDS = Set.of(
            "asm", "box", "break", "const", "continue", "def", "defer",
            "else", "enum", "fixed", "for", "fun", "if", "import",
            "in", "internal", "let", "match", "panic", "pub", "recover",
            "return", "select", "self", "spawn", "struct", "trait", "try",
            "unsafe", "var"
    );

    public static final Set<String> CONTEXT_KEYWORDS = Set.of(
            "type", "as", "where", "dyn", "file"
    );

    public static final Set<String> BUILTIN_TYPES = Set.of(
            "I8", "I16", "I32", "I64", "I128", "ISize",
            "U8", "U16", "U32", "U64", "U128", "USize",
            "F16", "F32", "F64",
            "Bool", "Char", "String", "Unit",
            "CVoid", "CChar", "CShort", "CUShort", "CInt", "CUInt",
            "CLong", "CULong", "CLongLong", "CULongLong", "CSize", "CSSize",
            "Ptr", "CFunc", "Array", "List", "Slice", "Seq", "Map", "Set",
            "Option", "Result", "StringBuilder", "Task", "Channel",
            "Sender", "Receiver", "Mutex", "Any", "TypeInfo"
    );

    private LinTokenTypes() {
    }
}
