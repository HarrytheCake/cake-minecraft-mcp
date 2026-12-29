package bridgetestbed;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;

public class BridgeTestbed implements ModInitializer {
	public static final Block COUNTER = new CounterBlock(BlockBehaviour.Properties.of().strength(1));
	public static final BlockEntityType<Counter> COUNTER_ENTITY = FabricBlockEntityTypeBuilder.create(Counter::new, COUNTER).build();

	@Override
	public void onInitialize() {
		ResourceLocation id = new ResourceLocation("bridge_testbed", "counter");
		Registry.register(BuiltInRegistries.BLOCK, id, COUNTER);
		Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, id, COUNTER_ENTITY);
	}
}
