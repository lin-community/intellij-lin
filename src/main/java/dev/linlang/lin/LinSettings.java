package dev.linlang.lin;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

@State(name = "LinSettings", storages = @Storage("lin.xml"))
public final class LinSettings implements PersistentStateComponent<LinSettings.State> {

    public static final class State {
        public String executablePath = "";
    }

    private State state = new State();

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State state) {
        State normalized = new State();
        normalized.executablePath = state.executablePath == null ? "" : state.executablePath;
        this.state = normalized;
    }

    public static @NotNull LinSettings getInstance() {
        return ApplicationManager.getApplication().getService(LinSettings.class);
    }
}
