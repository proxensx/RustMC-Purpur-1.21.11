package pl.rustbuild.manager;

import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import pl.rustbuild.RustBuildPlugin;
import pl.rustbuild.util.ActionBar;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * System Auctions - globalny bazar graczy.
 *
 * /sprzedaj wystawia caly stack trzymany w glownej rece. Cena moze skladac
 * sie z zelaza, szmaragdow, diamentow i zlota jednoczesnie. /ah pokazuje
 * wszystkie aktywne oferty, pozwala kupowac, wycofywac swoje oferty i
 * odbierac zaplate ze sprzedanych przedmiotow.
 */
public final class Auctions implements Listener, CommandExecutor {

    private static final Key SELL_ACTION = Key.key("rustmc", "auctions_sell");

    // Surowce podstawowe nie moga byc przedmiotem ofert. Blokujemy materialy,
    // ktore wypadaja z rustowych drzew i skalek, plus Iron/Gold Ingots.
    // Ingoty nadal sa dozwolone jako waluta w cenie ofert.
    private static final Set<Material> BLOCKED_SALE_MATERIALS = EnumSet.of(
            Material.COBBLESTONE,
            Material.COAL,
            Material.IRON_ORE,
            Material.GOLD_ORE,
            Material.REDSTONE,
            Material.CLAY_BALL,
            Material.EMERALD,
            Material.DIAMOND,
            Material.OAK_LOG,
            Material.APPLE,
            Material.OAK_SAPLING,
            Material.IRON_INGOT,
            Material.GOLD_INGOT
    );

    private static final int PAGE_SIZE = 45;
    private static final int PREVIOUS_SLOT = 45;
    private static final int INFO_SLOT = 47;
    private static final int PAYOUT_SLOT = 49;
    private static final int NEXT_SLOT = 53;

    private static final Material[] CURRENCIES = {
            Material.IRON_INGOT,
            Material.EMERALD,
            Material.DIAMOND,
            Material.GOLD_INGOT
    };

    private final RustBuildPlugin plugin;
    private final File file;
    private final File legacyFile;
    private final Map<Long, Listing> listings = new LinkedHashMap<Long, Listing>();
    private final Map<UUID, EnumMap<Material, Long>> payouts =
            new HashMap<UUID, EnumMap<Material, Long>>();
    private final Map<UUID, ItemStack> pendingSaleItems =
            new HashMap<UUID, ItemStack>();

    private long nextId = 1L;

    public Auctions(RustBuildPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "auctions.yml");
        this.legacyFile = new File(plugin.getDataFolder(), "auction-house.yml");
        load();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Ta komenda jest tylko dla graczy.");
            return true;
        }

        String name = command.getName().toLowerCase(Locale.ROOT);
        if ("sprzedaj".equals(name)) {
            openSellDialog(player);
            return true;
        }

        openAuctions(player, 0);
        return true;
    }

    // ---------------------------------------------------------------- /sprzedaj

    private void openSellDialog(Player player) {
        ItemStack held = player.getInventory().getItemInMainHand();
        if (held == null || held.getType().isAir() || held.getAmount() <= 0) {
            ActionBar.send(player,
                    ChatColor.RED + "Musisz trzymac przedmiot, ktory chcesz wystawic.");
            return;
        }

        if (BLOCKED_SALE_MATERIALS.contains(held.getType())) {
            ActionBar.send(player,
                    ChatColor.RED + "Tego surowca nie mozna wystawic na bazarze.");
            return;
        }

        ItemStack snapshot = held.clone();
        pendingSaleItems.put(player.getUniqueId(), snapshot);

        int maxPerResource = maxPerResource(player);

        ActionButton confirm = ActionButton.builder(
                        Component.text("WYSTAW PRZEDMIOT", NamedTextColor.GREEN))
                .tooltip(Component.text(
                        "Wystaw caly trzymany stack na /ah.",
                        NamedTextColor.GRAY))
                .width(190)
                .action(DialogAction.customClick(SELL_ACTION, null))
                .build();

        ActionButton cancel = ActionButton.builder(
                        Component.text("ANULUJ", NamedTextColor.RED))
                .width(120)
                .action(null)
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(
                                Component.text("SPRZEDAJ", NamedTextColor.GOLD))
                        .externalTitle(Component.text(
                                "Wystaw przedmiot", NamedTextColor.GOLD))
                        .canCloseWithEscape(true)
                        .body(Arrays.asList(
                                DialogBody.item(
                                        snapshot.clone(),
                                        DialogBody.plainMessage(
                                                Component.text(
                                                        "Wystawiasz caly stack z glownej reki: "
                                                                + snapshot.getAmount() + " szt.",
                                                        NamedTextColor.GRAY),
                                                330),
                                        true,
                                        true,
                                        72,
                                        72),
                                DialogBody.plainMessage(
                                        Component.text(
                                                "Wpisz cene. Mozesz laczyc kilka surowcow. "
                                                        + "0 = ten surowiec nie jest wymagany. "
                                                        + "Maksymalnie " + maxPerResource
                                                        + " szt. jednego surowca, a cala cena "
                                                        + "musi miescic sie w zwyklym EQ.",
                                                NamedTextColor.WHITE),
                                        360)
                        ))
                        .inputs(Arrays.asList(
                                DialogInput.text(
                                                "iron",
                                                Component.text("Zelazo", NamedTextColor.GRAY))
                                        .width(220).initial("0").maxLength(4).build(),
                                DialogInput.text(
                                                "emerald",
                                                Component.text("Szmaragdy", NamedTextColor.GREEN))
                                        .width(220).initial("0").maxLength(4).build(),
                                DialogInput.text(
                                                "diamond",
                                                Component.text("Diamenty", NamedTextColor.AQUA))
                                        .width(220).initial("0").maxLength(4).build(),
                                DialogInput.text(
                                                "gold",
                                                Component.text("Zloto", NamedTextColor.GOLD))
                                        .width(220).initial("0").maxLength(4).build()
                        ))
                        .build())
                .type(DialogType.confirmation(confirm, cancel))
        );

        player.showDialog(dialog);
    }

    @EventHandler
    public void dialogSubmit(PlayerCustomClickEvent event) {
        if (!SELL_ACTION.equals(event.getIdentifier())) return;
        if (!(event.getCommonConnection() instanceof PlayerGameConnection connection)) return;

        Player player = connection.getPlayer();
        DialogResponseView response = event.getDialogResponseView();
        ItemStack snapshot = pendingSaleItems.remove(player.getUniqueId());

        if (snapshot == null || response == null) {
            ActionBar.send(player, ChatColor.RED + "Wystawianie wygaslo. Uzyj /sprzedaj ponownie.");
            return;
        }

        Price price;
        try {
            price = new Price(
                    parseAmount(response.getText("iron")),
                    parseAmount(response.getText("emerald")),
                    parseAmount(response.getText("diamond")),
                    parseAmount(response.getText("gold"))
            );
        } catch (IllegalArgumentException ex) {
            player.sendMessage(ChatColor.RED + ex.getMessage());
            reopenSell(player);
            return;
        }

        String validation = validatePrice(player, price);
        if (validation != null) {
            player.sendMessage(ChatColor.RED + validation);
            pendingSaleItems.put(player.getUniqueId(), snapshot);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) openSellDialog(player);
            }, 1L);
            return;
        }

        ItemStack current = player.getInventory().getItemInMainHand();
        if (BLOCKED_SALE_MATERIALS.contains(snapshot.getType())) {
            player.sendMessage(ChatColor.RED + "Tego surowca nie mozna wystawic na bazarze.");
            return;
        }
        if (current == null
                || current.getType().isAir()
                || !current.isSimilar(snapshot)
                || current.getAmount() < snapshot.getAmount()) {
            player.sendMessage(ChatColor.RED
                    + "Przedmiot w glownej rece zmienil sie. Uzyj /sprzedaj ponownie.");
            return;
        }

        removeFromMainHand(player, snapshot.getAmount());

        Listing listing = new Listing();
        listing.id = nextId++;
        listing.seller = player.getUniqueId();
        listing.sellerName = player.getName();
        listing.item = snapshot.clone();
        listing.price = price;
        listing.createdAt = System.currentTimeMillis();

        listings.put(listing.id, listing);
        save();

        player.closeDialog();
        player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7F, 1.35F);
        player.sendMessage(ChatColor.GREEN + "Wystawiono "
                + ChatColor.WHITE + displayName(snapshot)
                + ChatColor.GREEN + " na bazarze za "
                + ChatColor.YELLOW + priceText(price) + ChatColor.GREEN + ".");
    }

    private void reopenSell(Player player) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) openSellDialog(player);
        }, 1L);
    }

    private int parseAmount(String raw) {
        if (raw == null) return 0;
        String clean = raw.trim();
        if (clean.isEmpty()) return 0;
        if (!clean.matches("[0-9]+")) {
            throw new IllegalArgumentException("Cena moze zawierac tylko pelne dodatnie liczby lub 0.");
        }
        try {
            return Integer.parseInt(clean);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Podana cena jest za duza.");
        }
    }

    private String validatePrice(Player player, Price price) {
        if (price.isZero()) {
            return "Musisz ustawic przynajmniej jeden skladnik ceny.";
        }

        int max = maxPerResource(player);
        for (Material currency : CURRENCIES) {
            int amount = price.amount(currency);
            if (amount < 0 || amount > max) {
                return currencyName(currency) + ": maksymalnie " + max + " szt.";
            }
        }

        int slots = requiredStacks(price);
        int inventorySlots = player.getInventory().getStorageContents().length;
        if (slots > inventorySlots) {
            return "Cala cena zajmuje " + slots + " stackow, a zwykle EQ miesci "
                    + inventorySlots + ". Zmniejsz cene.";
        }

        return null;
    }

    private int maxPerResource(Player player) {
        return player.getInventory().getStorageContents().length * 64;
    }

    private int requiredStacks(Price price) {
        int result = 0;
        for (Material material : CURRENCIES) {
            int amount = price.amount(material);
            if (amount > 0) result += (amount + 63) / 64;
        }
        return result;
    }

    private void removeFromMainHand(Player player, int amount) {
        ItemStack current = player.getInventory().getItemInMainHand();
        if (current.getAmount() <= amount) {
            player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
            return;
        }

        ItemStack left = current.clone();
        left.setAmount(current.getAmount() - amount);
        player.getInventory().setItemInMainHand(left);
    }

    // ---------------------------------------------------------------- /ah GUI

    public void openAuctions(Player player, int requestedPage) {
        List<Listing> active = activeListings();
        int pages = Math.max(1, (active.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));

        AuctionsHolder holder = new AuctionsHolder(page);
        Inventory inv = holder.getInventory();

        int start = page * PAGE_SIZE;
        int end = Math.min(active.size(), start + PAGE_SIZE);
        for (int index = start; index < end; index++) {
            int slot = index - start;
            Listing listing = active.get(index);
            holder.listingIds.put(slot, listing.id);
            inv.setItem(slot, displayItem(player, listing));
        }

        ItemStack filler = menuItem(Material.BLACK_STAINED_GLASS_PANE, " ", Collections.emptyList());
        for (int slot = PAGE_SIZE; slot < inv.getSize(); slot++) {
            inv.setItem(slot, filler);
        }

        if (page > 0) {
            inv.setItem(PREVIOUS_SLOT, menuItem(
                    Material.ARROW,
                    ChatColor.YELLOW + "Poprzednia strona",
                    Collections.singletonList(ChatColor.GRAY + "Strona " + page + "/" + pages)));
        }

        inv.setItem(INFO_SLOT, menuItem(
                Material.PAPER,
                ChatColor.GOLD + "Bazar RustMC",
                Arrays.asList(
                        ChatColor.GRAY + "LPM: kup oferte",
                        ChatColor.GRAY + "PPM na swojej: wycofaj",
                        ChatColor.GRAY + "/sprzedaj: wystaw item z reki",
                        "",
                        ChatColor.DARK_GRAY + "Aktywne oferty: " + active.size()
                )));

        inv.setItem(PAYOUT_SLOT, payoutItem(player));

        if (page + 1 < pages) {
            inv.setItem(NEXT_SLOT, menuItem(
                    Material.ARROW,
                    ChatColor.YELLOW + "Nastepna strona",
                    Collections.singletonList(ChatColor.GRAY + "Strona " + (page + 2) + "/" + pages)));
        }

        player.openInventory(inv);
    }

    @EventHandler
    public void auctionsClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!(event.getView().getTopInventory().getHolder() instanceof AuctionsHolder holder)) return;

        event.setCancelled(true);
        int raw = event.getRawSlot();
        if (raw < 0 || raw >= event.getView().getTopInventory().getSize()) return;

        if (raw == PREVIOUS_SLOT && holder.page > 0) {
            openAuctions(player, holder.page - 1);
            return;
        }

        if (raw == NEXT_SLOT) {
            openAuctions(player, holder.page + 1);
            return;
        }

        if (raw == PAYOUT_SLOT) {
            claimPayout(player);
            openAuctions(player, holder.page);
            return;
        }

        Long listingId = holder.listingIds.get(raw);
        if (listingId == null) return;

        Listing listing = listings.get(listingId);
        if (listing == null) {
            ActionBar.send(player, ChatColor.RED + "Ta oferta nie jest juz dostepna.");
            openAuctions(player, holder.page);
            return;
        }

        if (listing.seller.equals(player.getUniqueId())) {
            if (event.isRightClick()) {
                cancelListing(player, listing, holder.page);
            } else {
                ActionBar.send(player, ChatColor.YELLOW + "PPM, aby wycofac swoja oferte.");
            }
            return;
        }

        if (!event.isLeftClick()) return;
        buy(player, listing, holder.page);
    }

    @EventHandler
    public void auctionsDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof AuctionsHolder) {
            event.setCancelled(true);
        }
    }

    private void buy(Player buyer, Listing listing, int page) {
        Listing current = listings.get(listing.id);
        if (current == null) {
            ActionBar.send(buyer, ChatColor.RED + "Ta oferta zostala juz kupiona.");
            openAuctions(buyer, page);
            return;
        }

        if (!hasPrice(buyer, current.price)) {
            ActionBar.send(buyer,
                    ChatColor.RED + "Nie masz wymaganej ceny: "
                            + ChatColor.WHITE + priceText(current.price));
            return;
        }

        if (!canFitAfterPayment(buyer, current)) {
            ActionBar.send(buyer,
                    ChatColor.RED + "Nie masz miejsca w EQ na kupowany przedmiot.");
            return;
        }

        takePrice(buyer, current.price);
        listings.remove(current.id);

        Map<Integer, ItemStack> leftovers =
                buyer.getInventory().addItem(current.item.clone());
        for (ItemStack leftover : leftovers.values()) {
            buyer.getWorld().dropItemNaturally(buyer.getLocation(), leftover);
        }

        creditPayout(current.seller, current.price);
        save();

        buyer.playSound(buyer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8F, 1.15F);
        buyer.sendMessage(ChatColor.GREEN + "Kupiles "
                + ChatColor.WHITE + displayName(current.item)
                + ChatColor.GREEN + " za "
                + ChatColor.YELLOW + priceText(current.price) + ChatColor.GREEN + ".");

        Player seller = Bukkit.getPlayer(current.seller);
        if (seller != null && seller.isOnline()) {
            seller.sendMessage(ChatColor.GOLD + "[BAZAR] "
                    + ChatColor.GREEN + "Sprzedano "
                    + ChatColor.WHITE + displayName(current.item)
                    + ChatColor.GREEN + " za "
                    + ChatColor.YELLOW + priceText(current.price)
                    + ChatColor.GREEN + ". Odbierz zaplate w /ah.");
        }

        openAuctions(buyer, page);
    }

    private void cancelListing(Player seller, Listing listing, int page) {
        if (!listing.seller.equals(seller.getUniqueId())) return;
        if (listings.remove(listing.id) == null) return;

        giveOrDrop(seller, listing.item.clone());
        save();

        seller.playSound(seller.getLocation(), Sound.UI_BUTTON_CLICK, 0.7F, 0.9F);
        ActionBar.send(seller, ChatColor.YELLOW + "Wycofano oferte z bazaru.");
        openAuctions(seller, page);
    }

    // ---------------------------------------------------------------- payment

    private boolean hasPrice(Player player, Price price) {
        for (Material currency : CURRENCIES) {
            if (countStorage(player, currency) < price.amount(currency)) return false;
        }
        return true;
    }

    private int countStorage(Player player, Material material) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack != null && stack.getType() == material) {
                count += stack.getAmount();
            }
        }
        return count;
    }

    private void takePrice(Player player, Price price) {
        for (Material currency : CURRENCIES) {
            takeStorage(player, currency, price.amount(currency));
        }
        player.updateInventory();
    }

    private void takeStorage(Player player, Material material, int amount) {
        if (amount <= 0) return;

        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getStorageContents();

        for (int i = 0; i < contents.length && amount > 0; i++) {
            ItemStack stack = contents[i];
            if (stack == null || stack.getType() != material) continue;

            int take = Math.min(amount, stack.getAmount());
            if (take >= stack.getAmount()) {
                contents[i] = null;
            } else {
                ItemStack left = stack.clone();
                left.setAmount(stack.getAmount() - take);
                contents[i] = left;
            }
            amount -= take;
        }

        inventory.setStorageContents(contents);
    }

    private boolean canFitAfterPayment(Player player, Listing listing) {
        ItemStack[] simulated = cloneItems(player.getInventory().getStorageContents());

        for (Material currency : CURRENCIES) {
            removeFromArray(simulated, currency, listing.price.amount(currency));
        }

        return canAdd(simulated, listing.item);
    }

    private void removeFromArray(ItemStack[] contents, Material material, int amount) {
        if (amount <= 0) return;
        for (int i = 0; i < contents.length && amount > 0; i++) {
            ItemStack stack = contents[i];
            if (stack == null || stack.getType() != material) continue;

            int take = Math.min(amount, stack.getAmount());
            if (take >= stack.getAmount()) {
                contents[i] = null;
            } else {
                ItemStack left = stack.clone();
                left.setAmount(stack.getAmount() - take);
                contents[i] = left;
            }
            amount -= take;
        }
    }

    private boolean canAdd(ItemStack[] contents, ItemStack incoming) {
        if (incoming == null || incoming.getType().isAir()) return true;

        int left = incoming.getAmount();
        int maxStack = incoming.getMaxStackSize();

        for (ItemStack stack : contents) {
            if (stack == null || stack.getType().isAir()) continue;
            if (!stack.isSimilar(incoming)) continue;
            int free = Math.max(0, maxStack - stack.getAmount());
            left -= Math.min(left, free);
            if (left <= 0) return true;
        }

        for (ItemStack stack : contents) {
            if (stack != null && !stack.getType().isAir()) continue;
            left -= Math.min(left, maxStack);
            if (left <= 0) return true;
        }

        return false;
    }

    private ItemStack[] cloneItems(ItemStack[] source) {
        ItemStack[] copy = new ItemStack[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i] == null ? null : source[i].clone();
        }
        return copy;
    }

    private void creditPayout(UUID seller, Price price) {
        EnumMap<Material, Long> wallet = payouts.computeIfAbsent(
                seller, ignored -> new EnumMap<Material, Long>(Material.class));

        for (Material currency : CURRENCIES) {
            int amount = price.amount(currency);
            if (amount <= 0) continue;
            wallet.put(currency, wallet.getOrDefault(currency, 0L) + amount);
        }
    }

    private void claimPayout(Player player) {
        EnumMap<Material, Long> wallet = payouts.get(player.getUniqueId());
        if (wallet == null || payoutTotal(wallet) <= 0L) {
            ActionBar.send(player, ChatColor.GRAY + "Nie masz zaplaty do odebrania.");
            return;
        }

        boolean movedAnything = false;
        for (Material currency : CURRENCIES) {
            long due = wallet.getOrDefault(currency, 0L);
            while (due > 0L) {
                int amount = (int) Math.min((long) currency.getMaxStackSize(), due);
                ItemStack stack = new ItemStack(currency, amount);
                Map<Integer, ItemStack> leftovers = player.getInventory().addItem(stack);

                int leftoverAmount = 0;
                for (ItemStack leftover : leftovers.values()) {
                    leftoverAmount += leftover.getAmount();
                }

                int delivered = amount - leftoverAmount;
                if (delivered <= 0) break;

                movedAnything = true;
                due -= delivered;

                if (leftoverAmount > 0) break;
            }

            if (due <= 0L) wallet.remove(currency);
            else wallet.put(currency, due);
        }

        if (wallet.isEmpty()) payouts.remove(player.getUniqueId());
        save();

        if (movedAnything) {
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8F, 1.35F);
            ActionBar.send(player, ChatColor.GREEN + "Odebrano zaplate z bazaru.");
        } else {
            ActionBar.send(player, ChatColor.RED + "Brak miejsca w EQ na zaplate.");
        }
    }

    // ---------------------------------------------------------------- display helpers

    private ItemStack displayItem(Player viewer, Listing listing) {
        ItemStack icon = listing.item.clone();
        ItemMeta meta = icon.getItemMeta();

        List<String> lore = new ArrayList<String>();
        if (meta != null && meta.hasLore() && meta.getLore() != null) {
            lore.addAll(meta.getLore());
        }

        if (!lore.isEmpty()) lore.add("");
        lore.add(ChatColor.DARK_GRAY + "--------------------");
        lore.add(ChatColor.GRAY + "Sprzedawca: " + ChatColor.WHITE + listing.sellerName);
        lore.add(ChatColor.GRAY + "Cena:");

        for (Material currency : CURRENCIES) {
            int amount = listing.price.amount(currency);
            if (amount <= 0) continue;
            lore.add(currencyColor(currency) + "• " + amount + "x " + currencyName(currency));
        }

        lore.add("");
        if (listing.seller.equals(viewer.getUniqueId())) {
            lore.add(ChatColor.YELLOW + "PPM: wycofaj oferte");
        } else {
            lore.add(ChatColor.GREEN + "LPM: kup");
        }

        if (meta != null) {
            meta.setLore(lore);
            icon.setItemMeta(meta);
        }

        return icon;
    }

    private ItemStack payoutItem(Player player) {
        EnumMap<Material, Long> wallet = payouts.get(player.getUniqueId());
        List<String> lore = new ArrayList<String>();
        lore.add(ChatColor.GRAY + "Zapłata za sprzedane przedmioty:");
        lore.add("");

        boolean any = false;
        if (wallet != null) {
            for (Material currency : CURRENCIES) {
                long amount = wallet.getOrDefault(currency, 0L);
                if (amount <= 0L) continue;
                any = true;
                lore.add(currencyColor(currency) + "• " + amount + "x " + currencyName(currency));
            }
        }

        lore.add("");
        lore.add(any
                ? ChatColor.GREEN + "Kliknij, aby odebrac."
                : ChatColor.DARK_GRAY + "Brak zaplaty do odebrania.");

        return menuItem(
                any ? Material.CHEST : Material.ENDER_CHEST,
                ChatColor.GOLD + "Twoja zaplata",
                lore);
    }

    private ItemStack menuItem(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private String displayName(ItemStack item) {
        if (item == null) return "przedmiot";
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) return ChatColor.stripColor(meta.getDisplayName());
        return item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private String priceText(Price price) {
        List<String> parts = new ArrayList<String>();
        for (Material currency : CURRENCIES) {
            int amount = price.amount(currency);
            if (amount > 0) parts.add(amount + "x " + currencyName(currency));
        }
        return String.join(ChatColor.DARK_GRAY + " + " + ChatColor.YELLOW, parts);
    }

    private String currencyName(Material material) {
        if (material == Material.IRON_INGOT) return "Zelazo";
        if (material == Material.EMERALD) return "Szmaragdy";
        if (material == Material.DIAMOND) return "Diamenty";
        if (material == Material.GOLD_INGOT) return "Zloto";
        return material.name();
    }

    private ChatColor currencyColor(Material material) {
        if (material == Material.IRON_INGOT) return ChatColor.WHITE;
        if (material == Material.EMERALD) return ChatColor.GREEN;
        if (material == Material.DIAMOND) return ChatColor.AQUA;
        if (material == Material.GOLD_INGOT) return ChatColor.GOLD;
        return ChatColor.GRAY;
    }

    private long payoutTotal(EnumMap<Material, Long> wallet) {
        long total = 0L;
        for (Long value : wallet.values()) {
            if (value != null && value > 0L) total += value;
        }
        return total;
    }

    private void giveOrDrop(Player player, ItemStack item) {
        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item);
        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
    }

    private List<Listing> activeListings() {
        List<Listing> result = new ArrayList<Listing>(listings.values());
        result.sort(Comparator.comparingLong((Listing listing) -> listing.createdAt).reversed());
        return result;
    }

    // ---------------------------------------------------------------- persistence

    public void save() {
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.set("next-id", nextId);

            for (Listing listing : listings.values()) {
                String base = "listings." + listing.id + ".";
                yaml.set(base + "seller", listing.seller.toString());
                yaml.set(base + "seller-name", listing.sellerName);
                yaml.set(base + "created-at", listing.createdAt);
                yaml.set(base + "item", listing.item);
                yaml.set(base + "price.iron", listing.price.iron);
                yaml.set(base + "price.emerald", listing.price.emerald);
                yaml.set(base + "price.diamond", listing.price.diamond);
                yaml.set(base + "price.gold", listing.price.gold);
            }

            for (Map.Entry<UUID, EnumMap<Material, Long>> entry : payouts.entrySet()) {
                String base = "payouts." + entry.getKey() + ".";
                for (Material currency : CURRENCIES) {
                    long amount = entry.getValue().getOrDefault(currency, 0L);
                    if (amount > 0L) {
                        yaml.set(base + currencyKey(currency), amount);
                    }
                }
            }

            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (Exception ex) {
            plugin.getLogger().warning("Nie mozna zapisac auctions.yml: " + ex.getMessage());
        }
    }

    private void load() {
        File source = file.exists() ? file : legacyFile;
        if (!source.exists()) return;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(source);
        nextId = Math.max(1L, yaml.getLong("next-id", 1L));

        ConfigurationSection listingsSection = yaml.getConfigurationSection("listings");
        if (listingsSection != null) {
            List<String> ids = new ArrayList<String>(listingsSection.getKeys(false));
            ids.sort((a, b) -> {
                try {
                    return Long.compare(Long.parseLong(a), Long.parseLong(b));
                } catch (NumberFormatException ignored) {
                    return a.compareTo(b);
                }
            });

            for (String rawId : ids) {
                try {
                    long id = Long.parseLong(rawId);
                    String base = "listings." + rawId + ".";
                    UUID seller = UUID.fromString(yaml.getString(base + "seller", ""));
                    ItemStack item = yaml.getItemStack(base + "item");
                    if (item == null || item.getType().isAir()) continue;

                    Listing listing = new Listing();
                    listing.id = id;
                    listing.seller = seller;
                    listing.sellerName = yaml.getString(base + "seller-name", seller.toString().substring(0, 8));
                    listing.createdAt = yaml.getLong(base + "created-at", 0L);
                    listing.item = item;
                    listing.price = new Price(
                            yaml.getInt(base + "price.iron", 0),
                            yaml.getInt(base + "price.emerald", 0),
                            yaml.getInt(base + "price.diamond", 0),
                            yaml.getInt(base + "price.gold", 0)
                    );

                    if (!listing.price.isZero()) {
                        listings.put(id, listing);
                        nextId = Math.max(nextId, id + 1L);
                    }
                } catch (Exception ex) {
                    plugin.getLogger().warning("Pominieto uszkodzona oferte AH " + rawId
                            + ": " + ex.getMessage());
                }
            }
        }

        ConfigurationSection payoutSection = yaml.getConfigurationSection("payouts");
        if (payoutSection != null) {
            for (String rawUuid : payoutSection.getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(rawUuid);
                    EnumMap<Material, Long> wallet = new EnumMap<Material, Long>(Material.class);
                    String base = "payouts." + rawUuid + ".";
                    for (Material currency : CURRENCIES) {
                        long amount = Math.max(0L, yaml.getLong(base + currencyKey(currency), 0L));
                        if (amount > 0L) wallet.put(currency, amount);
                    }
                    if (!wallet.isEmpty()) payouts.put(uuid, wallet);
                } catch (Exception ex) {
                    plugin.getLogger().warning("Pominieto uszkodzona wyplate AH " + rawUuid);
                }
            }
        }

        if (!file.exists() && source.equals(legacyFile)) {
            save();
        }
    }

    private String currencyKey(Material material) {
        if (material == Material.IRON_INGOT) return "iron";
        if (material == Material.EMERALD) return "emerald";
        if (material == Material.DIAMOND) return "diamond";
        if (material == Material.GOLD_INGOT) return "gold";
        return material.name().toLowerCase(Locale.ROOT);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        pendingSaleItems.remove(event.getPlayer().getUniqueId());
    }

    public void close() {
        pendingSaleItems.clear();
        save();
    }

    private static final class Price {
        final int iron;
        final int emerald;
        final int diamond;
        final int gold;

        Price(int iron, int emerald, int diamond, int gold) {
            this.iron = Math.max(0, iron);
            this.emerald = Math.max(0, emerald);
            this.diamond = Math.max(0, diamond);
            this.gold = Math.max(0, gold);
        }

        int amount(Material material) {
            if (material == Material.IRON_INGOT) return iron;
            if (material == Material.EMERALD) return emerald;
            if (material == Material.DIAMOND) return diamond;
            if (material == Material.GOLD_INGOT) return gold;
            return 0;
        }

        boolean isZero() {
            return iron <= 0 && emerald <= 0 && diamond <= 0 && gold <= 0;
        }
    }

    private static final class Listing {
        long id;
        UUID seller;
        String sellerName;
        ItemStack item;
        Price price;
        long createdAt;
    }

    private static final class AuctionsHolder implements InventoryHolder {
        final int page;
        final Map<Integer, Long> listingIds = new HashMap<Integer, Long>();
        private final Inventory inventory;

        AuctionsHolder(int page) {
            this.page = page;
            this.inventory = Bukkit.createInventory(
                    this,
                    54,
                    ChatColor.DARK_GRAY + "Bazar RustMC "
                            + ChatColor.GOLD + "• " + (page + 1)
            );
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
