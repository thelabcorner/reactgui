package dev.reactgui.event;

import dev.reactgui.RenderPlan;
import org.bukkit.entity.Player;

import java.util.function.Supplier;

/**
 * Navigation seam for the live click dispatcher (ADR-0002). Sessions/dx runtime owns
 * successor-screen resolution (fresh GuiScreen minting, generation stamping, back-stack);
 * the event listener only forwards {@code navigate}/{@code back} calls made by handlers
 * through the unified {@code dev.reactgui.ClickCtx}. {@code close()} needs no port:
 * the listener implements it as a deferred, revalidated {@code closeInventory()}.
 * <p>Production wiring MUST supply an implementation; the listener's default port
 * throws, which the dispatch containment converts to a logged SEVERE + actionbar
 * (fail-closed, never a silent no-op navigation).
 */
public interface NavigationPort {

    void navigate(Player viewer, String screenId, Supplier<RenderPlan> next);

    void back(Player viewer);
}
