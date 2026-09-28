package pl.rustbuild.manager;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import pl.rustbuild.RustBuildPlugin;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public final class EnchantingManager implements Listener {
    public static final String TITLE = ChatColor.GOLD + "Enchanting " + ChatColor.DARK_GRAY + "» " + ChatColor.YELLOW + "Ulepszenia";
    private final RustBuildPlugin plugin;

    public EnchantingManager(RustBuildPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void interact(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (e.getClickedBlock().getType() != Material.ENCHANTING_TABLE) return;
        e.setCancelled(true);
        open(e.getPlayer());
    }

    private void open(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            p.sendMessage(ChatColor.RED + "Trzymaj przedmiot w rece, ktory chcesz enchantowac.");
            return;
        }
        // Fire Aspect jest calkowicie wylaczony w RustMC. Jesli gracz ma
        // starszy miecz z tym enchantem, usuwamy go przy otwarciu naszego
        // enchantingu, zeby nie wracal ani nie zostawal na przedmiocie.
        if (isSword(hand.getType())) {
            stripFireAspect(hand);
            p.getInventory().setItemInMainHand(hand);
            p.updateInventory();
        }

        Inventory inv = Bukkit.createInventory(null, 54, TITLE);
        fill(inv);
        int slot = 10;
        if (isArmor(hand.getType())) {
            slot = addSeries(p, inv, slot, "Protection", Enchantment.PROTECTION, 1, 3);
            slot = addSeries(p, inv, 19, "Unbreaking", Enchantment.UNBREAKING, 1, 3);
        } else if (isSword(hand.getType())) {
            addSeries(p, inv, 10, "Sharpness", Enchantment.SHARPNESS, 1, 5);
            addSeries(p, inv, 19, "Unbreaking", Enchantment.UNBREAKING, 1, 3);
            addSeries(p, inv, 28, "Knock", Enchantment.KNOCKBACK, 1, 1);
        } else if (isPickaxe(hand.getType()) || isAxe(hand.getType())) {
            // Kilofy i siekiery maja ten sam zestaw ulepszen resource-gathering.
            addSeries(p, inv, 10, "Efficiency", Enchantment.EFFICIENCY, 1, 5);
            addSeries(p, inv, 19, "Unbreaking", Enchantment.UNBREAKING, 1, 3);
            addSeries(p, inv, 28, "Fortune", Enchantment.FORTUNE, 1, 3);
        } else if (isBow(hand.getType())) {
            addSeries(p, inv, 10, "Moc", Enchantment.POWER, 1, 5);
            addSeries(p, inv, 19, "Punch", Enchantment.PUNCH, 1, 2);
            addSeries(p, inv, 28, "Unbreaking", Enchantment.UNBREAKING, 1, 3);
        } else {
            p.sendMessage(ChatColor.RED + "Tego przedmiotu nie mozna ulepszac w tym stole.");
            return;
        }
        p.openInventory(inv);
    }

    private int addSeries(Player viewer, Inventory inv, int slot, String label,
                          Enchantment ench, int min, int max) {
        for (int lvl = min; lvl <= max; lvl++) {
            inv.setItem(slot++, book(viewer, label, ench, lvl));
        }
        return slot;
    }

    private ItemStack book(Player viewer, String label, Enchantment ench, int lvl) {
        ItemStack it = new ItemStack(Material.ENCHANTED_BOOK);
        ItemMeta m = it.getItemMeta();
        String blueprintId = "enchant_" + enchantId(ench);
        boolean unlocked = plugin.blueprints() != null
                && plugin.blueprints().hasLearnedId(viewer, blueprintId);
        m.setDisplayName((unlocked ? ChatColor.AQUA : ChatColor.RED)
                + label + " " + roman(lvl));
        m.setLore(Arrays.asList(
                ChatColor.GRAY + "Koszt: " + ChatColor.GREEN + (lvl * 10) + " poziomow XP",
                unlocked
                        ? ChatColor.GREEN + "Schemat: ODBLOKOWANY"
                        : ChatColor.RED + "Schemat: ZABLOKOWANY ("
                          + ChatColor.YELLOW + blueprintId + ChatColor.RED + ")",
                ChatColor.DARK_GRAY + "ENCH:" + enchantId(ench) + ":" + lvl
        ));
        it.setItemMeta(m);
        return it;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void click(InventoryClickEvent e) {
        if (!TITLE.equals(e.getView().getTitle())) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        if (e.getRawSlot() < 0 || e.getRawSlot() >= e.getInventory().getSize()) return;
        ItemStack clicked=e.getCurrentItem(); EnchantChoice choice=parse(clicked); if(choice==null)return;
        Player p=(Player)e.getWhoClicked();
        // Enchantujemy ZAWSZE przedmiot aktualnie trzymany w rece.
        // Nie zapamietujemy slotu z momentu otwarcia GUI.
        ItemStack hand = p.getInventory().getItemInMainHand();
        if(hand==null||hand.getType()==Material.AIR){
            p.sendMessage(ChatColor.RED+"Trzymaj przedmiot w rece, ktory chcesz enchantowac.");
            return;
        }
        if(!allowed(hand.getType(),choice.enchant)){
            p.sendMessage(ChatColor.RED+"Ten enchant nie pasuje do przedmiotu, ktory trzymasz w rece.");
            return;
        }
        String requiredBlueprint = "enchant_" + enchantId(choice.enchant);
        if (plugin.blueprints() == null
                || !plugin.blueprints().hasLearnedId(p, requiredBlueprint)) {
            p.sendMessage(ChatColor.RED + "Najpierw odblokuj schemat: "
                    + ChatColor.YELLOW + prettyEnchant(choice.enchant)
                    + ChatColor.RED + " (/schematy).");
            return;
        }
        int currentLevel = hand.getEnchantmentLevel(choice.enchant);
        if (currentLevel >= choice.level) {
            p.sendMessage(ChatColor.RED + "Masz juz ten enchant na poziomie " + currentLevel + " lub wyzszym.");
            return;
        }
        int cost=choice.level*10;
        boolean creative = p.getGameMode() == GameMode.CREATIVE;
        if(!creative && p.getLevel()<cost){p.sendMessage(ChatColor.RED+"Potrzebujesz "+cost+" poziomow XP.");return;}
        if(!creative) p.setLevel(p.getLevel()-cost);
        // Fire Aspect nie jest dozwolony nawet jako stary enchant pozostaly
        // na mieczu z poprzednich wersji pluginu.
        if (isSword(hand.getType())) {
            stripFireAspect(hand);
        }

        hand.removeEnchantment(choice.enchant);
        hand.addUnsafeEnchantment(choice.enchant, choice.level);
        p.getInventory().setItemInMainHand(hand); p.updateInventory();
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.35f);
        p.sendMessage(ChatColor.GREEN+"Dodano "+ChatColor.AQUA+prettyEnchant(choice.enchant)+" "+choice.level+ChatColor.GREEN+(creative ? " za 0 XP (Creative)." : " za "+cost+" poziomow XP."));
        open(p);
    }

    private EnchantChoice parse(ItemStack it){
        if(it==null||!it.hasItemMeta()||it.getItemMeta().getLore()==null)return null;
        for(String line:it.getItemMeta().getLore()){
            String s=ChatColor.stripColor(line); if(!s.startsWith("ENCH:"))continue;
            String[] a=s.split(":"); if(a.length!=3)return null;
            NamespacedKey key = NamespacedKey.fromString(a[1].toLowerCase(Locale.ENGLISH));
            if (key == null) return null;
            Enchantment en = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key);
            if(en==null)return null;
            try{return new EnchantChoice(en,Integer.parseInt(a[2]));}catch(Exception ignored){return null;}
        } return null;
    }
    private boolean allowed(Material m, Enchantment e) {
        if (e == null) return false;

        // Porownujemy stabilne NamespacedKey zamiast przestarzalego Enchantment#getName().
        if (isArmor(m)) {
            return sameEnchant(e, Enchantment.PROTECTION)
                    || sameEnchant(e, Enchantment.UNBREAKING);
        }
        if (isSword(m)) {
            return sameEnchant(e, Enchantment.SHARPNESS)
                    || sameEnchant(e, Enchantment.UNBREAKING)
                    || sameEnchant(e, Enchantment.KNOCKBACK);
        }
        if (isPickaxe(m) || isAxe(m)) {
            return sameEnchant(e, Enchantment.EFFICIENCY)
                    || sameEnchant(e, Enchantment.UNBREAKING)
                    || sameEnchant(e, Enchantment.FORTUNE);
        }
        if (isBow(m)) {
            return sameEnchant(e, Enchantment.POWER)
                    || sameEnchant(e, Enchantment.PUNCH)
                    || sameEnchant(e, Enchantment.UNBREAKING);
        }
        return false;
    }

    private boolean sameEnchant(Enchantment actual, Enchantment expected) {
        return actual != null && expected != null && actual.getKey().equals(expected.getKey());
    }

    private void stripFireAspect(ItemStack item) {
        if (item == null || item.getType().isAir()) return;
        if (item.containsEnchantment(Enchantment.FIRE_ASPECT)) {
            item.removeEnchantment(Enchantment.FIRE_ASPECT);
        }
    }

    private String enchantId(Enchantment enchantment) {
        return enchantment.getKey().value();
    }

    private String prettyEnchant(Enchantment enchantment) {
        if (sameEnchant(enchantment, Enchantment.KNOCKBACK)) return "Knock";
        if (sameEnchant(enchantment, Enchantment.POWER)) return "Moc";

        String raw = enchantment.getKey().value().replace('_', ' ');
        StringBuilder out = new StringBuilder(raw.length());
        boolean upper = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (upper && Character.isLetter(c)) {
                out.append(Character.toUpperCase(c));
                upper = false;
            } else {
                out.append(c);
                if (c == ' ') upper = true;
            }
        }
        return out.toString();
    }
    private boolean isBow(Material m){return m==Material.BOW;}
    private boolean isArmor(Material m){return m==Material.IRON_HELMET||m==Material.IRON_CHESTPLATE||m==Material.IRON_LEGGINGS||m==Material.IRON_BOOTS||m==Material.DIAMOND_HELMET||m==Material.DIAMOND_CHESTPLATE||m==Material.DIAMOND_LEGGINGS||m==Material.DIAMOND_BOOTS;}
    private boolean isSword(Material m){return m==Material.IRON_SWORD||m==Material.DIAMOND_SWORD||m==Material.WOODEN_SWORD||m==Material.STONE_SWORD||m==Material.GOLDEN_SWORD;}
    private boolean isPickaxe(Material m){return m==Material.WOODEN_PICKAXE||m==Material.STONE_PICKAXE||m==Material.IRON_PICKAXE||m==Material.DIAMOND_PICKAXE||m==Material.GOLDEN_PICKAXE;}
    private boolean isAxe(Material m){return m==Material.WOODEN_AXE||m==Material.STONE_AXE||m==Material.IRON_AXE||m==Material.DIAMOND_AXE||m==Material.GOLDEN_AXE;}
    private void fill(Inventory inv){ItemStack g=new ItemStack(Material.BLACK_STAINED_GLASS_PANE);ItemMeta m=g.getItemMeta();m.setDisplayName(" ");g.setItemMeta(m);for(int i=0;i<inv.getSize();i++)inv.setItem(i,g);}
    private String roman(int i){String[] r={"","I","II","III","IV","V"};return i>=1&&i<r.length?r[i]:String.valueOf(i);}
    private static final class EnchantChoice{final Enchantment enchant;final int level;EnchantChoice(Enchantment e,int l){enchant=e;level=l;}}
}
