package dev.sora.visual.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.sora.visual.SoraVisualClient;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Custom sky color. */
@Mixin(ClientWorld.class)
public abstract class ClientWorldMixin {
    @ModifyReturnValue(method = "getSkyColor", at = @At("RETURN"), require = 0)
    private int soravisual$sky(int original) {
        if (!SoraVisualClient.Feature.CUSTOM_SKY.on) return original;
        return 0xFF000000 | SoraVisualClient.skyRgb();
    }
}