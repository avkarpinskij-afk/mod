package dev.sora.visual.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.sora.visual.SoraVisualClient;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Custom fog color + fog distance. */
@Mixin(targets = "net.minecraft.client.render.fog.FogRenderer")
public abstract class FogRendererMixin {

    @ModifyReturnValue(method = "getFogColor", at = @At("RETURN"), require = 0)
    private static Vector4f soravisual$fog(Vector4f original) {
        if (!SoraVisualClient.Feature.CUSTOM_FOG.on || original == null) return original;
        int c = SoraVisualClient.fogRgb();
        return new Vector4f(((c >> 16) & 0xFF) / 255f, ((c >> 8) & 0xFF) / 255f, (c & 0xFF) / 255f, original.w);
    }

    /** First int argument of applyFog is the view distance in chunks. */
    @ModifyVariable(method = "applyFog", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private static int soravisual$distance(int viewDistance) {
        if (!SoraVisualClient.Feature.CUSTOM_FOG_DIST.on) return viewDistance;
        return SoraVisualClient.fogDist;
    }
}