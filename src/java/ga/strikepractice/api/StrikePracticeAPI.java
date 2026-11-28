package ga.strikepractice.api;

import ga.strikepractice.arena.Arena;
import ga.strikepractice.battlekit.BattleKit;
import ga.strikepractice.fights.Fight;
import ga.strikepractice.stats.PlayerStats;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.UUID;

public interface StrikePracticeAPI {
    Player getDuelOpponent(Player player);
    Fight getFight(Player player);
    boolean isInFight(Player player);
    boolean isInQueue(Player player);
    BattleKit getKit(Player player);
    BattleKit getKit(String name);
    Collection<BattleKit> getKits();
    Arena getArena(String name);
    Collection<Arena> getArenas();
    PlayerStats getPlayerStats(Player player);
    PlayerStats getPlayerStats(UUID uuid);
    EloCalculator getEloCalculator();
    void setEloCalculator(EloCalculator calculator);
    void joinQueue(Player player, BattleKit kit, boolean ranked);
    void leaveQueue(Player player);
    void startDuel(Player p1, Player p2, BattleKit kit, Arena arena, boolean ranked);
    void spawn(Player player);
}
