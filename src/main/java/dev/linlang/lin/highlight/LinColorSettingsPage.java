package dev.linlang.lin.highlight;

import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.options.colors.AttributesDescriptor;
import com.intellij.openapi.options.colors.ColorDescriptor;
import com.intellij.openapi.options.colors.ColorSettingsPage;
import dev.linlang.lin.LinIcons;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.Map;

public final class LinColorSettingsPage implements ColorSettingsPage {

    private static final AttributesDescriptor[] DESCRIPTORS = new AttributesDescriptor[]{
            new AttributesDescriptor("Keyword", LinTextAttributes.KEYWORD),
            new AttributesDescriptor("Comments//Line comment", LinTextAttributes.LINE_COMMENT),
            new AttributesDescriptor("Comments//Block comment", LinTextAttributes.BLOCK_COMMENT),
            new AttributesDescriptor("Comments//Doc comment", LinTextAttributes.DOC_COMMENT),
            new AttributesDescriptor("Literals//String", LinTextAttributes.STRING),
            new AttributesDescriptor("Literals//String escape", LinTextAttributes.STRING_ESCAPE),
            new AttributesDescriptor("Literals//Interpolation braces", LinTextAttributes.INTERPOLATION),
            new AttributesDescriptor("Literals//Number", LinTextAttributes.NUMBER),
            new AttributesDescriptor("Literals//Boolean", LinTextAttributes.BOOLEAN),
            new AttributesDescriptor("Operators & punctuation//Operator", LinTextAttributes.OPERATOR),
            new AttributesDescriptor("Operators & punctuation//Braces", LinTextAttributes.BRACES),
            new AttributesDescriptor("Operators & punctuation//Parentheses", LinTextAttributes.PARENTHESES),
            new AttributesDescriptor("Operators & punctuation//Brackets", LinTextAttributes.BRACKETS),
            new AttributesDescriptor("Attribute", LinTextAttributes.ATTRIBUTE),
            new AttributesDescriptor("Types//Built-in type", LinTextAttributes.BUILTIN_TYPE),
            new AttributesDescriptor("Types//Type / Struct / Enum / Trait", LinTextAttributes.TYPE_NAME),
            new AttributesDescriptor("Types//Enum variant", LinTextAttributes.ENUM_VARIANT),
            new AttributesDescriptor("Declarations//Function declaration", LinTextAttributes.FUNCTION_DECL),
            new AttributesDescriptor("Declarations//Function or method call", LinTextAttributes.FUNCTION_CALL),
            new AttributesDescriptor("Declarations//Constant", LinTextAttributes.CONST),
            new AttributesDescriptor("Variables//Parameter", LinTextAttributes.PARAMETER),
            new AttributesDescriptor("Variables//Immutable variable (let)", LinTextAttributes.LOCAL_VAR),
            new AttributesDescriptor("Variables//Mutable variable (var)", LinTextAttributes.MUTABLE_VAR),
            new AttributesDescriptor("Variables//Struct field", LinTextAttributes.FIELD),
            new AttributesDescriptor("Loop label", LinTextAttributes.LABEL),
            new AttributesDescriptor("Assembly//Mnemonic", LinTextAttributes.ASM_MNEMONIC),
            new AttributesDescriptor("Assembly//Directive", LinTextAttributes.ASM_DIRECTIVE),
            new AttributesDescriptor("Assembly//Register", LinTextAttributes.ASM_REGISTER),
            new AttributesDescriptor("Assembly//Label", LinTextAttributes.ASM_LABEL),
            new AttributesDescriptor("Assembly//Option", LinTextAttributes.ASM_OPTION),
            new AttributesDescriptor("Diagnostics//Unused symbol", LinTextAttributes.UNUSED),
            new AttributesDescriptor("Diagnostics//Deprecated symbol", LinTextAttributes.DEPRECATED),
            new AttributesDescriptor("Bad character", LinTextAttributes.BAD_CHARACTER)
    };

    private static final Map<String, TextAttributesKey> TAG_MAP = Map.ofEntries(
            Map.entry("kw", LinTextAttributes.KEYWORD),
            Map.entry("attr", LinTextAttributes.ATTRIBUTE),
            Map.entry("ty", LinTextAttributes.TYPE_NAME),
            Map.entry("var_enum", LinTextAttributes.ENUM_VARIANT),
            Map.entry("fndecl", LinTextAttributes.FUNCTION_DECL),
            Map.entry("fncall", LinTextAttributes.FUNCTION_CALL),
            Map.entry("const", LinTextAttributes.CONST),
            Map.entry("param", LinTextAttributes.PARAMETER),
            Map.entry("let", LinTextAttributes.LOCAL_VAR),
            Map.entry("mvar", LinTextAttributes.MUTABLE_VAR),
            Map.entry("field", LinTextAttributes.FIELD),
            Map.entry("lbl", LinTextAttributes.LABEL),
            Map.entry("asmopt", LinTextAttributes.ASM_OPTION),
            Map.entry("unused", LinTextAttributes.UNUSED),
            Map.entry("dep", LinTextAttributes.DEPRECATED)
    );

    @Override
    public @Nullable Icon getIcon() {
        return LinIcons.FILE;
    }

    @Override
    public @NotNull SyntaxHighlighter getHighlighter() {
        return new LinSyntaxHighlighter();
    }

    @Override
    public @NotNull String getDemoText() {
        return """
                //! Lin 0.21.0 syntax & sugar showcase
                <attr>@file:When</attr>(BuildTarget.HAS_THREADS)

                import std.os
                import <unused>std.fs</unused>

                <kw>type</kw> <ty>Bytes</ty> = Slice[U8]
                const <const>LIMIT</const>: I64 = 1_024

                /// A 2D point struct
                /* Nested /* block comment */ still valid */
                pub struct <ty>Point</ty> {
                    pub <field>x</field>: F16
                    pub <field>y</field>: F16
                }

                pub enum <ty>Outcome</ty> {
                    <var_enum>Ok</var_enum>(I128)
                    <var_enum>Err</var_enum>(String)
                }

                def <ty>Point</ty> {
                    pub fun <fndecl>New</fndecl>(<param>x</param>: F16, <param>y</param>: F16) -> Self {
                        .{ <field>x</field>: <param>x</param>; <field>y</field>: <param>y</param> }
                    }
                }

                <attr>@Test</attr>
                fun <fndecl>Demo</fndecl>() {
                    let <let>pt</let> = <ty>Point</ty>.<fncall>New</fncall>(1.0f16, 2.0f16)
                    var <mvar>sum</mvar>: I128 = 0i128
                    <lbl>outer</lbl>: for i in 0..10 {
                        if i == 5 { break <lbl>outer</lbl> }
                        <mvar>sum</mvar> += i as I128
                    }
                    let <let>msg</let> = #"sum = $#{<mvar>sum</mvar>}, pt = (${<let>pt</let>.<field>x</field>})"#
                    let <let>tag</let> = b"LIN\\x01"
                    let <let>res</let>: <ty>Outcome</ty> = <var_enum>.Ok</var_enum>(<mvar>sum</mvar>)
                    let <let>out</let> = asm (<var_enum>.Pure</var_enum>, out <let>res</let>) {
                        mov rax, ${<mvar>sum</mvar>}
                    }
                    _ = (<let>msg</let>, <let>tag</let>, <let>res</let>, <let>out</let>, <fncall>Println</fncall>(<let>msg</let>))
                    let <let>half</let> = 0x1.8p-1f32
                    let <let>v</let> = <let>half</let> as F64
                    _ = <dep>Legacy</dep>(<let>v</let>)
                }
                """;
    }

    @Override
    public @Nullable Map<String, TextAttributesKey> getAdditionalHighlightingTagToDescriptorMap() {
        return TAG_MAP;
    }

    @Override
    public AttributesDescriptor @NotNull [] getAttributeDescriptors() {
        return DESCRIPTORS;
    }

    @Override
    public ColorDescriptor @NotNull [] getColorDescriptors() {
        return ColorDescriptor.EMPTY_ARRAY;
    }

    @Override
    public @NotNull String getDisplayName() {
        return "Lin";
    }
}
