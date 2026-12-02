package dev.sora.visual;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** All toggleable modules + simple config (config/soravisual.properties). */
public enum Feature {
    WATERMARK("Watermark", Cat.HUD, true),
    COORDS("Coords / BPS", Cat.HUD, true),
    COMBO_HUD("Combo / CPS / Target", Cat.HUD, true),
    KEYSTROKES("Keystrokes", Cat.HUD, true),
    EFFECTS_HUD("Potion effects", Cat.HUD, true),

    HIT_EFFECT("Hit Effect", Cat.COMBAT, true),
    HIT_SOUND("Hit Sound", Cat.COMBAT, true),
    KILL_EFFECT("Kill Effect", Cat.COMBAT, true),
    KILL_SOUND("Kill Sound", Cat.COMBAT, true),
    DEATH_EFFECT("Death Effect", Cat.COMBAT, true),
    TARGET_ESP("Target ESP (ring)", Cat.COMBAT, true),

    AMBIENT("Ambient sparkles", Cat.WORLD, true),
    FULLBRIGHT("Fullbright", Cat.WORLD, false);

    public enum Cat {
        HUD("HUD"), COMBAT("Combat FX"), WORLD("World");
        public final String title;
        Cat(String t) { title = t; }
    }

    public final String title;
    public final Cat cat;
    public boolean on;

    Feature(String title, Cat cat, boolean def) {
        this.title = title; this.cat = cat; this.on = def;
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("soravisual.properties");
    }

    public static void load() {
        Path p = file();
        if (!Files.exists(p)) return;
        try (var in = Files.newInputStream(p)) {
            Properties pr = new Properties();
            pr.load(in);
            for (Feature f : values())
                f.on = Boolean.parseBoolean(pr.getProperty(f.name(), String.valueOf(f.on)));
        } catch (IOException ignored) {}
    }

    public static void save() {
        Properties pr = new Properties();
        for (Feature f : values()) pr.setProperty(f.name(), String.valueOf(f.on));
        try (var out = Files.newOutputStream(file())) {
            pr.store(out, "SoraVisual");
        } catch (IOException ignored) {}
    }
}
