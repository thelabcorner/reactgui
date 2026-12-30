package dev.reactgui.gui;

import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Performance smoke vs the §2/§9 budget: build+render &le;1 ms per 54-slot
 * screen. Headless scope is honest: token factory (no Paper data-component
 * builder, no server) — measures diff + cache/clone-call paths only; the
 * production builder cost is server-only and must be sampled on a test
 * server at integrate time. Numbers are printed for the record and also
 * asserted against the 1 ms target with generous headroom for CI jitter.
 */
class PerfSmokeTest {

    private static final int WARMUP = 200;
    private static final int SAMPLES = 2_000;

    private static List<SlotSpec> board(int changedSlot) {
        List<SlotSpec> slots = new ArrayList<>(Collections.nCopies(54, null));
        for (int i = 0; i < 54; i++) {
            slots.set(i, new SlotSpec("board:" + i, Material.PAPER, i + 1, null,
                    List.of(), null, null, false, java.util.Set.of(), null));
        }
        if (changedSlot >= 0) {
            SlotSpec s = slots.get(changedSlot);
            slots.set(changedSlot, new SlotSpec(s.key(), Material.EMERALD, s.amount(), null,
                    List.of(), true, null, false, java.util.Set.of(), null));
        }
        return slots;
    }

    private static double avgMicros(Runnable op) {
        for (int i = 0; i < WARMUP; i++) op.run();
        long start = System.nanoTime();
        for (int i = 0; i < SAMPLES; i++) op.run();
        long elapsed = System.nanoTime() - start;
        return elapsed / 1_000.0 / SAMPLES;
    }

    @Test
    void diffAndRenderWithinBudget() {
        List<SlotSpec> prev = board(-1);
        List<SlotSpec> same = board(-1);
        List<SlotSpec> oneChanged = board(27);
        RenderPlan prevPlan = new RenderPlan(6, Component.text("T"), prev, Map.of());
        RenderPlan nextPlan = new RenderPlan(6, Component.text("T"), oneChanged, Map.of());

        double identicalUs = avgMicros(() -> Reconciler.diff(prev, same, Map.of(), Map.of()));
        double oneChangeUs = avgMicros(() -> Reconciler.diff(prevPlan, nextPlan));
        TestTokens.CountingFactory counting = new TestTokens.CountingFactory();
        SlotSpec hot = prev.get(10);
        double renderUs = avgMicros(() -> counting.factory.render(hot));

        System.out.printf("PERF diff54-identical avg=%.2f us | diff54-one-change avg=%.2f us | factory-render(cached) avg=%.2f us (budget 1000 us)%n",
                identicalUs, oneChangeUs, renderUs);
        assertTrue(identicalUs < 1_000, "identical diff over budget: " + identicalUs + " us");
        assertTrue(oneChangeUs < 1_000, "one-change diff over budget: " + oneChangeUs + " us");
        assertTrue(renderUs < 1_000, "cached render over budget: " + renderUs + " us");
    }
}
