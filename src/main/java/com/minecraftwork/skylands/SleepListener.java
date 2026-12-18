package com.minecraftwork.skylands;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerBedLeaveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Sleep trigger + death respawn.
 *
 * <p><b>Why {@code PlayerBedLeaveEvent}</b>: it fires when the player actually gets up and leaves
 * the bed, by which time vanilla has finished the "sleep until morning" step, so the teleport is
 * not interrupted and a mid-sleep interruption does not false-trigger it.</p>
 *
 * <p><b>Only one roll</b>: {@code chance}% decides whether the player is sent away at all; if it
 * hits, one of all dream worlds is picked uniformly at random. Adding more dream worlds therefore
 * does not change the total chance of being sent away.</p>
 *
 * <p><b>Death</b>: dying in a dream world moves the respawn point back to the overworld (preferring
 * the location the player came from), so nobody is stuck in a world without beds.</p>
 */
public final class SleepListener implements Listener {

    private final SkyLandsPlugin plugin;

    public SleepListener(SkyLandsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedLeave(PlayerBedLeaveEvent event) {
        if (!plugin.isEnabled()) {
            return;
        }
        final Player player = event.getPlayer();

        if (!player.hasPermission("skylands.use")) {
            return;
        }
        // Do not send people who are already in a dream world.
        if (plugin.getConfig().getBoolean("sleep.skip-if-in-dream", true) && plugin.isInDream(player)) {
            return;
        }
        // Only sleeping in the overworld counts.
        if (plugin.getConfig().getBoolean("sleep.require-overworld", true)
                && player.getWorld().getEnvironment() != World.Environment.NORMAL) {
            return;
        }

        double chance = plugin.chance();
        if (chance <= 0.0D) {
            return;
        }
        // The only roll: "send away or not". Decimals work because it is a double roll.
        if (ThreadLocalRandom.current().nextDouble(100.0D) >= chance) {
            return;
        }

        // Delay one tick: let the player actually stand up so the teleport is not cancelled.
        plugin.getServer().getScheduler().runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (!player.isOnline()) {
                    return;
                }
                // Hit: now pick one of the dream worlds uniformly at random.
                SkyLandsPlugin.Destination picked = plugin.sendIn(player);
                if (picked != null) {
                    player.sendMessage("\u00a7b[SkyLands] \u00a77你做了一个梦……醒来时已经在\u00a7f"
                            + picked.name + "\u00a77了。");
                    player.sendMessage("\u00a78\u00b7 \u00a77掉下去会被送回主世界,死在这里也同样回主世界。");
                }
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        // Died in a dream world -> respawn back in the overworld.
        if (plugin.isInDream(player)) {
            Location back = plugin.returnPoint(player);
            if (back != null && back.getWorld() != null) {
                event.setRespawnLocation(back);
            } else if (!plugin.getServer().getWorlds().isEmpty()) {
                event.setRespawnLocation(plugin.getServer().getWorlds().get(0).getSpawnLocation());
            }
        }
    }
}
