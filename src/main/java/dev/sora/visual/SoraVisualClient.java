package dev.sora.visual;

import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.network.OtherClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** SoraVisual — client-side PvP visuals (single file + 2 mixins). Menu: Right Shift. */
public class SoraVisualClient implements ClientModInitializer {
    public static final String MOD_ID = "soravisual";
    private static final double AIM_RANGE = 30.0;

    // ---- shared state ----
    public static int combo = 0;
    public static String lastTarget = "-";
    public static float lastTargetHp = 0f, lastTargetMaxHp = 20f;
    public static double bps = 0;

    // ---- particle presets (choose in menu) ----
    public enum Pfx {
        CRIT("Crit", ParticleTypes.CRIT),
        STARS("Stars", ParticleTypes.END_ROD),
        SNOW("Snow", ParticleTypes.SNOWFLAKE),
        HEARTS("Hearts", ParticleTypes.HEART),
        FIRE("Fire", ParticleTypes.FLAME),
        SOUL_FIRE("Soul fire", ParticleTypes.SOUL_FIRE_FLAME),
        MAGIC("Magic", ParticleTypes.WITCH),
        SPARK("Spark", ParticleTypes.ELECTRIC_SPARK),
        SAKURA("Sakura", ParticleTypes.CHERRY_LEAVES),
        GLOW("Glow", ParticleTypes.GLOW),
        NOTES("Notes", ParticleTypes.NOTE);

        public final String title;
        public final ParticleEffect fx;
        Pfx(String title, ParticleEffect fx) { this.title = title; this.fx = fx; }
    }
    public static int ringFx = Pfx.STARS.ordinal();   // ring around target
    public static int hitFx = Pfx.CRIT.ordinal();     // on hit
    public static int ambFx = Pfx.STARS.ordinal();    // around the player

    private static int cyc(int v, int d) {
        int n = Pfx.values().length;
        return ((v + d) % n + n) % n;
    }

    // ---- custom world styles (color filter presets) ----
    public record Style(String name, int argb) {}
    public static final Style[] STYLES = {
            new Style("Sunset", 0x30FF7A3C),
            new Style("Purple", 0x30B040FF),
            new Style("Cold",   0x3040A0FF),
            new Style("Pink",   0x30FF70C8),
            new Style("Night",  0x58101040),
            new Style("Toxic",  0x3040FF70)
    };
    public static int worldStyle = 0;

    // ---- custom sky / fog / time settings ----
    public static int skyHue = 210, skyBri = 90;     // hue 0..345 step 15, 360 = white
    public static int fogHue = 210, fogBri = 80;
    public static int timeOfDay = 6000;               // 0..23999 (0 = 06:00)
    public static int fogDist = 8;                    // fog distance in chunks (1..32)

    public static int hsb(int hue, int bri) {
        float sat = hue >= 360 ? 0f : 0.75f;
        return java.awt.Color.HSBtoRGB((hue % 360) / 360f, sat, bri / 100f) & 0xFFFFFF;
    }
    public static int skyRgb() { return hsb(skyHue, skyBri); }
    public static int fogRgb() { return hsb(fogHue, fogBri); }

    private static int stepHue(int h, int d) { return ((h / 15 + d + 25) % 25) * 15; }
    private static int stepBri(int b, int d) { return Math.max(10, Math.min(100, b + d * 10)); }
    private static String hueText(int h) { return h >= 360 ? "White" : h + "°"; }
    private static String clock(int t) {
        int hh = (t / 1000 + 6) % 24, mm = (t % 1000) * 60 / 1000;
        return String.format("%02d:%02d", hh, mm);
    }
    private static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 1 && n <= 10 ? r[n] : String.valueOf(n);
    }

    private static final ArrayDeque<Long> clicks = new ArrayDeque<>();
    private static final Random RNG = Random.create();
    private static boolean attackWasDown = false, fbApplied = false;
    private static int prevHurt = 0, tickCount = 0;
    private static double lastX, lastZ;
    private static LivingEntity tracked;
    private static LivingEntity aimed;                 // entity under the crosshair (long range)
    private static long trackedUntil = 0, lastHitMs = 0;

    // ---- fake player (client-only test dummy) ----
    private static final int DUMMY_ID = 0x7E000001;
    private static OtherClientPlayerEntity dummy;
    private static ClientWorld dummyWorld;
    private static int dummyDeadAt = 0;

    private KeyBinding keyMenu;

    public static int cps() { return clicks.size(); }

    // =====================================================================
    //  Entry point
    // =====================================================================
    @Override
    public void onInitializeClient() {
        Feature.load();

        KeyBinding.Category cat = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));
        keyMenu = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.soravisual.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, cat));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (!world.isClient() || !(entity instanceof LivingEntity le)) return ActionResult.PASS;
            onHit(le);
            if (entity == dummy) {
                hurtDummy();
                return ActionResult.FAIL; // cancel: nothing is sent to the server
            }
            return ActionResult.PASS;
        });

        HudElementRegistry.attachElementAfter(VanillaHudElements.MISC_OVERLAYS,
                Identifier.of(MOD_ID, "hud"), Hud::render);
    }

    // =====================================================================
    //  Long-range aim (ray from the camera, up to AIM_RANGE blocks)
    // =====================================================================
    private static LivingEntity findAimed(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return null;
        Vec3d from = mc.player.getCameraPosVec(1f);
        Vec3d look = mc.player.getRotationVec(1f);
        Vec3d to = from.add(look.multiply(AIM_RANGE));

        Box search = mc.player.getBoundingBox().stretch(look.multiply(AIM_RANGE)).expand(1.0);
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;

        for (LivingEntity e : mc.world.getEntitiesByClass(LivingEntity.class, search,
                en -> en != mc.player && en.isAlive() && !en.isSpectator())) {
            Box b = e.getBoundingBox().expand(0.15);
            Optional<Vec3d> hit = b.raycast(from, to);
            if (hit.isPresent()) {
                double d = from.squaredDistanceTo(hit.get());
                if (d < bestDist) { bestDist = d; best = e; }
            } else if (b.contains(from)) {
                return e;
            }
        }
        return best;
    }

    // =====================================================================
    //  Fake player
    // =====================================================================
    private static void spawnDummy(MinecraftClient mc) {
        ClientWorld w = mc.world;
        if (w == null || mc.player == null) return;

        double yawRad = Math.toRadians(mc.player.getYaw());
        double x = mc.player.getX() - Math.sin(yawRad) * 3.0;
        double z = mc.player.getZ() + Math.cos(yawRad) * 3.0;

        OtherClientPlayerEntity d = new OtherClientPlayerEntity(w,
                new GameProfile(UUID.nameUUIDFromBytes("SoraDummy".getBytes()), "SoraDummy"));
        d.setId(DUMMY_ID);
        d.setPosition(x, mc.player.getY(), z);
        float yaw = mc.player.getYaw() + 180f;
        d.setYaw(yaw);
        d.setPitch(0f);
        d.setHeadYaw(yaw);
        d.setBodyYaw(yaw);
        d.setHealth(d.getMaxHealth());

        w.addEntity(d);
        dummy = d;
        dummyWorld = w;
        dummyDeadAt = 0;
    }

    private static void removeDummy() {
        if (dummy != null && !dummy.isRemoved()) dummy.discard();
        if (tracked == dummy) tracked = null;
        if (aimed == dummy) aimed = null;
        dummy = null;
        dummyWorld = null;
        dummyDeadAt = 0;
    }

    /** Simulated damage (the real hit is cancelled, so the server never sees it). */
    private static void hurtDummy() {
        if (dummy == null || dummy.getHealth() <= 0) return;
        if (dummy.hurtTime <= 0) {
            float dmg = 2f + RNG.nextFloat() * 4f;
            dummy.setHealth(Math.max(0f, dummy.getHealth() - dmg));
            dummy.hurtTime = 10;
            dummy.maxHurtTime = 10;
        }
        lastTargetHp = dummy.getHealth();
        lastTargetMaxHp = dummy.getMaxHealth();
    }

    private static void updateDummy(MinecraftClient mc) {
        if (!Feature.DUMMY.on) {
            if (dummy != null) removeDummy();
            return;
        }
        if (dummy != null && dummyWorld != mc.world) { dummy = null; dummyWorld = null; dummyDeadAt = 0; }

        if (dummy != null && dummy.getHealth() <= 0 && dummyDeadAt == 0) dummyDeadAt = tickCount;
        if (dummy != null && dummyDeadAt != 0 && tickCount - dummyDeadAt > 60) removeDummy(); // respawn below

        if ((dummy == null || dummy.isRemoved()) && dummyDeadAt == 0) spawnDummy(mc);
    }

    // =====================================================================
    //  Events
    // =====================================================================
    private static void onHit(LivingEntity t) {
        MinecraftClient mc = MinecraftClient.getInstance();
        combo++;
        lastTarget = t.getName().getString();
        lastTargetHp = t.getHealth();
        lastTargetMaxHp = t.getMaxHealth();
        tracked = t;
        trackedUntil = System.currentTimeMillis() + 4000;
        lastHitMs = System.currentTimeMillis();

        if (Feature.HIT_EFFECT.on) {
            ParticleEffect pe = Pfx.values()[hitFx].fx;
            for (int i = 0; i < 12; i++) {
                spawn(pe,
                        t.getX() + (RNG.nextDouble() - 0.5) * t.getWidth(),
                        t.getBodyY(RNG.nextDouble()),
                        t.getZ() + (RNG.nextDouble() - 0.5) * t.getWidth(),
                        (RNG.nextDouble() - 0.5) * 0.4, RNG.nextDouble() * 0.3, (RNG.nextDouble() - 0.5) * 0.4);
            }
        }
        if (Feature.HIT_SOUND.on)
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.6f, 0.6f));
    }

    private static void onKill(LivingEntity t) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (Feature.KILL_EFFECT.on) {
            for (int i = 0; i < 40; i++) {
                double a = RNG.nextDouble() * Math.PI * 2, s = 0.15 + RNG.nextDouble() * 0.25;
                spawn(ParticleTypes.ELECTRIC_SPARK, t.getX(), t.getBodyY(0.5), t.getZ(),
                        Math.cos(a) * s, RNG.nextDouble() * 0.4, Math.sin(a) * s);
            }
            for (int i = 0; i < 15; i++)
                spawn(ParticleTypes.TOTEM_OF_UNDYING, t.getX(), t.getBodyY(0.5), t.getZ(),
                        (RNG.nextDouble() - 0.5) * 0.6, RNG.nextDouble() * 0.6, (RNG.nextDouble() - 0.5) * 0.6);
        }
        if (Feature.DEATH_EFFECT.on) {
            for (int i = 0; i < 25; i++)
                spawn(ParticleTypes.SOUL, t.getX() + (RNG.nextDouble() - 0.5) * 0.6, t.getY() + RNG.nextDouble() * 0.5,
                        t.getZ() + (RNG.nextDouble() - 0.5) * 0.6, 0, 0.08 + RNG.nextDouble() * 0.08, 0);
        }
        if (Feature.KILL_SOUND.on)
            mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.2f, 0.7f));
    }

    /** "Important" particles ignore the Particles video setting (Minimal/Decreased) and the distance limit. */
    private static void spawn(ParticleEffect p, double x, double y, double z, double vx, double vy, double vz) {
        var w = MinecraftClient.getInstance().world;
        if (w == null) return;
        w.addImportantParticleClient(p, x, y, z, vx, vy, vz);
    }

    // =====================================================================
    //  Tick
    // =====================================================================
    private void tick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return;
        tickCount++;

        while (keyMenu.wasPressed()) mc.setScreen(new MenuScreen());

        updateDummy(mc);

        // custom time of day (client-side only; re-applied every tick over server updates)
        if (Feature.CUSTOM_TIME.on) {
            mc.world.getLevelProperties().setTimeOfDay(timeOfDay);
        }

        // clear weather (client-side only)
        if (Feature.CLEAR_WEATHER.on) {
            mc.world.setRainGradient(0f);
            mc.world.setThunderGradient(0f);
        }

        // fullbright (client-side night vision)
        if (Feature.FULLBRIGHT.on) {
            if (!mc.player.hasStatusEffect(StatusEffects.NIGHT_VISION))
                mc.player.addStatusEffect(new StatusEffectInstance(
                        StatusEffects.NIGHT_VISION, 1_000_000, 0, false, false, false));
            fbApplied = true;
        } else if (fbApplied) {
            mc.player.removeStatusEffect(StatusEffects.NIGHT_VISION);
            fbApplied = false;
        }

        // CPS
        boolean down = mc.options.attackKey.isPressed();
        long now = System.currentTimeMillis();
        if (down && !attackWasDown) clicks.addLast(now);
        attackWasDown = down;
        while (!clicks.isEmpty() && now - clicks.peekFirst() > 1000) clicks.pollFirst();

        // combo reset when we get hit
        int hurt = mc.player.hurtTime;
        if (hurt > 0 && prevHurt == 0) combo = 0;
        prevHurt = hurt;

        // BPS (smoothed)
        double dx = mc.player.getX() - lastX, dz = mc.player.getZ() - lastZ;
        bps = bps * 0.8 + Math.sqrt(dx * dx + dz * dz) * 20 * 0.2;
        lastX = mc.player.getX();
        lastZ = mc.player.getZ();

        // aim: entity under the crosshair (up to 30 blocks) becomes the target
        aimed = findAimed(mc);
        if (Feature.AIM_FX.on && aimed != null) {
            tracked = aimed;
            trackedUntil = Math.max(trackedUntil, now + 1500);
        }

        // tracked target: kill detection + Target ESP ring
        if (tracked != null) {
            if (tracked.isDead() || tracked.isRemoved()) {
                if (now - lastHitMs < 6000 && (tracked.getHealth() <= 0 || tracked.isDead())) onKill(tracked);
                tracked = null;
            } else if (now >= trackedUntil) {
                tracked = null;
            } else {
                lastTargetHp = tracked.getHealth();
                lastTargetMaxHp = tracked.getMaxHealth();

                if (Feature.TARGET_ESP.on) {
                    // rotating ring at the target's feet
                    ParticleEffect pe = Pfx.values()[ringFx].fx;
                    double r = tracked.getWidth() * 0.5 + 0.55;
                    for (int i = 0; i < 10; i++) {
                        double a = tickCount * 0.18 + i * Math.PI * 2 / 10;
                        spawn(pe, tracked.getX() + Math.cos(a) * r, tracked.getY() + 0.08,
                                tracked.getZ() + Math.sin(a) * r, 0, 0, 0);
                    }
                }
            }
        }

        // ambient particles around the player (snow, stars, ...)
        if (Feature.AMBIENT.on && tickCount % 2 == 0) {
            ParticleEffect pe = Pfx.values()[ambFx].fx;
            for (int i = 0; i < 4; i++) {
                spawn(pe,
                        mc.player.getX() + (RNG.nextDouble() - 0.5) * 32,
                        mc.player.getY() + RNG.nextDouble() * 12,
                        mc.player.getZ() + (RNG.nextDouble() - 0.5) * 32,
                        (RNG.nextDouble() - 0.5) * 0.02, -0.02, (RNG.nextDouble() - 0.5) * 0.02);
            }
        }
    }

    // =====================================================================
    //  Features + config
    // =====================================================================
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

        TARGET_ESP("Target ESP (ring)", Cat.TARGET, true),
        TARGET_HUD("Target HUD", Cat.TARGET, true),
        AIM_FX("Effect on aim", Cat.TARGET, true),
        DUMMY("Fake player (test)", Cat.TARGET, false),

        CUSTOM_TIME("Custom Time", Cat.SKY, false),
        CUSTOM_SKY("Custom Sky", Cat.SKY, false),
        CUSTOM_FOG("Custom Fog", Cat.SKY, false),
        CUSTOM_FOG_DIST("Custom Fog Distance", Cat.SKY, false),

        CUSTOM_WORLD("Custom World (filter)", Cat.WORLD, false),
        VIGNETTE("Vignette", Cat.WORLD, false),
        CLEAR_WEATHER("Clear weather", Cat.WORLD, false),
        AMBIENT("Ambient particles", Cat.WORLD, true),
        FULLBRIGHT("Fullbright", Cat.WORLD, false);

        public enum Cat {
            HUD("HUD"), COMBAT("Combat FX"), TARGET("Target"), SKY("Sky & Time"), WORLD("World");
            public final String title;
            Cat(String t) { title = t; }
        }

        public final String title;
        public final Cat cat;
        public boolean on;

        Feature(String title, Cat cat, boolean def) {
            this.title = title;
            this.cat = cat;
            this.on = def;
        }

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("soravisual.properties");
        }

        private static int num(Properties pr, String key, int def) {
            try { return Integer.parseInt(pr.getProperty(key, String.valueOf(def))); }
            catch (NumberFormatException e) { return def; }
        }

        public static void load() {
            Path p = file();
            if (!Files.exists(p)) return;
            try (var in = Files.newInputStream(p)) {
                Properties pr = new Properties();
                pr.load(in);
                for (Feature f : values())
                    f.on = Boolean.parseBoolean(pr.getProperty(f.name(), String.valueOf(f.on)));
                worldStyle = Math.floorMod(num(pr, "WORLD_STYLE", 0), STYLES.length);
                skyHue = Math.max(0, Math.min(360, num(pr, "SKY_HUE", 210) / 15 * 15));
                fogHue = Math.max(0, Math.min(360, num(pr, "FOG_HUE", 210) / 15 * 15));
                skyBri = Math.max(10, Math.min(100, num(pr, "SKY_BRI", 90)));
                fogBri = Math.max(10, Math.min(100, num(pr, "FOG_BRI", 80)));
                timeOfDay = Math.floorMod(num(pr, "TIME", 6000), 24000);
                fogDist = Math.max(1, Math.min(32, num(pr, "FOG_DIST", 8)));
                int n = Pfx.values().length;
                ringFx = Math.floorMod(num(pr, "RING_FX", Pfx.STARS.ordinal()), n);
                hitFx = Math.floorMod(num(pr, "HIT_FX", Pfx.CRIT.ordinal()), n);
                ambFx = Math.floorMod(num(pr, "AMB_FX", Pfx.STARS.ordinal()), n);
            } catch (IOException ignored) {}
        }

        public static void save() {
            Properties pr = new Properties();
            for (Feature f : values()) pr.setProperty(f.name(), String.valueOf(f.on));
            pr.setProperty("WORLD_STYLE", String.valueOf(worldStyle));
            pr.setProperty("SKY_HUE", String.valueOf(skyHue));
            pr.setProperty("FOG_HUE", String.valueOf(fogHue));
            pr.setProperty("SKY_BRI", String.valueOf(skyBri));
            pr.setProperty("FOG_BRI", String.valueOf(fogBri));
            pr.setProperty("TIME", String.valueOf(timeOfDay));
            pr.setProperty("FOG_DIST", String.valueOf(fogDist));
            pr.setProperty("RING_FX", String.valueOf(ringFx));
            pr.setProperty("HIT_FX", String.valueOf(hitFx));
            pr.setProperty("AMB_FX", String.valueOf(ambFx));
            try (var out = Files.newOutputStream(file())) {
                pr.store(out, "SoraVisual");
            } catch (IOException ignored) {}
        }
    }

    // =====================================================================
    //  Smooth rounded rectangles (drawn in real screen pixels + edge AA)
    // =====================================================================
    public static final class Draw {
        private Draw() {}

        /** Share of pixel (i,j) of the corner (radius R, circle centre at (R,R)) that lies inside the circle. */
        private static double coverage(int i, int j, int R) {
            double rr = (double) R * R;
            double far = (R - i) * (double) (R - i) + (R - j) * (double) (R - j);
            if (far <= rr) return 1.0;                                   // fully inside
            double near = (R - i - 1) * (double) (R - i - 1) + (R - j - 1) * (double) (R - j - 1);
            if (near >= rr) return 0.0;                                  // fully outside
            int n = 4, in = 0;                                           // 4x4 supersampling on the edge
            for (int a = 0; a < n; a++) {
                for (int b = 0; b < n; b++) {
                    double sx = i + (a + 0.5) / n, sy = j + (b + 0.5) / n;
                    double dx = R - sx, dy = R - sy;
                    if (dx * dx + dy * dy <= rr) in++;
                }
            }
            return in / (double) (n * n);
        }

        /** Arguments are in GUI units: x, y, width, height, radius. */
        public static void round(DrawContext c, int gx, int gy, int gw, int gh, int gr, int color) {
            int s = Math.max(1, (int) MinecraftClient.getInstance().getWindow().getScaleFactor());
            int x = gx * s, y = gy * s, w = gw * s, h = gh * s;
            int R = Math.max(0, Math.min(gr * s, Math.min(w, h) / 2));
            int a0 = (color >>> 24) & 0xFF, rgb = color & 0xFFFFFF;

            var m = c.getMatrices();
            m.pushMatrix();
            m.scale(1f / s, 1f / s);          // now 1 unit = 1 real screen pixel

            if (R == 0) {
                c.fill(x, y, x + w, y + h, color);
            } else {
                for (int j = 0; j < R; j++) {
                    int start = R;
                    for (int i = 0; i < R; i++) {
                        double cov = coverage(i, j, R);
                        if (cov >= 0.999) { start = i; break; }
                        if (cov > 0.004) {
                            int col = (Math.round((float) (a0 * cov)) << 24) | rgb;
                            c.fill(x + i, y + j, x + i + 1, y + j + 1, col);                       // top-left
                            c.fill(x + w - 1 - i, y + j, x + w - i, y + j + 1, col);               // top-right
                            c.fill(x + i, y + h - 1 - j, x + i + 1, y + h - j, col);               // bottom-left
                            c.fill(x + w - 1 - i, y + h - 1 - j, x + w - i, y + h - j, col);       // bottom-right
                        }
                    }
                    c.fill(x + start, y + j, x + w - start, y + j + 1, color);                      // top row
                    c.fill(x + start, y + h - 1 - j, x + w - start, y + h - j, color);              // bottom row
                }
                if (h - 2 * R > 0) c.fill(x, y + R, x + w, y + h - R, color);                       // middle
            }

            m.popMatrix();
        }
    }

    // =====================================================================
    //  HUD
    // =====================================================================
    public static final class Hud {
        private static final int BG = 0xA0121018;
        private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

        private Hud() {}

        private static void panel(DrawContext c, int x, int y, int w, int h) {
            Draw.round(c, x, y, w, h, 4, BG);
        }

        /** Custom world: full-screen color filter + vignette (drawn under the HUD panels). */
        private static void renderWorld(DrawContext c, int sw, int sh) {
            if (Feature.CUSTOM_WORLD.on) {
                c.fill(0, 0, sw, sh, STYLES[worldStyle].argb());
            }
            if (Feature.VIGNETTE.on) {
                int steps = 14, t = 3;
                for (int i = 0; i < steps; i++) {
                    double k = 1.0 - i / (double) steps;
                    int a = (int) (120 * k * k);
                    int col = (a << 24) | 0x0A0612;
                    c.fill(0, i * t, sw, i * t + t, col);                 // top
                    c.fill(0, sh - i * t - t, sw, sh - i * t, col);       // bottom
                    c.fill(i * t, 0, i * t + t, sh, col);                 // left
                    c.fill(sw - i * t - t, 0, sw - i * t, sh, col);       // right
                }
            }
        }

        public static void render(DrawContext ctx, RenderTickCounter tick) {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc.player == null || mc.options.hudHidden) return;
            TextRenderer tr = mc.textRenderer;
            int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();

            renderWorld(ctx, sw, sh);

            int y = 6;
            if (Feature.WATERMARK.on) {
                int ping = 0;
                if (mc.getNetworkHandler() != null) {
                    PlayerListEntry e = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
                    if (e != null) ping = e.getLatency();
                }
                long usedMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20;
                String s = "SoraVisual  |  FPS " + mc.getCurrentFps() + "  |  Ping " + ping + "ms  |  "
                        + LocalTime.now().format(TIME) + "  |  " + usedMb + "MB";
                panel(ctx, 6, y, tr.getWidth(s) + 10, 14);
                ctx.drawTextWithShadow(tr, s, 11, y + 3, 0xFFFFFFFF);
                y += 17;
            }
            if (Feature.COORDS.on) {
                String s = String.format("XYZ %d %d %d  |  BPS %.1f",
                        (int) mc.player.getX(), (int) mc.player.getY(), (int) mc.player.getZ(), bps);
                panel(ctx, 6, y, tr.getWidth(s) + 10, 14);
                ctx.drawTextWithShadow(tr, s, 11, y + 3, 0xFFDDDDEE);
                y += 17;
            }
            if (Feature.COMBO_HUD.on) {
                String t = lastTarget.length() > 14 ? lastTarget.substring(0, 14) : lastTarget;
                String l1 = "CPS " + cps() + "   Combo " + combo;
                String l2 = t + "  " + String.format("%.1f", lastTargetHp) + "/" + (int) lastTargetMaxHp;
                int w = Math.max(tr.getWidth(l1), tr.getWidth(l2)) + 10;
                panel(ctx, 6, y, w, 26);
                ctx.drawTextWithShadow(tr, l1, 11, y + 3, combo > 0 ? 0xFFFFD36B : 0xFFFFFFFF);
                ctx.drawTextWithShadow(tr, l2, 11, y + 14, 0xFFFF7A9C);
            }

            if (Feature.TARGET_HUD.on) renderTarget(ctx, tr, sw, sh);
            if (Feature.KEYSTROKES.on) renderKeys(ctx, tr, mc, sw - 76, sh - 90);
            if (Feature.EFFECTS_HUD.on) renderEffects(ctx, tr, mc, sw, 40);
        }

        /**
         * Target HUD (centered under the crosshair): name, HP, purple bar and the target's potion effects.
         * Target = entity under the crosshair (up to 30 blocks), or the last tracked one.
         */
        private static void renderTarget(DrawContext c, TextRenderer tr, int sw, int sh) {
            LivingEntity t = aimed != null ? aimed : tracked;
            if (t == null) return;

            float hp = Math.max(0f, t.getHealth());
            float max = Math.max(1f, t.getMaxHealth());
            float p = Math.min(1f, hp / max);

            List<StatusEffectInstance> fx = new ArrayList<>(t.getStatusEffects());
            int shown = Math.min(fx.size(), 6);

            int w = 150, h = 38 + (shown > 0 ? shown * 13 + 2 : 0);
            int x = sw / 2 - w / 2, y = sh / 2 + 42;
            panel(c, x, y, w, h);

            String name = t.getName().getString();
            if (name.length() > 14) name = name.substring(0, 14);
            c.drawTextWithShadow(tr, name, x + 6, y + 5, 0xFFFFFFFF);
            String hs = "HP: " + String.format("%.1f", hp);
            c.drawTextWithShadow(tr, hs, x + w - 6 - tr.getWidth(hs), y + 5, 0xFFFF7A9C);

            int bx = x + 6, by = y + 23, bw = w - 12, bh = 7;
            Draw.round(c, bx, by, bw, bh, 3, 0xFF2A2833);
            int fw = (int) (bw * p);
            if (fw >= 2) Draw.round(c, bx, by, fw, bh, 3, 0xFFB69CFF);       // purple bar

            // potion effects of the target
            int ey = y + 38;
            for (int i = 0; i < shown; i++) {
                StatusEffectInstance e = fx.get(i);
                int rgb = e.getEffectType().value().getColor() & 0xFFFFFF;
                Draw.round(c, x + 6, ey, w - 12, 12, 3, 0x55000000 | rgb);   // tinted pill

                String nm = e.getEffectType().value().getName().getString() + " " + roman(e.getAmplifier() + 1);
                c.drawTextWithShadow(tr, nm, x + 10, ey + 2, 0xFFFFFFFF);

                String d;
                if (e.isInfinite()) d = "∞";
                else { int sec = e.getDuration() / 20; d = (sec / 60) + ":" + String.format("%02d", sec % 60); }
                c.drawTextWithShadow(tr, d, x + w - 10 - tr.getWidth(d), ey + 2, 0xFFDDDDEE);
                ey += 13;
            }
        }

        private static void key(DrawContext c, TextRenderer tr, int x, int y, int w, int h, String s, boolean down) {
            Draw.round(c, x, y, w, h, 4, down ? 0xD0B69CFF : BG);
            c.drawCenteredTextWithShadow(tr, s, x + w / 2, y + (h - 8) / 2, down ? 0xFF000000 : 0xFFFFFFFF);
        }

        private static void renderKeys(DrawContext c, TextRenderer tr, MinecraftClient mc, int x, int y) {
            var o = mc.options;
            key(c, tr, x + 24, y, 22, 20, "W", o.forwardKey.isPressed());
            key(c, tr, x, y + 22, 22, 20, "A", o.leftKey.isPressed());
            key(c, tr, x + 24, y + 22, 22, 20, "S", o.backKey.isPressed());
            key(c, tr, x + 48, y + 22, 22, 20, "D", o.rightKey.isPressed());
            key(c, tr, x, y + 44, 34, 18, "LMB", o.attackKey.isPressed());
            key(c, tr, x + 36, y + 44, 34, 18, "RMB", o.useKey.isPressed());
            key(c, tr, x, y + 64, 70, 16, "SPACE", o.jumpKey.isPressed());
            key(c, tr, x, y + 82, 70, 16, "SHIFT", o.sneakKey.isPressed());
        }

        private static void renderEffects(DrawContext c, TextRenderer tr, MinecraftClient mc, int sw, int y) {
            for (StatusEffectInstance e : mc.player.getStatusEffects()) {
                if (Feature.FULLBRIGHT.on && e.getEffectType().equals(StatusEffects.NIGHT_VISION)
                        && e.getDuration() > 100000) continue;
                int sec = e.getDuration() / 20;
                String s = e.getEffectType().value().getName().getString() + " " + (e.getAmplifier() + 1)
                        + "  " + (sec / 60) + ":" + String.format("%02d", sec % 60);
                int w = tr.getWidth(s) + 10;
                panel(c, sw - w - 6, y, w, 14);
                c.drawTextWithShadow(tr, s, sw - w - 1, y + 3, 0xFF000000 | e.getEffectType().value().getColor());
                y += 16;
            }
        }
    }

    // =====================================================================
    //  Menu (Right Shift). Buttons are invisible (alpha 0) and only handle
    //  clicks; the rounded look is drawn in render().
    //  Row kinds: tab (cat != null), toggle (feat != null), stepper (val != null).
    // =====================================================================
    public static class MenuScreen extends Screen {
        private static final int W = 320, H = 316, ROW_H = 20, ROW_STEP = 23;

        private record Row(int x, int y, int w, int h, String title, Feature feat, Feature.Cat cat,
                           Supplier<String> val, IntSupplier swatch) {}

        private final List<Row> rows = new ArrayList<>();
        private Feature.Cat tab = Feature.Cat.HUD;

        public MenuScreen() { super(Text.literal("SoraVisual")); }

        private int x0() { return (width - W) / 2; }
        private int y0() { return (height - H) / 2; }

        private void hitbox(int x, int y, int w, int h, ButtonWidget.PressAction action) {
            ButtonWidget b = ButtonWidget.builder(Text.empty(), action).dimensions(x, y, w, h).build();
            b.setAlpha(0f);
            addDrawableChild(b);
        }

        private int toggle(int fy, Feature f) {
            int rx = x0() + 102, rw = W - 112;
            rows.add(new Row(rx, fy, rw, ROW_H, f.title, f, null, null, null));
            hitbox(rx, fy, rw, ROW_H, b -> { f.on = !f.on; Feature.save(); });
            return fy + ROW_STEP;
        }

        private int step(int fy, String title, Supplier<String> val, Runnable dec, Runnable inc, IntSupplier swatch) {
            int rx = x0() + 102, rw = W - 112;
            rows.add(new Row(rx, fy, rw, ROW_H, title, null, null, val, swatch));
            hitbox(rx + rw - 100, fy, 24, ROW_H, b -> { dec.run(); Feature.save(); });
            hitbox(rx + rw - 28, fy, 24, ROW_H, b -> { inc.run(); Feature.save(); });
            return fy + ROW_STEP;
        }

        @Override
        protected void init() {
            rows.clear();
            int x = x0(), y = y0();

            int ty = y + 44;
            for (Feature.Cat c : Feature.Cat.values()) {
                final Feature.Cat cat = c;
                rows.add(new Row(x + 10, ty, 80, 22, cat.title, null, cat, null, null));
                hitbox(x + 10, ty, 80, 22, b -> { tab = cat; clearChildren(); init(); });
                ty += 26;
            }

            int fy = y + 44;
            if (tab == Feature.Cat.SKY) {
                fy = toggle(fy, Feature.CUSTOM_TIME);
                fy = step(fy, "Time", () -> clock(timeOfDay),
                        () -> timeOfDay = (timeOfDay + 23000) % 24000,
                        () -> timeOfDay = (timeOfDay + 1000) % 24000, null);
                fy = toggle(fy, Feature.CUSTOM_SKY);
                fy = step(fy, "Sky hue", () -> hueText(skyHue),
                        () -> skyHue = stepHue(skyHue, -1), () -> skyHue = stepHue(skyHue, 1), SoraVisualClient::skyRgb);
                fy = step(fy, "Sky light", () -> skyBri + "%",
                        () -> skyBri = stepBri(skyBri, -1), () -> skyBri = stepBri(skyBri, 1), null);
                fy = toggle(fy, Feature.CUSTOM_FOG);
                fy = step(fy, "Fog hue", () -> hueText(fogHue),
                        () -> fogHue = stepHue(fogHue, -1), () -> fogHue = stepHue(fogHue, 1), SoraVisualClient::fogRgb);
                fy = step(fy, "Fog light", () -> fogBri + "%",
                        () -> fogBri = stepBri(fogBri, -1), () -> fogBri = stepBri(fogBri, 1), null);
                fy = toggle(fy, Feature.CUSTOM_FOG_DIST);
                fy = step(fy, "Fog dist", () -> (fogDist * 16) + " blocks",
                        () -> fogDist = Math.max(1, fogDist - 1), () -> fogDist = Math.min(32, fogDist + 1), null);
            } else {
                if (tab == Feature.Cat.WORLD) {
                    fy = step(fy, "Style", () -> STYLES[worldStyle].name(),
                            () -> worldStyle = (worldStyle + STYLES.length - 1) % STYLES.length,
                            () -> worldStyle = (worldStyle + 1) % STYLES.length,
                            () -> STYLES[worldStyle].argb() & 0xFFFFFF);
                }
                for (Feature f : Feature.values()) {
                    if (f.cat == tab) fy = toggle(fy, f);
                }
                if (tab == Feature.Cat.TARGET) {
                    fy = step(fy, "Ring particle", () -> Pfx.values()[ringFx].title,
                            () -> ringFx = cyc(ringFx, -1), () -> ringFx = cyc(ringFx, 1), null);
                    fy = step(fy, "Hit particle", () -> Pfx.values()[hitFx].title,
                            () -> hitFx = cyc(hitFx, -1), () -> hitFx = cyc(hitFx, 1), null);
                }
                if (tab == Feature.Cat.WORLD) {
                    fy = step(fy, "Ambient particle", () -> Pfx.values()[ambFx].title,
                            () -> ambFx = cyc(ambFx, -1), () -> ambFx = cyc(ambFx, 1), null);
                }
            }
        }

        @Override
        public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
            super.renderBackground(ctx, mx, my, delta);
            int x = x0(), y = y0();
            Draw.round(ctx, x, y, W, H, 10, 0xD0121018);
            ctx.fill(x + 96, y + 44, x + 97, y + H - 14, 0x30FFFFFF);
        }

        @Override
        public void render(DrawContext ctx, int mx, int my, float delta) {
            super.render(ctx, mx, my, delta);
            int x = x0(), y = y0();
            ctx.drawTextWithShadow(textRenderer, "SoraVisual", x + 14, y + 14, 0xFFB69CFF);
            ctx.drawTextWithShadow(textRenderer, "Right Shift - close", x + 14, y + 26, 0xFF8A8A99);

            for (Row r : rows) {
                boolean hov = mx >= r.x() && mx < r.x() + r.w() && my >= r.y() && my < r.y() + r.h();
                boolean sel = r.cat() != null && r.cat() == tab;
                Draw.round(ctx, r.x(), r.y(), r.w(), r.h(), 5,
                        sel ? 0xC0B69CFF : hov ? 0x70FFFFFF : 0x40FFFFFF);

                int ty = r.y() + (r.h() - 8) / 2;
                if (r.cat() != null) {                                   // tab
                    ctx.drawCenteredTextWithShadow(textRenderer, r.title(), r.x() + r.w() / 2, ty,
                            sel ? 0xFF1A1426 : 0xFFE6E6F0);
                } else if (r.feat() != null) {                           // toggle
                    ctx.drawTextWithShadow(textRenderer, r.title(), r.x() + 8, ty, 0xFFFFFFFF);
                    boolean on = r.feat().on;
                    int pw = 24, ph = 12, px = r.x() + r.w() - pw - 8, py = r.y() + (r.h() - ph) / 2;
                    Draw.round(ctx, px, py, pw, ph, 6, on ? 0xFFB69CFF : 0xFF3A3846);
                    int kx = on ? px + pw - ph + 2 : px + 2;
                    Draw.round(ctx, kx, py + 2, ph - 4, ph - 4, 4, 0xFFFFFFFF);
                } else {                                                 // stepper:  title   <  value  >
                    int tx = r.x() + 8;
                    if (r.swatch() != null) {
                        Draw.round(ctx, tx, r.y() + (r.h() - 12) / 2, 12, 12, 6, 0xFF000000 | r.swatch().getAsInt());
                        tx += 18;
                    }
                    ctx.drawTextWithShadow(textRenderer, r.title(), tx, ty, 0xFFFFFFFF);

                    int bx = r.x() + r.w() - 100;
                    boolean hl = hov && mx < bx + 24, hr = hov && mx >= r.x() + r.w() - 28;
                    ctx.drawCenteredTextWithShadow(textRenderer, "<", bx + 12, ty, hl ? 0xFFB69CFF : 0xFFE6E6F0);
                    ctx.drawCenteredTextWithShadow(textRenderer, ">", r.x() + r.w() - 16, ty, hr ? 0xFFB69CFF : 0xFFE6E6F0);
                    ctx.drawCenteredTextWithShadow(textRenderer, r.val().get(), bx + 50, ty, 0xFFFFFFFF);
                }
            }
        }

        @Override
        public boolean shouldPause() { return false; }
    }
}