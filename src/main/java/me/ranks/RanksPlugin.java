package me.ranks;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class RanksPlugin extends JavaPlugin implements Listener {
    enum Type { VIEW, ADMIN, EDIT, PERMS, PLAYERS, ASSIGN, CUSTOM, SYMBOLS, FONTS }

    static class Gui implements InventoryHolder {
        final Type type;
        String rank;     // rank being edited
        UUID target;     // player being given a rank
        Inventory inv;

        Gui(Type type) {
            this.type = type;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    static class Rank {
        String id, label = "", symbol = "";
        int color1 = 0xAAAAAA, color2 = 0xFFFFFF, brackets, font;
        boolean gradient, bold, italic, underline, strike, magic, symbolBefore = true;
        int priority;
        boolean isDefault;
        List<String> perms = new ArrayList<>();
    }

    record Prompt(String kind, String rank, String initial) { }

    private final Map<String, Rank> ranks = new LinkedHashMap<>();
    private final Map<UUID, String> assigned = new HashMap<>();
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    private final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();
    private final Set<UUID> anvils = ConcurrentHashMap.newKeySet();
    private File file;
    private boolean loaded;

    // ---------- setup / saving ----------

    @Override
    public void onEnable() {
        file = new File(getDataFolder(), "ranks.yml");
        load();
        if (ranks.isEmpty()) {
            Rank r = new Rank();
            r.id = "default";
            r.label = "Member";
            r.isDefault = true;
            ranks.put(r.id, r);
            save();
        }
        getServer().getPluginManager().registerEvents(this, this);
        refreshAll();
    }

    @Override
    public void onDisable() {
        for (PermissionAttachment a : attachments.values()) a.remove();
        attachments.clear();
        save();
    }

    private void load() {
        if (file.exists()) {
            YamlConfiguration yml = new YamlConfiguration();
            try {
                yml.load(file);
            } catch (Exception e) {
                throw new IllegalStateException("Could not read ranks.yml", e);
            }
            ConfigurationSection rs = yml.getConfigurationSection("ranks");
            if (rs != null) {
                for (String id : rs.getKeys(false)) {
                    ConfigurationSection s = rs.getConfigurationSection(id);
                    Rank r = new Rank();
                    r.id = id;
                    r.label = s.getString("label", cap(id));
                    r.color1 = s.getInt("color1", r.color1);
                    r.color2 = s.getInt("color2", r.color2);
                    r.gradient = s.getBoolean("gradient");
                    r.bold = s.getBoolean("bold");
                    r.italic = s.getBoolean("italic");
                    r.underline = s.getBoolean("underline");
                    r.strike = s.getBoolean("strike");
                    r.magic = s.getBoolean("magic");
                    r.symbol = s.getString("symbol", "");
                    r.symbolBefore = s.getBoolean("symbol-before", true);
                    r.brackets = s.getInt("brackets");
                    r.font = s.getInt("font");
                    r.priority = s.getInt("priority");
                    r.isDefault = s.getBoolean("default");
                    r.perms = new ArrayList<>(s.getStringList("permissions"));
                    ranks.put(id, r);
                }
            }
            ConfigurationSection ps = yml.getConfigurationSection("players");
            if (ps != null) for (String id : ps.getKeys(false)) assigned.put(UUID.fromString(id), ps.getString(id));
        }
        loaded = true;
    }

    private void save() {
        if (!loaded) return;
        YamlConfiguration yml = new YamlConfiguration();
        for (Rank r : ranks.values()) {
            String p = "ranks." + r.id + ".";
            yml.set(p + "label", r.label);
            yml.set(p + "color1", r.color1);
            yml.set(p + "color2", r.color2);
            yml.set(p + "gradient", r.gradient);
            yml.set(p + "bold", r.bold);
            yml.set(p + "italic", r.italic);
            yml.set(p + "underline", r.underline);
            yml.set(p + "strike", r.strike);
            yml.set(p + "magic", r.magic);
            yml.set(p + "symbol", r.symbol);
            yml.set(p + "symbol-before", r.symbolBefore);
            yml.set(p + "brackets", r.brackets);
            yml.set(p + "font", r.font);
            yml.set(p + "priority", r.priority);
            yml.set(p + "default", r.isDefault);
            yml.set(p + "permissions", r.perms);
        }
        assigned.forEach((id, rank) -> yml.set("players." + id, rank));
        try {
            yml.save(file);
        } catch (IOException e) {
            getLogger().severe("Could not save ranks.yml: " + e.getMessage());
        }
    }

    // ---------- helpers ----------

    static final String[] CNAMES = {"Black", "Dark Blue", "Dark Green", "Dark Aqua", "Dark Red", "Purple", "Gold", "Gray",
            "Dark Gray", "Blue", "Green", "Aqua", "Red", "Pink", "Yellow", "White"};
    static final int[] CHEX = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
    static final Material[] CMAT = {Material.BLACK_CONCRETE, Material.BLUE_CONCRETE, Material.GREEN_CONCRETE,
            Material.CYAN_CONCRETE, Material.RED_CONCRETE, Material.PURPLE_CONCRETE, Material.ORANGE_CONCRETE,
            Material.LIGHT_GRAY_CONCRETE, Material.GRAY_CONCRETE, Material.LIGHT_BLUE_CONCRETE,
            Material.LIME_CONCRETE, Material.DIAMOND_BLOCK, Material.REDSTONE_BLOCK, Material.MAGENTA_CONCRETE,
            Material.YELLOW_CONCRETE, Material.WHITE_CONCRETE};
    static final String[] SYMBOLS = {"★", "☆", "❤", "♥", "⚔", "☠", "♛", "⚡", "✦", "✿", "☯", "❄", "☀", "☾", "♫", "✪",
            "✚", "➤", "◆", "♣", "♠", "♦", "☘", "⚑", "✈", "✂", "☢", "❖", "✧", "☺"};
    static final String[][] BRACKETS = {{"[", "]"}, {"(", ")"}, {"{", "}"}, {"<", ">"}, {"", ""}};

    static final String[] FONT_NAMES = {"Normal", "Small Caps", "Bold", "Bold Italic", "Script", "Gothic", "Monospace", "Sans Bold", "Fullwidth", "Circled"};
    private static final String SMALL_CAPS = "ᴀʙᴄᴅᴇғɢʜɪᴊᴋʟᴍɴᴏᴘǫʀsᴛᴜᴠᴡxʏᴢ";
    // upper and lower starting points for fonts 2..9
    private static final int[][] FONT_BASE = {{0x1D400, 0x1D41A}, {0x1D468, 0x1D482}, {0x1D4D0, 0x1D4EA}, {0x1D56C, 0x1D586},
            {0x1D670, 0x1D68A}, {0x1D5D4, 0x1D5EE}, {0xFF21, 0xFF41}, {0x24B6, 0x24D0}};

    /** Rewrites letters in a fancy Unicode alphabet (works in any chat). */
    static String font(String text, int f) {
        if (f <= 0 || f >= FONT_NAMES.length) return text;
        StringBuilder sb = new StringBuilder();
        text.codePoints().forEach(c -> {
            boolean up = c >= 'A' && c <= 'Z', lo = c >= 'a' && c <= 'z';
            if (!up && !lo) sb.appendCodePoint(c);
            else if (f == 1) sb.appendCodePoint(SMALL_CAPS.codePointAt(up ? c - 'A' : c - 'a'));
            else sb.appendCodePoint(FONT_BASE[f - 2][up ? 0 : 1] + (up ? c - 'A' : c - 'a'));
        });
        return sb.toString();
    }

    static String cap(String id) {
        return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }

    private static String hexText(int rgb) {
        return String.format("#%06X", rgb & 0xFFFFFF);
    }

    private static int lerp(int a, int b, double f) {
        int r = (int) Math.round(((a >> 16) & 255) * (1 - f) + ((b >> 16) & 255) * f);
        int g = (int) Math.round(((a >> 8) & 255) * (1 - f) + ((b >> 8) & 255) * f);
        int bl = (int) Math.round((a & 255) * (1 - f) + (b & 255) * f);
        return (r << 16) | (g << 8) | bl;
    }

    /** The rank tag with its colors, fade, styles, symbol and brackets. */
    static String fmt(Rank r) {
        String[] br = BRACKETS[Math.floorMod(r.brackets, BRACKETS.length)];
        String sym = r.symbol.isEmpty() ? "" : r.symbol;
        String inner = (!sym.isEmpty() && r.symbolBefore ? sym + " " : "") + font(r.label, r.font) + (!sym.isEmpty() && !r.symbolBefore ? " " + sym : "");
        String full = br[0] + inner + br[1];
        StringBuilder styles = new StringBuilder();
        if (r.bold) styles.append(net.md_5.bungee.api.ChatColor.BOLD);
        if (r.italic) styles.append(net.md_5.bungee.api.ChatColor.ITALIC);
        if (r.underline) styles.append(net.md_5.bungee.api.ChatColor.UNDERLINE);
        if (r.strike) styles.append(net.md_5.bungee.api.ChatColor.STRIKETHROUGH);
        if (r.magic) styles.append(net.md_5.bungee.api.ChatColor.MAGIC);
        StringBuilder sb = new StringBuilder();
        int[] chars = full.codePoints().toArray();
        int n = chars.length;
        for (int i = 0; i < n; i++) {
            int c = r.gradient && n > 1 ? lerp(r.color1, r.color2, i / (double) (n - 1)) : r.color1;
            sb.append(net.md_5.bungee.api.ChatColor.of(hexText(c))).append(styles).appendCodePoint(chars[i]);
        }
        return sb.append(net.md_5.bungee.api.ChatColor.RESET).toString();
    }

    private static final Pattern HEX = Pattern.compile("&#([0-9a-fA-F]{6})");

    /** Turns &a and &#RRGGBB codes into real colors. */
    static String color(String s) {
        Matcher m = HEX.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(net.md_5.bungee.api.ChatColor.of("#" + m.group(1)).toString()));
        m.appendTail(sb);
        return net.md_5.bungee.api.ChatColor.translateAlternateColorCodes('&', sb.toString());
    }

    private Rank defaultRank() {
        for (Rank r : ranks.values()) if (r.isDefault) return r;
        return null;
    }

    private Rank rankOf(UUID id) {
        Rank r = ranks.get(assigned.get(id));
        return r != null ? r : defaultRank();
    }

    private List<Rank> sorted() {
        List<Rank> list = new ArrayList<>(ranks.values());
        list.sort(Comparator.comparingInt((Rank r) -> r.priority).reversed().thenComparing(r -> r.id));
        return list;
    }

    private void applyPlayer(Player p) {
        PermissionAttachment old = attachments.remove(p.getUniqueId());
        if (old != null) old.remove();
        Rank r = rankOf(p.getUniqueId());
        if (r != null) {
            PermissionAttachment a = p.addAttachment(this);
            for (String perm : r.perms) {
                if (perm.startsWith("-")) a.setPermission(perm.substring(1), false);
                else a.setPermission(perm, true);
            }
            attachments.put(p.getUniqueId(), a);
            p.setPlayerListName(fmt(r) + ChatColor.RESET + " " + p.getName());
        } else {
            p.setPlayerListName(null);
        }
        p.updateCommands();
    }

    private void refreshAll() {
        for (Player p : Bukkit.getOnlinePlayers()) applyPlayer(p);
    }

    private void changed() {
        save();
        refreshAll();
    }

    private static void msg(CommandSender p, String text) {
        p.sendMessage(ChatColor.GOLD + "[Ranks] " + ChatColor.WHITE + text);
    }

    private static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.RESET + name);
        List<String> l = new ArrayList<>();
        for (String s : lore) l.add(ChatColor.GRAY + s);
        meta.setLore(l);
        it.setItemMeta(meta);
        return it;
    }

    private static String onOff(boolean b) {
        return b ? ChatColor.GREEN + "YES" : ChatColor.RED + "NO";
    }

    // ---------- commands ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean admin = sender.hasPermission("ranks.admin");
        String sub = args.length == 0 ? "menu" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "menu" -> {
                if (!(sender instanceof Player p)) { msg(sender, "Players only."); return true; }
                open(p, admin ? Type.ADMIN : Type.VIEW, null, null);
            }
            case "set" -> {
                if (!admin) { msg(sender, "No permission."); return true; }
                if (args.length < 3) { msg(sender, "/rank set <player> <rank>"); return true; }
                @SuppressWarnings("deprecation")
                OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
                Rank r = ranks.get(args[2].toLowerCase(Locale.ROOT));
                if (!target.isOnline() && !target.hasPlayedBefore()) msg(sender, "That player has never joined.");
                else if (r == null) msg(sender, "No such rank.");
                else {
                    assigned.put(target.getUniqueId(), r.id);
                    changed();
                    msg(sender, "Gave " + args[1] + " the rank " + r.id + ".");
                }
            }
            case "create" -> {
                if (!admin) { msg(sender, "No permission."); return true; }
                String id = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                if (createRank(id) == null) msg(sender, "/rank create <name> (2-16 letters/numbers/_, not taken)");
                else msg(sender, "Created rank " + id + ". Edit it in /rank.");
            }
            case "delete" -> {
                if (!admin) { msg(sender, "No permission."); return true; }
                String id = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
                msg(sender, deleteRank(id));
            }
            default -> {
                msg(sender, "/rank (menu)");
                if (admin) msg(sender, "/rank set <player> <rank>, create <name>, delete <name>");
            }
        }
        return true;
    }

    private Rank createRank(String id) {
        if (!id.matches("[a-z0-9_]{2,16}") || ranks.containsKey(id)) return null;
        Rank r = new Rank();
        r.id = id;
        r.label = cap(id);
        ranks.put(id, r);
        changed();
        return r;
    }

    private String deleteRank(String id) {
        Rank r = ranks.get(id);
        if (r == null) return "No such rank.";
        if (r.isDefault) return "You can't delete the default rank. Make another rank default first.";
        ranks.remove(id);
        assigned.values().removeIf(id::equals);
        changed();
        return "Deleted rank " + id + ".";
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("ranks.admin")) return List.of();
        if (args.length == 1) return List.of("set", "create", "delete").stream().filter(s -> s.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 3 && args[0].equalsIgnoreCase("set") || args.length == 2 && args[0].equalsIgnoreCase("delete"))
            return new ArrayList<>(ranks.keySet());
        return null;
    }

    // ---------- GUI ----------

    private void open(Player p, Type type, String rank, UUID target) {
        Gui g = new Gui(type);
        g.rank = rank;
        g.target = target;
        String title = switch (type) {
            case VIEW -> "Ranks";
            case ADMIN -> "Rank Admin Panel";
            case EDIT -> "Edit Rank: " + rank;
            case PERMS -> "Permissions: " + rank;
            case PLAYERS -> "Give a Rank: pick a player";
            case CUSTOM -> "Customize: " + rank;
            case SYMBOLS -> "Pick a symbol";
            case FONTS -> "Pick a font";
            default -> "Pick a rank";
        };
        g.inv = Bukkit.createInventory(g, type == Type.EDIT ? 27 : 54, title);
        build(g, p);
        p.openInventory(g.inv);
    }

    private ItemStack rankItem(Rank r, Rank mine, boolean admin) {
        List<String> lore = new ArrayList<>();
        lore.add("Priority: " + r.priority + (r.isDefault ? "  (default)" : ""));
        lore.add("Permissions: " + r.perms.size());
        if (admin) lore.add("Click to edit");
        if (r == mine) lore.add(ChatColor.GREEN + "This is your rank");
        return item(r == mine ? Material.ENCHANTED_BOOK : Material.NAME_TAG, fmt(r) + ChatColor.WHITE + " (" + r.id + ")", lore.toArray(new String[0]));
    }

    private void build(Gui g, Player p) {
        Inventory inv = g.inv;
        inv.clear();
        Rank mine = rankOf(p.getUniqueId());
        switch (g.type) {
            case VIEW, ADMIN -> {
                int slot = 0;
                for (Rank r : sorted()) {
                    if (slot >= 45) break;
                    inv.setItem(slot++, rankItem(r, mine, g.type == Type.ADMIN));
                }
                if (g.type == Type.ADMIN) {
                    inv.setItem(48, item(Material.EMERALD, ChatColor.GREEN + "Create new rank", "Click, then type a name in the anvil"));
                    inv.setItem(50, item(Material.PLAYER_HEAD, ChatColor.AQUA + "Give a rank to a player", "Pick an online player"));
                }
                inv.setItem(49, item(Material.BOOK, ChatColor.GOLD + "Your rank", mine == null ? "none" : fmt(mine)));
            }
            case EDIT -> {
                Rank r = ranks.get(g.rank);
                if (r == null) return;
                inv.setItem(4, item(Material.NAME_TAG, fmt(r) + ChatColor.WHITE + " " + p.getName(), "Preview in chat"));
                inv.setItem(10, item(Material.NAME_TAG, ChatColor.LIGHT_PURPLE + "Name & Style", "Name, colors, fade, bold, symbol...", "Click to customize"));
                inv.setItem(12, item(Material.COMPARATOR, ChatColor.YELLOW + "Priority: " + r.priority, "Higher shows higher in lists.", "Left click +1, right click -1", "Shift click: 10 at a time"));
                inv.setItem(14, item(Material.LIME_DYE, ChatColor.YELLOW + "Default rank: " + onOff(r.isDefault), "Given to players with no rank", "Click to make this the default"));
                inv.setItem(16, item(Material.CHEST, ChatColor.YELLOW + "Permissions (" + r.perms.size() + ")", "Click to manage"));
                inv.setItem(22, item(Material.TNT, ChatColor.RED + "Delete rank", "Shift + click to delete"));
                inv.setItem(26, item(Material.ARROW, ChatColor.RED + "Back"));
            }
            case PERMS -> {
                Rank r = ranks.get(g.rank);
                if (r == null) return;
                int slot = 0;
                for (String perm : r.perms) {
                    if (slot >= 45) break;
                    inv.setItem(slot++, item(Material.PAPER, ChatColor.WHITE + perm, "Click to remove"));
                }
                inv.setItem(48, item(Material.EMERALD, ChatColor.GREEN + "Add permission", "Click, then type it in the anvil", "Start with - to deny, e.g. -essentials.fly"));
                inv.setItem(53, item(Material.ARROW, ChatColor.RED + "Back"));
            }
            case PLAYERS -> {
                int slot = 0;
                Set<UUID> ids = new LinkedHashSet<>();
                for (Player o : Bukkit.getOnlinePlayers()) ids.add(o.getUniqueId());
                ids.addAll(assigned.keySet());
                for (UUID id : ids) {
                    if (slot >= 45) break;
                    ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                    SkullMeta meta = (SkullMeta) head.getItemMeta();
                    meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
                    meta.setDisplayName(ChatColor.WHITE + nameOf(id));
                    Rank r = rankOf(id);
                    meta.setLore(List.of(ChatColor.GRAY + "Rank: " + (r == null ? "none" : fmt(r)), ChatColor.GRAY + "Click to change"));
                    head.setItemMeta(meta);
                    inv.setItem(slot++, head);
                }
                inv.setItem(49, item(Material.COMPASS, ChatColor.AQUA + "Find a player by name", "For players who are offline"));
                inv.setItem(53, item(Material.ARROW, ChatColor.RED + "Back"));
            }
            case CUSTOM -> {
                Rank r = ranks.get(g.rank);
                if (r == null) return;
                inv.setItem(4, item(Material.NAME_TAG, fmt(r) + ChatColor.WHITE + " " + p.getName(), "Live preview"));
                inv.setItem(0, item(Material.BARRIER, ChatColor.RED + "Reset style"));
                inv.setItem(1, item(Material.WRITABLE_BOOK, ChatColor.YELLOW + "Rename: " + r.label, "Click, then type the new name"));
                String[] br = BRACKETS[Math.floorMod(r.brackets, BRACKETS.length)];
                inv.setItem(3, item(Material.BOOK, ChatColor.WHITE + "Font: " + FONT_NAMES[r.font], "Fancy letters like 𝓢𝓬𝓻𝓲𝓹𝓽 or ꜱᴍᴀʟʟ ᴄᴀᴘꜱ", "Click to pick a font"));
                inv.setItem(2, item(Material.COMPARATOR, ChatColor.WHITE + "Brackets: " + (br[0].isEmpty() ? "none" : br[0] + " " + br[1]), "Click to switch"));
                for (int i = 0; i < 16; i++) {
                    inv.setItem(9 + i, item(CMAT[i], ChatColor.WHITE + "Color 1: " + CNAMES[i], "Click to set the main color"));
                    inv.setItem(27 + i, item(CMAT[i], ChatColor.WHITE + "Color 2: " + CNAMES[i], "Click to mix it in (fade)"));
                }
                inv.setItem(25, item(Material.PAINTING, ChatColor.AQUA + "Custom hex for Color 1", "Now: " + hexText(r.color1), "Click, then type e.g. #FF8800"));
                inv.setItem(43, item(Material.PAINTING, ChatColor.AQUA + "Custom hex for Color 2", "Now: " + hexText(r.color2), "Click, then type e.g. #FF8800"));
                inv.setItem(45, item(Material.ANVIL, ChatColor.WHITE + "Bold: " + onOff(r.bold)));
                inv.setItem(46, item(Material.FEATHER, ChatColor.WHITE + "Italic: " + onOff(r.italic)));
                inv.setItem(47, item(Material.STICK, ChatColor.WHITE + "Underline: " + onOff(r.underline)));
                inv.setItem(48, item(Material.SHEARS, ChatColor.WHITE + "Strikethrough: " + onOff(r.strike)));
                inv.setItem(49, item(Material.ENDER_EYE, ChatColor.WHITE + "Magic (scrambled): " + onOff(r.magic)));
                inv.setItem(50, item(Material.PRISMARINE_SHARD, ChatColor.WHITE + "Mix 2 colors: " + onOff(r.gradient), "Fades Color 1 into Color 2"));
                inv.setItem(51, item(Material.NETHER_STAR, ChatColor.WHITE + "Symbol: " + (r.symbol.isEmpty() ? "none" : r.symbol), "Click to pick a symbol"));
                inv.setItem(53, item(Material.EMERALD, ChatColor.GREEN + "Done", "Back to the rank"));
            }
            case FONTS -> {
                Rank r = ranks.get(g.rank);
                if (r == null) return;
                inv.setItem(4, item(Material.NAME_TAG, fmt(r) + ChatColor.WHITE + " " + p.getName(), "Live preview"));
                for (int i = 0; i < FONT_NAMES.length; i++) {
                    inv.setItem(9 + i, item(i == r.font ? Material.ENCHANTED_BOOK : Material.PAPER,
                            ChatColor.WHITE + font(r.label, i), FONT_NAMES[i] + (i == r.font ? " (selected)" : ""), "Click to use"));
                }
                inv.setItem(53, item(Material.ARROW, ChatColor.RED + "Back"));
            }
            case SYMBOLS -> {
                Rank r = ranks.get(g.rank);
                if (r == null) return;
                inv.setItem(4, item(Material.NAME_TAG, fmt(r) + ChatColor.WHITE + " " + p.getName(), "Live preview"));
                for (int i = 0; i < SYMBOLS.length; i++) inv.setItem(9 + i, item(Material.PAPER, ChatColor.WHITE + SYMBOLS[i], "Click to use"));
                inv.setItem(45, item(Material.BARRIER, ChatColor.RED + "No symbol"));
                inv.setItem(47, item(Material.COMPARATOR, ChatColor.WHITE + "Position: " + (r.symbolBefore ? "before name" : "after name"), "Click to switch"));
                inv.setItem(53, item(Material.ARROW, ChatColor.RED + "Back"));
            }
            case ASSIGN -> {
                int slot = 0;
                for (Rank r : sorted()) {
                    if (slot >= 45) break;
                    inv.setItem(slot++, item(Material.NAME_TAG, fmt(r) + ChatColor.WHITE + " (" + r.id + ")", "Click to give " + nameOf(g.target) + " this rank"));
                }
                inv.setItem(53, item(Material.ARROW, ChatColor.RED + "Back"));
            }
        }
    }

    private static String nameOf(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "player" : n;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Gui g)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) return;
        if (g.type != Type.VIEW && !p.hasPermission("ranks.admin")) {
            p.closeInventory();
            return;
        }
        int s = e.getRawSlot();
        switch (g.type) {
            case VIEW -> { }
            case ADMIN -> {
                List<Rank> list = sorted();
                if (s >= 0 && s < list.size() && s < 45) open(p, Type.EDIT, list.get(s).id, null);
                else if (s == 48) startPrompt(p, new Prompt("create", null, "Name"), "Type a name for the new rank, then you'll style it.");
                else if (s == 50) open(p, Type.PLAYERS, null, null);
            }
            case EDIT -> {
                Rank r = ranks.get(g.rank);
                if (r == null) { open(p, Type.ADMIN, null, null); return; }
                switch (s) {
                    case 10 -> { open(p, Type.CUSTOM, r.id, null); return; }
                    case 12 -> r.priority += (e.isLeftClick() ? 1 : -1) * (e.isShiftClick() ? 10 : 1);
                    case 14 -> {
                        for (Rank o : ranks.values()) o.isDefault = false;
                        r.isDefault = true;
                    }
                    case 16 -> { open(p, Type.PERMS, r.id, null); return; }
                    case 22 -> {
                        if (!e.isShiftClick()) { msg(p, "Shift + click to delete."); return; }
                        msg(p, deleteRank(r.id));
                        open(p, Type.ADMIN, null, null);
                        return;
                    }
                    case 26 -> { open(p, Type.ADMIN, null, null); return; }
                    default -> { return; }
                }
                changed();
                build(g, p);
            }
            case PERMS -> {
                Rank r = ranks.get(g.rank);
                if (r == null) return;
                if (s == 53) { open(p, Type.EDIT, r.id, null); return; }
                if (s == 48) { startPrompt(p, new Prompt("perm", r.id, "permission.node"), "Type a permission, like essentials.fly (start with - to deny)."); return; }
                if (s >= 0 && s < r.perms.size() && s < 45) {
                    r.perms.remove(s);
                    changed();
                    build(g, p);
                }
            }
            case CUSTOM -> {
                Rank r = ranks.get(g.rank);
                if (r == null) { open(p, Type.ADMIN, null, null); return; }
                if (s >= 9 && s <= 24) r.color1 = CHEX[s - 9];
                else if (s >= 27 && s <= 42) { r.color2 = CHEX[s - 27]; r.gradient = true; }
                else if (s == 25) { startPrompt(p, new Prompt("hex1", r.id, hexText(r.color1)), "Type a hex color like #FF8800."); return; }
                else if (s == 43) { startPrompt(p, new Prompt("hex2", r.id, hexText(r.color2)), "Type a hex color like #FF8800."); return; }
                else if (s == 1) { startPrompt(p, new Prompt("label", r.id, r.label), "Type the new rank name."); return; }
                else if (s == 2) r.brackets = (r.brackets + 1) % BRACKETS.length;
                else if (s == 3) { open(p, Type.FONTS, r.id, null); return; }
                else if (s == 0) {
                    r.color1 = 0xAAAAAA; r.color2 = 0xFFFFFF; r.gradient = false;
                    r.bold = r.italic = r.underline = r.strike = r.magic = false;
                    r.symbol = ""; r.symbolBefore = true; r.brackets = 0; r.font = 0;
                }
                else if (s == 45) r.bold = !r.bold;
                else if (s == 46) r.italic = !r.italic;
                else if (s == 47) r.underline = !r.underline;
                else if (s == 48) r.strike = !r.strike;
                else if (s == 49) r.magic = !r.magic;
                else if (s == 50) r.gradient = !r.gradient;
                else if (s == 51) { open(p, Type.SYMBOLS, r.id, null); return; }
                else if (s == 53) { open(p, Type.EDIT, r.id, null); return; }
                else return;
                changed();
                build(g, p);
            }
            case FONTS -> {
                Rank r = ranks.get(g.rank);
                if (r == null) { open(p, Type.ADMIN, null, null); return; }
                if (s >= 9 && s < 9 + FONT_NAMES.length) r.font = s - 9;
                else if (s == 53) { open(p, Type.CUSTOM, r.id, null); return; }
                else return;
                changed();
                build(g, p);
            }
            case SYMBOLS -> {
                Rank r = ranks.get(g.rank);
                if (r == null) { open(p, Type.ADMIN, null, null); return; }
                if (s >= 9 && s < 9 + SYMBOLS.length) r.symbol = SYMBOLS[s - 9];
                else if (s == 45) r.symbol = "";
                else if (s == 47) r.symbolBefore = !r.symbolBefore;
                else if (s == 53) { open(p, Type.CUSTOM, r.id, null); return; }
                else return;
                changed();
                build(g, p);
            }
            case PLAYERS -> {
                if (s == 53) { open(p, Type.ADMIN, null, null); return; }
                if (s == 49) { startPrompt(p, new Prompt("find", null, "PlayerName"), "Type the player's name."); return; }
                ItemStack it = e.getCurrentItem();
                if (it != null && it.getItemMeta() instanceof SkullMeta sm && sm.getOwningPlayer() != null)
                    open(p, Type.ASSIGN, null, sm.getOwningPlayer().getUniqueId());
            }
            case ASSIGN -> {
                if (s == 53) { open(p, Type.PLAYERS, null, null); return; }
                List<Rank> list = sorted();
                if (s >= 0 && s < list.size() && s < 45) {
                    assigned.put(g.target, list.get(s).id);
                    changed();
                    msg(p, "Gave " + nameOf(g.target) + " the rank " + list.get(s).id + ".");
                    open(p, Type.PLAYERS, null, null);
                }
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    private static ItemStack plain(String name, String... lore) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        List<String> l = new ArrayList<>();
        for (String x : lore) l.add(ChatColor.GRAY + x);
        meta.setLore(l);
        it.setItemMeta(meta);
        return it;
    }

    /** Opens an anvil: type in the name box, then click the paper on the right. */
    private void startPrompt(Player p, Prompt prompt, String hint) {
        prompts.put(p.getUniqueId(), prompt);
        p.closeInventory();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!p.isOnline()) return;
            Inventory inv = Bukkit.createInventory(p, InventoryType.ANVIL, "Type here, click the paper");
            inv.setItem(0, plain(prompt.initial()));
            inv.setItem(2, plain(prompt.initial(), "Click to confirm"));
            anvils.add(p.getUniqueId());
            p.openInventory(inv);
            msg(p, hint);
        });
    }

    @EventHandler
    public void onPrepare(PrepareAnvilEvent e) {
        if (!(e.getView().getPlayer() instanceof Player p) || !anvils.contains(p.getUniqueId())) return;
        Prompt pr = prompts.get(p.getUniqueId());
        if (pr == null) return;
        AnvilView v = e.getView();
        String t = v.getRenameText();
        if (t == null || t.isBlank()) t = pr.initial();
        e.setResult(plain(t, "Click to confirm"));
        v.setRepairCost(0);
    }

    @EventHandler
    public void onAnvilClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !anvils.contains(p.getUniqueId())) return;
        e.setCancelled(true);
        Prompt pr = prompts.get(p.getUniqueId());
        if (pr == null || e.getRawSlot() != 2) return;
        String text = pr.initial();
        if (e.getView() instanceof AnvilView v && v.getRenameText() != null && !v.getRenameText().isBlank()) text = v.getRenameText();
        prompts.remove(p.getUniqueId());
        String finalText = text.trim();
        p.closeInventory();
        Bukkit.getScheduler().runTask(this, () -> finish(p, pr, finalText));
    }

    @EventHandler
    public void onAnvilDrag(InventoryDragEvent e) {
        if (anvils.contains(e.getWhoClicked().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onAnvilClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p) || e.getInventory().getType() != InventoryType.ANVIL) return;
        if (!anvils.remove(p.getUniqueId())) return;
        e.getInventory().clear(); // never hand the helper papers to the player
        Prompt pr = prompts.remove(p.getUniqueId());
        if (pr != null) Bukkit.getScheduler().runTask(this, () -> back(p, pr)); // closed with Esc
    }

    private void back(Player p, Prompt pr) {
        if (!p.isOnline() || !p.hasPermission("ranks.admin")) return;
        switch (pr.kind()) {
            case "hex1", "hex2", "label" -> open(p, ranks.containsKey(pr.rank()) ? Type.CUSTOM : Type.ADMIN, pr.rank(), null);
            case "perm" -> open(p, ranks.containsKey(pr.rank()) ? Type.PERMS : Type.ADMIN, pr.rank(), null);
            case "find" -> open(p, Type.PLAYERS, null, null);
            default -> open(p, Type.ADMIN, null, null);
        }
    }

    private void finish(Player p, Prompt pr, String text) {
        if (!p.isOnline() || !p.hasPermission("ranks.admin")) return;
        switch (pr.kind()) {
            case "create" -> {
                String label = text.length() > 16 ? text.substring(0, 16) : text;
                Rank r = createRank(label.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", ""));
                if (r == null) { msg(p, "Invalid or taken name. Use 2-16 letters or numbers."); open(p, Type.ADMIN, null, null); }
                else {
                    r.label = label;
                    changed();
                    open(p, Type.CUSTOM, r.id, null); // straight into the style editor
                }
            }
            case "label" -> {
                Rank r = ranks.get(pr.rank());
                if (r != null && !text.isEmpty()) { r.label = text.length() > 16 ? text.substring(0, 16) : text; changed(); }
                open(p, r != null ? Type.CUSTOM : Type.ADMIN, pr.rank(), null);
            }
            case "hex1", "hex2" -> {
                Rank r = ranks.get(pr.rank());
                String h = text.replace("#", "");
                if (r != null && h.matches("[0-9a-fA-F]{6}")) {
                    int rgb = Integer.parseInt(h, 16);
                    if (pr.kind().equals("hex1")) r.color1 = rgb;
                    else { r.color2 = rgb; r.gradient = true; }
                    changed();
                } else msg(p, "That wasn't a hex color like #FF8800.");
                open(p, r != null ? Type.CUSTOM : Type.ADMIN, pr.rank(), null);
            }
            case "perm" -> {
                Rank r = ranks.get(pr.rank());
                if (r != null) {
                    if (!r.perms.contains(text)) r.perms.add(text);
                    changed();
                    open(p, Type.PERMS, r.id, null);
                } else open(p, Type.ADMIN, null, null);
            }
            case "find" -> {
                @SuppressWarnings("deprecation")
                OfflinePlayer o = Bukkit.getOfflinePlayer(text);
                if (o.isOnline() || o.hasPlayedBefore()) open(p, Type.ASSIGN, null, o.getUniqueId());
                else { msg(p, "That player has never joined."); open(p, Type.PLAYERS, null, null); }
            }
            default -> { }
        }
    }

    // ---------- chat ----------

    /** Adds the rank after the team name (if any) and before the username. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        Rank r = rankOf(e.getPlayer().getUniqueId());
        if (r == null) return;
        String pre = (fmt(r) + ChatColor.RESET).replace("%", "%%");
        String f = e.getFormat();
        if (f.contains("<%1$s>")) f = f.replace("<%1$s>", pre + " <%1$s>");
        else f = pre + " " + f;
        e.setFormat(f);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        applyPlayer(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        PermissionAttachment a = attachments.remove(e.getPlayer().getUniqueId());
        if (a != null) a.remove();
        prompts.remove(e.getPlayer().getUniqueId());
        anvils.remove(e.getPlayer().getUniqueId());
    }
}
