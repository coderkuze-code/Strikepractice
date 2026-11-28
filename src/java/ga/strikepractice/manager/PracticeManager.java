package ga.strikepractice.manager;

import ga.strikepractice.StrikePractice;
import ga.strikepractice.api.EloCalculator;
import ga.strikepractice.api.StrikePracticeAPI;
import ga.strikepractice.arena.Arena;
import ga.strikepractice.battlekit.BattleKit;
import ga.strikepractice.events.DuelEndEvent;
import ga.strikepractice.events.DuelStartEvent;
import ga.strikepractice.events.KitDeselectEvent;
import ga.strikepractice.events.KitSelectEvent;
import ga.strikepractice.fights.Fight;
import ga.strikepractice.stats.PlayerStats;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PracticeManager implements StrikePracticeAPI, CommandExecutor, Listener {

    private record QueueEntry(UUID playerId, String kitName, boolean ranked, long joinedAt) {}
    private record DuelRequest(UUID senderId, String kitName, long createdAt) {}

    private final StrikePractice plugin;
    private final Map<String, BattleKit> kits = new LinkedHashMap<>();
    private final Map<String, Arena> arenas = new LinkedHashMap<>();
    private final Map<UUID, PlayerStats> statsCache = new ConcurrentHashMap<>();
    private final Map<UUID, Fight> activeFights = new ConcurrentHashMap<>();
    private final Map<UUID, QueueEntry> queues = new ConcurrentHashMap<>();
    private final Map<UUID, BattleKit> selectedKits = new ConcurrentHashMap<>();
    private final Map<UUID, Map<UUID, DuelRequest>> duelRequests = new ConcurrentHashMap<>();

    private final File kitsFile;
    private final File arenasFile;
    private final File statsFile;

    private EloCalculator eloCalculator;
    private BukkitTask queueTask;

    public PracticeManager(StrikePractice plugin) {
        this.plugin = plugin;
        this.kitsFile = new File(plugin.getDataFolder(), "kits.yml");
        this.arenasFile = new File(plugin.getDataFolder(), "arenas.yml");
        this.statsFile = new File(plugin.getDataFolder(), "stats.yml");
        this.eloCalculator = this::defaultEloCalculation;

        loadKits();
        loadArenas();
        loadStats();
    }

    public void registerCommandsAndListeners() {
        Bukkit.getPluginManager().registerEvents(this, plugin);

        registerCommand("strikepractice");
        registerCommand("duel");
        registerCommand("accept");
        registerCommand("queue");
        registerCommand("arena");
        registerCommand("battlekit");

        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new StrikePracticePlaceholderExpansion().register();
            plugin.getLogger().info("Hooked into PlaceholderAPI (%strikepractice_...%).");
        }

        this.queueTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickQueues, 20L, 20L);
    }

    private void registerCommand(String name) {
        var cmd = plugin.getCommand(name);
        if (cmd != null) {
            cmd.setExecutor(this);
        }
    }

    public void shutdown() {
        if (queueTask != null) {
            queueTask.cancel();
        }
        saveKits();
        saveArenas();
        saveStats();
    }

    // --- StrikePracticeAPI Implementation ---

    @Override
    public Player getDuelOpponent(Player player) {
        Fight fight = activeFights.get(player.getUniqueId());
        return fight != null ? fight.getOpponent(player) : null;
    }

    @Override
    public Fight getFight(Player player) {
        return activeFights.get(player.getUniqueId());
    }

    @Override
    public boolean isInFight(Player player) {
        return activeFights.containsKey(player.getUniqueId());
    }

    @Override
    public boolean isInQueue(Player player) {
        return queues.containsKey(player.getUniqueId());
    }

    @Override
    public BattleKit getKit(Player player) {
        return selectedKits.get(player.getUniqueId());
    }

    @Override
    public BattleKit getKit(String name) {
        if (name == null) return null;
        return kits.get(name.toLowerCase());
    }

    @Override
    public Collection<BattleKit> getKits() {
        return Collections.unmodifiableCollection(kits.values());
    }

    @Override
    public Arena getArena(String name) {
        if (name == null) return null;
        return arenas.get(name.toLowerCase());
    }

    @Override
    public Collection<Arena> getArenas() {
        return Collections.unmodifiableCollection(arenas.values());
    }

    @Override
    public PlayerStats getPlayerStats(Player player) {
        return getPlayerStats(player.getUniqueId());
    }

    @Override
    public PlayerStats getPlayerStats(UUID uuid) {
        return statsCache.computeIfAbsent(uuid, PlayerStats::new);
    }

    @Override
    public EloCalculator getEloCalculator() {
        return eloCalculator;
    }

    @Override
    public void setEloCalculator(EloCalculator calculator) {
        this.eloCalculator = calculator != null ? calculator : this::defaultEloCalculation;
    }

    @Override
    public void joinQueue(Player player, BattleKit kit, boolean ranked) {
        if (kit == null) {
            player.sendMessage(Component.text("That kit does not exist.", NamedTextColor.RED));
            return;
        }
        if (isInFight(player)) {
            player.sendMessage(Component.text("You cannot join a queue while in a fight.", NamedTextColor.RED));
            return;
        }
        if (ranked && !kit.isElo()) {
            player.sendMessage(Component.text("Ranked mode is disabled for kit " + kit.getName() + ".", NamedTextColor.RED));
            return;
        }

        queues.put(player.getUniqueId(), new QueueEntry(
                player.getUniqueId(),
                kit.getName().toLowerCase(),
                ranked,
                System.currentTimeMillis()
        ));
        selectKit(player, kit);
        player.sendMessage(Component.text(
                "Joined " + (ranked ? "Ranked" : "Unranked") + " queue for " + kit.getName() + ".",
                NamedTextColor.GREEN
        ));
        tickQueues();
    }

    @Override
    public void leaveQueue(Player player) {
        if (queues.remove(player.getUniqueId()) != null) {
            player.sendMessage(Component.text("You left the queue.", NamedTextColor.YELLOW));
        }
    }

    @Override
    public void startDuel(Player p1, Player p2, BattleKit kit, Arena arena, boolean ranked) {
        if (p1 == null || p2 == null || !p1.isOnline() || !p2.isOnline() || kit == null) {
            return;
        }

        Arena chosenArena = arena != null && arena.isReady() ? arena : findAvailableArena(kit.isBuild());
        if (chosenArena == null) {
            Component msg = Component.text("No free arena is available right now.", NamedTextColor.RED);
            p1.sendMessage(msg);
            p2.sendMessage(msg);
            return;
        }

        queues.remove(p1.getUniqueId());
        queues.remove(p2.getUniqueId());
        duelRequests.remove(p1.getUniqueId());
        duelRequests.remove(p2.getUniqueId());

        chosenArena.setInUse(true);
        Fight fight = new Fight(p1, p2, kit, chosenArena, ranked);
        activeFights.put(p1.getUniqueId(), fight);
        activeFights.put(p2.getUniqueId(), fight);

        selectKit(p1, kit);
        selectKit(p2, kit);

        preparePlayerForFight(p1, chosenArena.getLoc1(), kit);
        preparePlayerForFight(p2, chosenArena.getLoc2(), kit);

        p1.sendMessage(Component.text("Duel started against " + p2.getName() + " (" + kit.getName() + ")!", NamedTextColor.GREEN));
        p2.sendMessage(Component.text("Duel started against " + p1.getName() + " (" + kit.getName() + ")!", NamedTextColor.GREEN));

        Bukkit.getPluginManager().callEvent(new DuelStartEvent(fight));
    }

    @Override
    public void spawn(Player player) {
        BattleKit prev = selectedKits.remove(player.getUniqueId());
        if (prev != null) {
            Bukkit.getPluginManager().callEvent(new KitDeselectEvent(player, prev));
        }
        player.getInventory().clear();
        player.getInventory().setArmorContents(new ItemStack[4]);
        player.getInventory().setItemInOffHand(new ItemStack(Material.AIR));
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
        player.setHealth(20.0);
        player.setFoodLevel(20);
        player.setGameMode(GameMode.SURVIVAL);

        Location lobby = getLobbyLocation(player);
        if (lobby != null) {
            player.teleport(lobby);
        }
    }

    // --- Queue & Fight Logic ---

    private void tickQueues() {
        List<QueueEntry> snapshot = new ArrayList<>(queues.values());
        for (int i = 0; i < snapshot.size(); i++) {
            QueueEntry a = snapshot.get(i);
            if (!queues.containsKey(a.playerId())) continue;
            Player pA = Bukkit.getPlayer(a.playerId());
            if (pA == null || !pA.isOnline()) {
                queues.remove(a.playerId());
                continue;
            }

            for (int j = i + 1; j < snapshot.size(); j++) {
                QueueEntry b = snapshot.get(j);
                if (!queues.containsKey(b.playerId())) continue;
                if (!a.kitName().equals(b.kitName()) || a.ranked() != b.ranked()) continue;

                Player pB = Bukkit.getPlayer(b.playerId());
                if (pB == null || !pB.isOnline()) {
                    queues.remove(b.playerId());
                    continue;
                }

                BattleKit kit = kits.get(a.kitName());
                if (kit == null) continue;

                Arena arena = findAvailableArena(kit.isBuild());
                if (arena != null) {
                    startDuel(pA, pB, kit, arena, a.ranked());
                    break;
                }
            }
        }
    }

    private Arena findAvailableArena(boolean needsBuild) {
        for (Arena arena : arenas.values()) {
            if (!arena.isReady()) continue;
            if (needsBuild && !arena.isBuild()) continue;
            return arena;
        }
        for (Arena arena : arenas.values()) {
            if (arena.isReady()) {
                return arena;
            }
        }
        return null;
    }

    private void preparePlayerForFight(Player player, Location loc, BattleKit kit) {
        player.setGameMode(GameMode.SURVIVAL);
        player.setHealth(20.0);
        player.setFoodLevel(20);
        if (loc != null) {
            player.teleport(loc);
        }
        kit.giveKit(player);
    }

    private void selectKit(Player player, BattleKit kit) {
        BattleKit previous = selectedKits.put(player.getUniqueId(), kit);
        if (previous != null && !previous.equals(kit)) {
            Bukkit.getPluginManager().callEvent(new KitDeselectEvent(player, previous));
        }
        Bukkit.getPluginManager().callEvent(new KitSelectEvent(player, kit));
    }

    private void finishFight(Fight fight, Player winner, Player loser) {
        if (fight == null) return;

        activeFights.remove(fight.getPlayer1().getUniqueId());
        activeFights.remove(fight.getPlayer2().getUniqueId());
        fight.getArena().setInUse(false);

        if (winner != null && loser != null) {
            PlayerStats winStats = getPlayerStats(winner);
            PlayerStats loseStats = getPlayerStats(loser);
            winStats.setWins(winStats.getWins() + 1);
            winStats.setKills(winStats.getKills() + 1);
            loseStats.setLosses(loseStats.getLosses() + 1);
            loseStats.setDeaths(loseStats.getDeaths() + 1);

            if (fight.isRanked() && fight.getKit().isElo()) {
                String kitKey = fight.getKit().getName().toLowerCase();
                int winOld = winStats.getElo(kitKey);
                int loseOld = loseStats.getElo(kitKey);
                EloCalculator.EloChange change = new EloCalculator.EloChange(winOld, loseOld, winOld, loseOld);
                eloCalculator.calculateElo(change);
                winStats.setElo(kitKey, change.getWinnerNewElo());
                loseStats.setElo(kitKey, change.getLoserNewElo());
            }

            winner.sendMessage(Component.text("You won the duel against " + loser.getName() + "!", NamedTextColor.GOLD));
            loser.sendMessage(Component.text("You lost the duel against " + winner.getName() + ".", NamedTextColor.RED));
        }

        Bukkit.getPluginManager().callEvent(new DuelEndEvent(fight, winner, loser));

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (fight.getPlayer1().isOnline()) spawn(fight.getPlayer1());
            if (fight.getPlayer2().isOnline()) spawn(fight.getPlayer2());
        }, 40L);
    }

    private void defaultEloCalculation(EloCalculator.EloChange elos) {
        double expectedWin = 1.0 / (1.0 + Math.pow(10.0, (elos.getLoserOldElo() - elos.getWinnerOldElo()) / 400.0));
        double expectedLose = 1.0 - expectedWin;
        int k = 32;
        int newWin = Math.max(0, (int) Math.round(elos.getWinnerOldElo() + k * (1.0 - expectedWin)));
        int newLose = Math.max(0, (int) Math.round(elos.getLoserOldElo() + k * (0.0 - expectedLose)));
        elos.setWinnerNewElo(newWin);
        elos.setLoserNewElo(newLose);
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player dead = event.getEntity();
        Fight fight = activeFights.get(dead.getUniqueId());
        if (fight == null) return;

        event.getDrops().clear();
        event.setDroppedExp(0);
        Player winner = fight.getOpponent(dead);
        finishFight(fight, winner, dead);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        queues.remove(player.getUniqueId());
        duelRequests.remove(player.getUniqueId());
        selectedKits.remove(player.getUniqueId());

        Fight fight = activeFights.get(player.getUniqueId());
        if (fight != null) {
            Player winner = fight.getOpponent(player);
            finishFight(fight, winner, player);
        }
    }

    // --- Commands ---

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This command can only be used by players.");
            return true;
        }

        String cmd = command.getName().toLowerCase();
        switch (cmd) {
            case "strikepractice" -> handleAdminCommand(player, args);
            case "duel" -> handleDuelCommand(player, args);
            case "accept" -> handleAcceptCommand(player, args);
            case "queue" -> handleQueueCommand(player, label, args);
            case "arena" -> handleArenaCommand(player, args);
            case "battlekit" -> handleKitCommand(player, args);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void handleAdminCommand(Player player, String[] args) {
        if (!player.hasPermission("strikepractice.admin")) {
            player.sendMessage(Component.text("No permission.", NamedTextColor.RED));
            return;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("setlobby")) {
            plugin.getConfig().set("lobby", serializeLocation(player.getLocation()));
            plugin.saveConfig();
            player.sendMessage(Component.text("Lobby location saved.", NamedTextColor.GREEN));
            return;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            plugin.reloadConfig();
            loadKits();
            loadArenas();
            loadStats();
            player.sendMessage(Component.text("StrikePractice configs reloaded.", NamedTextColor.GREEN));
            return;
        }
        player.sendMessage(Component.text("Usage: /sprac <setlobby|reload>", NamedTextColor.YELLOW));
    }

    private void handleDuelCommand(Player sender, String[] args) {
        if (args.length < 1) {
            sender.sendMessage(Component.text("Usage: /duel <player> [kit]", NamedTextColor.YELLOW));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null || !target.isOnline() || target.equals(sender)) {
            sender.sendMessage(Component.text("Target player must be online and not yourself.", NamedTextColor.RED));
            return;
        }

        BattleKit kit = args.length >= 2 ? getKit(args[1]) : getDefaultKit();
        if (kit == null) {
            sender.sendMessage(Component.text("Kit not found. Create one with /battlekit create <name>.", NamedTextColor.RED));
            return;
        }

        duelRequests.computeIfAbsent(target.getUniqueId(), k -> new HashMap<>())
                .put(sender.getUniqueId(), new DuelRequest(sender.getUniqueId(), kit.getName().toLowerCase(), System.currentTimeMillis()));

        sender.sendMessage(Component.text("Sent a " + kit.getName() + " duel request to " + target.getName() + ".", NamedTextColor.GREEN));
        target.sendMessage(Component.text(sender.getName() + " invited you to a " + kit.getName() + " duel. Type /accept " + sender.getName(), NamedTextColor.AQUA));
    }

    private void handleAcceptCommand(Player player, String[] args) {
        Map<UUID, DuelRequest> incoming = duelRequests.get(player.getUniqueId());
        if (incoming == null || incoming.isEmpty()) {
            player.sendMessage(Component.text("You have no pending duel requests.", NamedTextColor.RED));
            return;
        }

        DuelRequest chosen = null;
        if (args.length >= 1) {
            Player reqSender = Bukkit.getPlayerExact(args[0]);
            if (reqSender != null) {
                chosen = incoming.get(reqSender.getUniqueId());
            }
        } else {
            chosen = incoming.values().iterator().next();
        }

        if (chosen == null) {
            player.sendMessage(Component.text("Duel request not found.", NamedTextColor.RED));
            return;
        }

        Player challenger = Bukkit.getPlayer(chosen.senderId());
        if (challenger == null || !challenger.isOnline()) {
            player.sendMessage(Component.text("The challenger is no longer online.", NamedTextColor.RED));
            return;
        }

        BattleKit kit = getKit(chosen.kitName());
        if (kit == null) {
            kit = getDefaultKit();
        }
        startDuel(challenger, player, kit, null, false);
    }

    private void handleQueueCommand(Player player, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("leave")) {
            leaveQueue(player);
            return;
        }

        boolean ranked = label.equalsIgnoreCase("ranked") || (args.length >= 2 && args[1].equalsIgnoreCase("ranked"));
        BattleKit kit = args.length >= 1 ? getKit(args[0]) : getDefaultKit();
        if (kit == null) {
            player.sendMessage(Component.text("Usage: /queue <kit> [ranked|unranked] or /queue leave", NamedTextColor.YELLOW));
            return;
        }
        joinQueue(player, kit, ranked);
    }

    private void handleArenaCommand(Player player, String[] args) {
        if (!player.hasPermission("strikepractice.admin")) {
            player.sendMessage(Component.text("No permission.", NamedTextColor.RED));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(Component.text("Usage: /arena <create|setloc1|setloc2|setbuild> <name> [true|false]", NamedTextColor.YELLOW));
            return;
        }

        String name = args[1].toLowerCase();
        Arena arena = arenas.computeIfAbsent(name, Arena::new);

        switch (args[0].toLowerCase()) {
            case "create" -> {
                arena.setLoc1(player.getLocation());
                arena.setLoc2(player.getLocation());
                saveArenas();
                player.sendMessage(Component.text("Created arena " + name + ".", NamedTextColor.GREEN));
            }
            case "setloc1" -> {
                arena.setLoc1(player.getLocation());
                saveArenas();
                player.sendMessage(Component.text("Set spawn 1 for arena " + name + ".", NamedTextColor.GREEN));
            }
            case "setloc2" -> {
                arena.setLoc2(player.getLocation());
                saveArenas();
                player.sendMessage(Component.text("Set spawn 2 for arena " + name + ".", NamedTextColor.GREEN));
            }
            case "setbuild" -> {
                boolean build = args.length >= 3 && Boolean.parseBoolean(args[2]);
                arena.setBuild(build);
                saveArenas();
                player.sendMessage(Component.text("Set build=" + build + " for arena " + name + ".", NamedTextColor.GREEN));
            }
            default -> player.sendMessage(Component.text("Unknown arena subcommand.", NamedTextColor.RED));
        }
    }

    private void handleKitCommand(Player player, String[] args) {
        if (!player.hasPermission("strikepractice.admin")) {
            player.sendMessage(Component.text("No permission.", NamedTextColor.RED));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(Component.text("Usage: /battlekit <create|setinv|setelo|setbuild> <name> [true|false]", NamedTextColor.YELLOW));
            return;
        }

        String name = args[1].toLowerCase();
        BattleKit kit = kits.computeIfAbsent(name, BattleKit::new);

        switch (args[0].toLowerCase()) {
            case "create", "setinv" -> {
                kit.setContents(player.getInventory().getStorageContents());
                kit.setArmor(player.getInventory().getArmorContents());
                kit.setOffhand(player.getInventory().getItemInOffHand());
                kit.setEffects(new ArrayList<>(player.getActivePotionEffects()));
                ItemStack hand = player.getInventory().getItemInMainHand();
                kit.setIcon(hand.getType() != Material.AIR ? hand.clone() : new ItemStack(Material.DIAMOND_SWORD));
                saveKits();
                player.sendMessage(Component.text("Saved inventory & effects for kit " + name + ".", NamedTextColor.GREEN));
            }
            case "setelo" -> {
                boolean elo = args.length >= 3 && Boolean.parseBoolean(args[2]);
                kit.setElo(elo);
                saveKits();
                player.sendMessage(Component.text("Set elo=" + elo + " for kit " + name + ".", NamedTextColor.GREEN));
            }
            case "setbuild" -> {
                boolean build = args.length >= 3 && Boolean.parseBoolean(args[2]);
                kit.setBuild(build);
                saveKits();
                player.sendMessage(Component.text("Set build=" + build + " for kit " + name + ".", NamedTextColor.GREEN));
            }
            default -> player.sendMessage(Component.text("Unknown kit subcommand.", NamedTextColor.RED));
        }
    }

    private BattleKit getDefaultKit() {
        return kits.values().stream().findFirst().orElse(null);
    }

    private Location getLobbyLocation(Player player) {
        ConfigurationSection sec = plugin.getConfig().getConfigurationSection("lobby");
        Location loc = deserializeLocation(sec);
        return loc != null ? loc : player.getWorld().getSpawnLocation();
    }

    // --- YAML Persistence ---

    private void loadKits() {
        kits.clear();
        if (!kitsFile.exists()) return;
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(kitsFile);
        for (String key : cfg.getKeys(false)) {
            ConfigurationSection sec = cfg.getConfigurationSection(key);
            if (sec == null) continue;
            BattleKit kit = new BattleKit(key.toLowerCase());
            kit.setElo(sec.getBoolean("elo", true));
            kit.setBuild(sec.getBoolean("build", false));
            kit.setBoxing(sec.getBoolean("boxing", false));
            kit.setIcon(sec.getItemStack("icon", new ItemStack(Material.DIAMOND_SWORD)));
            kit.setOffhand(sec.getItemStack("offhand"));

            List<?> rawContents = sec.getList("contents");
            if (rawContents != null) {
                ItemStack[] contents = new ItemStack[36];
                for (int i = 0; i < Math.min(36, rawContents.size()); i++) {
                    if (rawContents.get(i) instanceof ItemStack item) contents[i] = item;
                }
                kit.setContents(contents);
            }

            List<?> rawArmor = sec.getList("armor");
            if (rawArmor != null) {
                ItemStack[] armor = new ItemStack[4];
                for (int i = 0; i < Math.min(4, rawArmor.size()); i++) {
                    if (rawArmor.get(i) instanceof ItemStack item) armor[i] = item;
                }
                kit.setArmor(armor);
            }

            List<PotionEffect> effects = new ArrayList<>();
            for (Object obj : sec.getList("effects", List.of())) {
                if (obj instanceof PotionEffect pe) effects.add(pe);
            }
            kit.setEffects(effects);
            kits.put(kit.getName(), kit);
        }
    }

    private void saveKits() {
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) return;
        FileConfiguration cfg = new YamlConfiguration();
        for (BattleKit kit : kits.values()) {
            String path = kit.getName();
            cfg.set(path + ".elo", kit.isElo());
            cfg.set(path + ".build", kit.isBuild());
            cfg.set(path + ".boxing", kit.isBoxing());
            cfg.set(path + ".icon", kit.getIcon());
            cfg.set(path + ".offhand", kit.getOffhand());
            cfg.set(path + ".contents", kit.getContents());
            cfg.set(path + ".armor", kit.getArmor());
            cfg.set(path + ".effects", kit.getEffects());
        }
        try {
            cfg.save(kitsFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save kits.yml: " + e.getMessage());
        }
    }

    private void loadArenas() {
        arenas.clear();
        if (!arenasFile.exists()) return;
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(arenasFile);
        for (String key : cfg.getKeys(false)) {
            ConfigurationSection sec = cfg.getConfigurationSection(key);
            if (sec == null) continue;
            Arena arena = new Arena(key.toLowerCase());
            arena.setBuild(sec.getBoolean("build", false));
            arena.setLoc1(deserializeLocation(sec.getConfigurationSection("loc1")));
            arena.setLoc2(deserializeLocation(sec.getConfigurationSection("loc2")));
            arena.setCorner1(deserializeLocation(sec.getConfigurationSection("corner1")));
            arena.setCorner2(deserializeLocation(sec.getConfigurationSection("corner2")));
            arenas.put(arena.getName(), arena);
        }
    }

    private void saveArenas() {
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) return;
        FileConfiguration cfg = new YamlConfiguration();
        for (Arena arena : arenas.values()) {
            String path = arena.getName();
            cfg.set(path + ".build", arena.isBuild());
            cfg.set(path + ".loc1", serializeLocation(arena.getLoc1()));
            cfg.set(path + ".loc2", serializeLocation(arena.getLoc2()));
            cfg.set(path + ".corner1", serializeLocation(arena.getCorner1()));
            cfg.set(path + ".corner2", serializeLocation(arena.getCorner2()));
        }
        try {
            cfg.save(arenasFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save arenas.yml: " + e.getMessage());
        }
    }

    private void loadStats() {
        statsCache.clear();
        if (!statsFile.exists()) return;
        FileConfiguration cfg = YamlConfiguration.loadConfiguration(statsFile);
        for (String uuidStr : cfg.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(uuidStr);
                ConfigurationSection sec = cfg.getConfigurationSection(uuidStr);
                if (sec == null) continue;
                PlayerStats stats = new PlayerStats(uuid);
                stats.setKills(sec.getInt("kills", 0));
                stats.setDeaths(sec.getInt("deaths", 0));
                stats.setWins(sec.getInt("wins", 0));
                stats.setLosses(sec.getInt("losses", 0));
                ConfigurationSection eloSec = sec.getConfigurationSection("elo");
                if (eloSec != null) {
                    for (String kitKey : eloSec.getKeys(false)) {
                        stats.setElo(kitKey, eloSec.getInt(kitKey, 1000));
                    }
                }
                statsCache.put(uuid, stats);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void saveStats() {
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) return;
        FileConfiguration cfg = new YamlConfiguration();
        for (PlayerStats stats : statsCache.values()) {
            String path = stats.getUuid().toString();
            cfg.set(path + ".kills", stats.getKills());
            cfg.set(path + ".deaths", stats.getDeaths());
            cfg.set(path + ".wins", stats.getWins());
            cfg.set(path + ".losses", stats.getLosses());
            for (String kitName : kits.keySet()) {
                cfg.set(path + ".elo." + kitName, stats.getElo(kitName));
            }
        }
        try {
            cfg.save(statsFile);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save stats.yml: " + e.getMessage());
        }
    }

    private Map<String, Object> serializeLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) return null;
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("world", loc.getWorld().getName());
        map.put("x", loc.getX());
        map.put("y", loc.getY());
        map.put("z", loc.getZ());
        map.put("yaw", loc.getYaw());
        map.put("pitch", loc.getPitch());
        return map;
    }

    private Location deserializeLocation(ConfigurationSection sec) {
        if (sec == null) return null;
        String worldName = sec.getString("world");
        if (worldName == null) return null;
        var world = Bukkit.getWorld(worldName);
        if (world == null) return null;
        return new Location(
                world,
                sec.getDouble("x"),
                sec.getDouble("y"),
                sec.getDouble("z"),
                (float) sec.getDouble("yaw"),
                (float) sec.getDouble("pitch")
        );
    }

    // --- PlaceholderAPI Hook ---

    private class StrikePracticePlaceholderExpansion extends PlaceholderExpansion {
        @Override
        public @NotNull String getIdentifier() {
            return "strikepractice";
        }

        @Override
        public @NotNull String getAuthor() {
            return "CustomStrikePractice";
        }

        @Override
        public @NotNull String getVersion() {
            return plugin.getPluginMeta().getVersion();
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public @Nullable String onPlaceholderRequest(Player player, @NotNull String params) {
            if (params.equalsIgnoreCase("in_fight_count") || params.equalsIgnoreCase("fights")) {
                return String.valueOf(activeFights.size() / 2);
            }
            if (params.equalsIgnoreCase("in_queue_count") || params.equalsIgnoreCase("queue")) {
                return String.valueOf(queues.size());
            }
            if (player == null) return "";

            PlayerStats stats = getPlayerStats(player);
            return switch (params.toLowerCase()) {
                case "elo", "global_elo" -> String.valueOf(stats.getGlobalElo());
                case "wins" -> String.valueOf(stats.getWins());
                case "losses" -> String.valueOf(stats.getLosses());
                case "kills" -> String.valueOf(stats.getKills());
                case "deaths" -> String.valueOf(stats.getDeaths());
                case "in_fight" -> String.valueOf(isInFight(player));
                case "in_queue" -> String.valueOf(isInQueue(player));
                default -> null;
            };
        }
    }
}
