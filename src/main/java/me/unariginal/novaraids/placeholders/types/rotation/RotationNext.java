package me.unariginal.novaraids.placeholders.types.rotation;

import me.unariginal.novaraids.config.RotationsConfig.Rotation;
import me.unariginal.novaraids.placeholders.GenericResult;
import me.unariginal.novaraids.placeholders.interfaces.ServerPlaceholder;
import me.unariginal.novaraids.rotation.RaidRotation;

import java.util.List;

public class RotationNext implements ServerPlaceholder {
    @Override
    public GenericResult handle(List<String> args) {
        return GenericResult.valid(RaidRotation.formatTime(RaidRotation.getNextRotation()));
    }

    @Override
    public List<String> id() {
        return List.of("rotation_next");
    }
}
