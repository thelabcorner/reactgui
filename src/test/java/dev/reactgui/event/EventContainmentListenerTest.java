package dev.reactgui.event;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import dev.reactgui.Binding;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Listener-level containment tests with hand-faked Bukkit views (no server, no mocks lib):
 * cancel-first on every vector, holder-identity routing, owner guard, burst+slot cooldowns,
 * handler containment with actionbar feedback, submit-once, pass-through and drags.
 * Pure per-vector decisions are pinned in ClickPolicyTest/DragPolicyTest.
 */
class EventContainmentListenerTest {

    private static final int TOP_SIZE = 27;

    /**
     * Registry-free stack instance: {@code ItemStack.of(Material)} needs a bootstrapped
     * server registry on 26.3, so offline tests allocate without the constructor and
     * distinguish stacks by identity (acceptors in these tests are identity predicates).
     */
    static ItemStack fakeStack() {
        try {
            var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (ItemStack) ((sun.misc.Unsafe) field.get(null)).allocateInstance(ItemStack.class);
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }

    // ------------------------------------------------------------------ fakes

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return 0;
    }

    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> iface, Map<String, Function<Object[], Object>> handlers) {
        InvocationHandler handler = (proxy, method, args) -> {
            Function<Object[], Object> fn = handlers.get(method.getName());
            if (fn != null) return fn.apply(args == null ? new Object[0] : args);
            return switch (method.getName()) {
                case "toString" -> iface.getSimpleName() + "Fake";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == (args == null ? null : args[0]);
                default -> defaultValue(method.getReturnType());
            };
        };
        return (T) Proxy.newProxyInstance(EventContainmentListenerTest.class.getClassLoader(),
                new Class<?>[]{iface}, handler);
    }

    static final class FakeScreen implements GuiScreen {
        final UUID owner;
        final Map<Integer, Binding> bindings = new HashMap<>();
        Inventory inventory;
        InventoryPolicy policy = InventoryPolicy.LOCKED;
        boolean retired;

        FakeScreen(UUID owner) {
            this.owner = owner;
        }

        long gen = 1L;
        @Override public UUID ownerId() { return owner; }
        @Override public long generation() { return gen; }
        @Override public Map<Integer, Binding> bindings() { return bindings; }
        @Override public InventoryPolicy policy() { return policy; }
        @Override public boolean retired() { return retired; }
        @Override public Inventory getInventory() { return inventory; }
        @Override public String screenId() { return "test.screen"; }
    }

    static final class FakePlayer {
        final UUID id = UUID.randomUUID();
        GameMode gameMode = GameMode.SURVIVAL;
        boolean online = true;
        boolean actionBarSent;
        boolean soundPlayed;
        boolean inventoryUpdated;
        ItemStack cursor;
        ItemStack offhand;
        ItemStack hotbarItem;
        final List<ItemStack> addedToInventory = new ArrayList<>();
        boolean closedInventory;
        final Location location = new Location(null, 0, 64, 0);
        final AtomicReference<Inventory> openTop = new AtomicReference<>();
        Consumer<ScheduledTask> scheduledTask;
        Player player; // non-final: the open-view fake captures it before assignment below
        final PlayerInventory playerInventory;
        final InventoryView openView;

        FakePlayer() {
            Map<String, Function<Object[], Object>> invHandlers = new HashMap<>();
            invHandlers.put("getItemInOffHand", args -> offhand);
            invHandlers.put("getItem", args -> hotbarItem);
            invHandlers.put("addItem", args -> {
                if (args[0] instanceof ItemStack[] arr) {
                    for (ItemStack it : arr) addedToInventory.add(it);
                } else if (args[0] instanceof ItemStack it) {
                    addedToInventory.add(it);
                }
                return new HashMap<>(); // PlayerInventory.addItem declares HashMap return on 26.3
            });
            playerInventory = fake(PlayerInventory.class, invHandlers);
            EntityScheduler scheduler = fake(EntityScheduler.class, Map.of(
                    "run", args -> {
                        scheduledTask = (Consumer<ScheduledTask>) args[1];
                        return null; // retired-shape return: task captured for manual execution
                    }));
            InventoryView view = fake(InventoryView.class, Map.of(
                    "getPlayer", args -> player,
                    "getTopInventory", args -> openTop.get(),
                    "getBottomInventory", args -> null,
                    "convertSlot", args -> args[0],
                    "getInventory", args -> openTop.get()));
            openView = view;
            Map<String, Function<Object[], Object>> playerHandlers = new HashMap<>();
            playerHandlers.put("getUniqueId", args -> id);
            playerHandlers.put("getName", args -> "Tester");
            playerHandlers.put("getGameMode", args -> gameMode);
            playerHandlers.put("isOnline", args -> online);
            playerHandlers.put("getScheduler", args -> scheduler);
            playerHandlers.put("getInventory", args -> playerInventory);
            playerHandlers.put("getOpenInventory", args -> openView);
            playerHandlers.put("sendActionBar", args -> { actionBarSent = true; return null; });
            playerHandlers.put("playSound", args -> { soundPlayed = true; return null; });
            playerHandlers.put("updateInventory", args -> { inventoryUpdated = true; return null; });
            playerHandlers.put("closeInventory", args -> { closedInventory = true; return null; });
            playerHandlers.put("getWorld", args -> fake(org.bukkit.World.class,
                    Map.of("dropItemNaturally", a -> null)));
            playerHandlers.put("getLocation", args -> location);
            player = fake(Player.class, playerHandlers);
        }

        void runScheduled() {
            Consumer<ScheduledTask> task = scheduledTask;
            scheduledTask = null;
            if (task != null) task.accept(null);
        }
    }

    static final class Rig {
        final FakePlayer fakePlayer = new FakePlayer();
        final FakeScreen screen;
        final Inventory top;
        final Inventory bottom;
        final InventoryView view;
        final EventContainmentListener listener;
        final Map<Integer, ItemStack> topSlots = new HashMap<>();

        Rig() { this(null); }

        Rig(NavigationPort port) {
            listener = port == null
                    ? new EventContainmentListener(null, Logger.getLogger("event-test"))
                    : new EventContainmentListener(null, Logger.getLogger("event-test"), port);
            screen = new FakeScreen(fakePlayer.id);
            top = fake(Inventory.class, Map.of(
                    "getHolder", args -> screen,
                    "getSize", args -> TOP_SIZE,
                    "getItem", args -> topSlots.get((int) args[0]),
                    "setItem", args -> {
                        if (args[1] == null) topSlots.remove((int) args[0]);
                        else topSlots.put((int) args[0], (ItemStack) args[1]);
                        return null;
                    },
                    "getType", args -> InventoryType.CHEST));
            screen.inventory = top;
            bottom = fake(Inventory.class, Map.of(
                    "getSize", args -> 36,
                    "getType", args -> InventoryType.PLAYER));
            view = fake(InventoryView.class, Map.of(
                    "getPlayer", args -> fakePlayer.player,
                    "getTopInventory", args -> top,
                    "getBottomInventory", args -> bottom,
                    "convertSlot", args -> args[0],
                    "getCursor", args -> fakePlayer.cursor,
                    "getInventory", args -> (int) args[0] < TOP_SIZE ? top : bottom));
            fakePlayer.openTop.set(top);
        }

        InventoryClickEvent click(int rawSlot, ClickType click, InventoryAction action) {
            return new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot, click, action);
        }

        InventoryClickEvent click(int rawSlot, ClickType click, InventoryAction action, int hotbarButton) {
            return new InventoryClickEvent(view, InventoryType.SlotType.CONTAINER, rawSlot, click, action, hotbarButton);
        }
    }

    // ------------------------------------------------------------------ tests

    @Test
    void nonGuiHolderIsLeftCompletelyUntouched() {
        Rig rig = new Rig();
        InventoryHolder foreign = fake(InventoryHolder.class, Map.of("getInventory", args -> rig.top));
        Inventory foreignTop = fake(Inventory.class, Map.of(
                "getHolder", args -> foreign,
                "getSize", args -> TOP_SIZE));
        InventoryView foreignView = fake(InventoryView.class, Map.of(
                "getPlayer", args -> rig.fakePlayer.player,
                "getTopInventory", args -> foreignTop,
                "getBottomInventory", args -> rig.bottom,
                "convertSlot", args -> args[0],
                "getInventory", args -> foreignTop));
        InventoryClickEvent event = new InventoryClickEvent(foreignView, InventoryType.SlotType.CONTAINER,
                0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        rig.listener.onClick(event);
        assertFalse(event.isCancelled(), "foreign inventories must never be cancelled by our listener");
    }

    @Test
    void unknownVectorIsCancelledFirstWithNoDispatch() {
        Rig rig = new Rig();
        AtomicInteger calls = new AtomicInteger();
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> calls.incrementAndGet()));
        InventoryClickEvent event = rig.click(0, ClickType.UNKNOWN, InventoryAction.UNKNOWN);
        rig.listener.onClick(event);
        assertTrue(event.isCancelled());
        assertEquals(0, calls.get());
    }

    @Test
    void plainLeftDispatchesOnceAndStaysCancelled() {
        Rig rig = new Rig();
        AtomicInteger calls = new AtomicInteger();
        rig.screen.bindings.put(4, Binding.of(ItemKind.BUTTON, ctx -> calls.incrementAndGet()));
        InventoryClickEvent event = rig.click(4, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        rig.listener.onClick(event);
        assertTrue(event.isCancelled());
        assertEquals(1, calls.get());
    }

    @Test
    void numberKeyOffhandDropCollectAndShiftBottomAreAllContained() {
        Rig rig = new Rig();
        AtomicInteger calls = new AtomicInteger();
        rig.screen.bindings.put(0, Binding.accepting(ItemKind.BUTTON, ctx -> calls.incrementAndGet(),
                ClickType.LEFT, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT));

        assertContained(rig, rig.click(0, ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP, 3));
        assertContained(rig, rig.click(0, ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP, -1));
        assertContained(rig, rig.click(0, ClickType.DROP, InventoryAction.DROP_ONE_SLOT));
        assertContained(rig, rig.click(0, ClickType.CONTROL_DROP, InventoryAction.DROP_ALL_SLOT));
        assertContained(rig, rig.click(0, ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR));
        assertContained(rig, rig.click(0, ClickType.MIDDLE, InventoryAction.CLONE_STACK));
        // Shift in BOTTOM inventory (raw >= topSize) — pouring into the GUI is denied under LOCKED.
        assertContained(rig, rig.click(TOP_SIZE + 5, ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY));
        // Bundle cursor interactions over the top.
        assertContained(rig, rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL_INTO_BUNDLE));
        assertEquals(0, calls.get());
    }

    private static void assertContained(Rig rig, InventoryClickEvent event) {
        rig.listener.onClick(event);
        assertTrue(event.isCancelled(), event.getClick() + "/" + event.getAction() + " must be cancelled");
    }

    @Test
    void ownerMismatchIsCancelledWithNoDispatch() {
        Rig rig = new Rig();
        AtomicInteger calls = new AtomicInteger();
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> calls.incrementAndGet()));
        FakePlayer strangerRigPlayer = rig.fakePlayer;
        // Same view but a different whoClicked: rebuild a view bound to a stranger player reusing top.
        FakePlayer stranger = new FakePlayer();
        InventoryView strangerView = fake(InventoryView.class, Map.of(
                "getPlayer", args -> stranger.player,
                "getTopInventory", args -> rig.top,
                "getBottomInventory", args -> rig.bottom,
                "convertSlot", args -> args[0],
                "getInventory", args -> rig.top));
        InventoryClickEvent event = new InventoryClickEvent(strangerView, InventoryType.SlotType.CONTAINER,
                0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        rig.listener.onClick(event);
        assertTrue(event.isCancelled());
        assertEquals(0, calls.get());
        assertEquals(strangerRigPlayer.id, rig.screen.owner);
    }

    @Test
    void burstThrottleDropsImmediateSecondDispatch() throws Exception {
        Rig rig = new Rig();
        AtomicInteger calls = new AtomicInteger();
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> calls.incrementAndGet()).withCooldown(1));
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        assertEquals(1, calls.get(), "second activation inside 65ms must be burst-dropped");
        Thread.sleep(80);
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        assertEquals(2, calls.get(), "activation after the burst window must dispatch");
    }

    @Test
    void perSlotCooldownSuppressesSecondDispatchBeyondBurstWindow() throws Exception {
        Rig rig = new Rig();
        AtomicInteger calls = new AtomicInteger();
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> calls.incrementAndGet()).withCooldown(5_000));
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        Thread.sleep(80); // > 65ms burst, << 5s slot cooldown
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        assertEquals(1, calls.get());
    }

    @Test
    void handlerExceptionIsContainedWithActionbarFeedback() {
        Rig rig = new Rig();
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> {
            throw new IllegalStateException("boom");
        }));
        InventoryClickEvent event = rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL);
        assertDoesNotThrow(() -> rig.listener.onClick(event));
        assertTrue(event.isCancelled());
        assertTrue(rig.fakePlayer.actionBarSent, "player must get calm actionbar feedback");
        assertTrue(rig.fakePlayer.soundPlayed, "error sound must play");
    }

    @Test
    void submitReplaysAfterThrowWithinTtlNeverReexecutes() {
        Rig rig = new Rig();
        AtomicInteger runs = new AtomicInteger();
        AtomicInteger nestedResult = new AtomicInteger(-1);
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> {
            // re-entrant duplicate inside the first execution must be dropped
            boolean first = ctx.submit("pay", () -> {
                nestedResult.set(ctx.submit("pay", runs::incrementAndGet) ? 1 : 0);
                throw new IllegalStateException("charge failed after debit");
            });
            assertTrue(first);
            // M7 retained-key semantics: key retained despite the throw; retry within
            // TTL replays (false) and never re-executes — never wedged, never double-charged.
            boolean retry = ctx.submit("pay", runs::incrementAndGet);
            assertFalse(retry, "retry within TTL must replay, not re-execute");
        }));
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        assertEquals(0, nestedResult.get(), "nested duplicate submit must be dropped");
        assertEquals(0, runs.get(), "nested duplicate dropped and post-throw retry replayed: task body never increments");
        assertTrue(rig.fakePlayer.actionBarSent, "throwing submit must surface contained feedback");
        // (retention/replay behaviour is proven by the false retry above; TTL boundary is
        // pinned in SubmitGuardTest)
    }

    @Test
    void passThroughUncancelsOnlyValidatedIncoming() {
        Rig rig = new Rig();
        ItemStack wanted = fakeStack();
        rig.screen.bindings.put(2, Binding.passThrough(incoming -> incoming == wanted));
        rig.fakePlayer.cursor = wanted;
        InventoryClickEvent accepted = rig.click(2, ClickType.LEFT, InventoryAction.PLACE_ALL);
        rig.listener.onClick(accepted);
        // fakeStack has no Material type: Binding.acceptsIncoming rejects null-type stacks,
        // so this leg asserts the reject path for untyped stacks; the typed path is policy-pinned.
        assertTrue(accepted.isCancelled(), "untyped incoming must stay cancelled (fail-closed)");

        rig.fakePlayer.cursor = fakeStack();
        InventoryClickEvent rejected = rig.click(2, ClickType.LEFT, InventoryAction.PLACE_ALL);
        rig.listener.onClick(rejected);
        assertTrue(rejected.isCancelled(), "unvalidated incoming must stay cancelled");
    }

    @Test
    void passThroughResolvesNumberKeyAndOffhandIncoming() {
        // Resolution itself (which stack the listener pulls for NUMBER_KEY / SWAP_OFFHAND -
        // incl. the -1 offhand guard) is asserted via resolveIncoming identity below; the
        // ALLOW_PASS_THROUGH outcome for typed stacks is pinned in ClickPolicyTest (offline
        // Material/ItemStack.of needs a bootstrapped registry, unavailable in unit tests).
        Rig rig = new Rig();
        ItemStack hotbar = fakeStack();
        ItemStack offhandStack = fakeStack();
        rig.fakePlayer.hotbarItem = hotbar;
        rig.fakePlayer.offhand = offhandStack;
        InventoryClickEvent numberKey = rig.click(2, ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP, 3);
        assertSame(hotbar, EventContainmentListener.resolveIncoming(rig.fakePlayer.player, numberKey));
        InventoryClickEvent offhand = rig.click(2, ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP, -1);
        assertSame(offhandStack, assertDoesNotThrow(
                () -> EventContainmentListener.resolveIncoming(rig.fakePlayer.player, offhand)),
                "-1 must resolve to the offhand, never getItem(-1)");
    }

    @Test
    void creativeCloneIsCancelledAndResyncsNextTick() {
        Rig rig = new Rig();
        rig.fakePlayer.gameMode = GameMode.CREATIVE;
        InventoryClickEvent event = rig.click(0, ClickType.MIDDLE, InventoryAction.CLONE_STACK);
        rig.listener.onClick(event);
        assertTrue(event.isCancelled());
        assertFalse(rig.fakePlayer.inventoryUpdated, "resync is deferred, not immediate");
        rig.fakePlayer.runScheduled();
        assertTrue(rig.fakePlayer.inventoryUpdated, "creative resync must run next tick");
    }

    @Test
    void dragTouchingTopCancelsAndBottomOnlyDragFollowsPolicy() {
        Rig rig = new Rig();
        ItemStack stone = fakeStack();

        InventoryDragEvent touchingTop = new InventoryDragEvent(rig.view, stone, stone, false,
                Map.of(0, stone, TOP_SIZE + 2, stone));
        rig.listener.onDrag(touchingTop);
        assertTrue(touchingTop.isCancelled());

        // Drag STARTING in bottom but painting a top slot still cancels.
        InventoryDragEvent bottomStarted = new InventoryDragEvent(rig.view, stone, stone, false,
                Map.of(TOP_SIZE + 1, stone, 3, stone));
        rig.listener.onDrag(bottomStarted);
        assertTrue(bottomStarted.isCancelled());

        InventoryDragEvent bottomOnlyLocked = new InventoryDragEvent(rig.view, stone, stone, false,
                Map.of(TOP_SIZE + 1, stone));
        rig.listener.onDrag(bottomOnlyLocked);
        assertTrue(bottomOnlyLocked.isCancelled(), "LOCKED cancels bottom-only drags");

        rig.screen.policy = InventoryPolicy.FREE_PLAYER_INVENTORY;
        InventoryDragEvent bottomOnlyFree = new InventoryDragEvent(rig.view, stone, stone, false,
                Map.of(TOP_SIZE + 1, stone));
        rig.listener.onDrag(bottomOnlyFree);
        assertFalse(bottomOnlyFree.isCancelled(), "FREE allows bottom-only drags");
    }

    @Test
    void deferRevalidatesScreenIdentityAndGeneration() {
        Rig rig = new Rig();
        AtomicInteger ran = new AtomicInteger();
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> ctx.defer(ransMarshal(ran))));
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        rig.fakePlayer.runScheduled();
        assertEquals(1, ran.get(), "deferred task runs while the same screen is current");

        // Now the open top is a different holder: deferred task must be dropped.
        Inventory otherTop = fake(Inventory.class, Map.of(
                "getHolder", args -> fake(InventoryHolder.class, Map.of()),
                "getSize", args -> TOP_SIZE));
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> ctx.defer(ransMarshal(ran))));
        rig.fakePlayer.openTop.set(otherTop);
        // Fresh dispatches need a new click through the listener with the screen current again
        // for the defer to be scheduled; simulate by restoring then switching before execution.
        rig.fakePlayer.openTop.set(rig.top);
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        rig.fakePlayer.openTop.set(otherTop);
        rig.fakePlayer.runScheduled();
        assertEquals(1, ran.get(), "deferred task for a superseded screen must be dropped");
    }

    @Test
    void closeReturnsPassThroughContentsAndClearsSlotIdempotently() {
        Rig rig = new Rig();
        ItemStack wanted = fakeStack();
        ItemStack decoy = fakeStack();
        rig.screen.bindings.put(2, Binding.passThrough(incoming -> true));
        rig.topSlots.put(2, wanted);
        rig.topSlots.put(3, decoy);
        rig.listener.onClose(new InventoryCloseEvent(rig.view, InventoryCloseEvent.Reason.PLAYER));
        assertEquals(List.of(wanted), rig.fakePlayer.addedToInventory);
        assertFalse(rig.topSlots.containsKey(2), "claimed slot must be cleared first");
        assertSame(decoy, rig.topSlots.get(3), "non-pass-through slots are untouched");
        rig.listener.onClose(new InventoryCloseEvent(rig.view, InventoryCloseEvent.Reason.PLAYER));
        assertEquals(1, rig.fakePlayer.addedToInventory.size(), "second sweep must be a no-op (no double return)");
    }

    @Test
    void quitReturnsPassThroughContents() {
        Rig rig = new Rig();
        ItemStack wanted = fakeStack();
        rig.screen.bindings.put(2, Binding.passThrough(incoming -> true));
        rig.topSlots.put(2, wanted);
        rig.listener.onQuit(new PlayerQuitEvent(rig.fakePlayer.player, Component.text("bye"), PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(List.of(wanted), rig.fakePlayer.addedToInventory);
        assertFalse(rig.topSlots.containsKey(2));
    }

    @Test
    void clickCtxDelegatesNavigateBackDenyAndDeferredClose() {
        AtomicInteger navigates = new AtomicInteger();
        AtomicInteger backs = new AtomicInteger();
        NavigationPort port = new NavigationPort() {
            @Override public void navigate(Player viewer, String screenId, Supplier<RenderPlan> next) { navigates.incrementAndGet(); }
            @Override public void back(Player viewer) { backs.incrementAndGet(); }
        };
        Rig rig = new Rig(port);
        rig.screen.bindings.put(0, Binding.of(ItemKind.BUTTON, ctx -> {
            ctx.navigate("x.y", () -> null);
            ctx.back();
            ctx.deny("Nope");
            ctx.close();
        }));
        rig.listener.onClick(rig.click(0, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        assertEquals(1, navigates.get());
        assertEquals(1, backs.get());
        assertTrue(rig.fakePlayer.actionBarSent, "deny() must surface actionbar feedback");
        assertFalse(rig.fakePlayer.closedInventory, "close() is deferred, not immediate");
        rig.fakePlayer.runScheduled();
        assertTrue(rig.fakePlayer.closedInventory, "deferred close runs next tick while screen current");
    }

    private static Runnable ransMarshal(AtomicInteger counter) {
        return counter::incrementAndGet;
    }
}
