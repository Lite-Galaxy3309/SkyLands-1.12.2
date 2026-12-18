package com.minecraftwork.skylands;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * SkyLands (1.12.2): only decides <em>how</em> a player is sent into a dream world and how they get
 * back out. Terrain is entirely 173generator's job.
 *
 * <p><b>Multi world model</b>: every key under {@code worlds} in config.yml is one dream world.
 * The sleep roll happens <b>once</b> ({@code chance} percent); if it hits, one of the configured
 * dream worlds is picked <b>uniformly at random</b>. The total chance of being sent away therefore
 * stays exactly {@code chance} no matter how many worlds are configured.</p>
 *
 * <p>This is the 1.12.2 port of the 1.20.1 SkyLands plugin. Differences that come from the API
 * version, not from the design:</p>
 * <ul>
 *   <li>no {@code org.bukkit.GameRule} enum in 1.12.2, so gamerules are set by name through
 *       {@link World#setGameRuleValue(String, String)};</li>
 *   <li>1.12.2 only knows {@code doMobSpawning}, there is no {@code doPatrolSpawning} /
 *       {@code doTraderSpawning} (patrols and traders do not exist yet);</li>
 *   <li>grass is {@code Material.GRASS}, bricks are {@code Material.BRICK}.</li>
 * </ul>
 */
public final class SkyLandsPlugin extends JavaPlugin {

    /** Bukkit name of the generator plugin (the name from its plugin.yml, not the file name). */
    public static final String GENERATOR_PLUGIN = "173generator";

    /** One dream world as configured in config.yml. */
    public static final class Destination {
        public final String name;
        public final String generatorId;
        public final World.Environment environment;
        public final int spawnY;
        public final int fallbackY;
        public final int platformRadius;
        public final int voidY;
        /**
         * Alpha v1.0.4 winter mode: the 1.12.2 counterpart of the {@code SnowCovered} flag in
         * {@code level.dat}. One switch controls two things:
         * <ul>
         *   <li>permanent rainfall - the generator forces the biome to tundra / taiga, so what
         *       falls is snow. The original "it is always snowing" is drawn by the client
         *       renderer, the server can only approximate it with a permanent storm;</li>
         *   <li>the runtime pass that, once a second, adds snow layers and freezes water
         *       following the {@code World.tick} rule of Alpha 1.0.4.</li>
         * </ul>
         */
        public final boolean winterMode;

        Destination(String name, String generatorId, World.Environment environment,
                    int spawnY, int fallbackY, int platformRadius, int voidY, boolean winterMode) {
            this.name = name;
            this.generatorId = generatorId;
            this.environment = environment;
            this.spawnY = spawnY;
            this.fallbackY = fallbackY;
            this.platformRadius = platformRadius;
            this.voidY = voidY;
            this.winterMode = winterMode;
        }

        /** The nether has no grass and no sky, so the spawn logic has to differ. */
        public boolean isNether() {
            return this.environment == World.Environment.NETHER;
        }
    }

    private final Map<UUID, Location> returnPoints = new HashMap<UUID, Location>();
    private final List<Destination> destinations = new ArrayList<Destination>();
    private final Map<String, World> loadedWorlds = new HashMap<String, World>();

    private BukkitTask voidGuard;
    private BukkitTask winterKeeper;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        reloadDestinations();

        if (!generatorAvailable()) {
            getLogger().severe("Cannot find the 173generator plugin, SkyLands cannot create the dream worlds.");
            getLogger().severe("Put the 1.12.2 DreamGenerator jar (plugin name 173generator) into plugins/ and restart.");
        } else if (disabledInConfig()) {
            getLogger().info("SkyLands is disabled in config.yml, dream worlds not loaded.");
        } else {
            ensureAllWorlds();
        }

        getServer().getPluginManager().registerEvents(new SleepListener(this), this);

        SkyLandsCommand command = new SkyLandsCommand(this);
        if (getCommand("skylands") != null) {
            getCommand("skylands").setExecutor(command);
            getCommand("skylands").setTabCompleter(command);
        } else {
            getLogger().warning("Cannot register /skylands, check plugin.yml.");
        }

        // Once a second: anyone below the void line of a dream world goes back to the overworld
        // instead of losing their items to the void.
        voidGuard = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                guardVoid();
            }
        }, 20L, 20L);

        // Winter mode: once a second (20 ticks). Hold the weather down and run the Alpha 1.0.4
        // World.tick rule that adds snow layers / freezes water on random columns.
        winterKeeper = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                tickWinterMode();
            }
        }, 40L, 20L);

        getLogger().info("SkyLands enabled (chance " + chance() + "%, dream worlds " + destinations.size() + ").");
    }

    /* -------------------------------------------------------------- winter mode */

    /** How many loaded chunks are inspected per second, to keep the main thread free. */
    private static final int WINTER_CHUNKS_PER_SECOND = 64;

    /** How many random columns are taken from each inspected chunk. */
    private static final int WINTER_COLUMNS_PER_CHUNK = 2;

    /**
     * Per second maintenance for every dream world with {@code winter-mode: true}.
     *
     * <p>Weather: the original "always snowing" is drawn by the client renderer from the
     * {@code snowCovered} flag ({@code EntityRenderer:388}) and cannot be set from the server, so
     * the closest server side approximation is a permanent storm plus a cold biome - the generator
     * already forces tundra / taiga, so the rain renders as snow.</p>
     *
     * <p>Dynamic freezing follows {@code Alpha 1.0.4/src/net/minecraft/src/World.java:1444}:</p>
     * <pre>
     * if (snowCovered &amp;&amp; rand.nextInt(4) == 0) {
     *     // pick one random column
     *     if (blockLight &lt; 10 &amp;&amp; the block above the surface is air) {
     *         if (the block below is solid &amp;&amp; not ice) place snow
     *         if (the block below is a water source) replace it with ice
     *     }
     * }
     * </pre>
     * <p>The original acts on a 25% chance per ticked chunk; here that becomes "64 chunks x 2
     * columns per second", roughly the same amount of work without scaling with the number of
     * loaded chunks.</p>
     */
    private void tickWinterMode() {
        for (Destination destination : destinations) {
            if (!destination.winterMode) {
                continue;
            }

            World world = this.worldOf(destination);
            if (world == null) {
                continue;
            }

            holdWinterWeather(world);
            freezeAndSnow(world);
        }
    }

    /** Keep the world raining forever. {@code /weather clear} is pushed back within a second. */
    private static void holdWinterWeather(World world) {
        if (!world.hasStorm()) {
            world.setStorm(true);
        }
        if (world.isThundering()) {
            world.setThundering(false);
        }

        world.setWeatherDuration(Integer.MAX_VALUE);
        world.setThunderDuration(0);
    }

    private void freezeAndSnow(World world) {
        final Chunk[] chunks = world.getLoadedChunks();
        if (chunks.length == 0) {
            return;
        }

        final ThreadLocalRandom random = ThreadLocalRandom.current();
        final int limit = Math.min(chunks.length, WINTER_CHUNKS_PER_SECOND);

        for (int i = 0; i < limit; ++i) {
            final Chunk chunk = chunks[random.nextInt(chunks.length)];
            for (int c = 0; c < WINTER_COLUMNS_PER_CHUNK; ++c) {
                applyWinterColumn(world, (chunk.getX() << 4) + random.nextInt(16),
                        (chunk.getZ() << 4) + random.nextInt(16));
            }
        }
    }

    /**
     * Run the Alpha 1.0.4 "one column" rule.
     *
     * <p>1.12.2 notes: the world is 0..255 ({@code World#getMaxHeight()}), there is no
     * {@code getMinHeight()} before 1.17, so the lower bound is 0.</p>
     */
    private static void applyWinterColumn(World world, int x, int z) {
        final int belowY = world.getHighestBlockYAt(x, z);
        final int airY = belowY + 1;

        if (belowY <= 0 || airY >= world.getMaxHeight()) {
            return;
        }

        final Block air = world.getBlockAt(x, airY, z);
        if (!air.isEmpty()) {
            return;
        }

        // The original uses block light (freeze only below 10), so torches keep their water open.
        if (air.getLightFromBlocks() >= 10) {
            return;
        }

        final Block below = world.getBlockAt(x, belowY, z);
        final Material type = below.getType();

        if (type == Material.ICE) {
            return;
        }

        // 1.12.2: the source block written by the generator is STATIONARY_WATER (id 9); WATER
        // (id 8) is flowing water. Both have to count, otherwise the ocean would never freeze.
        if (type == Material.WATER || type == Material.STATIONARY_WATER) {
            below.setType(Material.ICE, false);
            return;
        }

        if (type.isSolid()) {
            // Material.SNOW is the thin snow layer (id 78), SNOW_BLOCK (id 80) is the full block.
            air.setType(Material.SNOW, false);
        }
    }

    @Override
    public void onDisable() {
        if (voidGuard != null) {
            voidGuard.cancel();
        }
        if (winterKeeper != null) {
            winterKeeper.cancel();
        }
    }

    /* ------------------------------------------------------------------ config */

    /** Config master switch (cannot be named isEnabled/setEnabled: those are final on JavaPlugin). */
    public boolean disabledInConfig() {
        return !getConfig().getBoolean("enabled", true);
    }

    public void setDisabledInConfig(boolean disabled) {
        getConfig().set("enabled", !disabled);
        saveConfig();
        if (!disabled) {
            ensureAllWorlds();
        }
    }

    /** Chance in percent, 0 ~ 100, that waking up sends the player away. */
    public double chance() {
        return clampPercent(getConfig().getDouble("chance", 15.0D));
    }

    private static double clampPercent(double value) {
        return Math.max(0.0D, Math.min(100.0D, value));
    }

    public void setChance(double percent) {
        getConfig().set("chance", clampPercent(percent));
        saveConfig();
    }

    public boolean generatorAvailable() {
        return Bukkit.getPluginManager().getPlugin(GENERATOR_PLUGIN) != null;
    }

    /** Kept for the 1.20.1 naming so the command class reads the same. */
    public boolean oldGeneratorAvailable() {
        return generatorAvailable();
    }

    /** Re-read the {@code worlds} section. */
    public void reloadDestinations() {
        destinations.clear();
        ConfigurationSection root = getConfig().getConfigurationSection("worlds");
        if (root == null) {
            return;
        }
        for (String name : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(name);
            if (section == null) {
                continue;
            }
            String generator = section.getString("generator-id", name);
            if (generator == null || generator.trim().isEmpty()) {
                continue;
            }
            destinations.add(new Destination(
                    name,
                    generator.trim(),
                    environmentOf(section.getString("environment", "NORMAL")),
                    section.getInt("spawn-y", 0),
                    section.getInt("fallback-y", 100),
                    section.getInt("spawn-platform-radius", 3),
                    section.getInt("void-y", 0),
                    section.getBoolean("winter-mode", false)));
        }
    }

    /**
     * Parse {@code environment}. A typo falls back to NORMAL instead of silently dropping a dream
     * world.
     */
    private static World.Environment environmentOf(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return World.Environment.NORMAL;
        }
        try {
            return World.Environment.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return World.Environment.NORMAL;
        }
    }

    public List<Destination> destinations() {
        return Collections.unmodifiableList(destinations);
    }

    public Destination destination(String name) {
        for (Destination destination : destinations) {
            if (destination.name.equals(name)) {
                return destination;
            }
        }
        return null;
    }

    /* ------------------------------------------------------------------- worlds */

    public World worldOf(Destination destination) {
        World world = loadedWorlds.get(destination.name);
        if (world == null) {
            world = Bukkit.getWorld(destination.name);
            if (world != null) {
                loadedWorlds.put(destination.name, world);
            }
        }
        return world;
    }

    public void ensureAllWorlds() {
        if (!generatorAvailable()) {
            return;
        }
        for (Destination destination : destinations) {
            ensureWorld(destination);
        }
    }

    /** Create or load a dream world; null on failure. */
    public World ensureWorld(Destination destination) {
        World existing = Bukkit.getWorld(destination.name);
        if (existing != null) {
            loadedWorlds.put(destination.name, existing);
            return existing;
        }
        if (!generatorAvailable()) {
            return null;
        }

        if (destination.environment == World.Environment.THE_END) {
            getLogger().severe("Dream world " + destination.name + " is THE_END, but 173generator has no"
                    + " end provider (it would generate overworld terrain), skipping it.");
            return null;
        }

        WorldCreator creator = new WorldCreator(destination.name);
        creator.generator(GENERATOR_PLUGIN + ":" + destination.generatorId);
        creator.environment(destination.environment);
        creator.type(WorldType.NORMAL);
        creator.generateStructures(false);

        World world;
        try {
            world = creator.createWorld();
        } catch (RuntimeException ex) {
            // One broken world (for example a generator id the 173generator build does not know)
            // must not take the whole plugin - and the other dream worlds - down.
            getLogger().log(java.util.logging.Level.SEVERE, "Failed to create dream world: "
                    + destination.name + " (generator " + GENERATOR_PLUGIN + ":"
                    + destination.generatorId + ")", ex);
            return null;
        }
        if (world == null) {
            getLogger().severe("Failed to create dream world: " + destination.name
                    + " (generator " + GENERATOR_PLUGIN + ":" + destination.generatorId + ")");
            return null;
        }

        if (getConfig().getBoolean("disable-mob-spawning", true)) {
            setGameRule(world, "doMobSpawning", "false");
        }
        world.setKeepSpawnInMemory(false);

        int spawnY = applySpawn(destination, world);
        loadedWorlds.put(destination.name, world);
        getLogger().info("Dream world ready: " + destination.name
                + " (generator " + destination.generatorId + ", spawn height " + spawnY + ")");
        return world;
    }

    /** 1.12.2 has no GameRule enum; only apply rules that actually exist. */
    private void setGameRule(World world, String rule, String value) {
        if (world.isGameRule(rule)) {
            world.setGameRuleValue(rule, value);
        }
    }

    /**
     * Pick the spawn height and build the small platform.
     *
     * <p>Same rules as the 1.20.1 build: an explicit {@code spawn-y} wins; the nether always uses 64
     * because its ceiling of bedrock would fool the highest-block scan; otherwise the highest block
     * at the origin is used, or {@code fallback-y} when the origin is void.</p>
     *
     * @return the ground height actually used
     */
    private int applySpawn(Destination destination, World world) {
        final boolean nether = destination.isNether();
        int configured = destination.spawnY;
        int y;

        if (configured > 0) {
            y = configured;
        } else if (nether) {
            y = 64;
        } else {
            // Generate the chunk first, otherwise getHighestBlockYAt reads nothing.
            world.getChunkAt(0, 0).load();
            int highest = world.getHighestBlockYAt(0, 0);
            if (highest < destination.voidY + 1) {
                y = destination.fallbackY;
            } else {
                y = highest;
            }
        }

        // The old generator only fills 0..127, keep the spawn height inside that range.
        y = Math.max(0, Math.min(127, y));

        final Material topBlock = nether ? Material.NETHERRACK : Material.GRASS;
        final Material belowBlock = nether ? Material.NETHERRACK : Material.DIRT;
        int radius = Math.max(0, destination.platformRadius);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                Block top = world.getBlockAt(x, y, z);
                top.setType(topBlock, false);
                for (int d = 1; d <= 2; d++) {
                    world.getBlockAt(x, y - d, z).setType(belowBlock, false);
                }
            }
        }
        world.setSpawnLocation(0, y + 1, 0);

        if (nether) {
            // At y=64 the nether is usually solid netherrack, so clear the space the player
            // stands in, otherwise they suffocate inside the terrain.
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    for (int d = 1; d <= 3; d++) {
                        world.getBlockAt(x, y + d, z).setType(Material.AIR, false);
                    }
                }
            }
        }

        return y;
    }

    /* ------------------------------------------------------------------- enter */

    public boolean isInDream(Player player) {
        for (Destination destination : destinations) {
            World world = worldOf(destination);
            if (world != null && player.getWorld().equals(world)) {
                return true;
            }
        }
        return false;
    }

    /** Kept for the old 1.12.2 method name. */
    public boolean isInSky(Player player) {
        return isInDream(player);
    }

    /** All configured dream worlds that are currently loaded. */
    public List<World> loadedDreamWorlds() {
        List<World> list = new ArrayList<World>();
        for (Destination destination : destinations) {
            World world = worldOf(destination);
            if (world != null) {
                list.add(world);
            }
        }
        return list;
    }

    /**
     * Send a player into a dream world.
     *
     * @param destination target; {@code null} means "pick one of all dream worlds uniformly at random"
     * @return the world actually used, or {@code null} on failure
     */
    public Destination sendIn(Player player, Destination destination) {
        if (destinations.isEmpty()) {
            return null;
        }
        Destination pick = destination;
        if (pick == null) {
            pick = destinations.get(ThreadLocalRandom.current().nextInt(destinations.size()));
        }
        World world = ensureWorld(pick);
        if (world == null) {
            return null;
        }
        if (!isInDream(player)) {
            returnPoints.put(player.getUniqueId(), player.getLocation().clone());
        }
        Location target = world.getSpawnLocation().add(0.5D, 0.0D, 0.5D);
        target.setYaw(player.getLocation().getYaw());
        target.setPitch(player.getLocation().getPitch());
        player.teleport(target);
        player.setFallDistance(0.0F);
        return pick;
    }

    public Destination sendIn(Player player) {
        return sendIn(player, null);
    }

    public boolean sendBack(Player player) {
        Location back = returnPoints.remove(player.getUniqueId());
        if (back == null || back.getWorld() == null) {
            World overworld = Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
            if (overworld == null) {
                return false;
            }
            back = overworld.getSpawnLocation();
        }
        player.teleport(back);
        player.setFallDistance(0.0F);
        return true;
    }

    public Location returnPoint(Player player) {
        return returnPoints.get(player.getUniqueId());
    }

    /* -------------------------------------------------------------- void guard */

    private void guardVoid() {
        for (Destination destination : destinations) {
            World world = worldOf(destination);
            if (world == null) {
                continue;
            }
            for (Player player : world.getPlayers()) {
                if (player.getLocation().getY() < destination.voidY) {
                    sendBack(player);
                    player.sendMessage("\u00a7b[SkyLands] \u00a77你掉出了" + destination.name + ",已送回主世界。");
                }
            }
        }
    }
}
