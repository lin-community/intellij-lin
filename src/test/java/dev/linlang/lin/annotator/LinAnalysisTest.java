package dev.linlang.lin.annotator;

import org.junit.Test;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class LinAnalysisTest {

    private static List<LinAnalysis.HighlightSpan> spansOf(LinAnalysis.AnalysisResult r, String src, String snippet) {
        int start = src.indexOf(snippet);
        assertTrue("Snippet not found: " + snippet, start >= 0);
        int end = start + snippet.length();
        return r.highlights().stream().filter(s -> s.start() == start && s.end() == end).toList();
    }

    @Test
    public void varVsLetWithLexicalShadowing() {
        String src = """
                fun Demo() {
                    var count = 1
                    {
                        let count = 2
                        Println(count)
                    }
                    count = 3
                }
                """;
        var res = LinAnalysis.analyze(src);

        int innerRef = src.indexOf("count", src.indexOf("Println("));
        int outerRef = src.indexOf("count = 3");

        assertTrue(res.highlights().stream().anyMatch(
                s -> s.start() == innerRef && s.kind() == LinAnalysis.HighlightKind.LOCAL_VAR));
        assertTrue(res.highlights().stream().anyMatch(
                s -> s.start() == outerRef && s.kind() == LinAnalysis.HighlightKind.MUTABLE_VAR));
    }

    @Test
    public void unusedImportsSelectiveItemsAndExtensionMethodPreservation() {
        String src = """
                import std.os
                import std.fs
                import std.fmt { Sprintf; UnusedSym as UnusedAlias }
                import my.ext

                fun Main() {
                    let _ = os.Args()
                    let s = Sprintf("hi")
                    let _ = s.Format()
                }
                """;
        var res = LinAnalysis.analyze(
                src,
                Set.of(),
                false,
                false,
                mod -> "my.ext".equals(mod) ? Set.of("Format") : Set.of()
        );

        List<String> unusedMods = res.unusedImports().stream()
                .map(LinAnalysis.UnusedImportSpan::symbolName)
                .toList();
        assertTrue("std.fs should be unused: " + unusedMods, unusedMods.contains("fs"));
        assertTrue("UnusedAlias should be unused: " + unusedMods, unusedMods.contains("UnusedAlias"));
        assertEquals(2, unusedMods.size());

        // Check quick-fix removal deletes std.fs cleanly
        var fsUnused = res.unusedImports().stream()
                .filter(u -> "fs".equals(u.symbolName()))
                .findFirst().orElseThrow();
        assertEquals("import std.fs\n", src.substring(fsUnused.removeStart(), fsUnused.removeEnd()));
    }

    @Test
    public void crossFilePrivateUnusedAndExemptions() {
        String src = """
                fun Main() {}
                pub fun PubFn() {}
                internal fun InternalFn() {}
                fun _Ignored() {}
                @Test
                fun TestCase() {}
                @Bench
                fun BenchCase() {}
                @Export
                fun Exported() {}
                fun UsedInSibling() {}
                fun TrulyUnused() {}
                const USED_CONST = 1
                const DEAD_CONST = 2
                """;
        var res = LinAnalysis.analyze(src, Set.of("UsedInSibling", "USED_CONST"), false, false, null);
        List<String> names = res.unusedDecls().stream().map(LinAnalysis.UnusedDeclSpan::name).toList();
        assertEquals(List.of("TrulyUnused", "DEAD_CONST"), names);

        // When skipCrossFile is true (> 128 siblings), emit 0 unused private decls
        var skipped = LinAnalysis.analyze(src, Set.of(), true, false, null);
        assertTrue(skipped.unusedDecls().isEmpty());
    }

    @Test
    public void offlineUnusedLocalFallbackRespectsPrefixAndInterpolation() {
        String src = """
                fun Demo() {
                    let _ignored = 1
                    let usedInterp = 2
                    let deadLocal = 3
                    let _ = "${usedInterp}"
                }
                """;
        var offline = LinAnalysis.analyze(src, Set.of(), false, true, null);
        assertEquals(List.of("deadLocal"), offline.unusedLocals().stream().map(LinAnalysis.UnusedLocalSpan::name).toList());

        var lspActive = LinAnalysis.analyze(src, Set.of(), false, false, null);
        assertTrue(lspActive.unusedLocals().isEmpty());
    }

    @Test
    public void contextualKeywordsAttributesVariantsLabelsAndCalls() {
        String src = """
                @file:NoGC
                type Alias = I64
                fun Run() {
                    let v = .Some(1)
                    outer: for i in 0..3 {
                        if i == 1 { break outer }
                    }
                    let x = v.Field
                    let _ = Helper(x)
                }
                """;
        var res = LinAnalysis.analyze(src);
        assertTrue(spansOf(res, src, "file").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.KEYWORD));
        assertTrue(spansOf(res, src, "NoGC").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.ATTRIBUTE));
        assertTrue(spansOf(res, src, "type").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.KEYWORD));
        assertTrue(spansOf(res, src, "Alias").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.TYPE_NAME));
        assertTrue(spansOf(res, src, "Some").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.ENUM_VARIANT));
        assertTrue(spansOf(res, src, "outer").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.LABEL));
        assertTrue(spansOf(res, src, "Field").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.FIELD));
        assertTrue(spansOf(res, src, "Helper").stream().anyMatch(s -> s.kind() == LinAnalysis.HighlightKind.FUNCTION_CALL));
    }
}
