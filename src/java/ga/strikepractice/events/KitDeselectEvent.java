package ga.strikepractice.events;

import ga.strikepractice.battlekit.BattleKit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

public class KitDeselectEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final BattleKit kit;

    public KitDeselectEvent(Player player, BattleKit kit) {
        this.player = player;
        this.kit = kit;
    }

    public Player getPlayer() {
        return player;
    }

    public BattleKit getKit() {
        return kit;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
