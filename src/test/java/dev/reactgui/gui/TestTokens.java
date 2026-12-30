package dev.reactgui.gui;

import dev.reactgui.SlotSpec;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.inventory.ItemStack;
import sun.misc.Unsafe;

/**
 * Headless stack tokens for unit tests. Paper 26.3 {@code new ItemStack(...)}
 * requires a server {@code RegistryAccess} (verified: headless ctor throws
 * "No RegistryAccess implementation found"), so tests allocate uninitialized
 * {@link ItemStack} instances purely as identity tokens and record which
 * spec each token was built from. Production code never sees these.
 */
final class TestTokens {

    private static final Unsafe UNSAFE = loadUnsafe();

    private static Unsafe loadUnsafe() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unsafe unavailable in test runtime", e);
        }
    }

    static ItemStack token() {
        return allocate(ItemStack.class);
    }

    static <T> T allocate(Class<T> type) {
        try {
            return (T) UNSAFE.allocateInstance(type);
        } catch (InstantiationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Counting builder + identity cloner wired into a real {@link ItemFactory}. */
    static final class CountingFactory {
        final AtomicInteger builds = new AtomicInteger();
        final AtomicInteger clones = new AtomicInteger();
        final List<SlotSpec> builtSpecs = new ArrayList<>();
        final Map<ItemStack, SlotSpec> specByToken = new IdentityHashMap<>();
        final ItemFactory factory = new ItemFactory(
                spec -> {
                    builds.incrementAndGet();
                    builtSpecs.add(spec);
                    ItemStack token = token();
                    specByToken.put(token, spec);
                    return token;
                },
                stack -> {
                    clones.incrementAndGet();
                    return stack; // identity: headless tokens have no delegate to clone
                });
    }
}
