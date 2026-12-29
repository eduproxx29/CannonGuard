package com.eduproxx.cannonguard;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.*;

public class CannonGuard extends JavaPlugin implements Listener {

    private static final String MENU_TITLE = ChatColor.DARK_GRAY + "Control del Cañón";
    private static final double MIN_POWER = 0.6;
    private static final double MAX_POWER = 2.6;
    private static final int MIN_FUSE = 20;   // 1s
    private static final int MAX_FUSE = 120;  // 6s

    private NamespacedKey itemKey, isCannonKey, powerKey, fuseKey;
    private final Map<UUID, Location> editingCannon = new HashMap<>();

    @Override
    public void onEnable() {
        itemKey = new NamespacedKey(this, "cannon_item");
        isCannonKey = new NamespacedKey(this, "is_cannon_block");
        powerKey = new NamespacedKey(this, "cannon_power");
        fuseKey = new NamespacedKey(this, "cannon_fuse");

        registerRecipe();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("CannonGuard 1.0 activado correctamente.");
    }

    private void registerRecipe() {
        ShapedRecipe recipe = new ShapedRecipe(new NamespacedKey(this, "cannon_recipe"), createCannonItem());
        recipe.shape("III", "GDR", "I I");
        recipe.setIngredient('I', Material.IRON_INGOT);
        recipe.setIngredient('D', Material.DISPENSER);
        recipe.setIngredient('G', Material.GUNPOWDER);
        recipe.setIngredient('R', Material.REDSTONE);
        Bukkit.addRecipe(recipe);
    }

    private ItemStack createCannonItem() {
        ItemStack item = new ItemStack(Material.DISPENSER);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(ChatColor.DARK_RED + "" + ChatColor.BOLD + "Cañón de TNT");
        meta.setLore(List.of(
                ChatColor.GRAY + "Clic derecho: Disparar (1 TNT + 1 Pólvora).",
                ChatColor.YELLOW + "Shift + clic derecho: Ajustar distancia y tiempo."
        ));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent event) {
        ItemStack hand = event.getItemInHand();
        if (!hand.hasItemMeta()) return;
        if (hand.getItemMeta().getPersistentDataContainer().getOrDefault(itemKey, PersistentDataType.BYTE, (byte) 0) != 1) return;

        Block block = event.getBlockPlaced();
        if (block.getState() instanceof TileState state) {
            PersistentDataContainer pdc = state.getPersistentDataContainer();
            pdc.set(isCannonKey, PersistentDataType.BYTE, (byte) 1);
            pdc.set(powerKey, PersistentDataType.DOUBLE, 1.4);
            pdc.set(fuseKey, PersistentDataType.INTEGER, 60); // 3 segundos por defecto
            state.update();
            event.getPlayer().spigot().sendMessage(ChatMessageType.ACTION_BAR,
                    new TextComponent(ChatColor.GREEN + "¡Cañón colocado! Shift + clic derecho para configurar."));
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!isCannonBlock(block)) return;
        if (event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            event.setDropItems(false);
            block.getWorld().dropItemNaturally(block.getLocation(), createCannonItem());
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block block = event.getClickedBlock();
        if (block == null || !isCannonBlock(block)) return;

        event.setCancelled(true);
        Player player = event.getPlayer();

        if (player.isSneaking()) {
            openControlMenu(player, block);
            return;
        }

        // Verificar TNT y Pólvora (salvo Creativo)
        if (player.getGameMode() != GameMode.CREATIVE) {
            int tntSlot = player.getInventory().first(Material.TNT);
            int powderSlot = player.getInventory().first(Material.GUNPOWDER);
            if (tntSlot == -1 || powderSlot == -1) {
                player.playSound(block.getLocation(), Sound.BLOCK_DISPENSER_FAIL, 1.0f, 1.0f);
                player.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                        new TextComponent(ChatColor.RED + "Necesitas 1 TNT y 1 Pólvora en el inventario."));
                return;
            }
            consumeOne(player, tntSlot);
            consumeOne(player, powderSlot);
        }

        TileState state = (TileState) block.getState();
        PersistentDataContainer pdc = state.getPersistentDataContainer();
        double power = pdc.getOrDefault(powerKey, PersistentDataType.DOUBLE, 1.4);
        int fuse = pdc.getOrDefault(fuseKey, PersistentDataType.INTEGER, 60);

        Vector dir = new Vector(0, 0.3, 1);
        if (block.getBlockData() instanceof Directional directional) {
            dir = directional.getFacing().getDirection().normalize();
        }

        Location spawnLoc = block.getLocation().add(0.5, 0.5, 0.5).add(dir.clone().multiply(1.1));
        TNTPrimed tnt = (TNTPrimed) block.getWorld().spawnEntity(spawnLoc, EntityType.TNT);
        Vector vel = dir.clone().multiply(power);
        vel.setY(vel.getY() + 0.25); // Ligero arco parabólico
        tnt.setVelocity(vel);
        tnt.setFuseTicks(fuse);
        tnt.setSource(player);

        block.getWorld().spawnParticle(Particle.EXPLOSION, spawnLoc, 2, 0.1, 0.1, 0.1, 0.01);
        block.getWorld().spawnParticle(Particle.LARGE_SMOKE, spawnLoc, 10, 0.2, 0.2, 0.2, 0.05);
        block.getWorld().playSound(spawnLoc, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.7f);
    }

    private void openControlMenu(Player player, Block block) {
        TileState state = (TileState) block.getState();
        PersistentDataContainer pdc = state.getPersistentDataContainer();
        double power = pdc.getOrDefault(powerKey, PersistentDataType.DOUBLE, 1.4);
        int fuse = pdc.getOrDefault(fuseKey, PersistentDataType.INTEGER, 60);

        Inventory inv = Bukkit.createInventory(null, 27, MENU_TITLE);
        inv.setItem(10, createIcon(Material.RED_CONCRETE, ChatColor.RED + "- Distancia (Potencia)",
                ChatColor.GRAY + "Actual: " + String.format("%.1f", power)));
        inv.setItem(11, createIcon(Material.GREEN_CONCRETE, ChatColor.GREEN + "+ Distancia (Potencia)",
                ChatColor.GRAY + "Actual: " + String.format("%.1f", power)));

        inv.setItem(15, createIcon(Material.ORANGE_CONCRETE, ChatColor.GOLD + "- Tiempo de mecha",
                ChatColor.GRAY + "Actual: " + (fuse / 20.0) + "s"));
        inv.setItem(16, createIcon(Material.LIME_CONCRETE, ChatColor.GREEN + "+ Tiempo de mecha",
                ChatColor.GRAY + "Actual: " + (fuse / 20.0) + "s"));

        editingCannon.put(player.getUniqueId(), block.getLocation());
        player.openInventory(inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!event.getView().getTitle().equals(MENU_TITLE)) return;
        event.setCancelled(true);

        Location loc = editingCannon.get(player.getUniqueId());
        if (loc == null) return;
        Block block = loc.getBlock();
        if (!isCannonBlock(block)) return;

        TileState state = (TileState) block.getState();
        PersistentDataContainer pdc = state.getPersistentDataContainer();
        double power = pdc.getOrDefault(powerKey, PersistentDataType.DOUBLE, 1.4);
        int fuse = pdc.getOrDefault(fuseKey, PersistentDataType.INTEGER, 60);

        switch (event.getRawSlot()) {
            case 10 -> power = Math.max(MIN_POWER, power - 0.2);
            case 11 -> power = Math.min(MAX_POWER, power + 0.2);
            case 15 -> fuse = Math.max(MIN_FUSE, fuse - 10);
            case 16 -> fuse = Math.min(MAX_FUSE, fuse + 10);
            default -> { return; }
        }

        pdc.set(powerKey, PersistentDataType.DOUBLE, power);
        pdc.set(fuseKey, PersistentDataType.INTEGER, fuse);
        state.update();

        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
        openControlMenu(player, block);
    }

    private boolean isCannonBlock(Block block) {
        if (block.getType() != Material.DISPENSER) return false;
        if (!(block.getState() instanceof TileState state)) return false;
        return state.getPersistentDataContainer().getOrDefault(isCannonKey, PersistentDataType.BYTE, (byte) 0) == 1;
    }

    private void consumeOne(Player player, int slot) {
        ItemStack item = player.getInventory().getItem(slot);
        if (item == null) return;
        if (item.getAmount() > 1) item.setAmount(item.getAmount() - 1);
        else player.getInventory().setItem(slot, null);
    }

    private ItemStack createIcon(Material mat, String name, String lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(List.of(lore));
        item.setItemMeta(meta);
        return item;
    }
}
