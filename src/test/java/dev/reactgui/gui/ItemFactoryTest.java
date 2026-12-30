package dev.reactgui.gui;

import dev.reactgui.SlotSpec;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Memoization: equal specs build once; the cloner runs per render so
 * production callers always receive a fresh {@code clone()} (the headless
 * cloner here is identity — verified limitation documented in TestTokens;
 * real clone semantics run only on a live server).
 */
class ItemFactoryTest {

    @Test
    void equalSpecsBuildOnceAndClonePerRender() {
        TestTokens.CountingFactory counting = new TestTokens.CountingFactory();
        SlotSpec a = new SlotSpec("board:7", Material.PAPER, 7, null,
                java.util.List.of(), null, null, false, java.util.Set.of(), null);
        SlotSpec b = new SlotSpec("board:7", Material.PAPER, 7, null,
                java.util.List.of(), null, null, false, java.util.Set.of(), null);
        assertEquals(a, b);

        var first = counting.factory.render(a);
        var second = counting.factory.render(b);
        assertEquals(1, counting.builds.get(), "equal specs must build once");
        assertEquals(1, counting.factory.buildCount());
        assertEquals(2, counting.clones.get(), "cloner must run per render (clone-on-return)");
        assertSame(first, second, "identity test cloner returns the prototype token");
        assertEquals(a, counting.specByToken.get(first));
    }

    @Test
    void cacheIsBoundedLru() {
        TestTokens.CountingFactory counting = new TestTokens.CountingFactory();
        for (int i = 0; i < 600; i++) {
            counting.factory.render(new SlotSpec("k" + i, Material.PAPER));
        }
        assertEquals(600, counting.builds.get());
        assertTrue(counting.factory.cacheSize() <= 512,
                "cache must stay bounded, was " + counting.factory.cacheSize());
    }

    @Test
    void distinctSpecsBuildSeparately() {
        TestTokens.CountingFactory counting = new TestTokens.CountingFactory();
        counting.factory.render(new SlotSpec("k1", Material.PAPER));
        counting.factory.render(new SlotSpec("k2", Material.PAPER));
        counting.factory.render(new SlotSpec("k1", Material.PAPER, 2, null,
                java.util.List.of(), null, null, false, java.util.Set.of(), null));
        assertEquals(3, counting.builds.get());
        assertEquals(3, counting.factory.cacheSize());
    }
}
