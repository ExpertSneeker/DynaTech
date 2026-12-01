package me.profelements.dynatech.items.electric;

import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import io.github.thebusybiscuit.slimefun4.libraries.dough.protection.Interaction;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import me.mrCookieSlime.Slimefun.api.item_transport.ItemTransportFlow;
import me.profelements.dynatech.items.abstracts.AbstractElectricTicker;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionData;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class PotionSprinkler extends AbstractElectricTicker {

    //TODO: Refactor this based arouhnd the same Ideas as AntigravityBubble

    // Coreages: both maps are per block. The old single counter was shared by every sprinkler and
    // also counted mobs, so a sprinkler could use up its potion without giving anyone an effect.
    private final Map<Location, Set<UUID>> enabledEntities = new HashMap<>();
    private final Map<Location, Integer> appliedCounts = new HashMap<>();

    private static final int[] BACKGROUND_SLOTS = new int[] { 1, 2, 6, 7, 9, 10, 11, 15, 16, 17, 19, 20, 24, 25 };
    private static final int[] INPUT_BORDER_SLOTS = new int[] { 3, 4, 5, 12, 14, 21, 22, 23 };
    private static final int[] OUTPUT_BORDER_SLOTS = new int[] { 0, 8, 18, 26 };

    public PotionSprinkler(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);

        new BlockMenuPreset(getId(), getItemName()) {
            @Override
            public void init() {
                setupMenu(this); 
            }


			@Override
            public boolean canOpen(Block b, Player p) {
                return p.hasPermission("slimefun.inventory.bypass") || Slimefun.getProtectionManager().hasPermission(p, b.getLocation(), Interaction.INTERACT_BLOCK); 
            }
            
            @Nonnull
            @Override
            public int[] getSlotsAccessedByItemTransport(ItemTransportFlow flow) {
                if (flow == ItemTransportFlow.INSERT) {
                    return new int[] {13};
                } else {
                    return new int[] {};
                }
            }

        };
    }

    @Override
    protected void onPlace(BlockPlaceEvent e, Block blockPlaced) {
        enabledEntities.put(blockPlaced.getLocation(), new HashSet<>()); 
    }

    @Override
    protected void onBreak(BlockBreakEvent e, Location l) {
        enabledEntities.remove(l);
        appliedCounts.remove(l);
        
    }



    private void setupMenu(BlockMenuPreset preset) {
    	for (int slot : BACKGROUND_SLOTS) {
            preset.addItem(slot, ChestMenuUtils.getBackground(), ChestMenuUtils.getEmptyClickHandler());
        }

        for (int slot : INPUT_BORDER_SLOTS) {
            preset.addItem(slot, ChestMenuUtils.getInputSlotTexture(), ChestMenuUtils.getEmptyClickHandler());
        }

        for (int slot : OUTPUT_BORDER_SLOTS) {
            preset.addItem(slot, ChestMenuUtils.getOutputSlotTexture(), ChestMenuUtils.getEmptyClickHandler());
        } 
    }

    @Override
    public void tick(Block b, SlimefunItem sfItem) {
        if (getCharge(b.getLocation()) < getEnergyConsumption()) {
            return;
        }

        Location l = b.getLocation();
        BlockMenu menu = StorageCacheUtils.getMenu(l);
        if (menu == null) {
            return;
        }
        // Sprinklers placed before a restart were never put in the map (onPlace only), which made
        // every tick throw a NullPointerException.
        Set<UUID> enabled = enabledEntities.computeIfAbsent(l, k -> new HashSet<>());
        ItemStack item = menu.getItemInSlot(13);
        PotionEffectType current = null;

        if (item != null && item.getType() == Material.POTION && item.hasItemMeta() && item.getItemMeta() instanceof PotionMeta potionMeta) {
            PotionType pt = potionMeta.getBasePotionType();
            // Water, awkward, mundane and thick potions have no effect at all.
            if (pt != null && !pt.getPotionEffects().isEmpty()) {
                current = pt.getPotionEffects().get(0).getType();
                int amplifier = (!pt.isUpgradeable()) ? 1 : 0;
                int duration = (!pt.isExtendable()) ? 9600 : 3600;
                int applied = 0;
                // The item says "all players in range": mobs are no longer buffed or counted.
                for (Entity ent : b.getWorld().getNearbyEntities(l, 10, 10, 10, Player.class::isInstance)) {
                    Player p = (Player) ent;
                    if (!enabled.contains(p.getUniqueId())) {
                        new PotionEffect(current, duration, amplifier).apply(p);
                        enabled.add(p.getUniqueId());
                        applied++;
                    }
                }
                if (applied > 0 && appliedCounts.merge(l, applied, Integer::sum) > 8) {
                    menu.consumeItem(13);
                    appliedCounts.put(l, 0);
                }
            }
        }

        // Forget players who left or whose effect from this sprinkler ran out, so they get it again.
        // (The old check waited until the player had no potion effect of any kind.)
        PotionEffectType type = current;
        enabled.removeIf(uuid -> !(Bukkit.getEntity(uuid) instanceof LivingEntity livingEntity)
                || !livingEntity.isValid()
                || (type != null && !livingEntity.hasPotionEffect(type)));
    }

    @Override
    protected boolean isSynchronized() {
        return true;
    }
}
