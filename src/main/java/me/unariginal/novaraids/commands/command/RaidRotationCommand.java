package me.unariginal.novaraids.commands.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import me.lucko.fabric.api.permissions.v0.Permissions;
import me.unariginal.novaraids.config.RotationsConfig.Rotation;
import me.unariginal.novaraids.rotation.RaidRotation;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;

import static me.unariginal.novaraids.config.ConfigManager.ROTATIONS;
import static me.unariginal.novaraids.utils.TextUtils.deserialize;
import static net.minecraft.server.command.CommandManager.literal;

public class RaidRotationCommand {
    public static LiteralArgumentBuilder<ServerCommandSource> register() {
        return literal("rotation")
                .requires(Permissions.require("novaraids.rotation", 4))
                .executes(RaidRotationCommand::info)
                .then(literal("next")
                        .executes(RaidRotationCommand::next))
                .then(literal("set")
                        .then(CommandManager.argument("rotation", StringArgumentType.string())
                                .suggests((ctx, builder) -> {
                                    if (ROTATIONS != null && ROTATIONS.rotations != null) {
                                        ROTATIONS.rotations.forEach(rotation -> builder.suggest(rotation.id));
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(RaidRotationCommand::set)));
    }

    private static int info(CommandContext<ServerCommandSource> ctx) {
        ServerCommandSource source = ctx.getSource();
        if (!RaidRotation.isEnabled()) {
            source.sendMessage(deserialize("<red>Raid rotations are disabled. Every boss is available."));
            return Command.SINGLE_SUCCESS;
        }

        Rotation current = RaidRotation.getCurrent();
        source.sendMessage(deserialize("<gold>Current raid rotation: <yellow>" + (current == null ? "none" : current.displayName() + " <gray>(" + current.id + ")")));
        if (current != null) {
            if (current.bosses != null && !current.bosses.isEmpty()) source.sendMessage(deserialize("<gray> Bosses: <white>" + String.join(", ", current.bosses)));
            if (current.categories != null && !current.categories.isEmpty()) source.sendMessage(deserialize("<gray> Categories: <white>" + String.join(", ", current.categories)));
            if (current.rewardOverrides != null) {
                if (current.rewardOverrides.pools != null) current.rewardOverrides.pools.forEach((from, to) -> source.sendMessage(deserialize("<gray> Reward pool: <white>" + from + " <gray>-> <white>" + to)));
                if (current.rewardOverrides.presets != null) current.rewardOverrides.presets.forEach((from, to) -> source.sendMessage(deserialize("<gray> Reward preset: <white>" + from + " <gray>-> <white>" + to)));
            }
        }
        source.sendMessage(deserialize("<gold>Next rotation: <yellow>" + RaidRotation.formatTime(RaidRotation.getNextRotation()) + " <gray>(<i>" + ROTATIONS.expression + "<!i>, " + ROTATIONS.order + ")"));
        return Command.SINGLE_SUCCESS;
    }

    private static int next(CommandContext<ServerCommandSource> ctx) {
        if (!RaidRotation.isEnabled()) {
            ctx.getSource().sendMessage(deserialize("<red>Raid rotations are disabled."));
            return 0;
        }

        Rotation rotation = RaidRotation.advance();
        ctx.getSource().sendMessage(deserialize("<green>Raid rotation advanced to <yellow>" + rotation.displayName() + "<green>."));
        return Command.SINGLE_SUCCESS;
    }

    private static int set(CommandContext<ServerCommandSource> ctx) {
        if (!RaidRotation.isEnabled()) {
            ctx.getSource().sendMessage(deserialize("<red>Raid rotations are disabled."));
            return 0;
        }

        String id = StringArgumentType.getString(ctx, "rotation");
        Rotation rotation = RaidRotation.getRotation(id);
        if (rotation == null) {
            ctx.getSource().sendMessage(deserialize("<red>No raid rotation with id " + id + "."));
            return 0;
        }

        RaidRotation.setRotation(rotation, true);
        ctx.getSource().sendMessage(deserialize("<green>Raid rotation set to <yellow>" + rotation.displayName() + "<green>."));
        return Command.SINGLE_SUCCESS;
    }
}
