package me.unariginal.novaraids.rotation;

import com.cronutils.model.time.ExecutionTime;
import me.unariginal.novaraids.NovaRaids;
import me.unariginal.novaraids.config.RotationsConfig.Rotation;
import me.unariginal.novaraids.data.categories.Category;
import me.unariginal.novaraids.data.categories.bosses.Boss;
import me.unariginal.novaraids.data.schedules.CronSchedule;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import org.jetbrains.annotations.Nullable;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.util.*;

import static me.unariginal.novaraids.NovaRaids.LOGGER;
import static me.unariginal.novaraids.NovaRaids.logError;
import static me.unariginal.novaraids.config.ConfigManager.*;
import static me.unariginal.novaraids.utils.TextUtils.deserialize;

/**
 * Keeps track of which rotation (pool of bosses) is active and advances it on the configured cron schedule.
 * When rotations are disabled or empty, every boss counts as active.
 */
public final class RaidRotation {
    private static final Random RANDOM = new Random();
    private static @Nullable ZonedDateTime nextRotation;
    private static int checkTimer = 0;

    private RaidRotation() {
    }

    public static boolean isEnabled() {
        return ROTATIONS != null && ROTATIONS.enabled && ROTATIONS.rotations != null && !ROTATIONS.rotations.isEmpty();
    }

    public static @Nullable Rotation getCurrent() {
        if (!isEnabled()) return null;
        return getRotation(ROTATION_STATE.currentRotation);
    }

    public static @Nullable Rotation getRotation(@Nullable String id) {
        if (id == null || ROTATIONS == null || ROTATIONS.rotations == null) return null;
        for (Rotation rotation : ROTATIONS.rotations) {
            if (id.equalsIgnoreCase(rotation.id)) return rotation;
        }
        return null;
    }

    public static @Nullable ZonedDateTime getNextRotation() {
        return isEnabled() ? nextRotation : null;
    }

    public static String formatTime(@Nullable ZonedDateTime time) {
        if (time == null) return "never";
        return time.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL));
    }

    /** Whether this boss can be picked by schedules and random selections right now. */
    public static boolean isActive(Boss boss) {
        Rotation current = getCurrent();
        if (current == null) return true;
        return containsIgnoreCase(current.bosses, boss.bossId) || containsIgnoreCase(current.categories, boss.categoryId);
    }

    /** Whether at least one boss in the category is active and not blacklisted. */
    public static boolean hasActiveBoss(Category category, @Nullable List<String> blacklist) {
        for (Boss boss : category.bosses.values()) {
            if ((blacklist == null || !blacklist.contains(boss.bossId)) && isActive(boss)) return true;
        }
        return false;
    }

    /** Called after configs are (re)loaded. */
    public static void initialize() {
        nextRotation = null;
        if (!isEnabled()) return;
        validate();

        ZonedDateTime now = ZonedDateTime.now(zone());
        Rotation current = getRotation(ROTATION_STATE.currentRotation);
        if (current == null) {
            Rotation start = isWeekOfYear() ? rotationForWeek(now) : ROTATIONS.rotations.getFirst();
            if (ROTATION_STATE.currentRotation != null) {
                logError("Saved raid rotation '" + ROTATION_STATE.currentRotation + "' no longer exists. Starting from rotation '" + start.id + "'.");
            }
            setRotation(start, false);
            return;
        }

        ZonedDateTime last = parseTime(ROTATION_STATE.lastRotation);
        if (last == null) {
            ROTATION_STATE.lastRotation = now.toString();
            saveRotationState();
            last = now;
        }
        // If a rotation came due while the server was offline, nextRotation is in the past and tick() catches up.
        nextRotation = computeNext(last);
    }

    /** Called every server tick; checks once per second. */
    public static void tick() {
        if (nextRotation == null || !isEnabled()) return;
        if (--checkTimer > 0) return;
        checkTimer = 20;

        if (!ZonedDateTime.now(zone()).isBefore(nextRotation)) {
            Rotation next = pickNext(true);
            setRotation(next, next != getCurrent());
        }
    }

    /** Moves to the next rotation in the list (or a random one) and announces it. Used by /raid rotation next. */
    public static Rotation advance() {
        Rotation next = pickNext(false);
        setRotation(next, true);
        return next;
    }

    public static void setRotation(Rotation rotation, boolean announce) {
        ZonedDateTime now = ZonedDateTime.now(zone());
        ROTATION_STATE.currentRotation = rotation.id;
        ROTATION_STATE.lastRotation = now.toString();
        saveRotationState();
        nextRotation = computeNext(now);

        LOGGER.info("[NovaRaids] Raid rotation is now '{}'. Next rotation: {}", rotation.id, formatTime(nextRotation));
        if (announce) announce(rotation);
    }

    /** @param scheduled true when the cron schedule fired, false when an admin skips ahead manually. */
    private static Rotation pickNext(boolean scheduled) {
        List<Rotation> rotations = ROTATIONS.rotations;
        Rotation current = getRotation(ROTATION_STATE.currentRotation);

        // Reading the calendar also catches up correctly after downtime that spans several rotations.
        if (scheduled && isWeekOfYear()) {
            return rotationForWeek(ZonedDateTime.now(zone()));
        }

        if ("random".equalsIgnoreCase(ROTATIONS.order)) {
            List<Rotation> options = new ArrayList<>(rotations);
            if (options.size() > 1) options.remove(current);
            return options.get(RANDOM.nextInt(options.size()));
        }

        int index = current == null ? -1 : rotations.indexOf(current);
        return rotations.get((index + 1) % rotations.size());
    }

    private static void announce(Rotation rotation) {
        MinecraftServer server = NovaRaids.INSTANCE.server;
        if (server == null) return;

        if (ROTATIONS.announcement != null && !ROTATIONS.announcement.isBlank()) {
            Text message = deserialize(applyPlaceholders(ROTATIONS.announcement, rotation));
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                player.sendMessage(message);
            }
        }

        if (ROTATIONS.commands != null) {
            for (String command : ROTATIONS.commands) {
                try {
                    server.getCommandManager().executeWithPrefix(server.getCommandSource(), applyPlaceholders(command, rotation));
                } catch (Exception e) {
                    logError("Failed to run raid rotation command '" + command + "': " + e.getMessage());
                }
            }
        }
    }

    public static String applyPlaceholders(String text, Rotation rotation) {
        return text
                .replace("%rotation_id%", rotation.id)
                .replace("%rotation_next%", formatTime(nextRotation))
                .replace("%rotation%", rotation.displayName());
    }

    /** Swaps a reward pool id for the current rotation's override, if it has one. */
    public static String resolveRewardPool(String id) {
        Rotation current = getCurrent();
        if (current == null || current.rewardOverrides == null) return id;
        return override(current.rewardOverrides.pools, id);
    }

    /** Swaps a reward preset id for the current rotation's override, if it has one. */
    public static String resolveRewardPreset(String id) {
        Rotation current = getCurrent();
        if (current == null || current.rewardOverrides == null) return id;
        return override(current.rewardOverrides.presets, id);
    }

    private static String override(@Nullable Map<String, String> overrides, String id) {
        if (overrides == null || id == null) return id;
        return overrides.getOrDefault(id, id);
    }

    private static boolean isWeekOfYear() {
        return "week_of_year".equalsIgnoreCase(ROTATIONS.order);
    }

    /**
     * The rotation for the week containing {@code time}. A week starts when the expression fires, and the
     * Nth firing in a calendar year (e.g. the Nth Monday) is week N, which uses the Nth rotation in the list.
     */
    private static Rotation rotationForWeek(ZonedDateTime time) {
        ExecutionTime executionTime = executionTime();
        // The extra second keeps a check made exactly at the change time in the new week.
        ZonedDateTime weekStart = executionTime == null ? time : executionTime.lastExecution(time.plusSeconds(1)).orElse(time);
        int week = (weekStart.getDayOfYear() - 1) / 7 + 1;
        List<Rotation> rotations = ROTATIONS.rotations;
        return rotations.get(Math.min(week, rotations.size()) - 1);
    }

    private static @Nullable ZonedDateTime computeNext(ZonedDateTime from) {
        ExecutionTime executionTime = executionTime();
        return executionTime == null ? null : executionTime.nextExecution(from).orElse(null);
    }

    private static @Nullable ExecutionTime executionTime() {
        try {
            return ExecutionTime.forCron(CronSchedule.CRON_PARSER.parse(ROTATIONS.expression));
        } catch (IllegalArgumentException e) {
            logError("Raid rotation expression '" + ROTATIONS.expression + "' is invalid, rotations will not advance automatically! " + e.getMessage());
            return null;
        }
    }

    private static void validate() {
        Set<String> seen = new HashSet<>();
        for (Rotation rotation : ROTATIONS.rotations) {
            if (rotation.id == null || rotation.id.isBlank()) {
                logError("A raid rotation is missing its id.");
                continue;
            }
            if (!seen.add(rotation.id.toLowerCase(Locale.ROOT))) {
                logError("Duplicate raid rotation id '" + rotation.id + "'.");
            }
            if (rotation.bosses != null) {
                for (String bossId : rotation.bosses) {
                    if (Boss.getBoss(bossId) == null) logError("Raid rotation '" + rotation.id + "' lists boss '" + bossId + "', which does not exist.");
                }
            }
            if (rotation.categories != null) {
                for (String categoryId : rotation.categories) {
                    if (Category.getCategory(categoryId) == null) logError("Raid rotation '" + rotation.id + "' lists category '" + categoryId + "', which does not exist.");
                }
            }
            if (rotation.rewardOverrides != null) {
                validateOverrides(rotation, "pool", rotation.rewardOverrides.pools, REWARD_POOLS);
                validateOverrides(rotation, "preset", rotation.rewardOverrides.presets, REWARD_PRESETS);
            }
        }
    }

    private static void validateOverrides(Rotation rotation, String kind, @Nullable Map<String, String> overrides, @Nullable Map<String, ?> existing) {
        if (overrides == null || existing == null) return;
        overrides.forEach((from, to) -> {
            if (!existing.containsKey(from)) logError("Raid rotation '" + rotation.id + "' overrides reward " + kind + " '" + from + "', which does not exist.");
            if (!existing.containsKey(to)) logError("Raid rotation '" + rotation.id + "' replaces reward " + kind + " '" + from + "' with '" + to + "', which does not exist.");
        });
    }

    private static boolean containsIgnoreCase(@Nullable List<String> list, @Nullable String value) {
        if (list == null || value == null) return false;
        for (String entry : list) {
            if (value.equalsIgnoreCase(entry)) return true;
        }
        return false;
    }

    private static @Nullable ZonedDateTime parseTime(@Nullable String time) {
        if (time == null || time.isBlank()) return null;
        try {
            return ZonedDateTime.parse(time).withZoneSameInstant(zone());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static ZoneId zone() {
        return SCHEDULES != null && SCHEDULES.zoneId != null ? SCHEDULES.zoneId : ZoneId.systemDefault();
    }
}
