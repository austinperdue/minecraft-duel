package com.austinperdue.duel;

import com.austinperdue.duel.arena.Arena;
import com.austinperdue.duel.kit.Kit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * ============================================================================
 * Duel
 * ----------------------------------------------------------------------------
 * Encapsulates a single duel between two players. Handles:
 *  - Capturing/restoring player state (inventory, location, gm, effects, etc.).
 *  - Teleporting players to arena spawns and equipping the chosen kit.
 *  - Pre-fight countdown/freeze and "Fight!" start.
 *  - End-of-duel flows for death vs quit, delegating restore timing to manager.
 *
 * Lifecycle:
 *    begin() -> (countdown) -> startFight() -> [onDeath/onQuit] -> end(...)
 *
 * Restores:
 *  - Winner (on death): restored shortly after death (~2s).
 *  - Loser (on death) : restored after they click "Respawn" (manager defers).
 *  - Quit/other       : both restored after a short delay (~2s).
 *
 * All messaging/broadcast and global indexing is handled by {@link DuelManager}.
 * ============================================================================
 */
final class Duel {
    // Participants (public to DuelManager in the same package)
    final UUID p1;
    final UUID p2;

    // Chosen kit and arena for this match
    final Kit kit;
    final Arena arena;

    // Coordinator
    private final DuelManager manager;

    // Pre-fight freeze duration
    private final int countdownSeconds;

    private PlayerSnapshot snap1;
    private PlayerSnapshot snap2;

    // State flags
    private boolean fighting = false; // true once countdown completes
    private boolean finished = false; // true once end(...) is called

    // Task id for the countdown ticker (if active)
    private int countdownTaskId = -1;

    /**
     * @param manager          owning manager
     * @param p1               first player's UUID
     * @param p2               second player's UUID
     * @param kit              kit to apply to both players
     * @param arena            arena to use (must have ≥2 spawns)
     * @param countdownSeconds pre-fight freeze duration
     */
    Duel(DuelManager manager, UUID p1, UUID p2, Kit kit, Arena arena, int countdownSeconds) {
        this.manager = manager;
        this.p1 = p1;
        this.p2 = p2;
        this.kit = kit;
        this.arena = arena;
        this.countdownSeconds = Math.max(0, countdownSeconds);
    }

    /** @return true if the UUID belongs to one of the two duelists. */
    boolean isParticipant(UUID id) { return p1.equals(id) || p2.equals(id); }

    /** @return the opponent UUID for the given participant, or null if not part of this duel. */
    UUID opponentOf(UUID id) { return p1.equals(id) ? p2 : p2.equals(id) ? p1 : null; }

    /** @return true once the countdown completes and combat is enabled. */
    boolean isFighting() { return fighting; }

    /** @return true after the duel has ended. */
    boolean isFinished() { return finished; }

    /**
     * Begin the duel:
     *  - Validate both players are online and arena has at least two spawns.
     *  - Capture pre-duel snapshots.
     *  - Teleport to two distinct spawns and apply kit.
     *  - Start countdown (or fight immediately if countdownSeconds == 0).
     */
    void begin() {
        Player a = Bukkit.getPlayer(p1);
        Player b = Bukkit.getPlayer(p2);
        if (a == null || b == null) { endEarly(null, "players-not-online"); return; }
        if (arena.spawnCount() < 2) { endEarly(null, "arena-invalid"); return; }

        // Pick two distinct spawns (shuffle when more than two available)
        List<Location> spawns = new ArrayList<>(arena.spawns());
        if (spawns.size() > 2) Collections.shuffle(spawns, ThreadLocalRandom.current());
        Location s1 = spawns.get(0).clone();
        Location s2 = spawns.get(1).clone();

        // Capture snapshots BEFORE touching state
        snap1 = PlayerSnapshot.capture(a);
        snap2 = PlayerSnapshot.capture(b);

        // Prepare players (clear effects/inv, put into survival, refill health/food)
        prepareForDuel(a);
        prepareForDuel(b);

        // Teleport to spawns
        a.teleport(s1);
        b.teleport(s2);

        // Equip kits
        kit.apply(a);
        kit.apply(b);

        // Countdown titles (or start immediately)
        if (countdownSeconds <= 0) {
            startFight();
            return;
        }
        final long start = System.currentTimeMillis();
        final long total = countdownSeconds * 1000L;

        countdownTaskId = Bukkit.getScheduler().runTaskTimer(manager.getPlugin(), () -> {
            long passed = System.currentTimeMillis() - start;
            long remainMs = Math.max(0, total - passed);
            int remain = (int) Math.ceil(remainMs / 1000.0);

            if (remain > 0) {
                showTitle(a, "Duel starting in " + remain + "…");
                showTitle(b, "Duel starting in " + remain + "…");
            } else {
                showTitle(a, "Fight!");
                showTitle(b, "Fight!");
                Bukkit.getScheduler().cancelTask(countdownTaskId);
                countdownTaskId = -1;
                startFight();
            }
        }, 0L, 20L).getTaskId();
    }

    /** Flip the switch: damage/movement restrictions lift and combat begins. */
    private void startFight() {
        fighting = true;
    }

    /**
     * Called when a participant quits. The other player is the winner.
     */
    void onQuit(UUID quitter) {
        if (finished) return;
        UUID winner = opponentOf(quitter);
        end(winner, quitter, "quit");
    }

    /**
     * Called when a participant dies. The other player is the winner.
     */
    void onDeath(UUID dead) {
        if (finished) return;
        UUID winner = opponentOf(dead);
        end(winner, dead, "death");
    }

    /** Cancel the countdown task if it's still running. */
    void cancelIfRunning() {
        if (countdownTaskId != -1) Bukkit.getScheduler().cancelTask(countdownTaskId);
    }

    /**
     * Abort path before the match really starts (players offline, bad arena, etc.).
     * Best-effort restore for anyone still online, using the same small delay as elsewhere.
     */
    private void endEarly(UUID winner, String reason) {
        finished = true;
        // Best effort: restore both with the same small delay we use elsewhere
        if (snap1 != null) manager.restoreWithDelay(p1, snap1);
        if (snap2 != null) manager.restoreWithDelay(p2, snap2);
        manager.finishDuel(this, winner, reason);
    }

    /**
     * Normal end path (death or quit):
     *  - On death: winner restored quickly; loser deferred until after Respawn.
     *  - On quit/other: both restored on a short delay.
     * Delegates the actual restore timing to {@link DuelManager}.
     */
    private void end(UUID winner, UUID loser, String reason) {
        finished = true;
        cancelIfRunning();

        Player a = Bukkit.getPlayer(p1);
        Player b = Bukkit.getPlayer(p2);
        boolean death = "death".equals(reason);

        if (death) {
            // Winner back shortly; loser after clicking "Respawn"
            if (Objects.equals(loser, p1)) {
                if (b != null) manager.restoreWithDelay(p2, snap2); else manager.savePendingRestore(p2, snap2);
                if (a != null) manager.deferRestoreUntilRespawn(p1, snap1); else manager.savePendingRestore(p1, snap1);
            } else {
                if (a != null) manager.restoreWithDelay(p1, snap1); else manager.savePendingRestore(p1, snap1);
                if (b != null) manager.deferRestoreUntilRespawn(p2, snap2); else manager.savePendingRestore(p2, snap2);
            }
        } else {
            // Quit/other: immediate delayed restore for both sides
            if (a != null) manager.restoreWithDelay(p1, snap1); else manager.savePendingRestore(p1, snap1);
            if (b != null) manager.restoreWithDelay(p2, snap2); else manager.savePendingRestore(p2, snap2);
        }

        manager.finishDuel(this, winner, reason);
    }

    /* --------------------------------------------------------------------- */
    /* UI helpers                                                            */
    /* --------------------------------------------------------------------- */

    /** Show a short title/subtitle with a quick fade. */
    private static void showTitle(Player p, String main) {
        Title t = Title.title(
                Component.text(main),
                Component.empty(),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(100))
        );
        p.showTitle(t);
    }

    /**
     * Prepare a player for the duel: clear potions, refill health/food,
     * force Survival, disable flight, and clear inventory (kits will fill it).
     */
    private static void prepareForDuel(Player p) {
        // Clear any active potion effects
        p.getActivePotionEffects().forEach(e -> p.removePotionEffect(e.getType()));

        // Health/food baseline
        p.setHealth(Math.min(p.getMaxHealth(), 20.0));
        p.setFoodLevel(20);
        p.setSaturation(12f);

        // Ensure Survival during duel (snapshot restores old GM later)
        p.setGameMode(GameMode.SURVIVAL);
        p.setFlying(false);
        p.setAllowFlight(false);

        // Inventory is overwritten by kit, but clear to avoid leftovers
        p.getInventory().clear();
    }

    /* --------------------------------------------------------------------- */
    /* Snapshot helper                                                       */
    /* --------------------------------------------------------------------- */

    /**
     * Immutable snapshot of all relevant player state to be restored post-duel.
     * Includes inventory, armor, offhand, location, XP/levels, health/food/saturation,
     * flight flags, gamemode, and active potion effects.
     */
    static final class PlayerSnapshot {
        final ItemStack[] contents;
        final ItemStack[] armor;
        final ItemStack offhand;
        final Location location;
        final int level;
        final int totalExp;
        final float exp;
        final double health;
        final int food;
        final float saturation;
        final boolean allowFlight;
        final boolean flying;
        final GameMode gameMode;
        final Collection<PotionEffect> effects;

        private PlayerSnapshot(ItemStack[] contents, ItemStack[] armor, ItemStack offhand,
                               Location location, int level, int totalExp, float exp, double health,
                               int food, float saturation, boolean allowFlight, boolean flying,
                               GameMode gameMode, Collection<PotionEffect> effects) {
            this.contents = contents;
            this.armor = armor;
            this.offhand = offhand;
            this.location = location;
            this.level = level;
            this.totalExp = totalExp;
            this.exp = exp;
            this.health = health;
            this.food = food;
            this.saturation = saturation;
            this.allowFlight = allowFlight;
            this.flying = flying;
            this.gameMode = gameMode;
            this.effects = effects;
        }

        /** Capture a deep copy of the player's current state. */
        static PlayerSnapshot capture(Player p) {
            PlayerInventory inv = p.getInventory();
            ItemStack[] cont = deepClone(inv.getContents());
            ItemStack[] arm = deepClone(inv.getArmorContents());
            ItemStack off = safeClone(inv.getItemInOffHand());
            Location loc = p.getLocation().clone();
            int level = p.getLevel();
            int total = p.getTotalExperience();
            float exp = p.getExp();
            double health = p.getHealth();
            int food = p.getFoodLevel();
            float sat = p.getSaturation();
            boolean allow = p.getAllowFlight();
            boolean fly = p.isFlying();
            GameMode gm = p.getGameMode();
            Collection<PotionEffect> effects = new ArrayList<>(p.getActivePotionEffects());
            return new PlayerSnapshot(cont, arm, off, loc, level, total, exp, health, food, sat, allow, fly, gm, effects);
        }

        /** Restore the captured state to the player (teleport last to help client sync). */
        static void restore(Player p, PlayerSnapshot s) {
            // Clear current effects and re-apply saved ones
            p.getActivePotionEffects().forEach(e -> p.removePotionEffect(e.getType()));
            for (PotionEffect eff : s.effects) p.addPotionEffect(eff);

            // Inventory/armor/offhand
            PlayerInventory inv = p.getInventory();
            inv.setContents(deepClone(s.contents));
            inv.setArmorContents(deepClone(s.armor));
            inv.setItemInOffHand(safeClone(s.offhand));

            // Stats & flags
            p.setLevel(s.level);
            p.setTotalExperience(s.totalExp);
            p.setExp(s.exp);
            p.setHealth(Math.min(p.getMaxHealth(), s.health));
            p.setFoodLevel(s.food);
            p.setSaturation(s.saturation);
            p.setAllowFlight(s.allowFlight);
            if (s.allowFlight) p.setFlying(s.flying);
            p.setGameMode(s.gameMode);

            // Teleport back to original location at the end
            p.teleport(s.location.clone());
        }

        /** Deep-clone an ItemStack array (contents/armor). */
        private static ItemStack[] deepClone(ItemStack[] arr) {
            if (arr == null) return null;
            ItemStack[] out = new ItemStack[arr.length];
            for (int i = 0; i < arr.length; i++) out[i] = safeClone(arr[i]);
            return out;
        }

        /** Safely clone an ItemStack (returns null if input is null). */
        private static ItemStack safeClone(ItemStack i) { return i == null ? null : i.clone(); }
    }
}
