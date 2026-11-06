package me.unariginal.novaraids.raid;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

import static me.unariginal.novaraids.config.ConfigManager.CONFIG;

/**
 * Ties raid balls to the raid that handed them out. While a raid runs its rewards or event commands,
 * any raid ball given out is stamped with that raid's id, and it can't be thrown in any other raid.
 */
public final class RaidBallBinding {
    public static final String RAID_UUID_KEY = "raid_uuid";
    private static @Nullable UUID currentRaid;

    private RaidBallBinding() {
    }

    /** Runs the action with raid balls given out during it bound to this raid. Server thread only. */
    public static void runFor(Raid raid, Runnable action) {
        UUID previous = currentRaid;
        currentRaid = raid.uuid;
        try {
            action.run();
        } finally {
            currentRaid = previous;
        }
    }

    /** The raid new raid balls should be bound to, or null if they should stay unbound. */
    public static @Nullable UUID bindingRaid() {
        return CONFIG.itemSettings.raidBallSettings.raidLinkedRaidBalls ? currentRaid : null;
    }

    /** Stamps the raid id onto a raid ball stack, if binding is active and it isn't bound already. */
    public static void bind(ItemStack stack) {
        UUID raidUuid = bindingRaid();
        if (raidUuid == null) return;

        NbtComponent component = stack.get(DataComponentTypes.CUSTOM_DATA);
        if (component == null) return;
        NbtCompound data = component.copyNbt();
        if (!data.getString("raid_item").equals("raid_ball") || data.contains(RAID_UUID_KEY)) return;

        data.putUuid(RAID_UUID_KEY, raidUuid);
        stack.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(data));
    }

    /** False only when the ball is bound to a different raid. Unbound balls work in any raid. */
    public static boolean canUseIn(NbtCompound ballData, Raid raid) {
        if (!CONFIG.itemSettings.raidBallSettings.raidLinkedRaidBalls || !ballData.containsUuid(RAID_UUID_KEY)) return true;
        return ballData.getUuid(RAID_UUID_KEY).equals(raid.uuid);
    }
}
