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
            if (ROTATION_STATE.currentRotation != null) {
                logError("Saved raid rotation '" + ROTATION_STATE.currentRotation + "' no longer exists. Starting from the first rotation.");
            }
            setRotation(ROTATIONS.rotations.getFirst(), false);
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
            advance();
        }
    }

    /** Moves to the next rotation (per the configured order) and announces it. */
    public static Rotation advance() {
        Rotation next = pickNext();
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

    private static Rotation pickNext() {
        List<Rotation> rotations = ROTATIONS.rotations;
        Rotation current = getRotation(ROTATION_STATE.currentRotation);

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

    private static @Nullable ZonedDateTime computeNext(ZonedDateTime from) {
        try {
            return ExecutionTime.forCron(CronSchedule.CRON_PARSER.parse(ROTATIONS.expression))
                    .nextExecution(from)
                    .orElse(null);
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
        }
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
