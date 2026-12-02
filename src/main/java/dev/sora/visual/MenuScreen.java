package dev.sora.visual;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Module menu (Right Shift): sidebar with tabs + toggles. */
public class MenuScreen extends Screen {
    private static final int W = 300, H = 200;
    private Feature.Cat tab = Feature.Cat.HUD;

    public MenuScreen() { super(Text.literal("SoraVisual")); }

    private int x0() { return (width - W) / 2; }
    private int y0() { return (height - H) / 2; }

    private static Text label(Feature f) {
        return Text.literal(f.title + "  " + (f.on ? "§a● ON" : "§7○ OFF"));
    }

    @Override
    protected void init() {
        int x = x0(), y = y0();
        int ty = y + 40;
        for (Feature.Cat c : Feature.Cat.values()) {
            final Feature.Cat cat = c;
            addDrawableChild(ButtonWidget.builder(
                    Text.literal((cat == tab ? "§d" : "§7") + cat.title),
                    b -> { tab = cat; clearChildren(); init(); })
                    .dimensions(x + 8, ty, 76, 20).build());
            ty += 24;
        }
        int fy = y + 40;
        for (Feature f : Feature.values()) {
            if (f.cat != tab) continue;
            final Feature feat = f;
            addDrawableChild(ButtonWidget.builder(label(feat), b -> {
                feat.on = !feat.on;
                b.setMessage(label(feat));
                Feature.save();
            }).dimensions(x + 94, fy, W - 102, 20).build());
            fy += 24;
        }
    }

    @Override
    public void renderBackground(DrawContext ctx, int mx, int my, float delta) {
        super.renderBackground(ctx, mx, my, delta);
        int x = x0(), y = y0();
        ctx.fill(x, y, x + W, y + H, 0xD0121018);           // panel
        ctx.fill(x, y, x + W, y + 2, 0xFFB69CFF);           // accent
        ctx.fill(x + 88, y + 34, x + 89, y + H - 8, 0x40FFFFFF); // divider
    }

    @Override
    public void render(DrawContext ctx, int mx, int my, float delta) {
        super.render(ctx, mx, my, delta);
        int x = x0(), y = y0();
        ctx.drawTextWithShadow(textRenderer, "SoraVisual", x + 10, y + 10, 0xFFB69CFF);
        ctx.drawTextWithShadow(textRenderer, "Right Shift - close", x + 10, y + 22, 0xFF8A8A99);
    }

    @Override
    public boolean shouldPause() { return false; }
}
