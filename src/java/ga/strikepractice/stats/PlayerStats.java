package ga.strikepractice.stats;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class PlayerStats {

    private final UUID uuid;
    private int kills;
    private int deaths;
    private int wins;
    private int losses;
    private final Map<String, Integer> kitElo = new HashMap<>();

    public PlayerStats(UUID uuid) {
        this.uuid = uuid;
    }

    public UUID getUuid() {
        return uuid;
    }

    public int getKills() {
        return kills;
    }

    public void setKills(int kills) {
        this.kills = kills;
    }

    public int getDeaths() {
        return deaths;
    }

    public void setDeaths(int deaths) {
        this.deaths = deaths;
    }

    public int getWins() {
        return wins;
    }

    public void setWins(int wins) {
        this.wins = wins;
    }

    public int getLosses() {
        return losses;
    }

    public void setLosses(int losses) {
        this.losses = losses;
    }

    public int getElo(String kitName) {
        if (kitName == null) {
            return 1000;
        }
        return kitElo.getOrDefault(kitName.toLowerCase(), 1000);
    }

    public void setElo(String kitName, int elo) {
        if (kitName != null) {
            kitElo.put(kitName.toLowerCase(), elo);
        }
    }

    public int getGlobalElo() {
        if (kitElo.isEmpty()) {
            return 1000;
        }
        return (int) Math.round(kitElo.values().stream()
                .mapToInt(Integer::intValue)
                .average()
                .orElse(1000.0));
    }
}
