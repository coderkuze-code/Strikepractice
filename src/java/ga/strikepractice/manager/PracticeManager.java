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

        boolean ranked 
