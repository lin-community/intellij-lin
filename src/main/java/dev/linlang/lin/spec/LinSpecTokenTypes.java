package dev.linlang.lin.spec;

import com.intellij.psi.tree.IElementType;

import java.util.Set;

/**
 * Token types and keyword/capability tables for {@code .lins} (Lin Spec) files,
 * aligned with {@code linlang-dev/lin} {@code editors/vscode/syntaxes/lins.tmLanguage.json}.
 */
public final class LinSpecTokenTypes {

    public static final IElementType SPEC_KEYWORD = new LinSpecTokenType("SPEC_KEYWORD");
    public static final IElementType SPEC_CAPABILITY = new LinSpecTokenType("SPEC_CAPABILITY");

    /** Contract and declaration keywords specific to {@code .lins} specification files. */
    public static final Set<String> SPEC_KEYWORDS = Set.of(
            "spec", "module", "policy", "domain", "requires", "ensures",
            "examples", "actions", "instantiate", "forbid", "allow", "init",
            "state", "initial", "terminal", "when", "where", "call", "old",
            "machine", "invariant", "gen"
    );

    /** Policy capability identifiers used in {@code forbid} / {@code allow} clauses. */
    public static final Set<String> SPEC_CAPABILITIES = Set.of(
            "unsafe", "alloc", "blocking", "fs", "net", "process", "threads", "gc"
    );

    private LinSpecTokenTypes() {
    }
}
