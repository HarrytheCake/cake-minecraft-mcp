package cushiontrial.mixin;

import cushiontrial.CushionTrial;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class Frame {
	@Inject(method = "renderFrame", at = @At("HEAD"))
	private void cushionTrial$frame(boolean advance, CallbackInfo info) {
		CushionTrial.frame();
	}
}
