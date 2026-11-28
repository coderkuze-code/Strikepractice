package ga.strikepractice;

import ga.strikepractice.api.StrikePracticeAPI;
import ga.strikepractice.manager.PracticeManager;
import org.bukkit.plugin.java.JavaPlugin;

public class StrikePractice extends JavaPlugin {

    private static StrikePractice instance;
    private static StrikePracticeAPI api;
    private PracticeManager manager;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();

        this.manager = new PracticeManager(this);
        api = this.manager;
        this.manager.registerCommandsAndListeners();

        getLogger().info("StrikePractice " + getPluginMeta().getVersion() + " enabled on Paper 1.21.11.");
    }

    @Override
    public void onDisable() {
        if (this.manager != null) {
            this.manager.shutdown();
        }
        api = null;
        instance = null;
    }

    public static StrikePractice getInstance() {
        return instance;
    }

    public static StrikePracticeAPI getAPI() {
        return api;
    }

    public PracticeManager getManager() {
        return manager;
    }
}
