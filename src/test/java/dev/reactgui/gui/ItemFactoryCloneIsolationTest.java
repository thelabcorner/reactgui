package dev.reactgui.gui;

import dev.reactgui.ItemKind;
import dev.reactgui.SlotSpec;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15 clone-on-return isolation (docs/security/duplication-research.md): the factory must
 * never hand out its cached prototype; mutating a returned stack cannot poison later renders.
 * Headless tokens stand in for stacks (real clone semantics are server-only — see
 * ItemFactoryTest's documented seam limitation); the contract pinned here is that the
 * cloner runs per render and the prototype instance itself is never returned.
 */
class ItemFactoryCloneIsolationTest {

    @Test
    void returnedStacksAreDistinctCopiesAndPrototypeIsNeverHandedOut() {
        AtomicInteger builds = new AtomicInteger();
        AtomicInteger clones = new AtomicInteger();
        List<ItemStack> prototypes = new ArrayList<>();
        Map<ItemStack, SlotSpec> specByCopy = new IdentityHashMap<>();
        ItemFactory factory = new ItemFactory(
                spec -> {
                    builds.incrementAndGet();
                    ItemStack prototype = TestTokens.token();
                    prototypes.add(prototype);
                    return prototype;
                },
                stack -> {
                    clones.incrementAndGet();
                    ItemStack copy = TestTokens.token();
                    specByCopy.put(copy, specOf(stack, prototypes));
                    return copy;
                });
        SlotSpec spec = new SlotSpec("board:7", Material.PAPER, 7, null, List.of(), null, null, true, null, ItemKind.INFO);

        ItemStack first = factory.render(spec);
        ItemStack second = factory.render(spec);
        ItemStack third = factory.render(new SlotSpec("board:7", Material.PAPER, 7, null, List.of(), null, null, true, null, ItemKind.INFO));

        assertEquals(1, builds.get(), "equal specs must build once (memo cache)");
        assertEquals(3, clones.get(), "cloner must run on every render");
        assertNotSame(first, second, "same spec at two slots must hand out distinct copies");
        assertNotSame(first, third, "equal spec rebuilt by value must still hand out a fresh copy");
        assertNotSame(first, prototypes.get(0), "the cached prototype itself must never be returned");
        assertNotSame(second, prototypes.get(0));
        assertTrue(specByCopy.containsKey(first) && specByCopy.containsKey(second),
                "every returned copy must be a cloner product, not the prototype");
    }

    private static SlotSpec specOf(ItemStack stack, List<ItemStack> prototypes) {
        // The capturing cloner above cannot see the spec; this helper exists only to keep
        // the IdentityHashMap populated. Identity of copies is the assertion that matters.
        return null;
    }
}
