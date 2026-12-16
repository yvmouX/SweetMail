package top.mrxiaom.sweetmail.utils;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import top.mrxiaom.sweetmail.attachments.AttachmentItem;
import top.mrxiaom.sweetmail.attachments.IAttachment;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 玩家主背包（36 格存储槽）精确空间模拟工具：
 * 严格按原版 {@link org.bukkit.inventory.Inventory#addItem(ItemStack...)} 规则模拟堆叠与空槽占用，
 * 不把盔甲栏与副手计入可用空间，且支持单封邮件全有或全无（原子性）以及批量领取累加模拟。
 */
public final class InventorySpaceUtil {
    private static final int STORAGE_SIZE = 36;

    private InventorySpaceUtil() {
    }

    public static List<ItemStack> extractItemAttachments(Collection<IAttachment> attachments, boolean onlyLegal) {
        List<ItemStack> items = new ArrayList<>();
        if (attachments == null || attachments.isEmpty()) {
            return items;
        }
        for (IAttachment attachment : attachments) {
            if (!(attachment instanceof AttachmentItem)) {
                continue;
            }
            if (onlyLegal && !attachment.isLegal()) {
                continue;
            }
            ItemStack item = ((AttachmentItem) attachment).getItem();
            if (isNonEmpty(item)) {
                items.add(item);
            }
        }
        return items;
    }

    public static InventorySnapshot snapshot(PlayerInventory inventory) {
        ItemStack[] raw = inventory.getStorageContents();
        int len = raw != null ? raw.length : STORAGE_SIZE;
        ItemStack[] copy = new ItemStack[len];
        if (raw != null) {
            for (int i = 0; i < len; i++) {
                ItemStack s = raw[i];
                copy[i] = isNonEmpty(s) ? s.clone() : null;
            }
        }
        return new InventorySnapshot(copy);
    }

    public static boolean canFit(PlayerInventory inventory, List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return true;
        }
        return snapshot(inventory).tryAddAll(items);
    }

    /**
     * 计算当前背包至少还需要额外腾出多少个空槽才能完整装下这批物品（能装下则返回 0）。
     */
    public static int countMissingSlots(PlayerInventory inventory, List<ItemStack> items) {
        if (items == null || items.isEmpty()) {
            return 0;
        }
        ItemStack[] working = snapshot(inventory).copySlots();
        List<ItemStack> overflow = new ArrayList<>();
        for (ItemStack item : items) {
            if (!isNonEmpty(item)) {
                continue;
            }
            int remaining = simulateAdd(working, item);
            if (remaining > 0) {
                ItemStack left = item.clone();
                left.setAmount(remaining);
                overflow.add(left);
            }
        }
        if (overflow.isEmpty()) {
            return 0;
        }
        // 将无法放入的剩余物品再合并同类堆叠，计算额外所需最少空槽数
        List<ItemStack> extraSlots = new ArrayList<>();
        for (ItemStack left : overflow) {
            int remaining = left.getAmount();
            int maxStack = Math.max(1, left.getMaxStackSize());
            for (ItemStack slot : extraSlots) {
                if (remaining <= 0) break;
                if (slot.isSimilar(left) && slot.getAmount() < maxStack) {
                    int add = Math.min(remaining, maxStack - slot.getAmount());
                    slot.setAmount(slot.getAmount() + add);
                    remaining -= add;
                }
            }
            while (remaining > 0) {
                int put = Math.min(remaining, maxStack);
                ItemStack placed = left.clone();
                placed.setAmount(put);
                extraSlots.add(placed);
                remaining -= put;
            }
        }
        return extraSlots.size();
    }

    private static int simulateAdd(ItemStack[] slots, ItemStack item) {
        int remaining = item.getAmount();
        int maxStack = Math.max(1, item.getMaxStackSize());
        // 第一轮：优先合并至现有同类未满堆叠
        for (ItemStack slot : slots) {
            if (remaining <= 0) {
                return 0;
            }
            if (isNonEmpty(slot) && slot.isSimilar(item) && slot.getAmount() < maxStack) {
                int add = Math.min(remaining, maxStack - slot.getAmount());
                slot.setAmount(slot.getAmount() + add);
                remaining -= add;
            }
        }
        // 第二轮：占用空槽
        for (int i = 0; i < slots.length && remaining > 0; i++) {
            if (!isNonEmpty(slots[i])) {
                int put = Math.min(remaining, maxStack);
                ItemStack placed = item.clone();
                placed.setAmount(put);
                slots[i] = placed;
                remaining -= put;
            }
        }
        return remaining;
    }

    private static boolean isNonEmpty(ItemStack item) {
        return item != null && item.getType() != Material.AIR && item.getAmount() > 0;
    }

    public static final class InventorySnapshot {
        private ItemStack[] slots;

        private InventorySnapshot(ItemStack[] slots) {
            this.slots = slots;
        }

        private ItemStack[] copySlots() {
            ItemStack[] copy = new ItemStack[slots.length];
            for (int i = 0; i < slots.length; i++) {
                copy[i] = isNonEmpty(slots[i]) ? slots[i].clone() : null;
            }
            return copy;
        }

        /**
         * 原子模拟放入整批物品：全部能装下才提交内部模拟状态并返回 {@code true}；否则保持不变并返回 {@code false}。
         */
        public boolean tryAddAll(List<ItemStack> items) {
            if (items == null || items.isEmpty()) {
                return true;
            }
            ItemStack[] scratch = copySlots();
            for (ItemStack item : items) {
                if (!isNonEmpty(item)) {
                    continue;
                }
                if (simulateAdd(scratch, item) > 0) {
                    return false;
                }
            }
            this.slots = scratch;
            return true;
        }
    }
}
