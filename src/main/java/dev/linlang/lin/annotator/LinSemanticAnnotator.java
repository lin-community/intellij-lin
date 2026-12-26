package dev.linlang.lin.annotator;

import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.redhat.devtools.lsp4ij.LanguageServerManager;
import com.redhat.devtools.lsp4ij.ServerStatus;
import dev.linlang.lin.LinExecutable;
import dev.linlang.lin.highlight.LinTextAttributes;
import dev.linlang.lin.navigation.LinModuleResolver;
import dev.linlang.lin.psi.LinFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Native semantic annotator for Lin:
 * <ul>
 *   <li>Contextual keywords, attributes, implicit enum variants, declarations, calls vs fields, loop labels, params, {@code var} vs {@code let}</li>
 *   <li>Unused {@code import} and selective import items with {@link RemoveUnusedImportQuickFix} (conservatively preserving extension-method imports)</li>
 *   <li>Conservative cross-file unused private top-level functions and constants (up to 128 sibling {@code .lin} files)</li>
 *   <li>Offline fallback for unused local {@code let}/{@code var} ONLY when {@code linLsp} is not {@code ServerStatus.started}</li>
 * </ul>
 */
public final class LinSemanticAnnotator implements Annotator, DumbAware {

    private static final int MAX_SIBLING_FILES = 128;

    private record CachedBundle(
            @NotNull LinAnalysis.AnalysisResult withOfflineLocals,
            @NotNull LinAnalysis.AnalysisResult lspActive
    ) {
    }

    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        if (!(element instanceof LinFile file)) {
            return;
        }
        CachedBundle bundle = CachedValuesManager.getCachedValue(file, () -> {
            CachedBundle computed = computeBundle(file);
            return CachedValueProvider.Result.create(computed, file, PsiModificationTracker.MODIFICATION_COUNT);
        });
        LinAnalysis.AnalysisResult result = isLspStarted(file.getProject())
                ? bundle.lspActive()
                : bundle.withOfflineLocals();

        int maxLen = file.getTextLength();

        for (LinAnalysis.HighlightSpan span : result.highlights()) {
            if (span.start() < 0 || span.end() > maxLen || span.end() <= span.start()) {
                continue;
            }
            TextAttributesKey key = mapHighlightKey(span.kind());
            if (key != null) {
                holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                        .range(new TextRange(span.start(), span.end()))
                        .textAttributes(key)
                        .create();
            }
        }

        for (LinAnalysis.UnusedImportSpan imp : result.unusedImports()) {
            if (imp.start() < 0 || imp.end() > maxLen || imp.end() <= imp.start()) {
                continue;
            }
            holder.newAnnotation(HighlightSeverity.WEAK_WARNING, imp.message())
                    .range(new TextRange(imp.start(), imp.end()))
                    .highlightType(ProblemHighlightType.LIKE_UNUSED_SYMBOL)
                    .withFix(new RemoveUnusedImportQuickFix(imp.removeStart(), imp.removeEnd(), imp.kind()))
                    .create();
        }

        for (LinAnalysis.UnusedDeclSpan decl : result.unusedDecls()) {
            if (decl.start() < 0 || decl.end() > maxLen || decl.end() <= decl.start()) {
                continue;
            }
            holder.newAnnotation(HighlightSeverity.WEAK_WARNING, decl.message())
                    .range(new TextRange(decl.start(), decl.end()))
                    .highlightType(ProblemHighlightType.LIKE_UNUSED_SYMBOL)
                    .create();
        }

        for (LinAnalysis.UnusedLocalSpan local : result.unusedLocals()) {
            if (local.start() < 0 || local.end() > maxLen || local.end() <= local.start()) {
                continue;
            }
            holder.newAnnotation(HighlightSeverity.WEAK_WARNING, local.message())
                    .range(new TextRange(local.start(), local.end()))
                    .highlightType(ProblemHighlightType.LIKE_UNUSED_SYMBOL)
                    .create();
        }
    }

    private static @NotNull CachedBundle computeBundle(@NotNull PsiFile file) {
        CharSequence text = file.getText();
        VirtualFile vf = file.getVirtualFile();
        Set<String> externalRefs = new HashSet<>();
        boolean skipCrossFile = true;
        Function<String, Set<String>> extMethodsProvider = null;

        if (vf != null && vf.isInLocalFileSystem()) {
            Path currentPath = Paths.get(vf.getPath());
            Path dir = currentPath.getParent();
            if (dir != null && Files.isDirectory(dir)) {
                skipCrossFile = collectSiblingRefs(dir, currentPath, externalRefs);
            }
            String exe = safeResolveExe(file.getProject());
            String linHome = System.getenv("LIN_HOME");
            String userHome = System.getProperty("user.home");
            Map<String, Set<String>> cache = new HashMap<>();
            extMethodsProvider = modPath -> cache.computeIfAbsent(modPath, mp -> {
                LinModuleResolver.ResolvedTarget target = LinModuleResolver.resolveImport(currentPath, mp, exe, linHome, userHome);
                if (target == null) {
                    return Set.of();
                }
                Path dirOrFile = target.path();
                if (Files.isRegularFile(dirOrFile) && dirOrFile.getParent() != null) {
                    dirOrFile = dirOrFile.getParent();
                }
                return LinModuleResolver.collectExtensionMethods(dirOrFile);
            });
        }

        LinAnalysis.AnalysisResult withOffline = LinAnalysis.analyze(text, externalRefs, skipCrossFile, true, extMethodsProvider);
        LinAnalysis.AnalysisResult lspActive = new LinAnalysis.AnalysisResult(
                withOffline.highlights(),
                withOffline.unusedImports(),
                withOffline.unusedDecls(),
                List.of()
        );
        return new CachedBundle(withOffline, lspActive);
    }

    /**
     * Scans sibling {@code .lin} files in {@code dir} (including {@code *_test.lin}) up to {@link #MAX_SIBLING_FILES}.
     * Returns {@code true} when cross-file checking should be skipped (directory too large or unreadable).
     */
    private static boolean collectSiblingRefs(@NotNull Path dir, @NotNull Path currentPath, @NotNull Set<String> out) {
        List<Path> files;
        try (Stream<Path> stream = Files.list(dir)) {
            files = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".lin"))
                    .toList();
        } catch (IOException ignored) {
            return true;
        }
        if (files.size() > MAX_SIBLING_FILES) {
            return true;
        }
        for (Path p : files) {
            if (p.equals(currentPath)) {
                continue;
            }
            try {
                String content = Files.readString(p, StandardCharsets.UTF_8);
                out.addAll(LinAnalysis.collectIdentifierReferences(content));
            } catch (IOException ignored) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLspStarted(@NotNull Project project) {
        try {
            return LanguageServerManager.getInstance(project).getServerStatus("linLsp") == ServerStatus.started;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static @Nullable String safeResolveExe(@NotNull Project project) {
        try {
            return LinExecutable.resolve(project);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static @Nullable TextAttributesKey mapHighlightKey(@NotNull LinAnalysis.HighlightKind kind) {
        return switch (kind) {
            case KEYWORD -> LinTextAttributes.KEYWORD;
            case ATTRIBUTE -> LinTextAttributes.ATTRIBUTE;
            case TYPE_NAME -> LinTextAttributes.TYPE_NAME;
            case ENUM_VARIANT -> LinTextAttributes.ENUM_VARIANT;
            case FUNCTION_DECL -> LinTextAttributes.FUNCTION_DECL;
            case FUNCTION_CALL -> LinTextAttributes.FUNCTION_CALL;
            case CONST -> LinTextAttributes.CONST;
            case PARAMETER -> LinTextAttributes.PARAMETER;
            case LOCAL_VAR -> LinTextAttributes.LOCAL_VAR;
            case MUTABLE_VAR -> LinTextAttributes.MUTABLE_VAR;
            case FIELD -> LinTextAttributes.FIELD;
            case LABEL -> LinTextAttributes.LABEL;
            case ASM_OPTION -> LinTextAttributes.ASM_OPTION;
        };
    }
}
