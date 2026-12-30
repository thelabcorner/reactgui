package dev.reactgui.validation;

import dev.reactgui.Binding;
import dev.reactgui.ItemKind;
import dev.reactgui.event.EventContainmentListener;
import dev.reactgui.event.GuiScreen;
import dev.reactgui.event.NavigationPort;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Validation-harness plugin (scaffold + dupe-pentest + live-gate extension).
 * Commands: /rgx-ping (join round-trip), /rgx-give (distinctive items),
 * /rgx-open (pentest screen), /rgx-hub (hub screen), /rgx-ticket (four-state board),
 * /rgx-advance (shared live revision++), /rgx-burst (50 same-tick writes, one task),
 * /rgx-sessions (open-screen count), /rgx-dump (RGXDUMP to chat + server console).
 * Disposable servers only — never production.
 */
public final class ReactGuiExamplePlugin extends JavaPlugin implements CommandExecutor, Listener {

    /** Test screen variants for the gate cells. */
    enum Variant { PENTEST, HUB, LIVE, TICKET }

    static final class TestScreen implements GuiScreen {
        private final UUID owner;
        private final Variant variant;
        private final Inventory inventory;
        private final Map<Integer, Binding> bindings = new HashMap<>();

        TestScreen(JavaPlugin plugin, UUID owner, Variant variant, int sharedRev) {
            this.owner = owner;
            this.variant = variant;
            this.inventory = Bukkit.createInventory(this, 27, Component.text("rgx-" + variant.name().toLowerCase()));
            switch (variant) {
                case PENTEST -> {
                    bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> {
                        plugin.getLogger().info("RGXCLICK0 player=" + ctx.viewerId());
                        ctx.submit("pentest-pay", () -> plugin.getLogger().info(
                                "RGXSUBMIT player=" + ctx.viewerId()));
                    }));
                    bindings.put(2, Binding.passThrough(item -> item != null && item.getType() == Material.DIAMOND));
                }
                case HUB -> bindings.put(0, Binding.of(ItemKind.NAV,
                        ctx -> ctx.navigate("live", () -> null)));
                case LIVE -> bindings.put(0, Binding.of(ItemKind.NAV, ctx -> ctx.back()));
                case TICKET -> {
                    // No bindings: pure display board (amount == cell number).
                }
            }
        }

        @Override public UUID ownerId() { return owner; }
        @Override public long generation() { return 1L; }
        @Override public Map<Integer, Binding> bindings() { return bindings; }
        @Override public Inventory getInventory() { return inventory; }
        @Override public String screenId() { return "rgx." + variant.name().toLowerCase(); }
        Variant variant() { return variant; }
    }

    private final Map<UUID, TestScreen> openByPlayer = new ConcurrentHashMap<>();
    private final AtomicInteger openEvents = new AtomicInteger();
    private volatile int sharedRev;

    private static ItemStack named(Material type, int amount, String name) {
        ItemStack stack = ItemStack.of(type, amount);
        stack.editMeta(meta -> meta.itemName(Component.text(name)));
        return stack;
    }

    private static String describe(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return "empty";
        String name = stack.hasItemMeta() && stack.getItemMeta().hasItemName()
                ? PlainTextComponentSerializer.plainText().serialize(stack.getItemMeta().itemName())
                : "?";
        return stack.getType() + "x" + stack.getAmount() + "[" + name + "]";
    }

    private void openVariant(Player player, Variant variant) {
        TestScreen screen = new TestScreen(this, player.getUniqueId(), variant, sharedRev);
        switch (variant) {
            case PENTEST -> {
                screen.getInventory().setItem(0, named(Material.PAPER, 7, "RGXTOP7"));
                screen.getInventory().setItem(1, named(Material.PAPER, 3, "RGXTOP3"));
            }
            case HUB -> screen.getInventory().setItem(0, named(Material.PAPER, 7, "RGXHUB7"));
            case LIVE -> screen.getInventory().setItem(0,
                    named(Material.PAPER, Math.max(1, sharedRev), "RGXLIVE" + sharedRev));
            case TICKET -> {
                screen.getInventory().setItem(0, named(Material.DIAMOND, 7, "RGXCAUGHT7"));
                screen.getInventory().setItem(1, named(Material.EMERALD, 12, "RGXDRAWN12"));
                screen.getInventory().setItem(2, named(Material.RED_DYE, 23, "RGXYOURS23"));
                screen.getInventory().setItem(3, named(Material.RED_DYE, 20, "RGXMISSED20"));
            }
        }
        openByPlayer.put(player.getUniqueId(), screen);
        player.openInventory(screen.getInventory());
    }

    @Override
    public void onEnable() {
        getLogger().info("ReactGuiValidation example plugin enabled (disposable validation harness)");
        NavigationPort port = new NavigationPort() {
            @Override public void navigate(Player viewer, String screenId,
                                           java.util.function.Supplier<dev.reactgui.RenderPlan> next) {
                getLogger().info("RGXNAV navigate player=" + viewer.getName() + " screen=" + screenId);
                Bukkit.getScheduler().runTask(ReactGuiExamplePlugin.this,
                        () -> openVariant(viewer, "live".equals(screenId) ? Variant.LIVE : Variant.HUB));
            }

            @Override public void back(Player viewer) {
                getLogger().info("RGXNAV back player=" + viewer.getName());
                Bukkit.getScheduler().runTask(ReactGuiExamplePlugin.this,
                        () -> openVariant(viewer, Variant.HUB));
            }
        };
        new EventContainmentListener(this, getLogger(), port).register();
        Bukkit.getPluginManager().registerEvents(this, this);
        for (String cmd : new String[]{"rgx-ping", "rgx-open", "rgx-give", "rgx-dump",
                "rgx-hub", "rgx-ticket", "rgx-burst", "rgx-advance", "rgx-sessions"}) {
            if (getCommand(cmd) != null) getCommand(cmd).setExecutor(this);
        }
    }

    @Override
    public void onDisable() {
        getLogger().info("RGXDISABLE sessionsBeforeClear=" + openByPlayer.size());
        openByPlayer.clear();
        getLogger().info("RGXDISABLE sessionsAfterClear=" + openByPlayer.size());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory().getHolder(false) instanceof TestScreen) openEvents.incrementAndGet();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        // Identity-guarded removal (framework I4 pattern): a stale predecessor close
        // during open-over-open must never deregister the just-opened successor.
        if (event.getPlayer() instanceof Player p
                && event.getInventory().getHolder(false) instanceof TestScreen closing) {
            openByPlayer.remove(p.getUniqueId(), closing);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        openByPlayer.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("players only");
            return true;
        }
        switch (label) {
            case "rgx-ping" -> sender.sendMessage("reactgui-validation pong");
            case "rgx-give" -> {
                player.getInventory().setItem(0, named(Material.DIAMOND, 1, "RGXDIA"));
                player.setItemOnCursor(named(Material.PAPER, 1, "RGXCURSOR"));
                sender.sendMessage("rgx-give done");
            }
            case "rgx-open" -> {
                openVariant(player, Variant.PENTEST);
                sender.sendMessage("rgx-open done");
            }
            case "rgx-hub" -> {
                openVariant(player, Variant.HUB);
                sender.sendMessage("rgx-hub done");
            }
            case "rgx-ticket" -> {
                openVariant(player, Variant.TICKET);
                sender.sendMessage("rgx-ticket done");
            }
            case "rgx-advance" -> {
                sharedRev++;
                getLogger().info("RGXADVANCE rev=" + sharedRev + " by=" + player.getName());
                // Re-render any open LIVE screens to the new snapshot revision.
                for (TestScreen s : openByPlayer.values()) {
                    if (s.variant() == Variant.LIVE) {
                        s.getInventory().setItem(0, named(Material.PAPER,
                                Math.max(1, sharedRev), "RGXLIVE" + sharedRev));
                    }
                }
                sender.sendMessage("rgx-advance rev=" + sharedRev);
            }
            case "rgx-burst" -> {
                TestScreen screen = openByPlayer.get(player.getUniqueId());
                if (screen == null) {
                    sender.sendMessage("rgx-burst: no screen open");
                    return true;
                }
                int opensBefore = openEvents.get();
                long tick = Bukkit.getCurrentTick();
                // ONE task = one tick: 50 slot writes coalesced in a single tick burst.
                Bukkit.getScheduler().runTask(this, () -> {
                    for (int i = 1; i <= 50; i++) {
                        screen.getInventory().setItem(0, named(Material.PAPER, i, "RGXBURST" + i));
                    }
                    getLogger().info("RGXBURST applied=50 tick=" + Bukkit.getCurrentTick()
                            + " opensDelta=" + (openEvents.get() - opensBefore)
                            + " baseTick=" + tick);
                });
                sender.sendMessage("rgx-burst scheduled");
            }
            case "rgx-sessions" -> {
                String line = "RGXSESSIONS count=" + openByPlayer.size() + " rev=" + sharedRev;
                getLogger().info(line);
                sender.sendMessage(line);
            }
            case "rgx-dump" -> {
                String summary = dump(player);
                getLogger().info("RGXDUMP " + summary);
                sender.sendMessage(summary);
            }
            default -> sender.sendMessage("unknown rgx command");
        }
        return true;
    }

    private String dump(Player player) {
        Inventory top = player.getOpenInventory().getTopInventory();
        boolean ours = top.getHolder(false) instanceof TestScreen;
        String topDesc = ours
                ? "top0=" + describe(top.getItem(0)) + " top1=" + describe(top.getItem(1))
                        + " top2=" + describe(top.getItem(2)) + " top3=" + describe(top.getItem(3))
                : "not-open";
        return topDesc
                + " cursor=" + describe(player.getItemOnCursor())
                + " hotbar0=" + describe(player.getInventory().getItem(0))
                + " hotbar1=" + describe(player.getInventory().getItem(1))
                + " offhand=" + describe(player.getInventory().getItemInOffHand())
                + " sessions=" + openByPlayer.size() + " rev=" + sharedRev
                + " opens=" + openEvents.get();
    }
}
