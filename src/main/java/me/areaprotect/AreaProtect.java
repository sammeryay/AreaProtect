package me.areaprotect;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class AreaProtect extends JavaPlugin implements Listener {

    private record Pos(String world, int x, int y, int z) {
        static Pos of(Block b) {
            return new Pos(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        }
        String save() {
            return world + "," + x + "," + y + "," + z;
        }
        static Pos load(String s) {
            if (s == null) return null;
            String[] p = s.split(",");
            return new Pos(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        }
    }

    private static final class Zone {
        Pos pos1, pos2;

        boolean contains(Block b) {
            if (pos1 == null || pos2 == null) return false;
            return b.getWorld().getName().equals(pos1.world()) && pos1.world().equals(pos2.world())
                    && between(b.getX(), pos1.x(), pos2.x())
                    && between(b.getY(), pos1.y(), pos2.y())
                    && between(b.getZ(), pos1.z(), pos2.z());
        }

        private static boolean between(int v, int a, int b) {
            return v >= Math.min(a, b) && v <= Math.max(a, b);
        }
    }

    private final Map<String, Zone> zones = new TreeMap<>();
    private final Map<UUID, String> editing = new HashMap<>(); // which zone each wand edits
    private NamespacedKey wandKey;
    private File file;

    @Override
    public void onEnable() {
        wandKey = new NamespacedKey(this, "wand");
        file = new File(getDataFolder(), "zones.yml");
        var data = YamlConfiguration.loadConfiguration(file);
        for (String name : data.getKeys(false)) {
            Zone zone = new Zone();
            zone.pos1 = Pos.load(data.getString(name + ".pos1"));
            zone.pos2 = Pos.load(data.getString(name + ".pos2"));
            zones.put(name, zone);
        }
        getServer().getPluginManager().registerEvents(this, this);
    }

    private void save() {
        var data = new YamlConfiguration();
        zones.forEach((name, zone) -> {
            data.createSection(name);
            if (zone.pos1 != null) data.set(name + ".pos1", zone.pos1.save());
            if (zone.pos2 != null) data.set(name + ".pos2", zone.pos2.save());
        });
        try {
            data.save(file);
        } catch (IOException e) {
            getLogger().severe("Could not save zones.yml: " + e.getMessage());
        }
    }

    private boolean isProtected(Block block) {
        return zones.values().stream().anyMatch(z -> z.contains(block));
    }

    private void setPos(Player player, String name, boolean first, Block block) {
        Zone zone = zones.get(name);
        Pos pos = Pos.of(block);
        if (first) zone.pos1 = pos; else zone.pos2 = pos;
        save();
        String note = "";
        if (zone.pos1 != null && zone.pos2 != null) {
            note = zone.pos1.world().equals(zone.pos2.world())
                    ? " - zone is protected" : " - both positions must be in the same world";
        }
        player.sendMessage(ChatColor.GREEN + name + " pos" + (first ? 1 : 2) + ": "
                + pos.x() + " " + pos.y() + " " + pos.z() + note);
    }

    // ---------- commands ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) return false;
        String sub = args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("list")) {
            sender.sendMessage("Zones: " + (zones.isEmpty() ? "none" : String.join(", ", zones.keySet())));
            return true;
        }
        if (sub.equals("wand")) {
            if (!(sender instanceof Player player)) return true;
            if (args.length > 1) {
                String name = args[1].toLowerCase(Locale.ROOT);
                if (!zones.containsKey(name)) return fail(sender, "No zone called " + name);
                editing.put(player.getUniqueId(), name);
            }
            ItemStack wand = new ItemStack(Material.WOODEN_AXE);
            ItemMeta meta = wand.getItemMeta();
            meta.setDisplayName(ChatColor.GOLD + "Area Wand");
            meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
            wand.setItemMeta(meta);
            player.getInventory().addItem(wand);
            String current = editing.get(player.getUniqueId());
            player.sendMessage(current == null
                    ? "Pick a zone with /areaprotect wand <name>"
                    : "Wand is editing zone: " + current);
            return true;
        }
        if (sub.equals("create") || sub.equals("delete")) {
            if (args.length != 2) return false;
            String name = args[1].toLowerCase(Locale.ROOT);
            if (sub.equals("create")) {
                if (!name.matches("[a-z0-9_-]+")) return fail(sender, "Use only letters, numbers, _ and -");
                if (zones.containsKey(name)) return fail(sender, "That zone already exists.");
                zones.put(name, new Zone());
                if (sender instanceof Player p) editing.put(p.getUniqueId(), name);
            } else {
                if (zones.remove(name) == null) return fail(sender, "No zone called " + name);
                editing.values().removeIf(name::equals);
            }
            save();
            sender.sendMessage(ChatColor.GREEN + "Zone " + name + " " + sub + "d.");
            return true;
        }
        if (sub.equals("set")) {
            if (args.length != 3 || !(args[1].equalsIgnoreCase("pos1") || args[1].equalsIgnoreCase("pos2"))) return false;
            if (!(sender instanceof Player player)) return true;
            String name = args[2].toLowerCase(Locale.ROOT);
            if (!zones.containsKey(name)) return fail(sender, "No zone called " + name);
            editing.put(player.getUniqueId(), name);
            Block looking = player.getTargetBlockExact(5);
            setPos(player, name, args[1].equalsIgnoreCase("pos1"),
                    looking != null ? looking : player.getLocation().getBlock());
            return true;
        }
        return false;
    }

    private boolean fail(CommandSender sender, String message) {
        sender.sendMessage(ChatColor.RED + message);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        String first = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) options.addAll(List.of("create", "delete", "set", "wand", "list"));
        else if (args.length == 2 && first.equals("set")) options.addAll(List.of("pos1", "pos2"));
        else if (args.length == 2 && (first.equals("delete") || first.equals("wand"))) options.addAll(zones.keySet());
        else if (args.length == 3 && first.equals("set")) options.addAll(zones.keySet());
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.startsWith(typed));
        return options;
    }

    // ---------- wand ----------

    private boolean isWand(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWand(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Block block = e.getClickedBlock();
        if (block == null || !isWand(e.getItem()) || !p.hasPermission("areaprotect.admin")) return;
        e.setCancelled(true); // no stripping or breaking with the wand
        if (e.getHand() != EquipmentSlot.HAND) return;
        String name = editing.get(p.getUniqueId());
        if (name == null || !zones.containsKey(name)) {
            p.sendMessage(ChatColor.RED + "Pick a zone with /areaprotect wand <name>");
            return;
        }
        setPos(p, name, e.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK, block);
    }

    // ---------- protection ----------

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (isWand(p.getInventory().getItemInMainHand()) && p.hasPermission("areaprotect.admin")) {
            e.setCancelled(true); // creative mode
        } else if (!p.hasPermission("areaprotect.bypass") && isProtected(e.getBlock())) {
            e.setCancelled(true);
            p.sendActionBar(net.kyori.adventure.text.Component.text("This area is protected."));
        }
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isProtected);
    }

    @EventHandler
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isProtected);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (isProtected(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (isProtected(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        // water or lava from outside can't wash protected blocks away
        if (isProtected(e.getToBlock()) && !isProtected(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent e) {
        if (moves(e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent e) {
        if (moves(e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    private boolean moves(List<Block> blocks, BlockFace direction) {
        return blocks.stream().anyMatch(b -> isProtected(b) || isProtected(b.getRelative(direction)));
    }
}
