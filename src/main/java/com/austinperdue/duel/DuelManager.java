package com.austinperdue.duel;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.LingeringPotionSplashEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.entity.Projectile;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import com.austinperdue.duel.kit.Kit;
import com.austinperdue.duel.kit.KitRegistry;
import com.austinperdue.duel.arena.ArenaManager;

// Boss bar imports
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;

// Arena imports
import com.austinperdue.duel.arena.Arena;

/**
 * ============================================================================
 * DuelManager
 * ----------------------------------------------------------------------------
 * Central coordinator for the duel system. Responsibilities include:
 *  - Tracking and expiring pending duel requests (with bossbar UI).
 *  - Spawning/starting Duel instances and holding the active-duelist index.
 *  - Enforcing the pre-fight freeze (no movement, no damage/teleports/projectiles/potions).
 *  - Handling death/quit/respawn flows and restoring snapshots with a short delay.
 *  - Broadcasting "shame" (request timeouts) and "win" messages.
 *
 * Collaborators:
 *  - {@link Duel}        : Per-match lifecycle and player snapshotting.
 *  - {@link ArenaManager}: Validation & lookup of arenas.
 *  - {@link DuelMenus}   : Menus that call into sendRequest/accept and need refreshes.
 *  - DuelListeners       : Forwards game events (damage, move, teleport, etc.) to checks here.
 *
 * Threading:
 *  - All Bukkit API calls are expected on the main thread.
 *  - Uses ConcurrentHashMap for active duels to be safe against handler interleaving.
 *
 * Notes:
 *  - OP-only administration is handled in the command class; this manager is game-logic only.
 *  - RESTORE_DELAY_TICKS: a small buffer to avoid abrupt restores after death/end.
 * ============================================================================
 */
public class DuelManager {

    /* --------------------------------------------------------------------- */
    /* Pending requests (keyed by target UUID)                               */
    /* --------------------------------------------------------------------- */

    /* target -> request info */
    private final Map<UUID, Request> pending = new HashMap<>();

    /** Owning plugin (for schedulers/logging) */
    private final Plugin plugin;

    /** How long (seconds) the target has to accept a request */
    private final int timeoutSeconds;

    /* Shame messages to broadcast on request timeout */
    private final boolean shameEnabled;
    private final List<String> shameMessages;

    private final Random rng = new Random();

    // Arena and countdown settings
    private final ArenaManager arenaManager;
    private final int preFightSeconds;

    /* Win messages to broadcast on duel end */
    private final boolean winEnabled;
    private final List<String> winMessages;

    /* --------------------------------------------------------------------- */
    /* Active duel index + deferred restores                                  */
    /* --------------------------------------------------------------------- */

    /**
     * Active duels: quick lookup of a player's current duel.
     * Both participants map to the same Duel instance.
     */
    private final Map<UUID, Duel> active = new ConcurrentHashMap<>();

    /** Snapshots for players who left before we could restore them */
    private final Map<UUID, Duel.PlayerSnapshot> pendingRestore = new ConcurrentHashMap<>();

    /** Snapshots to apply after the player clicks Respawn (loser flow) */
    private final Map<UUID, Duel.PlayerSnapshot> pendingRespawn = new ConcurrentHashMap<>();

    /** ~2s delay before applying a restore (so the transition isn't jarring) */
    private static final long RESTORE_DELAY_TICKS = 40L;

    public record Request(
            UUID requester,         // who initiated the duel
            int expireTaskId,       // scheduler task to auto-expire
            int updateTaskId,       // scheduler task to update bossbar progress
            int[] pingTaskIds,      // per-second actionbar nudges
            long createdAtMs,       // request creation time (ms)
            BossBar bar,            // bossbar shown to target
            String kitId,           // chosen kit id
            String arenaKey         // chosen arena key (lowercased name)
    ) {}

    /**
     * Ctor.
     *
     * @param plugin          owning plugin
     * @param timeoutSeconds  request timeout seconds
     * @param shameEnabled    enable "shame" broadcasts on timeouts
     * @param shameMessages   list of format strings for shame messages
     * @param arenaManager    arena repo/manager
     * @param preFightSeconds pre-fight freeze duration
     * @param winEnabled      enable winner broadcasts
     * @param winMessages     list of format strings for win messages
     */
    public DuelManager(Plugin plugin, int timeoutSeconds, boolean shameEnabled, List<String> shameMessages, ArenaManager arenaManager, int preFightSeconds, boolean winEnabled, List<String> winMessages) {
        this.plugin = plugin;
        this.timeoutSeconds = timeoutSeconds;
        this.shameEnabled = shameEnabled;
        this.shameMessages = (shameMessages == null || shameMessages.isEmpty())
                ? List.of("{target} didn't accept {requester}.")
                : new ArrayList<>(shameMessages);

        this.arenaManager = arenaManager;
        this.preFightSeconds = Math.max(0, preFightSeconds);

        this.winEnabled = winEnabled;
        this.winMessages = (winMessages == null || winMessages.isEmpty())
                ? List.of("{winner} won the duel against {loser}!")
                : new ArrayList<>(winMessages);
    }

    /** @return owning plugin (for scheduler usage) */
    Plugin getPlugin() { return plugin; }

    /* ===================================================================== */
    /* Requests: send / accept / expire                                      */
    /* ===================================================================== */

    /**
     * Send a duel request from one player to another with a chosen kit+arena.
     * Creates bossbar and per-second actionbar nudges for the target.
     *
     * @return true if request enqueued; false if target already has a request or arena invalid
     */
    public boolean sendRequest(Player from, Player to, Kit kit, Arena arena) {
        if (pending.containsKey(to.getUniqueId())) {
            from.sendMessage("§e" + to.getName() + "§c already has a pending request.");
            return false;
        }

        // Arena must be playable (≥2 spawns)
        if (arena == null || arena.spawnCount() < 2) {
            from.sendMessage("§cThat arena is not playable (needs at least 2 spawns).");
            return false;
        }

        final long startMs = System.currentTimeMillis();
        final long totalMs = timeoutSeconds * 1000L;

        // Boss bar label
        Component bossName = Component.text(from.getName(), NamedTextColor.GRAY, TextDecoration.BOLD)
                .append(Component.text(" has challenged you!", NamedTextColor.GREEN));

        // Show bossbar to target
        BossBar bar = BossBar.bossBar(
                bossName,
                1.0f,
                BossBar.Color.WHITE,
                BossBar.Overlay.PROGRESS
        );
        to.showBossBar(bar);

        // Schedule: expiry
        int expireTaskId = Bukkit.getScheduler().runTaskLater(
                plugin, () -> expire(to), 20L * timeoutSeconds
        ).getTaskId();

        // Schedule: progress updates (every 2 ticks feels smooth)
        int updateTaskId = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long elapsed = System.currentTimeMillis() - startMs;
            long remainMs = Math.max(0, totalMs - elapsed);
            float progress = (float) (remainMs / (double) totalMs);
            bar.progress(Math.max(0f, Math.min(1f, progress)));
        }, 0L, 2L).getTaskId();

        // Initial chat nudges
        Component initialMsgFrom = Component.text("[" + timeoutSeconds + "s] ", NamedTextColor.DARK_GRAY)
                .append(Component.text("Duel request sent to ", NamedTextColor.GREEN))
                .append(Component.text(to.getName(), NamedTextColor.GRAY));
        from.sendMessage(initialMsgFrom);

        Component initialMsgTo = Component.text("[" + timeoutSeconds + "s] ", NamedTextColor.DARK_GRAY)
                .append(Component.text(from.getName(), NamedTextColor.GRAY))
                .append(Component.text(" has challenged you!", NamedTextColor.GREEN));
        to.sendMessage(initialMsgTo);

        // Per-second "/duel accept" actionbar reminder
        List<Integer> pings = new ArrayList<>();
        for (int sec = 1; sec <= timeoutSeconds; sec++) {
            int id = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                // still pending for this target and same requester?
                Request rNow = pending.get(to.getUniqueId());
                if (rNow != null && rNow.requester().equals(from.getUniqueId())) {
                    to.sendActionBar(Component.text("/duel accept", NamedTextColor.GREEN));
                }
            }, 20L * sec).getTaskId();
            pings.add(id);
        }

        // Install pending request under target
        pending.put(
                to.getUniqueId(),
                new Request(from.getUniqueId(), expireTaskId, updateTaskId, pings.stream().mapToInt(i -> i).toArray(), startMs, bar,
                        kit != null ? kit.id() : "unknown",
                        arena.name().toLowerCase(java.util.Locale.ROOT))
        );

        // If target has the accept menu open, ensure it reflects the new request
        DuelMenus.refreshAcceptMenu(to);
        return true;
    }


    /**
     * Accept the request requester -> target. Cleans up UI, cancels reverse requests,
     * validates kit+arena, and starts a {@link Duel}.
     *
     * @return true if accepted; false if request not found or wrong requester
     */
    public boolean accept(Player target, Player requester) {
        // This is the request A->B where target == B, requester == A.
        Request r = pending.remove(target.getUniqueId());
        if (r == null || !r.requester().equals(requester.getUniqueId())) return false;

        // Clean up the accepted (target) request UI/timers
        cleanupRequest(target.getUniqueId(), r);

        // If B also requested A, cancel that reverse request to avoid double-starts
        UUID reqId = requester.getUniqueId();
        Request reverse = pending.get(reqId);
        if (reverse != null && reverse.requester().equals(target.getUniqueId())) {
            cleanupRequest(reqId, reverse);
            pending.remove(reqId);
            requester.sendMessage("§7Your outgoing request to §e" + target.getName() + "§7 was cancelled (duel starting).");
            if (target.isOnline()) {
                target.sendMessage("§7Your outgoing request to §e" + requester.getName() + "§7 was cancelled (duel starting).");
            }
        }

        // Refresh accept menus if they're open
        DuelMenus.refreshAcceptMenu(target);
        DuelMenus.refreshAcceptMenu(requester);

        // TODO: hand off to Duel class (Phase 2)
        requester.sendMessage("§a" + target.getName() + " has accepted. §7Get ready...");
        target.sendMessage("§aAccepted duel with §7" + requester.getName() + "§a!");


        // Resolve kit+arena
        var kit = KitRegistry.byId(r.kitId());
        var arena = arenaManager.get(r.arenaKey());
        if (kit == null || arena == null || arena.spawnCount() < 2) {
            requester.sendMessage("§cDuel failed: kit or arena not available.");
            target.sendMessage("§cDuel failed: kit or arena not available.");
            return true;
        }

        startDuel(requester.getUniqueId(), target.getUniqueId(), kit, arena);
        return true;
    }

    /**
     * Expire a still-pending request for the given target.
     * Broadcasts a shame message if enabled.
     */
    private void expire(Player target) {
        Request r = pending.remove(target.getUniqueId());
        if (r == null) return;

        cleanupRequest(target.getUniqueId(), r);

        Player req = Bukkit.getPlayer(r.requester());
        if (req != null) req.sendMessage("§7Your duel request to " + target.getName() + "§7 expired.");
        if (target.isOnline()) target.sendMessage("§7Duel request expired.");

        // Shame only if enabled and was a timeout (not disconnect, we're in schedule path)
        if (shameEnabled) {
            String msg = randomShame()
                    .replace("{target}", target.getName())
                    .replace("{requester}", req != null ? req.getName() : "someone");
            Bukkit.getServer().broadcast(Component.text(msg).color(NamedTextColor.GRAY).decorate(TextDecoration.ITALIC));
        }

        // Refresh accept menu for the target if open
        DuelMenus.refreshAcceptMenu(target);
    }

    /** Pick a random shame message. */
    private String randomShame() {
        return shameMessages.get(rng.nextInt(shameMessages.size()));
    }


    /**
     * Cancel any pending requests where the given player is either the requester or the target.
     * Used on disconnect/kick.
     */
    public void cancelRequestsInvolving(UUID playerId, String playerName) {
        // If they were the target
        Request asTarget = pending.remove(playerId);
        if (asTarget != null) {
            cleanupRequest(playerId, asTarget);
            Player req = Bukkit.getPlayer(asTarget.requester());
            if (req != null) req.sendMessage("§7Your duel request to §e" + playerName + "§7 was cancelled (player left).");
        }

        // If they were the requester (find the target entry pointing to them)
        UUID targetToRemove = null;
        Request asRequester = null;
        for (Map.Entry<UUID, Request> e : pending.entrySet()) {
            if (e.getValue().requester().equals(playerId)) {
                targetToRemove = e.getKey();
                asRequester = e.getValue();
                break;
            }
        }
        if (targetToRemove != null && asRequester != null) {
            cleanupRequest(targetToRemove, asRequester);
            pending.remove(targetToRemove);
            Player target = Bukkit.getPlayer(targetToRemove);
            if (target != null) {
                target.sendMessage("§7Duel request from §e" + playerName + "§7 was cancelled (player left).");
                DuelMenus.refreshAcceptMenu(target);
            }
        }
    }

    /**
     * Cancel any scheduled tasks and hide bossbar for a given pending request.
     */
    private void cleanupRequest(UUID targetId, Request r) {
        if (r == null) return;
        Bukkit.getScheduler().cancelTask(r.expireTaskId());
        Bukkit.getScheduler().cancelTask(r.updateTaskId());
        if (r.pingTaskIds() != null) {
            for (int id : r.pingTaskIds()) Bukkit.getScheduler().cancelTask(id);
        }
        Player target = Bukkit.getPlayer(targetId);
        if (target != null && r.bar() != null) {
            target.hideBossBar(r.bar());
        }
    }

    /* ===================================================================== */
    /* Read helpers for menus                                                */
    /* ===================================================================== */

    public List<UUID> getPendingRequesters(UUID targetId) {
        Request r = pending.get(targetId);
        if (r == null) return List.of();
        return List.of(r.requester());
    }

    public List<Player> getPendingRequesterPlayers(UUID targetId) {
        Request r = pending.get(targetId);
        if (r == null) return List.of();
        Player p = Bukkit.getPlayer(r.requester());
        return p != null ? List.of(p) : List.of();
    }

    public String getPendingKitId(UUID targetId) {
        Request r = pending.get(targetId);
        return r == null ? null : r.kitId();
    }

    public String getPendingArenaKey(java.util.UUID targetId) {
        Request r = pending.get(targetId);
        return r == null ? null : r.arenaKey();
    }

    /* ===================================================================== */
    /* Duel lifecycle hooks                                                  */
    /* ===================================================================== */

    /**
     * Create and begin a Duel between p1 and p2 with the chosen kit+arena.
     */
    private void startDuel(UUID p1, UUID p2, Kit kit, Arena arena) {
        Duel d = new Duel(this, p1, p2, kit, arena, preFightSeconds);
        active.put(p1, d);
        active.put(p2, d);
        d.begin();
    }

    /**
     * Called by a Duel when it ends (death/quit/abort).
     * Removes participants from the active map and optionally broadcasts result.
     */
    void finishDuel(Duel d, UUID winner, String reason) {
        // Remove from index (both sides)
        active.remove(d.p1);
        active.remove(d.p2);

        if (winner != null) {
            UUID loser = d.opponentOf(winner);
            Player w = Bukkit.getPlayer(winner);
            Player l = Bukkit.getPlayer(loser);
            String winnerName = w != null ? w.getName() : "Someone";
            String loserName = l != null ? l.getName() : "Someone";

            if (winEnabled) {
                String msg = winMessages.get(rng.nextInt(winMessages.size()))
                        .replace("{winner}", winnerName)
                        .replace("{loser}", loserName);
                Bukkit.getServer().broadcast(Component.text(msg).color(NamedTextColor.GREEN));
            } else {
                if (w != null) w.sendMessage("§aYou win!");
                if (l != null) l.sendMessage("§cYou lost.");
            }
        }
    }

    /** Forwarded from listeners: handle a participant quitting. */
    public void handleQuit(Player p) {
        Duel d = active.get(p.getUniqueId());
        if (d != null) d.onQuit(p.getUniqueId());
    }

    /** Forwarded from listeners: handle a participant death. */
    public void handleDeath(Player p) {
        Duel d = active.get(p.getUniqueId());
        if (d != null) d.onDeath(p.getUniqueId());
    }

    /* ===================================================================== */
    /* Combat/movement restriction checks (used by listeners)                */
    /* ===================================================================== */

    /**
     * Decide if entity-vs-entity damage should be cancelled.
     * Allow only when both attacker and victim are the two duelists and the fight has started.
     */
    public boolean shouldCancelDamage(EntityDamageByEntityEvent e) {
        Player victim = (e.getEntity() instanceof Player pv) ? pv : null;

        Player attacker = null;
        if (e.getDamager() instanceof Player pa) attacker = pa;
        else if (e.getDamager() instanceof Projectile proj) {
            ProjectileSource src = proj.getShooter();
            if (src instanceof Player ps) attacker = (Player) src;
        }

        Duel dv = (victim != null)  ? active.get(victim.getUniqueId())  : null;
        Duel da = (attacker != null) ? active.get(attacker.getUniqueId()) : null;

        // If either side is a duelist in countdown, cancel all damage.
        if ((dv != null && !dv.isFighting()) || (da != null && !da.isFighting())) return true;

        // If neither is in a duel, allow.
        if (dv == null && da == null) return false;

        // Only allow damage when attacker and victim are the two opponents in the same started duel.
        if (dv != null && da != null && dv == da && dv.isFighting()) return false;

        // Any other combination (bystanders, cross-duel, etc.) is cancelled.
        return true;
    }

    /** Store a snapshot for a player we couldn't restore immediately. */
    void savePendingRestore(UUID id, Duel.PlayerSnapshot snap) {
        pendingRestore.put(id, snap);
    }

    /** If a player rejoins and has a pending restore queued, apply it now. */
    public void restoreIfPending(Player p) {
        Duel.PlayerSnapshot s = pendingRestore.remove(p.getUniqueId());
        if (s != null) Duel.PlayerSnapshot.restore(p, s);
    }

    /** Queue a snapshot to be restored after Respawn (used for the loser on death). */
    void deferRestoreUntilRespawn(UUID id, Duel.PlayerSnapshot snap) {
        pendingRespawn.put(id, snap);
    }

    /**
     * After a participant respawns, wait ~2s then restore their pre-duel snapshot.
     * This teleports them back and restores inventory/gamemode/effects/etc.
     */
    public void handleRespawn(PlayerRespawnEvent e) {
        var s = pendingRespawn.remove(e.getPlayer().getUniqueId());
        if (s == null) return;

        // Wait ~2s, then restore snapshot (teleports back + gamemode + inv)
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player p = e.getPlayer();
            if (p == null || !p.isOnline()) {
                savePendingRestore(e.getPlayer().getUniqueId(), s);
                return;
            }
            Duel.PlayerSnapshot.restore(p, s);
        }, RESTORE_DELAY_TICKS);
    }

    /**
     * Restore a snapshot after a fixed delay (~2s). If the player is offline,
     * keep it to restore on next join.
     */
    void restoreWithDelay(UUID id, Duel.PlayerSnapshot snap) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) { savePendingRestore(id, snap); return; }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player now = Bukkit.getPlayer(id);
            if (now == null) { savePendingRestore(id, snap); return; }
            Duel.PlayerSnapshot.restore(now, snap);
        }, RESTORE_DELAY_TICKS);
    }

    /**
     * During pre-fight: block XYZ movement (allow looking around).
     */
    public boolean shouldFreezeMove(org.bukkit.event.player.PlayerMoveEvent e) {
        Duel d = active.get(e.getPlayer().getUniqueId());
        if (d == null || d.isFighting() || d.isFinished()) return false;
        var from = e.getFrom();
        var to = e.getTo();
        if (to == null) return false;
        // Block XYZ movement; allow yaw/pitch changes
        return from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ();
    }

    /**
     * During pre-fight: cancel any environmental damage (void, fire, fall, etc.).
     */
    public boolean shouldCancelAnyDamage(org.bukkit.event.entity.EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return false;
        Duel d = active.get(p.getUniqueId());
        return d != null && !d.isFighting(); // no environmental damage during countdown
    }

    /**
     * During pre-fight: cancel mobility teleports like ender pearls or consumable-induced teleports.
     */
    public boolean shouldCancelTeleport(org.bukkit.event.player.PlayerTeleportEvent e) {
        Duel d = active.get(e.getPlayer().getUniqueId());
        if (d == null || d.isFighting()) return false;
        // Stop mobility tricks during countdown
        return e.getCause() == org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                || e.getCause() == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT;
    }

    /**
     * During pre-fight: cancel projectile launches (bows, tridents, etc.) by duelists.
     */
    public boolean shouldCancelProjectileLaunch(ProjectileLaunchEvent e) {
        var proj = e.getEntity();
        var src = proj.getShooter();
        if (src instanceof Player p) {
            Duel d = active.get(p.getUniqueId());
            return d != null && !d.isFighting(); // duelist in countdown may not launch
        }
        return false;
    }

    /**
     * During pre-fight: cancel splash potion effects if either thrower is frozen
     * or any affected duelist is currently frozen.
     */
    public boolean shouldCancelPotionSplash(PotionSplashEvent e) {
        var src = e.getPotion().getShooter();
        if (src instanceof Player p) {
            Duel d = active.get(p.getUniqueId());
            if (d != null && !d.isFighting()) return true; // thrower in countdown
        }
        for (LivingEntity le : e.getAffectedEntities()) {
            if (le instanceof Player pl) {
                Duel d2 = active.get(pl.getUniqueId());
                if (d2 != null && !d2.isFighting()) return true; // target in countdown
            }
        }
        return false;
    }

    /**
     * During pre-fight: cancel lingering potion clouds thrown by frozen duelists.
     */
    public boolean shouldCancelLingering(LingeringPotionSplashEvent e) {
        var src = e.getEntity().getShooter();
        if (src instanceof Player p) {
            Duel d = active.get(p.getUniqueId());
            return d != null && !d.isFighting();
        }
        return false;
    }


    /* ===================================================================== */
    /* Shutdown                                                               */
    /* ===================================================================== */

    /**
     * Plugin disable: clean up all pending requests (tasks + bossbars).
     * Active duels will rely on server shutdown to unload players/worlds.
     */
    public void shutdown() {
        for (Map.Entry<UUID, Request> e : pending.entrySet()) {
            cleanupRequest(e.getKey(), e.getValue());
        }
        pending.clear();
    }
}

