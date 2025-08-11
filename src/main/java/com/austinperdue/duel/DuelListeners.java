package com.austinperdue.duel;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.LingeringPotionSplashEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;

/**
 * #############################################################
 * # DuelListeners                                             #
 * #############################################################
 * Central event bridge between Paper events and {@link DuelManager}.
 *
 * Responsibilities:
 *  - Keep duel requests tidy on quit/kick.
 *  - Enforce pre-fight countdown rules (no movement, no damage, etc.).
 *  - Route deaths/respawns to snapshot restoration in {@link DuelManager}.
 *  - Block certain actions (teleports, projectiles, potions) during countdown.
 *
 * Priority:
 *  - Many handlers run at HIGHEST & ignoreCancelled=true to be the last gate
 *    after other plugins have had a chance to intervene, minimizing conflicts.
 */
public class DuelListeners implements Listener {
    private final DuelManager duelManager;

    public DuelListeners(DuelManager duelManager) {
        this.duelManager = duelManager;
    }

    /**
     * On quit, cancel any related requests and end ongoing duel (counts as forfeit).
     */
    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        duelManager.cancelRequestsInvolving(e.getPlayer().getUniqueId(), e.getPlayer().getName());
        duelManager.handleQuit(e.getPlayer());
    }

    /**
     * On kick, same behavior as quit: clean up requests and conclude duel.
     */
    @EventHandler
    public void onKick(PlayerKickEvent e) {
        duelManager.cancelRequestsInvolving(e.getPlayer().getUniqueId(), e.getPlayer().getName());
        duelManager.handleQuit(e.getPlayer());
    }

    /**
     * During a duel, do not drop items or levels on death.
     * Also suppress the global death message (Paper: set null).
     * We forward the death to DuelManager so it can determine a winner.
     */
    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        // Prevent dropping kit stuff and losing XP during duels
        duelManager.handleDeath(e.getEntity());
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);

        // paper 1.21: null = no broadcast death message
        e.deathMessage(null);
    }

    /**
     * PvP damage gate: cancel when either side is mid-countdown or
     * when attacker/victim are not the two opponents in the same duel.
     */
    @EventHandler
    public void onDamage(EntityDamageByEntityEvent e) {
        if (duelManager.shouldCancelDamage(e)) e.setCancelled(true);
    }

    /**
     * If a player had an unfinished restore pending (quit while restoring, etc.),
     * apply it on join.
     */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        duelManager.restoreIfPending(e.getPlayer());
    }

    /**
     * After respawn, ask DuelManager to finish the delayed snapshot restoration.
     */
    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        duelManager.handleRespawn(e);
    }

    /**
     * Movement freeze during countdown:
     *  - Block X/Y/Z position change, but keep yaw/pitch so players can look around.
     *  - Run late (HIGHEST) to override earlier handlers while still respecting cancellations.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onMove(PlayerMoveEvent e) {
        if (duelManager.shouldFreezeMove(e)) {
            var stay = e.getFrom().clone();
            // Preserve look direction from the attempted movement target
            var to = e.getTo();
            stay.setYaw(to.getYaw());
            stay.setPitch(to.getPitch());
            e.setTo(stay);
        }
    }

    /**
     * Prevent environmental damage (fire, lava, fall, etc.) during countdown.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onEnvDamage(EntityDamageEvent e) {
        if (duelManager.shouldCancelAnyDamage(e)) e.setCancelled(true);
    }

    /**
     * Block certain mobility tricks during countdown (ender pearl, consumable teleports).
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onTeleport(PlayerTeleportEvent e) {
        if (duelManager.shouldCancelTeleport(e)) e.setCancelled(true);
    }

    /**
     * Countdowns disallow firing projectiles (arrows, snowballs, etc.).
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onProjectileLaunch(ProjectileLaunchEvent e) {
        if (duelManager.shouldCancelProjectileLaunch(e)) e.setCancelled(true);
    }

    /**
     * Countdowns disallow splash potions affecting or thrown by duelists.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onPotionSplash(PotionSplashEvent e) {
        if (duelManager.shouldCancelPotionSplash(e)) e.setCancelled(true);
    }

    /**
     * Countdowns disallow lingering potions thrown by duelists.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.HIGHEST)
    public void onLingering(LingeringPotionSplashEvent e) {
        if (duelManager.shouldCancelLingering(e)) e.setCancelled(true);
    }
}
