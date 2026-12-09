package xyz.dashsmp.auction;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import java.text.DecimalFormat;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import static xyz.dashsmp.auction.AuctionStore.State.*;
import static xyz.dashsmp.auction.AuctionStore.Delivery.*;

public final class DashAuctionhouse extends JavaPlugin implements Listener, CommandExecutor {
    private AuctionStore store;
    private boolean healthy=true;
    private final Map<UUID,Browse> searches=new ConcurrentHashMap<>();
    private final DecimalFormat money=new DecimalFormat("#,##0.##");
    private static final String PREFIX="§b§lAH §8» §f";
    private enum Sort { NEWEST, CHEAPEST, EXPENSIVE, ENDING }
    private enum Category { ALL, COMBAT, TOOLS, BLOCKS, FOOD, OTHER }
    private record Browse(String query, Category category, Sort sort, int page) {}
    private static final Browse DEFAULT=new Browse("",Category.ALL,Sort.NEWEST,0);
    private static final class Menu implements InventoryHolder {
        Inventory inventory;
        final Map<Integer,Consumer<Player>> actions=new HashMap<>();
        final Map<Integer,UUID> listingSlots=new HashMap<>();
        @Override public Inventory getInventory(){return inventory;}
    }
    @Override public void onEnable(){
        saveDefaultConfig();
        try {store=new AuctionStore(getDataFolder().toPath());}
        catch(Exception ex){getLogger().log(java.util.logging.Level.SEVERE,"Auction data could not be loaded. Trading disabled.",ex);getServer().getPluginManager().disablePlugin(this);return;}
        Objects.requireNonNull(getCommand("dashauctionhouse")).setExecutor(this);
        getServer().getPluginManager().registerEvents(this,this);
        if(getServer().getPluginManager().isPluginEnabled("DashCore"))
            getLogger().warning("DashCore also owns /ah. Use /dashauctionhouse until command ownership is configured.");
        if(economy()==null)getLogger().warning("No Vault economy provider yet; sales and purchases unavailable.");
        if(store.unresolved()>0)getLogger().warning(store.unresolved()+" journal entries need manual reconciliation; they will not be retried.");
        getServer().getScheduler().runTaskTimer(this,()->{
            if(!healthy)return;
            try {
                expire();
                for(Player p:Bukkit.getOnlinePlayers()){
                    if(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu menu)
                        for(var slot:menu.listingSlots.entrySet()){
                            var e=store.entries.get(slot.getValue());
                            if(e!=null)menu.inventory.setItem(slot.getKey(),e.state==ACTIVE?listingIcon(e):button(Material.BARRIER,"§cListing unavailable","§7Refresh to update."));
                        }
                }
            }catch(RuntimeException ex){fail(ex);}
        },20L,20L);
    }
    private Economy economy(){
        RegisteredServiceProvider<Economy> provider=getServer().getServicesManager().getRegistration(Economy.class);
        return provider==null?null:provider.getProvider();
    }
    private void fail(Exception ex){
        healthy=false;
        getLogger().log(java.util.logging.Level.SEVERE,"Trading locked to prevent further inconsistent transactions. Review auctions.yml and provider logs before restarting.",ex);
    }
    private void save(){
        try{store.save();}catch(Exception ex){fail(ex);throw new IllegalStateException("Unable to persist auction state",ex);}
    }
    private void expire(){if(store.expire(System.currentTimeMillis()))save();}
    private void guarded(Player p,Runnable action){
        if(!healthy){tell(p,"Trading is locked. Contact staff.");return;}
        try{expire();action.run();}catch(RuntimeException ex){fail(ex);tell(p,"Trading paused due to an error. Contact staff; do not retry this transaction.");}
    }
    private void tell(Player p,String text){p.sendMessage(PREFIX+text);}
    private String cash(double amount){return "$"+money.format(amount);}
    private static String remaining(long end){
        long s=Math.max(0,(end-System.currentTimeMillis()+999)/1000);
        return (s/86400>0?s/86400+"d ":"")+(s/3600%24)+"h "+(s/60%60)+"m "+(s%60)+"s";
    }
    private static String itemName(ItemStack item){
        ItemMeta meta=item.getItemMeta();
        return meta!=null&&meta.hasDisplayName()?ChatColor.stripColor(meta.getDisplayName()):item.getType().name().toLowerCase(Locale.ROOT).replace('_',' ');
    }
    private long itemEnd(ItemStack item){
        ItemMeta meta=item.getItemMeta();if(meta==null)return 0;
        long earliest=0;
        for(String raw:getConfig().getStringList("item-expiry-keys")){
            NamespacedKey key=NamespacedKey.fromString(raw);if(key==null)continue;
            if(!meta.getPersistentDataContainer().has(key,PersistentDataType.LONG))continue;
            Long val=meta.getPersistentDataContainer().get(key,PersistentDataType.LONG);
            if(val!=null&&val>0&&(earliest==0||val<earliest))earliest=val;
        }
        return earliest;
    }
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(!(sender instanceof Player p)){sender.sendMessage("This command requires a player.");return true;}
        guarded(p,()->{
            if(args.length==0){browse(p,DEFAULT);return;}
            switch(args[0].toLowerCase(Locale.ROOT)){
                case "sell" -> {
                    if(!p.hasPermission("dashauctionhouse.sell")){tell(p,"You cannot list items.");return;}
                    if(args.length!=2){tell(p,"Usage: /"+label+" sell <price>");return;}
                    double price;
                    try{price=Prices.parse(args[1],getConfig().getDouble("minimum-price",1),getConfig().getDouble("maximum-price",1e12));}
                    catch(RuntimeException ex){tell(p,"Invalid price. Try 1500 or 1.5k.");return;}
                    if(economy()==null){tell(p,"Economy is unavailable.");return;}
                    ItemStack held=p.getInventory().getItemInMainHand();
                    if(held.getType().isAir()){tell(p,"Hold an item first.");return;}
                    if(!canList(p,held)){return;}
                    sellConfirm(p,held.clone(),price,p.getInventory().getHeldItemSlot());
                }
                case "mine" -> personal(p,false,0);
                case "claim" -> personal(p,true,0);
                case "search" -> browse(p,new Browse(String.join(" ",Arrays.copyOfRange(args,1,args.length)),Category.ALL,Sort.NEWEST,0));
                case "admin" -> {if(p.hasPermission("dashauctionhouse.admin"))tell(p,"Entries: "+store.entries.size()+" | Pending reconciliation: "+store.unresolved());else tell(p,"No permission.");}
                default -> browse(p,new Browse(String.join(" ",args),Category.ALL,Sort.NEWEST,0));
            }
        });
        return true;
    }
    private boolean canList(Player p,ItemStack item){
        if(item.getType().isAir()||item.getAmount()<1||item.getAmount()>item.getMaxStackSize()){tell(p,"Invalid item stack.");return false;}
        long end=itemEnd(item);
        if(end>0&&end<=System.currentTimeMillis()){tell(p,"This item has expired.");return false;}
        long count=store.entries.values().stream().filter(e->e.seller.equals(p.getUniqueId())&&(e.state==ACTIVE||e.state==LIST_PENDING)).count();
        if(count>=Math.max(1,getConfig().getInt("maximum-listings",20))){tell(p,"You have reached the listing limit.");return false;}
        return true;
    }
    private Menu menu(int size,String title){
        Menu m=new Menu();m.inventory=Bukkit.createInventory(m,size,title);return m;
    }
    private ItemStack button(Material mat,String name,String... lore){
        ItemStack i=new ItemStack(mat);ItemMeta meta=i.getItemMeta();meta.setDisplayName(name);meta.setLore(Arrays.asList(lore));i.setItemMeta(meta);return i;
    }
    private void put(Menu m,int slot,ItemStack i,Consumer<Player> action){m.inventory.setItem(slot,i);if(action!=null)m.actions.put(slot,action);}
    private void bar(Menu m,int start){for(int i=start;i<m.inventory.getSize();i++)put(m,i,button(Material.GRAY_STAINED_GLASS_PANE," "),null);}
    private ItemStack annotated(ItemStack source,String... extra){
        ItemStack copy=source.clone();ItemMeta meta=copy.getItemMeta();if(meta==null)return copy;
        List<String> lore=meta.hasLore()?new ArrayList<>(Objects.requireNonNull(meta.getLore())):new ArrayList<>();
        lore.add("");lore.addAll(Arrays.asList(extra));meta.setLore(lore);copy.setItemMeta(meta);return copy;
    }
    private ItemStack listingIcon(AuctionStore.Entry e){
        return annotated(e.item,"§7Seller: §f"+e.sellerName,"§7Price: §a"+cash(e.price),"§7Listing ends: §e"+remaining(e.end),e.itemEnd>0?"§7Item expires: §c"+remaining(e.itemEnd):"§7Item expiry: §fNone","§eClick to purchase");
    }
    private static Category category(Material material){
        String n=material.name();
        if(n.endsWith("_SWORD")||n.endsWith("_HELMET")||n.endsWith("_CHESTPLATE")||n.endsWith("_LEGGINGS")||n.endsWith("_BOOTS")||Set.of("MACE","BOW","CROSSBOW","TRIDENT","SHIELD","END_CRYSTAL","RESPAWN_ANCHOR","TOTEM_OF_UNDYING").contains(n))return Category.COMBAT;
        if(n.endsWith("_PICKAXE")||n.endsWith("_AXE")||n.endsWith("_SHOVEL")||n.endsWith("_HOE")||Set.of("SHEARS","FISHING_ROD","FLINT_AND_STEEL","BRUSH").contains(n))return Category.TOOLS;
        if(material.isEdible())return Category.FOOD;
        if(material.isBlock())return Category.BLOCKS;
        return Category.OTHER;
    }
    private void browse(Player p,Browse b){
        String query=b.query().toLowerCase(Locale.ROOT).trim();
        Comparator<AuctionStore.Entry> order=switch(b.sort()){
            case NEWEST -> Comparator.comparingLong((AuctionStore.Entry e)->e.created).reversed();
            case CHEAPEST -> Comparator.comparingDouble(e->e.price);
            case EXPENSIVE -> Comparator.comparingDouble((AuctionStore.Entry e)->e.price).reversed();
            case ENDING -> Comparator.comparingLong(e->Math.min(e.end,e.itemEnd>0?e.itemEnd:Long.MAX_VALUE));
        };
        List<AuctionStore.Entry> entries=store.entries.values().stream().filter(e->e.state==ACTIVE)
            .filter(e->b.category()==Category.ALL||category(e.item.getType())==b.category())
            .filter(e->query.isEmpty()||itemName(e.item).toLowerCase(Locale.ROOT).contains(query)||e.item.getType().name().toLowerCase(Locale.ROOT).replace('_',' ').contains(query)||e.sellerName.toLowerCase(Locale.ROOT).contains(query))
            .sorted(order.thenComparing(e->e.id)).toList();
        int page=Math.max(0,Math.min(b.page(),Math.max(0,(entries.size()-1)/45)));
        Browse current=new Browse(b.query(),b.category(),b.sort(),page);
        Menu m=menu(54,"Auction House • "+(page+1));
        for(int i=0;i<45&&page*45+i<entries.size();i++){
            var e=entries.get(page*45+i);put(m,i,listingIcon(e),pl->purchaseConfirm(pl,e.id,current));m.listingSlots.put(i,e.id);
        }
        if(entries.isEmpty())put(m,22,button(Material.PAPER,"§7No listings found"),null);
        bar(m,45);
        put(m,45,button(Material.ARROW,"§fPrevious page"),pl->browse(pl,new Browse(b.query(),b.category(),b.sort(),page-1)));
        put(m,46,button(Material.COMPASS,"§bCategories","§7Current: "+b.category()),pl->categories(pl,current));
        put(m,47,button(Material.HOPPER,"§bSort","§7Current: "+b.sort(),"§eClick to cycle"),pl->browse(pl,new Browse(b.query(),b.category(),Sort.values()[(b.sort().ordinal()+1)%Sort.values().length],0)));
        put(m,48,button(Material.SPYGLASS,"§bSearch","§7Click and type in chat","§7Current: "+(b.query().isBlank()?"All":b.query())),pl->{pl.closeInventory();searches.put(pl.getUniqueId(),current);tell(pl,"Type an item or seller name in chat. Type clear or cancel to reset or exit.");getServer().getScheduler().runTaskLater(this,()->{if(searches.remove(pl.getUniqueId(),current)&&pl.isOnline())tell(pl,"Search timed out.");},600L);});
        put(m,49,button(Material.SUNFLOWER,"§aRefresh","§7"+entries.size()+" listings"),pl->browse(pl,current));
        put(m,50,button(Material.CHEST,"§bMy listings","§7Manage your active auctions"),pl->personal(pl,false,0));
        put(m,51,button(Material.ENDER_CHEST,"§bCollection box","§7Collect items and sale proceeds"),pl->personal(pl,true,0));
        put(m,52,button(Material.GOLD_INGOT,"§aSell an item","§7Hold it and use /ah sell <price>"),pl->{pl.closeInventory();tell(pl,"Hold the stack and run /dashauctionhouse sell <price>.");});
        put(m,53,button(Material.ARROW,"§fNext page"),pl->browse(pl,new Browse(b.query(),b.category(),b.sort(),page+1)));
        p.openInventory(m.inventory);
    }
    private void categories(Player p,Browse current){
        Menu m=menu(27,"Auction Categories");
        Material[] icons={Material.CHEST,Material.DIAMOND_SWORD,Material.DIAMOND_PICKAXE,Material.GRASS_BLOCK,Material.GOLDEN_APPLE,Material.PAPER};
        int[] slots={10,11,12,13,14,15};
        for(Category c:Category.values())put(m,slots[c.ordinal()],button(icons[c.ordinal()],"§b"+c.name()),pl->browse(pl,new Browse(current.query(),c,current.sort(),0)));
        put(m,22,button(Material.ARROW,"§cBack"),pl->browse(pl,current));
        p.openInventory(m.inventory);
    }
    private void sellConfirm(Player p,ItemStack item,double price,int slot){
        Menu m=menu(27,"Confirm Listing");
        put(m,13,annotated(item,"§7Stack price: §a"+cash(price)),null);
        put(m,11,button(Material.LIME_CONCRETE,"§aConfirm listing"),pl->list(pl,item,price,slot));
        put(m,15,button(Material.RED_CONCRETE,"§cCancel"),pl->browse(pl,DEFAULT));
        p.openInventory(m.inventory);
    }
    private void list(Player p,ItemStack snapshot,double price,int slot){
        if(!p.hasPermission("dashauctionhouse.sell")||economy()==null){tell(p,"Listing unavailable.");return;}
        ItemStack held=p.getInventory().getItem(slot);
        if(held==null||!held.equals(snapshot)||!canList(p,held)){tell(p,"Listing cancelled; your item may have changed.");return;}
        long now=System.currentTimeMillis(), end=now+Math.max(1,Math.min(720,getConfig().getLong("listing-hours",48)))*3600000L;
        var e=new AuctionStore.Entry(UUID.randomUUID(),p.getUniqueId(),p.getName(),snapshot,price,now,end,itemEnd(snapshot));
        store.entries.put(e.id,e);save(); // intent before touching the player inventory
        p.getInventory().setItem(slot,null);p.saveData();
        e.state=ACTIVE;save();
        tell(p,"Listed for "+cash(price)+".");browse(p,DEFAULT);
    }
    private void purchaseConfirm(Player p,UUID id,Browse back){
        var e=store.entries.get(id);
        if(e==null||e.state!=ACTIVE){tell(p,"Listing is no longer available.");browse(p,back);return;}
        if(e.seller.equals(p.getUniqueId())){tell(p,"Manage your own items in My listings.");return;}
        Menu m=menu(27,"Confirm Purchase");
        put(m,13,listingIcon(e),null);
        put(m,11,button(Material.LIME_CONCRETE,"§aBuy for "+cash(e.price),"§7Item goes to your collection box"),pl->purchase(pl,id,back));
        put(m,15,button(Material.RED_CONCRETE,"§cCancel"),pl->browse(pl,back));
        p.openInventory(m.inventory);
    }
    private void purchase(Player p,UUID id,Browse back){
        var e=store.entries.get(id);Economy eco=economy();
        if(e==null||e.state!=ACTIVE||e.seller.equals(p.getUniqueId())){tell(p,"Listing unavailable.");browse(p,back);return;}
        if(eco==null||!eco.has(p,e.price)){tell(p,"Not enough money or economy unavailable.");return;}
        e.buyer=p.getUniqueId();e.state=PURCHASE_PENDING;save();
        EconomyResponse response=eco.withdrawPlayer(p,e.price);
        if(!response.transactionSuccess()){e.buyer=null;e.state=ACTIVE;save();tell(p,"Payment failed.");return;}
        e.state=SOLD;e.claim=READY;e.payout=READY;save();
        tell(p,"Purchased! Collect your item in the Collection box.");
        Player seller=Bukkit.getPlayer(e.seller);
        if(seller!=null)tell(seller,"Your item sold for "+cash(e.price)+".");
        // Offline payout attempted only after the purchase is durably recorded.
        paySeller(e,eco);
        personal(p,true,0);
    }
    private boolean paySeller(AuctionStore.Entry e,Economy eco){
        if(e.state!=SOLD||e.payout!=READY||eco==null)return false;
        e.payout=PENDING;save();
        EconomyResponse response=eco.depositPlayer(Bukkit.getOfflinePlayer(e.seller),e.price);
        e.payout=response.transactionSuccess()?DONE:READY;save();
        return response.transactionSuccess();
    }
    private void personal(Player p,boolean claims,int requestedPage){
        UUID owner=p.getUniqueId();
        record Row(AuctionStore.Entry entry,boolean payout){}
        List<Row> rows=new ArrayList<>();
        for(var e:store.entries.values()){
            if(!claims&&e.seller.equals(owner)&&e.state==ACTIVE)rows.add(new Row(e,false));
            if(claims&&owner.equals(e.claimant())&&e.claim==READY)rows.add(new Row(e,false));
            if(claims&&e.seller.equals(owner)&&e.payout==READY)rows.add(new Row(e,true));
        }
        rows.sort(Comparator.comparingLong((Row row)->row.entry.created).reversed());
        int page=Math.max(0,Math.min(requestedPage,Math.max(0,(rows.size()-1)/45)));
        Menu m=menu(54,(claims?"Collection Box":"My Listings")+" • "+(page+1));
        for(int i=0;i<45&&page*45+i<rows.size();i++){
            Row row=rows.get(page*45+i);var e=row.entry;
            if(row.payout)put(m,i,button(Material.GOLD_INGOT,"§aCollect "+cash(e.price),"§7Sale proceeds"),pl->{if(e.seller.equals(pl.getUniqueId())&&paySeller(e,economy()))tell(pl,"Payment collected.");else tell(pl,"Payment unavailable.");personal(pl,true,page);});
            else if(claims)put(m,i,annotated(e.item,"§eClick to collect",e.itemEnd>0?"§cItem expires: "+remaining(e.itemEnd):"§7No item expiry"),pl->{claim(pl,e.id);personal(pl,true,page);});
            else put(m,i,annotated(e.item,"§7Price: §a"+cash(e.price),"§eClick to cancel listing"),pl->cancelConfirm(pl,e.id,page));
        }
        if(rows.isEmpty())put(m,22,button(Material.PAPER,"§7Nothing here yet"),null);
        bar(m,45);
        put(m,45,button(Material.ARROW,"§fPrevious"),pl->personal(pl,claims,page-1));
        put(m,49,button(Material.COMPASS,"§bAuction House"),pl->browse(pl,DEFAULT));
        put(m,50,button(Material.CHEST,"§bMy listings"),pl->personal(pl,false,0));
        put(m,51,button(Material.ENDER_CHEST,"§bCollection box"),pl->personal(pl,true,0));
        put(m,53,button(Material.ARROW,"§fNext"),pl->personal(pl,claims,page+1));
        p.openInventory(m.inventory);
    }
    private void cancelConfirm(Player p,UUID id,int page){
        var e=store.entries.get(id);if(e==null||e.state!=ACTIVE||!e.seller.equals(p.getUniqueId())){personal(p,false,page);return;}
        Menu m=menu(27,"Cancel Listing?");
        put(m,13,e.item.clone(),null);
        put(m,11,button(Material.LIME_CONCRETE,"§aReturn item to collection box"),pl->{
            var current=store.entries.get(id);
            if(current!=null&&current.state==ACTIVE&&current.seller.equals(pl.getUniqueId())){
                current.state=RETURN;current.claim=READY;save();tell(pl,"Listing cancelled.");
            }
            personal(pl,true,0);
        });
        put(m,15,button(Material.RED_CONCRETE,"§cKeep listing"),pl->personal(pl,false,page));
        p.openInventory(m.inventory);
    }
    private boolean hasRoom(Player p,ItemStack item){
        int need=item.getAmount(), limit=Math.min(item.getMaxStackSize(),p.getInventory().getMaxStackSize());
        for(ItemStack s:p.getInventory().getStorageContents()){
            if(s==null||s.getType().isAir())need-=limit;
            else if(s.isSimilar(item))need-=Math.max(0,limit-s.getAmount());
            if(need<=0)return true;
        }
        return false;
    }
    private void claim(Player p,UUID id){
        var e=store.entries.get(id);
        if(e==null||e.claim!=READY||!p.getUniqueId().equals(e.claimant())||e.expiredItem(System.currentTimeMillis())){tell(p,"Item unavailable.");return;}
        if(!hasRoom(p,e.item)){tell(p,"Make room in your inventory first.");return;}
        e.claim=PENDING;save();
        var leftovers=p.getInventory().addItem(e.item.clone());
        p.saveData();
        if(!leftovers.isEmpty())throw new IllegalStateException("Unexpected inventory overflow: "+id);
        e.claim=DONE;save();tell(p,"Item collected.");
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void searchChat(AsyncPlayerChatEvent event){
        Player p=event.getPlayer();Browse current=searches.remove(p.getUniqueId());
        if(current==null)return;
        event.setCancelled(true);
        String query=event.getMessage().trim();
        getServer().getScheduler().runTask(this,()->{
            if(!p.isOnline()||!p.hasPermission("dashauctionhouse.use"))return;
            guarded(p,()->browse(p,query.equalsIgnoreCase("cancel")?current:new Browse(query.equalsIgnoreCase("clear")?"":query.substring(0,Math.min(100,query.length())),current.category(),current.sort(),0)));
        });
    }
    @EventHandler public void quit(PlayerQuitEvent event){searches.remove(event.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof Menu m))return;
        event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player p)||event.getRawSlot()<0||event.getRawSlot()>=m.inventory.getSize())return;
        if(event.getClick()!=ClickType.LEFT&&event.getClick()!=ClickType.RIGHT)return;
        Consumer<Player> action=m.actions.get(event.getRawSlot());if(action==null)return;
        getServer().getScheduler().runTask(this,()->{
            if(p.isOnline()&&p.hasPermission("dashauctionhouse.use")&&p.getOpenInventory().getTopInventory().getHolder()==m)
                guarded(p,()->action.accept(p));
        });
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event){
        if(event.getView().getTopInventory().getHolder() instanceof Menu)event.setCancelled(true);
    }
}
