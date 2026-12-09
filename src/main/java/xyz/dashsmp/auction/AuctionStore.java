package xyz.dashsmp.auction;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

final class AuctionStore {
    enum State { LIST_PENDING, ACTIVE, RETURN, PURCHASE_PENDING, SOLD, VOID }
    enum Delivery { NONE, READY, PENDING, DONE }
    static final class Entry {
        final UUID id, seller;
        final String sellerName;
        final ItemStack item;
        final double price;
        final long created, end, itemEnd;
        UUID buyer;
        State state = State.LIST_PENDING;
        Delivery claim = Delivery.NONE, payout = Delivery.NONE;
        Entry(UUID id, UUID seller, String sellerName, ItemStack item, double price, long created, long end, long itemEnd) {
            this.id=id; this.seller=seller; this.sellerName=sellerName; this.item=item.clone();
            this.price=price; this.created=created; this.end=end; this.itemEnd=itemEnd;
        }
        UUID claimant() { return state==State.SOLD ? buyer : seller; }
        boolean expiredItem(long now) { return itemEnd>0 && itemEnd<=now; }
    }
    final Map<UUID,Entry> entries = new LinkedHashMap<>();
    private final Path file;
    AuctionStore(Path directory) throws Exception {
        Files.createDirectories(directory);
        file=directory.resolve("auctions.yml");
        if (!Files.exists(file)) return;
        YamlConfiguration y = new YamlConfiguration();
        y.load(file.toFile()); // Fail on malformed data rather than silently resetting.
        ConfigurationSection root=y.getConfigurationSection("entries");
        if (root==null) {
            if (y.getInt("schema",-1)!=1) throw new IOException("Unknown auction data format");
            return;
        }
        for(String key:root.getKeys(false)){
            ConfigurationSection s=Objects.requireNonNull(root.getConfigurationSection(key));
            ItemStack item=Objects.requireNonNull(s.getItemStack("item"));
            double price=s.getDouble("price");
            if (!Double.isFinite(price)||price<=0||item.getType().isAir()||item.getAmount()<=0) throw new IOException("Invalid auction: "+key);
            Entry e=new Entry(UUID.fromString(key),UUID.fromString(s.getString("seller")),s.getString("sellerName","Unknown"),item,price,s.getLong("created"),s.getLong("end"),s.getLong("itemEnd"));
            e.state=State.valueOf(s.getString("state"));
            e.claim=Delivery.valueOf(s.getString("claim","NONE"));
            e.payout=Delivery.valueOf(s.getString("payout","NONE"));
            String buyer=s.getString("buyer");
            if(buyer!=null)e.buyer=UUID.fromString(buyer);
            if(e.state==State.SOLD&&e.buyer==null)throw new IOException("Missing buyer: "+key);
            entries.put(e.id,e);
        }
    }
    void save() throws IOException {
        YamlConfiguration y=new YamlConfiguration();
        y.set("schema",1);
        for(Entry e:entries.values()){
            String k="entries."+e.id+".";
            y.set(k+"seller",e.seller.toString());y.set(k+"sellerName",e.sellerName);
            y.set(k+"item",e.item);y.set(k+"price",e.price);
            y.set(k+"created",e.created);y.set(k+"end",e.end);y.set(k+"itemEnd",e.itemEnd);
            y.set(k+"state",e.state.name());y.set(k+"claim",e.claim.name());y.set(k+"payout",e.payout.name());
            if(e.buyer!=null)y.set(k+"buyer",e.buyer.toString());
        }
        Path temp=file.resolveSibling("auctions.yml.tmp");
        Files.writeString(temp,y.saveToString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING,StandardOpenOption.WRITE);
        try(FileChannel c=FileChannel.open(temp,StandardOpenOption.WRITE)){c.force(true);}
        // Require atomic rename. If the filesystem cannot support it, stop trading.
        Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    boolean expire(long now){
        boolean changed=false;
        for(Entry e:entries.values()){
            if(e.state==State.ACTIVE && (e.end<=now||e.expiredItem(now))){
                e.state=e.expiredItem(now)?State.VOID:State.RETURN;
                e.claim=e.state==State.RETURN?Delivery.READY:Delivery.DONE;
                changed=true;
            }
            if((e.state==State.RETURN||e.state==State.SOLD)&&e.claim==Delivery.READY&&e.expiredItem(now)){
                e.claim=Delivery.DONE;changed=true;
            }
        }
        return changed;
    }
    long unresolved(){
        return entries.values().stream().filter(e->e.state==State.LIST_PENDING||e.state==State.PURCHASE_PENDING||e.claim==Delivery.PENDING||e.payout==Delivery.PENDING).count();
    }
}
