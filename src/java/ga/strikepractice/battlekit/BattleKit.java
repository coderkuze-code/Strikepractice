package ga.strikepractice.battlekit;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;
import java.util.List;

public class BattleKit {

    private final String name;
    private ItemStack icon;
    private ItemStack[] contents = new ItemStack[36];
    private ItemStack[] armor = new ItemStack[4];
    private ItemStack offhand;
    private List<PotionEffect> effects = new ArrayList<>();
    private boolean elo = true;
    private boolean build = false;
    private boolean boxing = false;

    public BattleKit(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public ItemStack getIcon() {
        return icon;
    }

    public void setIcon(ItemStack icon) {
        this.icon = icon;
    }

    public ItemStack[] getContents() {
        return contents;
    }

    public void setContents(ItemStack[] contents) {
        this.contents = contents;
    }

    public ItemStack[] getArmor() {
        return armor;
    }

    public void setArmor(ItemStack[] armor) {
        this.armor = armor;
    }

    public ItemStack getOffhand() {
        return offhand;
    }

    public void setOffhand(ItemStack offhand) {
        this.offhand = offhand;
    }

    public List<PotionEffect> getEffects() {
        return effects;
    }

    public void setEffects(List<PotionEffect> effects) {
        this.effects = effects;
    }

    public boolean isElo() {
        return elo;
    }

    public void setElo(boolean elo) {
        this.elo = elo;
    }

    public boolean isBuild() {
        return build;
    }

    public void setBuild(boolean build) {
        this.build = build;
    }

    public boolean isBoxing() {
        return boxing;
    }

    public void setBoxing(boolean boxing) {
        this.boxing = boxing;
    }

    public void giveKit(Player player) {
        player.getInventory().clear();

        ItemStack[] clonedContents = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            clonedContents[i] = contents[i] != null ? contents[i].clone() : null;
        }
        player.getInventory().setStorageContents(clonedContents);

        ItemStack[] clonedArmor = new ItemStack[armor.length];
        for (int i = 0; i < armor.length; i++) {
            clonedArmor[i] = armor[i] != null ? armor[i].clone() : null;
        }
        player.getInventory().setArmorContents(clonedArmor);

        if (offhand != null) {
            player.getInventory().setItemInOffHand(offhand.clone());
        }

        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
        player.addPotionEffects(effects);
        player.updateInventory();
    }
}
