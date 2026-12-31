package cushiontrial.mixin;

import cushiontrial.CushionTrial;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class ServerTick {
	@Inject(method = "tickServer", at = @At("HEAD"))
	private void cushionTrial$tick(BooleanSupplier time, CallbackInfo info) {
		CushionTrial.server((MinecraftServer) (Object) this);
	}
}
