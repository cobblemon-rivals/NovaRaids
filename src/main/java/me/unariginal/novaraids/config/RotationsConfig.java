package me.unariginal.novaraids.config;

import java.util.ArrayList;
import java.util.List;

/**
 * rotations.json: named pools of bosses that take turns being "active".
 * While enabled, scheduled raids and random boss picks only use bosses in the active rotation.
 */
public class RotationsConfig {
    public boolean enabled = false;
    /** Cron expression (same format as schedules.json, evaluated in its timezone) for when the rotation advances. */
    public String expression = "0 0 12 ? * MON *";
    /** "sequential" cycles through rotations in order, "random" picks a different one each time. */
    public String order = "sequential";
    /** MiniMessage broadcast sent to everyone online when the rotation changes. Empty to disable. */
    public String announcement = "";
    /** Console commands run when the rotation changes. */
    public List<String> commands = new ArrayList<>();
    public List<Rotation> rotations = new ArrayList<>();

    public static class Rotation {
        public String id;
        public String name;
        /** Boss ids active during this rotation. */
        public List<String> bosses = new ArrayList<>();
        /** Category ids whose bosses are all active during this rotation. */
        public List<String> categories = new ArrayList<>();

        public String displayName() {
            return name == null || name.isBlank() ? id : name;
        }
    }

    /** persistent/rotation.json */
    public static class State {
        public String currentRotation;
        /** ISO-8601 zoned date time of the last rotation change. */
        public String lastRotation;
    }
}
