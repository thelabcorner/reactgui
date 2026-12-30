package dev.reactgui;

/**
 * Behavioural item taxonomy (contracts/api-v1 S5, premium ItemKind + gui-skill taxonomy).
 * The kind derives sound + cooldown defaults so items stay one-liners.
 * DISABLED items MUST carry a reason (enforced by ItemBuilder): clicking explains
 * itself (error sound + actionbar) instead of failing silently.
 * One glint meaning per screen; CTA lore only on interactive kinds.
 */
public enum ItemKind {
    DECORATION(false, null, 0),
    INFO(false, null, 0),
    BUTTON(true, new SoundSpec("minecraft:ui.button.click", 1.15f, 1.0f), 150),
    NAV(true, new SoundSpec("minecraft:ui.button.click", 1.2f, 1.0f), 120),
    CLOSE(true, new SoundSpec("minecraft:ui.button.click", 0.9f, 1.0f), 150),
    TOGGLE(true, new SoundSpec("minecraft:ui.button.click", 1.3f, 1.0f), 200),
    CONFIRM(true, new SoundSpec("minecraft:entity.experience_orb.pickup", 1.2f, 1.0f), 700),
    DISABLED(true, new SoundSpec("minecraft:entity.villager.no", 0.95f, 1.0f), 400);

    /** Adventure sound key (string key, not Sound enum — version-proof) + pitch/volume. */
    public record SoundSpec(String key, float pitch, float volume) {}

    public final boolean interactive;
    public final SoundSpec defaultSound;
    public final long cooldownMillis;

    ItemKind(boolean interactive, SoundSpec defaultSound, long cooldownMillis) {
        this.interactive = interactive;
        this.defaultSound = defaultSound;
        this.cooldownMillis = cooldownMillis;
    }
}
