package ga.strikepractice.events;

import ga.strikepractice.fights.Fight;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class DuelStartEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Fight fight;

    public DuelStartEvent(Fight fight) {
        this.fight = fight;
    }

    public Fight getFight() {
        return fight;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
