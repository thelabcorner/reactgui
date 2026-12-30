package dev.reactgui.gui;

/**
 * Sessions-owned screen SPI: extends the event slice's holder seam
 * ({@link dev.reactgui.event.GuiScreen} — {@code ownerId()}, {@code generation()},
 * {@code bindings()}, {@code screenId()}, {@code getInventory()}) with the two
 * operations only the session lifecycle may perform: stamping the navigation
 * generation at mint time and retiring a superseded instance.
 * <p>
 * Concrete screens implement this interface directly, so one instance serves
 * event routing ({@code getHolder(false) instanceof GuiScreen}, never title/name
 * matching), session minting, and reconciler identity
 * ({@code (playerId, generation, screenId)} — see {@link ViewKey}).
 */
public interface GuiScreen extends dev.reactgui.event.GuiScreen {

    /** Stamp the navigation generation. Called by the session only, once per navigation. */
    void stampGeneration(long generation);

    /** Mark this instance superseded/disposed. Called by the session only. */
    void retire();

    /**
     * Opt-in location-bound screen (D4): teleport disposes the session instead of
     * surviving. Default false — on 26.3 teleport fires no close event, so
     * non-bound sessions survive teleports by design and location-dependent
     * <em>clicks</em> revalidate at click time (events lane).
     */
    default boolean locationBound() { return false; }
}
