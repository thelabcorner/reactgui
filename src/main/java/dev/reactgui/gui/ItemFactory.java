package dev.reactgui.gui;

import dev.reactgui.SlotSpec;
import io.papermc.paper.datacomponent.DataComponentType;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Spec -&gt; stack factory with a bounded memo cache (contracts/api-v1 §2):
 * equal specs reuse one prototype build; every caller gets a
 * {@link ItemStack#clone()} so mutating a returned stack cannot poison the
 * cache. Thread confinement: renders/applies run on the owner entity thread
 * (contract §8); the cache is nevertheless synchronized for safety.
 *
 * <p>The default builder applies the canonical {@code dev.reactgui.SlotSpec}
 * (§5 fixed data-component order; italic-off lore). {@code hideTooltip}
 * hides the whole tooltip; otherwise {@code hideExtras} names are mapped to
 * the verified vanilla component types (unknown names are ignored). No
 * toolkit-style/user-data handling lives here — that is the items lane.
 */
public final class ItemFactory {

    private static final int MAX_CACHE = 512;

    /** Sweeper-detector PDC marker stamped on every rendered item (contracts §5). Never dispatch authority. */
    public static final NamespacedKey ICON_MARK =
            Objects.requireNonNull(NamespacedKey.fromString("reactgui:icon_mark"), "icon_mark key");

    private final Function<SlotSpec, ItemStack> builder;
    private final Function<ItemStack, ItemStack> cloner;
    private final Map<SlotSpec, ItemStack> cache =
            new LinkedHashMap<>(128, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<SlotSpec, ItemStack> eldest) {
                    return size() > MAX_CACHE;
                }
            };
    private long builds;

    public ItemFactory() {
        this(ItemFactory::buildPaperStack);
    }

    public ItemFactory(Function<SlotSpec, ItemStack> builder) {
        this(builder, stack -> stack.clone());
    }

    /** Test seam: injectable cloner (headless suites cannot clone real stacks without a server registry). Public because cross-package headless suites (e.g. sync.binding contract rigs) legitimately need an identity cloner the single-arg ctor's clone() cannot provide. */
    public ItemFactory(Function<SlotSpec, ItemStack> builder, Function<ItemStack, ItemStack> cloner) {
        this.builder = Objects.requireNonNull(builder, "builder");
        this.cloner = Objects.requireNonNull(cloner, "cloner");
    }

    /** Returns a fresh clone of the (possibly cached) stack for {@code spec}. */
    public synchronized ItemStack render(SlotSpec spec) {
        Objects.requireNonNull(spec, "spec");
        ItemStack prototype = cache.get(spec);
        if (prototype == null) {
            prototype = Objects.requireNonNull(builder.apply(spec), "builder returned null");
            builds++;
            cache.put(spec, prototype);
        }
        return cloner.apply(prototype);
    }

    public synchronized int cacheSize() {
        return cache.size();
    }

    /** How many real builds happened (cache misses) — bailout evidence for QA. */
    public synchronized long buildCount() {
        return builds;
    }

    /** Default Paper data-component builder (§5 fixed order). */
    @SuppressWarnings("rawtypes")
    static ItemStack buildPaperStack(SlotSpec spec) {
        ItemStack stack = ItemStack.of(spec.material(), spec.amount());
        if (spec.name() != null) {
            stack.setData(DataComponentTypes.ITEM_NAME, spec.name());
        }
        if (!spec.lore().isEmpty()) {
            List<Component> lines = new ArrayList<>(spec.lore().size());
            for (Component line : spec.lore()) {
                lines.add(line.decoration(TextDecoration.ITALIC, false));
            }
            stack.setData(DataComponentTypes.LORE, ItemLore.lore().lines(lines));
        }
        if (spec.glint() != null) {
            stack.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, spec.glint());
        }
        if (spec.itemModel() != null) {
            stack.setData(DataComponentTypes.ITEM_MODEL, spec.itemModel());
        }
        if (spec.hideTooltip()) {
            stack.setData(DataComponentTypes.TOOLTIP_DISPLAY,
                    TooltipDisplay.tooltipDisplay().hideTooltip(true).build());
        } else if (!spec.hideExtras().isEmpty()) {
            List<DataComponentType> hidden = new ArrayList<>();
            for (String name : spec.hideExtras()) {
                DataComponentType type = knownComponentType(name);
                if (type != null) hidden.add(type);
            }
            if (!hidden.isEmpty()) {
                stack.setData(DataComponentTypes.TOOLTIP_DISPLAY,
                        TooltipDisplay.tooltipDisplay()
                                .addHiddenComponents(hidden.toArray(new DataComponentType[0]))
                                .build());
            }
        }
        applyIconMark(stack);
        return stack;
    }

    /** Stamps PDC {@code reactgui:icon_mark = (byte) 1} on a freshly built stack. */
    static boolean applyIconMark(ItemStack stack) {
        return stack.editPersistentDataContainer(
                pdc -> pdc.set(ICON_MARK, PersistentDataType.BYTE, (byte) 1));
    }

    /** Vanilla component field names verified against the 26.3 API jar. Raw type: {@code addHiddenComponents} takes raw {@code DataComponentType...} on 26.3. */
    @SuppressWarnings("rawtypes")
    static DataComponentType knownComponentType(String name) {
        return switch (name) {
            case "ATTRIBUTE_MODIFIERS" -> DataComponentTypes.ATTRIBUTE_MODIFIERS;
            case "ENCHANTMENTS" -> DataComponentTypes.ENCHANTMENTS;
            case "STORED_ENCHANTMENTS" -> DataComponentTypes.STORED_ENCHANTMENTS;
            case "DYED_COLOR" -> DataComponentTypes.DYED_COLOR;
            case "UNBREAKABLE" -> DataComponentTypes.UNBREAKABLE;
            case "TRIM" -> DataComponentTypes.TRIM;
            case "POTION_CONTENTS" -> DataComponentTypes.POTION_CONTENTS;
            case "BANNER_PATTERNS" -> DataComponentTypes.BANNER_PATTERNS;
            case "FIREWORKS" -> DataComponentTypes.FIREWORKS;
            case "JUKEBOX_PLAYABLE" -> DataComponentTypes.JUKEBOX_PLAYABLE;
            default -> null;
        };
    }
}
