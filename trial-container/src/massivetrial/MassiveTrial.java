package massivetrial;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.IGuiHandler;
import net.minecraftforge.fml.common.network.NetworkRegistry;

/** THROWAWAY TRIAL: one container with hundreds of slots that shows a video with black and white items. Singleplayer dev client only. */
@Mod(modid = "massive_trial", name = "Massive trial", version = "0")
public class MassiveTrial {
	@Mod.Instance("massive_trial")
	public static MassiveTrial instance;

	static volatile boolean[][] pictures;
	static volatile int current = -1, ticksEach, tick;
	static volatile long[] set;
	static volatile Set<Integer> changed = new HashSet<>();
	static int mixed, frames, last;
	static boolean[] seen;
	static final List<Long> times = new ArrayList<>(), late = new ArrayList<>(), work = new ArrayList<>(), server = new ArrayList<>();
	static long moved;
	static final Random random = new Random(1);

	@Mod.EventHandler
	public void init(FMLInitializationEvent e) {
		NetworkRegistry.INSTANCE.registerGuiHandler(this, new Handler());
		MinecraftForge.EVENT_BUS.register(this);
	}

	@Mod.EventHandler
	public void starting(FMLServerStartingEvent e) {
		e.registerServerCommand(new Command());
	}

	/** "nanoseconds@file": the first picture comes at that System.nanoTime(). */
	static volatile long start;

	static String startOf(String name) {
		int at = name.indexOf('@');
		start = at < 0 ? 0 : Long.parseLong(name.substring(0, at));
		return name.substring(at + 1);
	}

	static boolean waits() {
		return start != 0 && System.nanoTime() < start - 20_000_000;
	}

	static ItemStack[] items(boolean white, boolean blocksOnly) {
		ItemStack[] blocks = white
				? new ItemStack[] {new ItemStack(Blocks.WOOL, 1, 0), new ItemStack(Blocks.CONCRETE, 1, 0), new ItemStack(Blocks.SNOW), new ItemStack(Blocks.QUARTZ_BLOCK)}
				: new ItemStack[] {new ItemStack(Blocks.WOOL, 1, 15), new ItemStack(Blocks.CONCRETE, 1, 15), new ItemStack(Blocks.OBSIDIAN), new ItemStack(Blocks.COAL_BLOCK)};
		if (blocksOnly) return blocks;
		ItemStack[] flat = white
				? new ItemStack[] {new ItemStack(Items.SNOWBALL), new ItemStack(Items.QUARTZ), new ItemStack(Items.SUGAR), new ItemStack(Items.PAPER)}
				: new ItemStack[] {new ItemStack(Items.COAL), new ItemStack(Items.DYE, 1, 0), new ItemStack(Items.COAL, 1, 1), new ItemStack(Items.FLINT)};
		ItemStack[] all = Arrays.copyOf(blocks, blocks.length + flat.length);
		System.arraycopy(flat, 0, all, blocks.length, flat.length);
		return all;
	}

	static boolean isWhite(ItemStack stack) {
		for (ItemStack one : items(true, false)) if (one.isItemEqual(stack)) return true;
		return false;
	}

	static class Massive extends Container {
		final int columns, rows, cell, palette;
		final InventoryBasic chest;

		Massive(int palette, int columns, int rows, int cell) {
			this.palette = palette;
			this.columns = columns;
			this.rows = rows;
			this.cell = cell;
			chest = new InventoryBasic("Massive container", false, columns * rows);
			for (int i = 0; i < columns * rows; i++) addSlotToContainer(new Slot(chest, i, 1 + i % columns * 18, 1 + i / columns * 18));
		}

		@Override
		public boolean canInteractWith(EntityPlayer player) {
			return true;
		}
	}

	static class Screen extends GuiContainer {
		private static final ResourceLocation CHEST = new ResourceLocation("textures/gui/container/generic_54.png");
		private final Massive massive;
		private final float scale;

		Screen(Massive massive) {
			super(massive);
			this.massive = massive;
			scale = massive.cell / 18f;
			xSize = massive.columns * 18;
			ySize = massive.rows * 18;
		}

		@Override
		public void initGui() {
			super.initGui();
			guiLeft = Math.round((width / scale - xSize) / 2);
			guiTop = Math.round((height / scale - ySize) / 2);
		}

		@Override
		public void drawScreen(int mouseX, int mouseY, float part) {
			drawRect(0, 0, width, height, 0xFFC6C6C6);
			int x = -1000, y = -1000;
			Set<Integer> now = changed;
			if (!now.isEmpty()) { // the cursor is on one of the slots that have just changed
				Integer[] all = now.toArray(new Integer[0]);
				int slot = all[random.nextInt(all.length)];
				x = guiLeft + slot % massive.columns * 18 + 9;
				y = guiTop + slot / massive.columns * 18 + 9;
			}
			GlStateManager.pushMatrix();
			GlStateManager.scale(scale, scale, 1);
			super.drawScreen(x, y, part);
			GlStateManager.popMatrix();
		}

		@Override
		protected void drawGuiContainerBackgroundLayer(float part, int mouseX, int mouseY) {
			GlStateManager.color(1, 1, 1, 1);
			mc.getTextureManager().bindTexture(CHEST);
			BufferBuilder all = Tessellator.getInstance().getBuffer();
			all.begin(7, DefaultVertexFormats.POSITION_TEX);
			double u0 = 7 / 256d, u1 = 25 / 256d, v0 = 17 / 256d, v1 = 35 / 256d;
			for (int i = 0; i < massive.columns * massive.rows; i++) {
				double x = guiLeft + i % massive.columns * 18, y = guiTop + i / massive.columns * 18;
				all.pos(x, y + 18, 0).tex(u0, v1).endVertex();
				all.pos(x + 18, y + 18, 0).tex(u1, v1).endVertex();
				all.pos(x + 18, y, 0).tex(u1, v0).endVertex();
				all.pos(x, y, 0).tex(u0, v0).endVertex();
			}
			Tessellator.getInstance().draw();
		}
	}

	static class Handler implements IGuiHandler {
		@Override
		public Object getServerGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
			return new Massive(id, x, y, z);
		}

		@Override
		public Object getClientGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
			return new Screen(new Massive(id, x, y, z));
		}
	}

	/** /massive open columns rows cell palette, then /massive play ticks file */
	static class Command extends CommandBase {
		@Override
		public String getName() {
			return "massive";
		}

		@Override
		public String getUsage(ICommandSender sender) {
			return "/massive open|play|close";
		}

		@Override
		public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
			EntityPlayer player = (EntityPlayer) sender;
			if (args[0].equals("open")) {
				current = -1;
				pictures = null;
				changed = new HashSet<>();
				player.openGui(instance, Integer.parseInt(args[4]), player.world, Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]));
			} else if (args[0].equals("play")) {
				try {
					byte[] file = Files.readAllBytes(Paths.get(startOf(args[2])));
					Massive massive = (Massive) player.openContainer;
					int size = massive.columns * massive.rows;
					boolean[][] all = new boolean[file.length / size][size];
					for (int p = 0; p < all.length; p++) for (int i = 0; i < size; i++) all[p][i] = file[p * size + i] != 0;
					ticksEach = Integer.parseInt(args[1]);
					set = new long[all.length];
					seen = new boolean[all.length];
					mixed = frames = tick = 0;
					last = 0;
					moved = 0;
					times.clear();
					late.clear();
					work.clear();
					MassiveTrial.server.clear();
					pictures = all;
				} catch (java.io.IOException e) {
					throw new RuntimeException(e);
				}
			}
		}
	}

	@SubscribeEvent
	public void server(TickEvent.ServerTickEvent e) {
		boolean[][] all = pictures;
		if (e.phase != TickEvent.Phase.START || all == null || waits()) return;
		MinecraftServer game = net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
		server.add(game.tickTimeArray[(game.getTickCounter() + 99) % 100]);
		int now = tick++;
		if (now % ticksEach != 0) return;
		int picture = now / ticksEach;
		if (picture > all.length) {
			pictures = null;
			current = -1;
			changed = new HashSet<>();
			write(all.length);
			return;
		}
		if (picture == all.length) return;
		EntityPlayer player = game.getPlayerList().getPlayers().get(0);
		if (!(player.openContainer instanceof Massive)) return;
		Massive massive = (Massive) player.openContainer;
		long begin = System.nanoTime();
		ItemStack[] white = items(true, massive.palette == 1), black = items(false, massive.palette == 1);
		Set<Integer> different = new HashSet<>();
		for (int i = 0; i < all[picture].length; i++) {
			if (picture > 0 && all[picture][i] == all[picture - 1][i]) continue;
			ItemStack[] from = all[picture][i] ? white : black;
			massive.chest.setInventorySlotContents(i, from[random.nextInt(from.length)].copy());
			different.add(i);
		}
		moved += different.size();
		if (!different.isEmpty()) changed = different;
		work.add(System.nanoTime() - begin);
		set[picture] = begin;
		current = picture;
	}

	/** What the player's own copy of the container shows in this frame. */
	@SubscribeEvent
	public void frame(TickEvent.RenderTickEvent e) {
		boolean[][] all = pictures;
		if (e.phase != TickEvent.Phase.START || all == null || current < 0) return;
		net.minecraft.client.gui.GuiScreen screen = Minecraft.getMinecraft().currentScreen;
		if (!(screen instanceof Screen)) return;
		long time = System.nanoTime();
		times.add(time);
		frames++;
		InventoryBasic chest = ((Screen) screen).massive.chest;
		boolean[] white = new boolean[chest.getSizeInventory()];
		for (int i = 0; i < white.length; i++) white[i] = isWhite(chest.getStackInSlot(i));
		for (int p = Math.min(current, all.length - 1); p >= Math.max(0, last - 1); p--) {
			if (!Arrays.equals(white, all[p])) continue;
			if (!seen[p]) late.add(time - set[p]);
			seen[p] = true;
			last = p;
			return;
		}
		mixed++;
	}

	private static String spread(List<Long> given, int skip) {
		long[] all = given.stream().skip(skip).mapToLong(n -> n).sorted().toArray();
		if (all.length == 0) return "null";
		return String.format(java.util.Locale.ROOT, "{\"half\": %.1f, \"nine_of_ten\": %.1f, \"most\": %.1f}", all[all.length / 2] / 1e6, all[all.length * 9 / 10] / 1e6, all[all.length - 1] / 1e6);
	}

	private static void write(int count) {
		int shown = 0;
		for (boolean one : seen) if (one) shown++;
		List<Long> gaps = new ArrayList<>();
		for (int i = 1; i < times.size(); i++) gaps.add(times.get(i) - times.get(i - 1));
		double seconds = (times.get(times.size() - 1) - times.get(0)) / 1e9;
		String text = String.format(java.util.Locale.ROOT, "{\"pictures\": %d, \"pictures_seen\": %d, \"mixed_frames\": %d, \"frames\": %d, \"seconds\": %.2f, \"frames_a_second\": %.1f, \"items_moved\": %d, "
				+ "\"frame_gap_ms\": %s, \"set_to_seen_ms\": %s, \"setting_ms\": %s, \"server_tick_ms\": %s}", count, shown, mixed, frames, seconds, frames / seconds, moved,
				spread(gaps, 5), spread(late, 0), spread(work, 0), spread(server, 1));
		try {
			Files.write(Paths.get("massive-result.json"), text.getBytes("UTF-8"));
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}
}
