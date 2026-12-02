package dev.sora.visual;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

public final class Hud {
    private static final int ACCENT = 0xFFB69CFF;
    private static final int BG = 0xA0121018;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private Hud() {}

    private static void panel(DrawContext c, int x, int y, int w, int h) {
        c.fill(x, y, x + w, y + h, BG);
        c.fill(x, y, x + w, y + 1, ACCENT);
    }

    public static void render(DrawContext ctx, RenderTickCounter tick) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.options.hudHidden) return;
        TextRenderer tr = mc.textRenderer;
        int sw = ctx.getScaledWindowWidth(), sh = ctx.getScaledWindowHeight();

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
            int w = tr.getWidth(s) + 10;
            panel(ctx, 6, y, w, 14);
            ctx.drawTextWithShadow(tr, s, 11, y + 3, 0xFFFFFFFF);
            y += 17;
        }
        if (Feature.COORDS.on) {
            String s = String.format("XYZ %d %d %d  |  BPS %.1f",
                    (int) mc.player.getX(), (int) mc.player.getY(), (int) mc.player.getZ(), SoraVisualClient.bps);
            panel(ctx, 6, y, tr.getWidth(s) + 10, 14);
            ctx.drawTextWithShadow(tr, s, 11, y + 3, 0xFFDDDDEE);
            y += 17;
        }
        if (Feature.COMBO_HUD.on) {
            String t = SoraVisualClient.lastTarget;
            if (t.length() > 14) t = t.substring(0, 14);
            String l1 = "CPS " + SoraVisualClient.cps() + "   Combo " + SoraVisualClient.combo;
            String l2 = t + "  " + String.format("%.1f", SoraVisualClient.lastTargetHp) + "/" + (int) SoraVisualClient.lastTargetMaxHp;
            int w = Math.max(tr.getWidth(l1), tr.getWidth(l2)) + 10;
            panel(ctx, 6, y, w, 26);
            ctx.drawTextWithShadow(tr, l1, 11, y + 3, SoraVisualClient.combo > 0 ? 0xFFFFD36B : 0xFFFFFFFF);
            ctx.drawTextWithShadow(tr, l2, 11, y + 14, 0xFFFF7A9C);
        }

        if (Feature.KEYSTROKES.on) renderKeys(ctx, tr, mc, sw - 76, sh - 90);
        if (Feature.EFFECTS_HUD.on) renderEffects(ctx, tr, mc, sw, 40);
    }

    private static void key(DrawContext c, TextRenderer tr, int x, int y, int w, int h, String s, boolean down) {
        c.fill(x, y, x + w, y + h, down ? 0xD0B69CFF : BG);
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
            String name = e.getEffectType().value().getName().getString() + " " + (e.getAmplifier() + 1);
            String s = name + "  " + (sec / 60) + ":" + String.format("%02d", sec % 60);
            int w = tr.getWidth(s) + 10;
            panel(c, sw - w - 6, y, w, 14);
            c.drawTextWithShadow(tr, s, sw - w - 1, y + 3, 0xFF000000 | e.getEffectType().value().getColor());
            y += 16;
        }
    }
}
