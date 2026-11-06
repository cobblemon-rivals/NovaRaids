package me.unariginal.novaraids.placeholders.types.rotation;

import me.unariginal.novaraids.config.RotationsConfig.Rotation;
import me.unariginal.novaraids.placeholders.GenericResult;
import me.unariginal.novaraids.placeholders.interfaces.ServerPlaceholder;
import me.unariginal.novaraids.rotation.RaidRotation;

import java.util.List;

public class RotationName implements ServerPlaceholder {
    @Override
    public GenericResult handle(List<String> args) {
        Rotation rotation = RaidRotation.getCurrent();
        return GenericResult.valid(rotation == null ? "none" : rotation.displayName());
    }

    @Override
    public List<String> id() {
        return List.of("rotation", "rotation_name");
    }
}
