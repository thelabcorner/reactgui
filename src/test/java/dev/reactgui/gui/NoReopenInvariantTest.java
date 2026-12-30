package dev.reactgui.gui;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * No-reopen invariant (contracts/api-v1 §2, ADR A10): the flush path must
 * never open/close/resync a view. Enforced two ways:
 * <ol>
 *   <li>structural — {@link SlotWriter} exposes exactly one write method,
 *       so a flush physically cannot reopen;</li>
 *   <li>source scan — reconciler sources contain no open/resync calls
 *       (comments stripped before scanning).</li>
 * </ol>
 */
class NoReopenInvariantTest {

    private static final List<String> RECONCILER_SOURCES = List.of(
            "SlotSpec.java", "Binding.java", "RenderPlan.java", "SlotPatch.java", "Patch.java",
            "Reconciler.java", "ItemFactory.java", "SlotWriter.java", "ViewKey.java",
            "ViewPatchCache.java", "FlushResult.java", "TickBatcher.java");

    @Test
    void slotWriterHasExactlyOneWriteMethod() {
        List<Method> methods = Arrays.stream(SlotWriter.class.getDeclaredMethods())
                .filter(m -> !m.isSynthetic())
                .filter(m -> !m.isDefault() || m.getName().equals("setItem"))
                .toList();
        // static factory `inventory(...)` is construction, not a write op
        List<Method> writes = methods.stream()
                .filter(m -> !java.lang.reflect.Modifier.isStatic(m.getModifiers()))
                .toList();
        assertEquals(1, writes.size(), "SlotWriter must expose exactly one instance write method");
        assertEquals("setItem", writes.get(0).getName());
    }

    @Test
    void reconcilerSourcesNeverOpenOrResync() throws IOException {
        Path guiDir = Path.of("src/main/java/dev/reactgui/gui");
        assertTrue(Files.isDirectory(guiDir), "gui source dir missing: " + guiDir.toAbsolutePath());
        for (String file : RECONCILER_SOURCES) {
            Path path = guiDir.resolve(file);
            if (!Files.exists(path)) continue; // canonical types may live in dev.reactgui root
            String source = Files.readString(path);
            String stripped = stripComments(source);
            assertFalse(stripped.contains(".openInventory("), file + " must never open a view");
            assertFalse(stripped.contains(".updateInventory("), file + " must never resync the whole view");
            assertFalse(stripped.contains(".closeInventory("), file + " must never close a view");
        }
        // Canonical plan/spec/binding types live one package up; scan those too.
        Path rootDir = Path.of("src/main/java/dev/reactgui");
        for (String file : List.of("SlotSpec.java", "RenderPlan.java", "Binding.java")) {
            Path path = rootDir.resolve(file);
            assertTrue(Files.exists(path), "canonical type missing: " + path);
            String stripped = stripComments(Files.readString(path));
            assertFalse(stripped.contains(".openInventory("), file + " must never open a view");
            assertFalse(stripped.contains(".updateInventory("), file + " must never resync the whole view");
        }
    }

    private static String stripComments(String source) {
        String noBlock = source.replaceAll("(?s)/\\*.*?\\*/", " ");
        StringBuilder out = new StringBuilder(noBlock.length());
        for (String line : noBlock.split("\n", -1)) {
            int idx = line.indexOf("//");
            out.append(idx >= 0 ? line.substring(0, idx) : line).append('\n');
        }
        return out.toString();
    }
}
