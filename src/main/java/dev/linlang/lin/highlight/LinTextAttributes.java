package dev.linlang.lin.highlight;

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.HighlighterColors;
import com.intellij.openapi.editor.colors.CodeInsightColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;

import static com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey;

public final class LinTextAttributes {

    public static final TextAttributesKey KEYWORD = createTextAttributesKey(
            "LIN_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD);
    public static final TextAttributesKey LINE_COMMENT = createTextAttributesKey(
            "LIN_LINE_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT);
    public static final TextAttributesKey BLOCK_COMMENT = createTextAttributesKey(
            "LIN_BLOCK_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT);
    public static final TextAttributesKey DOC_COMMENT = createTextAttributesKey(
            "LIN_DOC_COMMENT", DefaultLanguageHighlighterColors.DOC_COMMENT);
    public static final TextAttributesKey STRING = createTextAttributesKey(
            "LIN_STRING", DefaultLanguageHighlighterColors.STRING);
    public static final TextAttributesKey STRING_ESCAPE = createTextAttributesKey(
            "LIN_STRING_ESCAPE", DefaultLanguageHighlighterColors.VALID_STRING_ESCAPE);
    public static final TextAttributesKey INTERPOLATION = createTextAttributesKey(
            "LIN_INTERPOLATION", DefaultLanguageHighlighterColors.OPERATION_SIGN);
    public static final TextAttributesKey NUMBER = createTextAttributesKey(
            "LIN_NUMBER", DefaultLanguageHighlighterColors.NUMBER);
    public static final TextAttributesKey BOOLEAN = createTextAttributesKey(
            "LIN_BOOLEAN", DefaultLanguageHighlighterColors.KEYWORD);
    public static final TextAttributesKey OPERATOR = createTextAttributesKey(
            "LIN_OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN);
    public static final TextAttributesKey BRACES = createTextAttributesKey(
            "LIN_BRACES", DefaultLanguageHighlighterColors.BRACES);
    public static final TextAttributesKey PARENTHESES = createTextAttributesKey(
            "LIN_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES);
    public static final TextAttributesKey BRACKETS = createTextAttributesKey(
            "LIN_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS);
    public static final TextAttributesKey DOT = createTextAttributesKey(
            "LIN_DOT", DefaultLanguageHighlighterColors.DOT);
    public static final TextAttributesKey COMMA = createTextAttributesKey(
            "LIN_COMMA", DefaultLanguageHighlighterColors.COMMA);
    public static final TextAttributesKey SEMICOLON = createTextAttributesKey(
            "LIN_SEMICOLON", DefaultLanguageHighlighterColors.SEMICOLON);
    public static final TextAttributesKey ATTRIBUTE = createTextAttributesKey(
            "LIN_ATTRIBUTE", DefaultLanguageHighlighterColors.METADATA);
    public static final TextAttributesKey BUILTIN_TYPE = createTextAttributesKey(
            "LIN_BUILTIN_TYPE", DefaultLanguageHighlighterColors.PREDEFINED_SYMBOL);
    public static final TextAttributesKey TYPE_NAME = createTextAttributesKey(
            "LIN_TYPE_NAME", DefaultLanguageHighlighterColors.CLASS_NAME);
    public static final TextAttributesKey ENUM_VARIANT = createTextAttributesKey(
            "LIN_ENUM_VARIANT", DefaultLanguageHighlighterColors.CONSTANT);
    public static final TextAttributesKey FUNCTION_DECL = createTextAttributesKey(
            "LIN_FUNCTION_DECL", DefaultLanguageHighlighterColors.FUNCTION_DECLARATION);
    public static final TextAttributesKey FUNCTION_CALL = createTextAttributesKey(
            "LIN_FUNCTION_CALL", DefaultLanguageHighlighterColors.FUNCTION_CALL);
    public static final TextAttributesKey CONST = createTextAttributesKey(
            "LIN_CONST", DefaultLanguageHighlighterColors.CONSTANT);
    public static final TextAttributesKey PARAMETER = createTextAttributesKey(
            "LIN_PARAMETER", DefaultLanguageHighlighterColors.PARAMETER);
    public static final TextAttributesKey LOCAL_VAR = createTextAttributesKey(
            "LIN_LOCAL_VAR", DefaultLanguageHighlighterColors.LOCAL_VARIABLE);
    public static final TextAttributesKey MUTABLE_VAR = createTextAttributesKey(
            "LIN_MUTABLE_VAR", DefaultLanguageHighlighterColors.LOCAL_VARIABLE);
    public static final TextAttributesKey FIELD = createTextAttributesKey(
            "LIN_FIELD", DefaultLanguageHighlighterColors.INSTANCE_FIELD);
    public static final TextAttributesKey LABEL = createTextAttributesKey(
            "LIN_LABEL", DefaultLanguageHighlighterColors.LABEL);
    public static final TextAttributesKey ASM_MNEMONIC = createTextAttributesKey(
            "LIN_ASM_MNEMONIC", DefaultLanguageHighlighterColors.FUNCTION_CALL);
    public static final TextAttributesKey ASM_DIRECTIVE = createTextAttributesKey(
            "LIN_ASM_DIRECTIVE", DefaultLanguageHighlighterColors.METADATA);
    public static final TextAttributesKey ASM_REGISTER = createTextAttributesKey(
            "LIN_ASM_REGISTER", DefaultLanguageHighlighterColors.INSTANCE_FIELD);
    public static final TextAttributesKey ASM_LABEL = createTextAttributesKey(
            "LIN_ASM_LABEL", DefaultLanguageHighlighterColors.LABEL);
    public static final TextAttributesKey ASM_OPTION = createTextAttributesKey(
            "LIN_ASM_OPTION", DefaultLanguageHighlighterColors.CONSTANT);
    public static final TextAttributesKey UNUSED = createTextAttributesKey(
            "LIN_UNUSED", CodeInsightColors.NOT_USED_ELEMENT_ATTRIBUTES);
    public static final TextAttributesKey DEPRECATED = createTextAttributesKey(
            "LIN_DEPRECATED", CodeInsightColors.DEPRECATED_ATTRIBUTES);
    public static final TextAttributesKey BAD_CHARACTER = createTextAttributesKey(
            "LIN_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER);

    private LinTextAttributes() {
    }
}
