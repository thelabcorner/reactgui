package dev.reactgui.gui;

import dev.reactgui.SlotSpec;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §5 factory contract (items lane flag, impl/items v2): every rendered item
 * carries PDC {@code ICON_MARK = (byte) 1}, and the default-10 hide-extras
 * set fully maps to 26.3 data-component types. Headless limits: the real
 * builder needs a server registry, so application is proven via a recording
 * stack subclass + proxy PDC, and builder wiring via source scan.
 */
class ItemFactoryContractTest {

    /** Records editPersistentDataContainer calls without touching a delegate. */
    static final class RecordingStack extends ItemStack {
        static volatile Consumer<PersistentDataContainer> captured;

        @Override
        public boolean editPersistentDataContainer(Consumer<PersistentDataContainer> editor) {
            captured = editor;
            return true;
        }
    }

    @Test
    void defaultHideExtrasFullyMapToComponentTypes() throws Exception {
        assertEquals(10, SlotSpec.DEFAULT_HIDE_EXTRAS.size());
        // Runtime probe impossible headless: DataComponentTypes <clinit> needs a server
        // RegistryAccess (verified). Compile resolution already proves all 10 fields
        // exist on 26.3; assert the switch maps every default name to its field.
        String source = Files.readString(Path.of("src/main/java/dev/reactgui/gui/ItemFactory.java"));
        for (String name : SlotSpec.DEFAULT_HIDE_EXTRAS) {
            assertTrue(source.contains("\"" + name + "\""), "switch case missing: " + name);
            assertTrue(source.contains("DataComponentTypes." + name), "field mapping missing: " + name);
        }
    }

    @Test
    void iconMarkStampsByteOneViaPdc() {
        RecordingStack.captured = null;
        RecordingStack stack = TestTokens.allocate(RecordingStack.class);
        assertTrue(ItemFactory.applyIconMark(stack));
        assertNotNull(RecordingStack.captured, "applyIconMark must go through editPersistentDataContainer");
        assertEquals("reactgui:icon_mark", ItemFactory.ICON_MARK.toString());

        List<Object[]> sets = new ArrayList<>();
        PersistentDataContainer fakePdc = (PersistentDataContainer) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{PersistentDataContainer.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("set")) sets.add(args);
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    return null;
                });
        RecordingStack.captured.accept(fakePdc);
        assertEquals(1, sets.size());
        assertEquals(ItemFactory.ICON_MARK, sets.get(0)[0]);
        assertSame(PersistentDataType.BYTE, sets.get(0)[1]);
        assertEquals((byte) 1, sets.get(0)[2]);
    }

    @Test
    void builderWiresIconMarkOnEveryBuild() throws Exception {
        String source = Files.readString(Path.of("src/main/java/dev/reactgui/gui/ItemFactory.java"));
        assertTrue(source.contains("applyIconMark(stack);"), "builder must stamp the marker");
        assertTrue(source.contains("PersistentDataType.BYTE"), "marker value must be a byte");
        assertTrue(source.contains("reactgui:icon_mark"), "marker key must be reactgui:icon_mark");
        // referenced key type is the Bukkit PDC key, not a plugin-string
        assertEquals(NamespacedKey.class, ItemFactory.ICON_MARK.getClass());
    }
}
