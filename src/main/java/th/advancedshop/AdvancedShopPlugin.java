package th.advancedshop;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class AdvancedShopPlugin extends JavaPlugin implements Listener {
    private Connection db;
    private NamespacedKey actionKey;
    private final Map<UUID, Long> lastAction = new ConcurrentHashMap<>();
    private final Map<UUID, String> categoryView = new HashMap<>();
    private final Map<UUID, String> searchView = new HashMap<>();
    private final Map<UUID, Integer> pageView = new HashMap<>();
    private final Map<UUID, Integer> selectedQuantity = new HashMap<>();
    private final Set<UUID> sellMode = ConcurrentHashMap.newKeySet();

    @Override public void onEnable() {
        saveDefaultConfig(); saveResource("messages.yml", false);
        generateMaterialDefaults();
        actionKey = new NamespacedKey(this, "action");
        try { openDatabase(); } catch (Exception ex) { getLogger().severe("Could not open SQLite: " + ex.getMessage()); getServer().getPluginManager().disablePlugin(this); return; }
        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("shop")).setExecutor(this);
        Objects.requireNonNull(getCommand("money")).setExecutor(this);
        Objects.requireNonNull(getCommand("eco")).setExecutor(this);
        getLogger().info("AdvancedShop 26.3 enabled (Paper API 26.3.build.273-stable, Java 25).");
    }
    @Override public void onDisable() { try { if (db != null) db.close(); } catch (SQLException ignored) {} }
    private void openDatabase() throws Exception {
        File f = new File(getDataFolder(), "advancedshop.db"); getDataFolder().mkdirs();
        db = DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath());
        try (Statement s = db.createStatement()) {
            s.executeUpdate("PRAGMA journal_mode=WAL");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS accounts(uuid TEXT PRIMARY KEY,name TEXT NOT NULL,balance REAL NOT NULL CHECK(balance>=0))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS transactions(id INTEGER PRIMARY KEY AUTOINCREMENT,ts INTEGER NOT NULL,player_uuid TEXT NOT NULL,player_name TEXT NOT NULL,type TEXT NOT NULL,amount REAL NOT NULL,detail TEXT NOT NULL)");
        }
    }
    /** Adds a priced entry for every survival-relevant Paper item Material. Existing config values always win. */
    private void generateMaterialDefaults() {
        Set<Material> unavailable = EnumSet.of(Material.BARRIER, Material.BEDROCK, Material.COMMAND_BLOCK,
                Material.CHAIN_COMMAND_BLOCK, Material.REPEATING_COMMAND_BLOCK, Material.COMMAND_BLOCK_MINECART,
                Material.STRUCTURE_BLOCK, Material.STRUCTURE_VOID, Material.JIGSAW, Material.DEBUG_STICK,
                Material.KNOWLEDGE_BOOK, Material.LIGHT, Material.SPAWNER, Material.END_PORTAL_FRAME,
                Material.REINFORCED_DEEPSLATE, Material.BUDDING_AMETHYST);
        for (Material material : Material.values()) {
            if (!material.isItem() || material.isAir() || unavailable.contains(material)) continue;
            String key = material.name().toLowerCase(Locale.ROOT);
            if (key.endsWith("_spawn_egg") || key.equals("knowledge_book")) continue;
            String path = "items." + key;
            String category = categoryOf(material);
            double buy = defaultBuyPrice(material, category);
            double sell = roundMoney(buy * defaultSellRate(material, category));
            getConfig().addDefault(path + ".material", material.name());
            getConfig().addDefault(path + ".category", category);
            getConfig().addDefault(path + ".buy", buy);
            getConfig().addDefault(path + ".sell", sell);
            getConfig().addDefault(path + ".amount", 1);
            getConfig().addDefault(path + ".name", "&f" + material.name().replace('_', ' '));
        }
        getConfig().options().copyDefaults(true);
    }
    private String categoryOf(Material m) {
        String n = m.name();
        if (n.endsWith("_SWORD") || n.endsWith("_BOW") || n.endsWith("_CROSSBOW") || n.equals("TRIDENT") || n.equals("MACE") || n.equals("ARROW") || n.endsWith("_ARROW")) return "weapons";
        if (n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE") || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS") || n.equals("ELYTRA") || n.equals("SHIELD") || n.equals("TURTLE_SCUTE")) return "armor";
        if (n.endsWith("_PICKAXE") || n.endsWith("_AXE") || n.endsWith("_SHOVEL") || n.endsWith("_HOE") || n.equals("SHEARS") || n.equals("FISHING_ROD") || n.equals("FLINT_AND_STEEL") || n.equals("BRUSH") || n.equals("COMPASS") || n.equals("CLOCK") || n.equals("SPYGLASS")) return "tools";
        if (m.isEdible()) return "food";
        if (n.contains("POTION") || n.contains("BREWING") || n.contains("BLAZE_POWDER") || n.contains("GHAST_TEAR") || n.contains("FERMENTED_SPIDER_EYE") || n.contains("NETHER_WART") || n.contains("CAULDRON")) return "brewing";
        if (n.contains("REDSTONE") || n.contains("REPEATER") || n.contains("COMPARATOR") || n.contains("PISTON") || n.contains("OBSERVER") || n.contains("HOPPER") || n.contains("DISPENSER") || n.contains("DROPPER") || n.contains("LEVER") || n.contains("BUTTON") || n.contains("PRESSURE_PLATE") || n.contains("RAIL") || n.contains("TRIPWIRE") || n.equals("TNT") || n.contains("SCULK_SENSOR")) return "redstone";
        if (n.contains("SEEDS") || n.endsWith("_SAPLING") || n.contains("CROP") || n.contains("BONE_MEAL") || n.equals("WHEAT") || n.equals("SUGAR_CANE") || n.equals("BAMBOO") || n.equals("CACTUS") || n.equals("PUMPKIN") || n.equals("MELON")) return "farming";
        if (isOreOrMineral(n)) return "ores";
        if (m.isBlock()) return "blocks";
        return "misc";
    }
    private boolean isOreOrMineral(String n) {
        return n.contains("_ORE") || n.contains("RAW_") || n.contains("DIAMOND") || n.contains("EMERALD") || n.contains("NETHERITE") || n.contains("ANCIENT_DEBRIS") || n.contains("IRON_INGOT") || n.contains("GOLD_INGOT") || n.contains("COPPER_INGOT") || n.contains("INGOT") || n.contains("COAL") || n.contains("LAPIS") || n.contains("QUARTZ") || n.contains("AMETHYST") || n.contains("NUGGET");
    }
    private double defaultBuyPrice(Material m, String category) {
        String n = m.name();
        double special = specialItemPrice(n);
        if (special > 0) return special;
        double price;
        if (category.equals("ores")) {
            if (n.contains("NETHERITE") || n.contains("ANCIENT_DEBRIS")) price = 5000;
            else if (n.contains("DIAMOND")) price = 500;
            else if (n.contains("EMERALD")) price = 300;
            else if (n.contains("GOLD")) price = 80;
            else if (n.contains("IRON")) price = 40;
            else if (n.contains("COPPER")) price = 12;
            else if (n.contains("LAPIS")) price = 20;
            else if (n.contains("REDSTONE")) price = 15;
            else if (n.contains("COAL")) price = 12;
            else if (n.contains("QUARTZ")) price = 35;
            else if (n.contains("AMETHYST")) price = 25;
            else price = 20;
            if (n.endsWith("_BLOCK")) price *= 9;
            else if (n.endsWith("_ORE")) price *= 1.25;
        } else if (category.equals("tools") || category.equals("weapons") || category.equals("armor")) {
            if (n.startsWith("NETHERITE") || n.contains("NETHERITE_")) price = 6000;
            else if (n.startsWith("DIAMOND") || n.contains("DIAMOND_")) price = 1800;
            else if (n.startsWith("IRON") || n.contains("IRON_")) price = 350;
            else if (n.startsWith("GOLDEN") || n.contains("GOLDEN_")) price = 220;
            else if (n.startsWith("CHAINMAIL")) price = 350;
            else if (n.startsWith("LEATHER") || n.equals("ELYTRA")) price = 100;
            else if (n.startsWith("STONE") || n.contains("STONE_")) price = 80;
            else if (n.startsWith("WOODEN") || n.startsWith("TURTLE")) price = 40;
            else if (n.equals("BOW") || n.equals("CROSSBOW")) price = 300;
            else price = 150;
        } else if (category.equals("food")) {
            if (n.contains("GOLDEN_CARROT")) price = 40;
            else if (n.contains("COOKED") || n.contains("ROASTED")) price = 12;
            else if (n.contains("STEAK") || n.contains("PORKCHOP")) price = 15;
            else if (n.contains("HONEY_BOTTLE") || n.contains("SUSPICIOUS_STEW")) price = 25;
            else if (n.contains("BREAD") || n.contains("BAKED_POTATO")) price = 7;
            else price = 4;
        } else if (category.equals("brewing")) {
            if (n.contains("BLAZE_ROD")) price = 70;
            else if (n.contains("BLAZE_POWDER")) price = 40;
            else if (n.contains("GHAST_TEAR") || n.contains("MAGMA_CREAM")) price = 150;
            else if (n.contains("POTION") || n.contains("TIPPED_ARROW")) price = 80;
            else if (n.contains("NETHER_WART")) price = 15;
            else price = 30;
        } else if (category.equals("redstone")) {
            if (n.contains("HOPPER")) price = 180;
            else if (n.contains("PISTON")) price = 90;
            else if (n.contains("OBSERVER") || n.contains("COMPARATOR") || n.contains("REPEATER")) price = 70;
            else if (n.contains("TNT")) price = 150;
            else if (n.contains("REDSTONE")) price = 10;
            else price = 25;
        } else if (category.equals("farming")) {
            if (n.contains("SEEDS") || n.contains("SAPLING")) price = 1;
            else if (n.contains("WHEAT") || n.contains("CARROT") || n.contains("POTATO")) price = 3;
            else if (n.contains("PUMPKIN") || n.contains("MELON")) price = 6;
            else if (n.contains("BONE_MEAL")) price = 4;
            else price = 2;
        } else if (category.equals("blocks")) {
            if (n.equals("OBSIDIAN")) price = 100;
            else if (n.equals("CRYING_OBSIDIAN")) price = 300;
            else if (n.equals("SPONGE") || n.equals("WET_SPONGE")) price = 400;
            else if (n.contains("_LOG") || n.endsWith("_STEM") || n.equals("BAMBOO_BLOCK")) price = 7;
            else if (n.endsWith("_PLANKS")) price = 4;
            else if (n.contains("GLASS")) price = 3;
            else if (Set.of("DIRT", "GRASS_BLOCK", "COARSE_DIRT", "ROOTED_DIRT", "SAND", "RED_SAND", "GRAVEL", "STONE", "COBBLESTONE", "DEEPSLATE", "COBBLED_DEEPSLATE", "NETHERRACK").contains(n)) price = 3;
            else if (n.contains("BRICKS") || n.contains("TERRACOTTA")) price = 12;
            else price = 5;
        } else price = 10;
        return roundMoney(price);
    }
    private double specialItemPrice(String n) {
        return switch (n) {
            case "NETHER_STAR" -> 20000;
            case "DRAGON_EGG" -> 50000;
            case "BEACON" -> 25000;
            case "TOTEM_OF_UNDYING" -> 12000;
            case "ELYTRA" -> 15000;
            case "ENCHANTED_GOLDEN_APPLE" -> 12000;
            case "GOLDEN_APPLE" -> 500;
            case "SHULKER_SHELL" -> 2000;
            case "SHULKER_BOX" -> 2500;
            case "HEART_OF_THE_SEA", "CONDUIT" -> 4000;
            case "END_CRYSTAL" -> 800;
            case "WITHER_SKELETON_SKULL", "DRAGON_HEAD" -> 4000;
            case "TRIDENT" -> 4000;
            case "MACE" -> 6000;
            case "ENCHANTED_BOOK" -> 1000;
            default -> 0;
        };
    }
    private double defaultSellRate(Material m, String category) {
        String n = m.name();
        if (category.equals("ores")) return 0.15;
        if (specialItemPrice(n) > 0) return 0.10;
        return 0.30;
    }
    private double roundMoney(double value) { return value <= 0 ? 0 : Math.max(0.01, Math.round(value * 100.0) / 100.0); }
    private synchronized double balance(UUID id, String name) throws SQLException {
        try (PreparedStatement q=db.prepareStatement("SELECT balance FROM accounts WHERE uuid=?")) { q.setString(1,id.toString()); try(ResultSet r=q.executeQuery()){ if(r.next()) return r.getDouble(1); } }
        double start=Math.max(0,getConfig().getDouble("settings.starting-balance",100));
        try(PreparedStatement p=db.prepareStatement("INSERT OR IGNORE INTO accounts(uuid,name,balance) VALUES(?,?,?)")){p.setString(1,id.toString());p.setString(2,name);p.setDouble(3,start);p.executeUpdate();}
        return start;
    }
    private synchronized boolean transact(Player p, double delta, String type, String detail) {
        if (!Double.isFinite(delta) || delta == 0) return false;
        long now=System.currentTimeMillis(), cooldown=getConfig().getLong("settings.transaction-cooldown-ms",350);
        Long previous=lastAction.get(p.getUniqueId()); if(previous!=null && now-previous<cooldown) return false;
        try {
            db.setAutoCommit(false); double old=balance(p.getUniqueId(),p.getName()), max=getConfig().getDouble("settings.max-balance",1_000_000_000d), next=old+delta;
            if(next<0 || next>max || !Double.isFinite(next)){db.rollback();return false;}
            try(PreparedStatement u=db.prepareStatement("UPDATE accounts SET balance=?,name=? WHERE uuid=?")){u.setDouble(1,next);u.setString(2,p.getName());u.setString(3,p.getUniqueId().toString());u.executeUpdate();}
            try(PreparedStatement h=db.prepareStatement("INSERT INTO transactions(ts,player_uuid,player_name,type,amount,detail) VALUES(?,?,?,?,?,?)")){h.setLong(1,now);h.setString(2,p.getUniqueId().toString());h.setString(3,p.getName());h.setString(4,type);h.setDouble(5,Math.abs(delta));h.setString(6,detail);h.executeUpdate();}
            db.commit(); lastAction.put(p.getUniqueId(),now); return true;
        } catch(SQLException e){try{db.rollback();}catch(SQLException ignored){} getLogger().warning("Transaction failed: "+e.getMessage());return false;}
        finally {try{db.setAutoCommit(true);}catch(SQLException ignored){}}
    }
    private String money(double d){return String.format(Locale.US,"%,.2f",d);}
    private String symbol(){return getConfig().getString("settings.currency-symbol","$");}
    private String color(String s){return ChatColor.translateAlternateColorCodes('&',s==null?"":s);}
    private void msg(CommandSender s,String key){s.sendMessage(color(getConfig().getString("messages."+key,"&c"+key)));}
    private void sound(Player p, boolean ok){if(getConfig().getBoolean("settings.sounds",true))p.playSound(p.getLocation(),ok?Sound.ENTITY_EXPERIENCE_ORB_PICKUP:Sound.BLOCK_NOTE_BLOCK_BASS,0.7f,ok?1.4f:0.7f);}
    private ItemStack button(Material m,String name,List<String> lore,String action){ItemStack i=new ItemStack(m);ItemMeta meta=i.getItemMeta();meta.setDisplayName(color(name));meta.setLore(lore.stream().map(this::color).toList());meta.getPersistentDataContainer().set(actionKey,PersistentDataType.STRING,action);i.setItemMeta(meta);return i;}
    private void openShop(Player p,String category,String search){categoryView.put(p.getUniqueId(),category==null?"":category); if(search!=null)searchView.put(p.getUniqueId(),search); else searchView.remove(p.getUniqueId());
        Inventory inv=Bukkit.createInventory(null,54,color("&2AdvancedShop &8| &7"+(search!=null?"Search: "+search:category==null||category.isBlank()?"Categories":category)));
        if(search==null&& (category==null||category.isBlank())) {int slot=0;for(String c:getConfig().getConfigurationSection("categories").getKeys(false)){String base="categories."+c;Material m=mat(getConfig().getString(base+".icon"),Material.CHEST);inv.setItem(slot++,button(m,getConfig().getString(base+".name",c),List.of("&7Browse category"),"cat:"+c));} inv.setItem(49,button(Material.EMERALD,"&aBalance",List.of("&7"+symbol()+money(safeBalance(p))),"balance"));inv.setItem(53,button(Material.BARRIER,"&cClose",List.of(),"close"));p.openInventory(inv);return;}
        int slot=0;String q=search==null?"":search.toLowerCase(Locale.ROOT);List<String> matches=new ArrayList<>();
        for(String id:getConfig().getConfigurationSection("items").getKeys(false)){String base="items."+id, matName=getConfig().getString(base+".material","");if(!getConfig().getBoolean(base+".enabled",true))continue;String cat=getConfig().getString(base+".category",""); if(category!=null&&!category.isBlank()&&!category.equals(cat))continue; if(!q.isBlank()&&!id.toLowerCase(Locale.ROOT).contains(q)&&!matName.toLowerCase(Locale.ROOT).contains(q)&&!ChatColor.stripColor(color(getConfig().getString(base+".name",id))).toLowerCase(Locale.ROOT).contains(q))continue;matches.add(id);}
        int page=Math.max(0,Math.min(pageView.getOrDefault(p.getUniqueId(),0),Math.max(0,(matches.size()-1)/45)));pageView.put(p.getUniqueId(),page);
        int chosen=selectedQuantity.getOrDefault(p.getUniqueId(),1);
        for(String id:matches.stream().skip((long)page*45).limit(45).toList()){String base="items."+id, matName=getConfig().getString(base+".material","");
            Material m=mat(matName,Material.BARRIER);String title=getConfig().getString(base+".name","&f"+id);double buy=getConfig().getDouble(base+".buy",-1),sell=getConfig().getDouble(base+".sell",-1);int bundle=Math.max(1,Math.min(64,getConfig().getInt(base+".amount",1)));
            double shownBuy=buy<0?-1:roundMoney(buy*chosen/bundle),shownSell=sell<0?-1:roundMoney(sell*chosen/bundle);
            String visibleTitle=title;String plainTitle=ChatColor.stripColor(color(title)).trim().toLowerCase(Locale.ROOT);
            if(chosen>1&&!plainTitle.endsWith("x"+chosen))visibleTitle=title+" &7x"+chosen;
            ItemStack listing=button(m,visibleTitle,List.of("&7Selected quantity: &f"+chosen,"&aBuy: &f"+(buy<0?"Disabled":symbol()+money(shownBuy)),"&cSell: &f"+(sell<0?"Disabled":symbol()+money(shownSell)),"&7Click to trade"),"item:"+id);
            listing.setAmount(Math.min(chosen,Math.max(1,m.getMaxStackSize())));inv.setItem(slot++,listing); }
        inv.setItem(45,button(Material.ARROW,"&eBack",List.of(),"back"));
        int[] quantities={1,16,32,64};Material[] quantityIcons={Material.PAPER,Material.IRON_INGOT,Material.GOLD_INGOT,Material.DIAMOND};
        for(int i=0;i<quantities.length;i++){int quantity=quantities[i];String prefix=quantity==chosen?"&a✔ ":"&e";inv.setItem(46+i,button(quantityIcons[i],prefix+"x"+quantity,List.of(quantity==chosen?"&aSelected":"&7Tap to select"),"qty:"+quantity));}
        inv.setItem(50,button(sellMode.contains(p.getUniqueId())?Material.REDSTONE:Material.EMERALD,sellMode.contains(p.getUniqueId())?"&cMode: Sell":"&aMode: Buy",List.of("&7Tap to switch","&7Current quantity: x"+chosen),"mode"));inv.setItem(51,button(Material.ARROW,"&ePrevious page",List.of(),"page:-1"));inv.setItem(52,button(Material.ARROW,"&eNext page",List.of("&7Page "+(page+1)),"page:1"));inv.setItem(53,button(Material.BARRIER,"&cClose",List.of(),"close"));p.openInventory(inv);
    }
    private double safeBalance(Player p){try{return balance(p.getUniqueId(),p.getName());}catch(SQLException e){return 0;}}
    private Material mat(String name,Material fallback){Material m=Material.matchMaterial(name==null?"":name);return m==null?fallback:m;}
    private void openAdmin(Player p){Inventory inv=Bukkit.createInventory(null,27,color("&4AdvancedShop Admin"));
        inv.setItem(10,button(Material.ITEM_FRAME,"&aAdd held item material",List.of("&7Hold the item, then use:","&f/shop admin hand <category> <buy> <sell> [amount]"),"admin:help"));
        inv.setItem(12,button(Material.GOLD_INGOT,"&eChange item price",List.of("&f/shop admin price <id> <buy> <sell> [amount]"),"admin:help"));
        inv.setItem(14,button(Material.CHEST,"&bAdd/configure listing",List.of("&f/shop admin add <id> <material> <category> <buy> <sell> [amount]"),"admin:help"));
        inv.setItem(16,button(Material.BARRIER,"&cRemove listing",List.of("&f/shop admin remove <id>"),"admin:help"));
        inv.setItem(20,button(Material.WRITABLE_BOOK,"&eReload config",List.of("&7Reload config.yml"),"admin:reload"));inv.setItem(22,button(Material.GOLD_INGOT,"&6Recent transactions",List.of("&7Use /eco history"),"admin:history"));inv.setItem(24,button(Material.CHEST,"&aShop preview",List.of(),"admin:shop"));inv.setItem(26,button(Material.BARRIER,"&cClose",List.of(),"close"));p.openInventory(inv);}
    @EventHandler public void onClick(InventoryClickEvent e){if(!(e.getWhoClicked() instanceof Player p))return;String title=ChatColor.stripColor(e.getView().getTitle());if(!title.contains("AdvancedShop"))return;e.setCancelled(true);if(e.getClickedInventory()!=e.getView().getTopInventory()||e.getCurrentItem()==null)return;ItemMeta meta=e.getCurrentItem().getItemMeta();if(meta==null)return;String action=meta.getPersistentDataContainer().get(actionKey,PersistentDataType.STRING);if(action==null)return;
        if(action.equals("close")){p.closeInventory();return;}if(action.startsWith("qty:")){selectedQuantity.put(p.getUniqueId(),Integer.parseInt(action.substring(4)));openShop(p,categoryView.getOrDefault(p.getUniqueId(),""),searchView.get(p.getUniqueId()));return;}if(action.equals("mode")){if(!sellMode.add(p.getUniqueId()))sellMode.remove(p.getUniqueId());openShop(p,categoryView.getOrDefault(p.getUniqueId(),""),searchView.get(p.getUniqueId()));return;}if(action.startsWith("cat:")){pageView.put(p.getUniqueId(),0);openShop(p,action.substring(4),null);return;}if(action.equals("back")){pageView.put(p.getUniqueId(),0);openShop(p,"",null);return;}if(action.startsWith("page:")){pageView.merge(p.getUniqueId(),Integer.parseInt(action.substring(5)),(old,delta)->Math.max(0,old+delta));openShop(p,categoryView.getOrDefault(p.getUniqueId(),""),searchView.get(p.getUniqueId()));return;}if(action.equals("balance")){p.sendMessage(color("&aBalance: &f"+symbol()+money(safeBalance(p))));sound(p,true);return;}if(action.equals("search")){p.closeInventory();p.sendMessage(color("&eSearch with &f/shop search <text>"));return;}
        if(action.startsWith("admin:")){if(!p.hasPermission("advancedshop.admin")){msg(p,"no-permission");return;}String a=action.substring(6);if(a.equals("reload")){reloadConfig();generateMaterialDefaults();p.sendMessage(color("&aConfig reloaded."));}else if(a.equals("shop"))openShop(p,"",null);else if(a.equals("history")){p.performCommand("eco history");}else if(a.equals("help")){sendAdminHelp(p);}return;}
        if(!action.startsWith("item:"))return;String id=action.substring(5),base="items."+id; if(!getConfig().contains(base)||!getConfig().getBoolean(base+".enabled",true))return;
        boolean sell=e.isShiftClick()||sellMode.contains(p.getUniqueId());Material type=mat(getConfig().getString(base+".material"),Material.AIR);double price=getConfig().getDouble(base+(sell?".sell":".buy"),-1);int bundle=Math.max(1,Math.min(64,getConfig().getInt(base+".amount",1)));int amount=selectedQuantity.getOrDefault(p.getUniqueId(),1);if(price<0){p.sendMessage(color("&cThis trade is disabled."));sound(p,false);return;}
        if(sell){int have=0;for(ItemStack it:p.getInventory().getStorageContents())if(it!=null&&it.getType()==type&&!it.hasItemMeta())have+=it.getAmount();int count=Math.min(amount,have);if(count==0){p.sendMessage(color("&cYou do not have a sellable item."));sound(p,false);return;}double total=roundMoney(price*((double)count/bundle));if(!transact(p,total,"SELL",id+" x"+count)){p.sendMessage(color("&cSale failed or clicked too quickly."));sound(p,false);return;}removeItems(p,type,count);p.sendMessage(color("&aSold "+count+" "+type+" for "+symbol()+money(total)));sound(p,true);
        }else{double total=roundMoney(price*((double)amount/bundle));ItemStack reward=new ItemStack(type,amount);if(p.getInventory().firstEmpty()==-1&&!p.getInventory().contains(type)){p.sendMessage(color("&cInventory is full."));sound(p,false);return;}if(!transact(p,-total,"BUY",id+" x"+amount)){p.sendMessage(color("&cInsufficient funds or clicked too quickly."));sound(p,false);return;}Map<Integer,ItemStack> overflow=p.getInventory().addItem(reward);overflow.values().forEach(it->p.getWorld().dropItemNaturally(p.getLocation(),it));p.sendMessage(color("&aPurchased "+amount+" "+type+" for "+symbol()+money(total)));sound(p,true);} }
    @EventHandler public void onDrag(InventoryDragEvent e){if(ChatColor.stripColor(e.getView().getTitle()).contains("AdvancedShop"))e.setCancelled(true);}
    private void removeItems(Player p,Material type,int count){for(int n=0;n<p.getInventory().getStorageContents().length;n++){ItemStack it=p.getInventory().getItem(n);if(it==null||it.getType()!=type||it.hasItemMeta())continue;int take=Math.min(count,it.getAmount());it.setAmount(it.getAmount()-take);count-=take;if(it.getAmount()<=0)p.getInventory().setItem(n,null);if(count==0)break;}}
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] a){String cmd=command.getName().toLowerCase(Locale.ROOT);
        if(cmd.equals("shop")){if(a.length>0&&a[0].equalsIgnoreCase("admin"))return handleShopAdmin(sender,a);if(!(sender instanceof Player p)){msg(sender,"player-only");return true;}if(!p.hasPermission("advancedshop.use")){msg(p,"no-permission");return true;}if(a.length==0){openShop(p,"",null);return true;}if(a[0].equalsIgnoreCase("search")){if(a.length<2){sender.sendMessage(color("&eUsage: /shop search <text>"));return true;}pageView.put(p.getUniqueId(),0);openShop(p,"",String.join(" ",Arrays.copyOfRange(a,1,a.length)));return true;}if(a[0].equalsIgnoreCase("history")){history(sender,p.getUniqueId().toString());return true;}openShop(p,a[0],null);return true;}
        if(cmd.equals("money")){if(!(sender instanceof Player p)){msg(sender,"player-only");return true;}if(a.length==0){p.sendMessage(color("&aBalance: &f"+symbol()+money(safeBalance(p))));return true;}if(a.length==3&&a[0].equalsIgnoreCase("pay")){Player target=Bukkit.getPlayerExact(a[1]);double amount=parse(a[2]);if(target==null||target.equals(p)||amount<=0||!Double.isFinite(amount)){msg(p,"invalid-amount");return true;} // paired transfer is atomic in one database transaction
            try{db.setAutoCommit(false);double from=balance(p.getUniqueId(),p.getName()),to=balance(target.getUniqueId(),target.getName()),max=getConfig().getDouble("settings.max-balance",1e9);if(from<amount||to+amount>max){db.rollback();msg(p,"not-enough");return true;}setBalance(p,from-amount);setBalance(target,to+amount);record(p,"PAY",amount,"to "+target.getName());record(target,"RECEIVE",amount,"from "+p.getName());db.commit();p.sendMessage(color("&aPaid "+target.getName()+" "+symbol()+money(amount)));target.sendMessage(color("&aReceived "+symbol()+money(amount)+" from "+p.getName()));}catch(SQLException ex){try{db.rollback();}catch(SQLException ignored){}msg(p,"invalid-amount");}finally{try{db.setAutoCommit(true);}catch(SQLException ignored){}}return true;}msg(p,"usage");return true;}
        if(cmd.equals("eco")){if(!sender.hasPermission("advancedshop.economy.admin")){msg(sender,"no-permission");return true;}if(a.length>0&&a[0].equalsIgnoreCase("history")){String uuid="%";if(a.length>1){OfflinePlayer op=Bukkit.getOfflinePlayer(a[1]);uuid=op.getUniqueId().toString();}history(sender,uuid);return true;}if(a.length!=3){sender.sendMessage(color("&e/eco <set|add|remove> <player> <amount>"));return true;}OfflinePlayer target=Bukkit.getOfflinePlayer(a[1]);double amount=parse(a[2]);if(!Double.isFinite(amount)||amount<0){msg(sender,"invalid-amount");return true;}try{double old=balance(target.getUniqueId(),target.getName()==null?a[1]:target.getName()),next=switch(a[0].toLowerCase(Locale.ROOT)){case "set"->amount;case "add"->old+amount;case "remove"->old-amount;default->Double.NaN;};if(!Double.isFinite(next)||next<0||next>getConfig().getDouble("settings.max-balance",1e9)){msg(sender,"invalid-amount");return true;}setBalance(target,next);record(target.getUniqueId(),target.getName()==null?a[1]:target.getName(),"ADMIN_"+a[0].toUpperCase(Locale.ROOT),amount,"by "+sender.getName());sender.sendMessage(color("&aBalance updated."));}catch(SQLException ex){msg(sender,"invalid-amount");}return true;}return false;
    }
    private boolean handleShopAdmin(CommandSender sender,String[] a){
        if(!sender.hasPermission("advancedshop.admin")){msg(sender,"no-permission");return true;}
        if(a.length==1){if(sender instanceof Player p)openAdmin(p);else sendAdminHelp(sender);return true;}
        String sub=a[1].toLowerCase(Locale.ROOT);
        if(sub.equals("help")){sendAdminHelp(sender);return true;}
        if(sub.equals("reload")&&a.length==2){reloadConfig();generateMaterialDefaults();sender.sendMessage(color("&aShop config reloaded."));return true;}
        if(sub.equals("reprice")&&a.length==2){int updated=0;double max=getConfig().getDouble("settings.max-balance",1_000_000_000d);for(String id:getConfig().getConfigurationSection("items").getKeys(false)){String path="items."+id;Material material=Material.matchMaterial(getConfig().getString(path+".material",""));if(material==null)continue;String category=getConfig().getString(path+".category",categoryOf(material));int bundle=Math.max(1,Math.min(64,getConfig().getInt(path+".amount",1)));double buy=roundMoney(defaultBuyPrice(material,category)*bundle);if(buy>max)buy=max;double sell=roundMoney(buy*defaultSellRate(material,category));getConfig().set(path+".buy",buy);getConfig().set(path+".sell",sell);updated++;}saveConfig();sender.sendMessage(color("&aRepriced "+updated+" listings. Custom prices were reset to the recommended defaults; bundle sizes and hidden listings were kept."));return true;}
        if(sub.equals("price")){
            if(a.length<5||a.length>6){sender.sendMessage(color("&e/shop admin price <id> <buy> <sell> [amount]"));return true;}
            if(!a[2].matches("[a-zA-Z0-9_-]{1,48}")){sender.sendMessage(color("&cInvalid listing id."));return true;}String path="items."+a[2].toLowerCase(Locale.ROOT);if(!getConfig().isConfigurationSection(path)){sender.sendMessage(color("&cListing not found: "+a[2]));return true;}
            double buy=parse(a[3]),sell=parse(a[4]);int amount=a.length==6?parseInt(a[5]):getConfig().getInt(path+".amount",1);
            if(!validShopPrice(buy)||!validShopPrice(sell)||amount<1||amount>64){sender.sendMessage(color("&cPrices must be -1 or greater than 0, and amount must be 1–64."));return true;}
            getConfig().set(path+".enabled",true);getConfig().set(path+".buy",buy);getConfig().set(path+".sell",sell);getConfig().set(path+".amount",amount);saveConfig();sender.sendMessage(color("&aUpdated "+a[2]+": buy "+priceText(buy)+", sell "+priceText(sell)+" per bundle of "+amount+"."));return true;
        }
        if(sub.equals("add")){
            if(a.length<7||a.length>8){sender.sendMessage(color("&e/shop admin add <id> <material> <category> <buy> <sell> [amount]"));return true;}
            Material material=Material.matchMaterial(a[3]);String id=a[2].toLowerCase(Locale.ROOT),category=a[4].toLowerCase(Locale.ROOT);double buy=parse(a[5]),sell=parse(a[6]);int amount=a.length==8?parseInt(a[7]):1;
            if(!id.matches("[a-z0-9_-]{1,48}")||material==null||!material.isItem()||material.isAir()||!getConfig().isConfigurationSection("categories."+category)||!validShopPrice(buy)||!validShopPrice(sell)||amount<1||amount>64){sender.sendMessage(color("&cInvalid id, item, category, price, or amount. Use a configured category and amount 1–64."));return true;}
            writeShopItem(id,material,category,buy,sell,amount);sender.sendMessage(color("&aAdded/updated shop listing '&f"+id+"&a' for "+material+"."));return true;
        }
        if(sub.equals("hand")){
            if(!(sender instanceof Player p)){sender.sendMessage(color("&cThis subcommand requires a player holding an item."));return true;}
            if(a.length<5||a.length>6){sender.sendMessage(color("&e/shop admin hand <category> <buy> <sell> [amount]"));return true;}
            ItemStack held=p.getInventory().getItemInMainHand();Material material=held.getType();String category=a[2].toLowerCase(Locale.ROOT);double buy=parse(a[3]),sell=parse(a[4]);int amount=a.length==6?parseInt(a[5]):1;String id=material.name().toLowerCase(Locale.ROOT);
            if(material.isAir()||!getConfig().isConfigurationSection("categories."+category)||!validShopPrice(buy)||!validShopPrice(sell)||amount<1||amount>64){p.sendMessage(color("&cInvalid held item, category, price, or amount."));return true;}
            writeShopItem(id,material,category,buy,sell,amount);p.sendMessage(color("&aAdded/updated "+material+" from its material type. Custom name and enchantments are not copied."));return true;
        }
        if(sub.equals("remove")){
            if(a.length!=3||!a[2].matches("[a-zA-Z0-9_-]{1,48}")){sender.sendMessage(color("&e/shop admin remove <id>"));return true;}String path="items."+a[2].toLowerCase(Locale.ROOT);if(!getConfig().isConfigurationSection(path)){sender.sendMessage(color("&cListing not found: "+a[2]));return true;}getConfig().set(path+".enabled",false);saveConfig();sender.sendMessage(color("&aRemoved shop listing '&f"+a[2]+"&a'."));return true;
        }
        sendAdminHelp(sender);return true;
    }
    private void writeShopItem(String id,Material material,String category,double buy,double sell,int amount){String path="items."+id;getConfig().set(path+".enabled",true);getConfig().set(path+".material",material.name());getConfig().set(path+".category",category);getConfig().set(path+".buy",buy);getConfig().set(path+".sell",sell);getConfig().set(path+".amount",amount);if(!getConfig().contains(path+".name"))getConfig().set(path+".name","&f"+material.name().replace('_',' '));saveConfig();}
    private boolean validShopPrice(double price){return Double.isFinite(price)&&(price==-1||(price>0&&price<=getConfig().getDouble("settings.max-balance",1_000_000_000d)));}
    private int parseInt(String value){try{return Integer.parseInt(value);}catch(NumberFormatException ex){return -1;}}
    private String priceText(double value){return value<0?"disabled":symbol()+money(value);}
    private void sendAdminHelp(CommandSender sender){
        sender.sendMessage(color("&6--- AdvancedShop admin ---"));
        sender.sendMessage(color("&e/shop admin hand <category> <buy> <sell> [amount] &7- add held material"));
        sender.sendMessage(color("&e/shop admin add <id> <material> <category> <buy> <sell> [amount]"));
        sender.sendMessage(color("&e/shop admin price <id> <buy> <sell> [amount] &7- edit listing"));
        sender.sendMessage(color("&e/shop admin reprice &7- reset all listings to recommended prices"));
        sender.sendMessage(color("&e/shop admin remove <id> &7- remove listing"));
        sender.sendMessage(color("&7Use -1 to disable buying or selling; prices must be above 0 and amount is 1–64."));
    }
    private double parse(String s){try{return Double.parseDouble(s);}catch(Exception e){return Double.NaN;}}
    private void setBalance(OfflinePlayer p,double value)throws SQLException{setBalance(p.getUniqueId(),p.getName()==null?p.getUniqueId().toString():p.getName(),value);}
    private void setBalance(UUID id,String name,double value)throws SQLException{try(PreparedStatement p=db.prepareStatement("INSERT INTO accounts(uuid,name,balance) VALUES(?,?,?) ON CONFLICT(uuid) DO UPDATE SET name=excluded.name,balance=excluded.balance")){p.setString(1,id.toString());p.setString(2,name);p.setDouble(3,value);p.executeUpdate();}}
    private void record(Player p,String type,double amount,String detail)throws SQLException{record(p.getUniqueId(),p.getName(),type,amount,detail);}
    private void record(UUID id,String name,String type,double amount,String detail)throws SQLException{try(PreparedStatement p=db.prepareStatement("INSERT INTO transactions(ts,player_uuid,player_name,type,amount,detail) VALUES(?,?,?,?,?,?)")){p.setLong(1,System.currentTimeMillis());p.setString(2,id.toString());p.setString(3,name);p.setString(4,type);p.setDouble(5,amount);p.setString(6,detail);p.executeUpdate();}}
    private void history(CommandSender sender,String uuid){try(PreparedStatement p=db.prepareStatement("SELECT ts,player_name,type,amount,detail FROM transactions WHERE player_uuid LIKE ? ORDER BY id DESC LIMIT 10")){p.setString(1,uuid);try(ResultSet r=p.executeQuery()){sender.sendMessage(color("&6--- Recent transactions ---"));while(r.next())sender.sendMessage(color("&7"+new java.util.Date(r.getLong(1))+" &f"+r.getString(2)+" &e"+r.getString(3)+" "+symbol()+money(r.getDouble(4))+" &8"+r.getString(5)));}}catch(SQLException ex){sender.sendMessage(color("&cHistory unavailable."));}}
}
