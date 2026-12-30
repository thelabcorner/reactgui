package dev.reactgui.example;

import java.util.List;

/**
 * Async list load states (contract S1 Resource): skeleton renders synchronously,
 * loader publishes off-thread, stale completions (older generation) are dropped
 * by the runtime — never by per-screen identity checks.
 */
public sealed interface LoadState<T> {

    record Loading<T>() implements LoadState<T> {}

    record Ready<T>(List<T> rows, int totalItems) implements LoadState<T> {
        public Ready {
            rows = rows == null ? List.of() : List.copyOf(rows);
            totalItems = Math.max(rows.size(), totalItems);
        }
    }

    record Error<T>(String message) implements LoadState<T> {}

    static <T> LoadState<T> loading() { return new Loading<>(); }
    static <T> LoadState<T> ready(List<T> rows, int totalItems) { return new Ready<>(rows, totalItems); }
    static <T> LoadState<T> error(String message) { return new Error<>(message); }
}
