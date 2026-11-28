package ga.strikepractice.fights;

import ga.strikepractice.arena.Arena;
import ga.strikepractice.battlekit.BattleKit;
import org.bukkit.entity.Player;

public class Fight {

    private final Player player1;
    private final Player player2;
    private final BattleKit kit;
    private final Arena arena;
    private final boolean ranked;
    private final long startTime;

    public Fight(Player player1, Player player2, BattleKit kit, Arena arena, boolean ranked) {
        this.player1 = player1;
        this.player2 = player2;
        this.kit = kit;
        this.arena = arena;
        this.ranked = ranked;
        this.startTime = System.currentTimeMillis();
    }

    public Player getPlayer1() {
        return player1;
    }

    public Player getPlayer2() {
        return player2;
    }

    public BattleKit getKit() {
        return kit;
    }

    public Arena getArena() {
        return arena;
    }

    public boolean isRanked() {
        return ranked;
    }

    public long getStartTime() {
        return startTime;
    }

    public Player getOpponent(Player player) {
        if (player == null) {
            return null;
        }
        if (player.equals(player1)) {
            return player2;
        }
        if (player.equals(player2)) {
            return player1;
        }
        return null;
    }
}
