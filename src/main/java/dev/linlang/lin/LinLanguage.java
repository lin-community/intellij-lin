package dev.linlang.lin;

import com.intellij.lang.Language;

public final class LinLanguage extends Language {

    public static final LinLanguage INSTANCE = new LinLanguage();

    private LinLanguage() {
        super("Lin");
    }
}
