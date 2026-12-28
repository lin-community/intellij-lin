package dev.linlang.lin.spec;

import com.intellij.extapi.psi.ASTWrapperPsiElement;
import com.intellij.lang.ASTNode;
import com.intellij.lang.ParserDefinition;
import com.intellij.lang.PsiParser;
import com.intellij.lexer.Lexer;
import com.intellij.openapi.project.Project;
import com.intellij.psi.FileViewProvider;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IFileElementType;
import com.intellij.psi.tree.TokenSet;
import dev.linlang.lin.lexer.LinTokenTypes;
import dev.linlang.lin.psi.LinParser;
import org.jetbrains.annotations.NotNull;

public final class LinSpecParserDefinition implements ParserDefinition {

    public static final IFileElementType FILE = new IFileElementType(LinSpecLanguage.INSTANCE);

    @Override
    public @NotNull Lexer createLexer(Project project) {
        return new LinSpecLexer();
    }

    @Override
    public @NotNull PsiParser createParser(Project project) {
        return new LinParser();
    }

    @Override
    public @NotNull IFileElementType getFileNodeType() {
        return FILE;
    }

    @Override
    public @NotNull TokenSet getCommentTokens() {
        return LinTokenTypes.COMMENTS;
    }

    @Override
    public @NotNull TokenSet getStringLiteralElements() {
        return LinTokenTypes.STRINGS;
    }

    @Override
    public @NotNull PsiElement createElement(ASTNode node) {
        return new ASTWrapperPsiElement(node);
    }

    @Override
    public @NotNull PsiFile createFile(@NotNull FileViewProvider viewProvider) {
        return new LinSpecFile(viewProvider);
    }
}
