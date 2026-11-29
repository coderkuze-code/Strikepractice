package ga.strikepractice.events;

import ga.strikepractice.fights.Fight;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class DuelEndEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Fight fight;
    private final Player winner;
    private final Player loser;

    public DuelEndEvent(Fight fight, Player winner, Player loser) {
        this.fight = fight;
        this.winner = winner;
        this.loser = loser;
    }

    public Fight getFight() {
        return fight;
    }

    public Player getWinner() {
        return winner;
    }

    public Player getLoser() {
        return loser;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
