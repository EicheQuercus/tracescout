package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Entry points for the packet hooks (see the mixin package). Work always happens on the game thread; if a hook is
 * ever called from another thread it is handed over instead of touching the world from there.
 */
public final class BlockEvents {
	private BlockEvents() {}

	/** Counters for the performance page, so you can see whether the hooks work on your version. */
	public static volatile long blockEvents = 0, chunkEvents = 0;

	public static boolean working() {
		return blockEvents > 0 || chunkEvents > 0;
	}

	/** Nothing to do while detection is off or the panic switch is on: drop the update before any work. */
	private static boolean idle() {
		Config cfg = Config.INSTANCE;
		return Perf.stealth || !cfg.detectionEnabled
			|| (!cfg.detectNewChunks && !cfg.detectInUse && !cfg.chunkActivity && !cfg.detectBreaking && !cfg.useBlockEvents);
	}

	public static void block(BlockPos pos, BlockState state) {
		if (pos == null || state == null || idle()) return;
		BlockPos p = pos.immutable();
		run(() -> {
			blockEvents++;
			Minecraft mc = Minecraft.getInstance();
			if (mc.level != null) Tracker.INSTANCE.onBlockUpdate(mc.level, p, state);
		});
	}

	public static void section(ClientboundSectionBlocksUpdatePacket packet) {
		if (idle()) return;
		// one packet-wide task on the game thread; the packet hands out one reused position object, so each one is
		// copied inside the callback before it is used
		run(() -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level == null) return;
			packet.runUpdates((pos, state) -> {
				blockEvents++;
				if (pos instanceof net.minecraft.core.BlockPos bp) Tracker.INSTANCE.onBlockUpdate(mc.level, bp.immutable(), state);
			});
		});
	}

	/**
	 * A level event (sound or particle effect). The few the server sends to everyone are world events; a few local
	 * ones that only a player's own action causes (an anvil used, an eye placed in an End portal frame) are activity.
	 */
	public static void levelEvent(int type, BlockPos pos, boolean global) {
		if (pos == null || Perf.stealth || !Config.INSTANCE.detectionEnabled) return;
		if (global) {
			if (type != 1023 && type != 1028 && type != 1038) return;
			BlockPos p = pos.immutable();
			run(() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null) Tracker.INSTANCE.onWorldEvent(mc.level, type, p, true);
			});
			return;
		}
		if (!PacketActivity.wantsLevelEvent(type)) return;
		BlockPos p = pos.immutable();
		run(() -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level != null) Tracker.INSTANCE.onLocalLevelEvent(mc.level, type, p);
		});
	}

	// ---- block events and block cracks. Their getters are found by reflection once per packet class, like the
	// chunk packet's below, so a rename on a new Minecraft version switches just this feature off.

	public static volatile long activityEvents = 0;

	/** Getters of one packet class: a BlockPos, up to three ints by name, and optionally a Block. */
	private static final class Getters {
		java.lang.reflect.Method pos, i0, i1, block;
		volatile boolean broken;
	}

	private static volatile Getters blockEventGetters, destructionGetters;

	private static Getters resolve(Class<?> c, String[] first, String[] second, boolean wantBlock) {
		Getters g = new Getters();
		for (java.lang.reflect.Method m : c.getMethods()) {
			if (m.getParameterCount() != 0) continue;
			if (g.pos == null && m.getReturnType() == BlockPos.class) g.pos = m;
			if (wantBlock && g.block == null && m.getReturnType() == net.minecraft.world.level.block.Block.class) g.block = m;
		}
		g.i0 = intGetter(c, first);
		g.i1 = second == null ? null : intGetter(c, second);
		g.broken = g.pos == null || g.i0 == null || (second != null && g.i1 == null) || (wantBlock && g.block == null);
		if (g.broken) TraceScoutClient.LOGGER.warn("Trace Scout: " + c.getSimpleName() + " has changed on this version; that activity hook is off");
		return g;
	}

	/** A block event: chests, ender chests and shulker boxes send one when their lid opens or closes. */
	public static void blockEventPacket(Object packet) {
		if (packet == null || Perf.stealth || !Config.INSTANCE.detectionEnabled || !Config.INSTANCE.detectInUse) return;
		Getters g = blockEventGetters;
		if (g == null) blockEventGetters = g = resolve(packet.getClass(), new String[] {"getB0", "b0", "getType", "type"},
			new String[] {"getB1", "b1", "getData", "data"}, true);
		if (g.broken) return;
		try {
			Object pos = g.pos.invoke(packet), block = g.block.invoke(packet);
			int b0 = ((Number) g.i0.invoke(packet)).intValue(), b1 = ((Number) g.i1.invoke(packet)).intValue();
			if (!(pos instanceof BlockPos bp) || !(block instanceof net.minecraft.world.level.block.Block b)) return;
			BlockPos p = bp.immutable();
			run(() -> {
				activityEvents++;
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null) Tracker.INSTANCE.onBlockEvent(mc.level, p, b, b0, b1);
			});
		} catch (Throwable t) {
			g.broken = true;
			Perf.error("block event hook", t);
		}
	}

	/** The crack on a block another player is breaking: who (entity id), where, and how far along (0 to 9, else stopped). */
	public static void destructionPacket(Object packet) {
		if (packet == null || Perf.stealth || !Config.INSTANCE.detectionEnabled || !Config.INSTANCE.detectBreaking) return;
		Getters g = destructionGetters;
		if (g == null) destructionGetters = g = resolve(packet.getClass(), new String[] {"getId", "id", "getEntityId", "entityId", "breakerId"},
			new String[] {"getProgress", "progress"}, false);
		if (g.broken) return;
		try {
			Object pos = g.pos.invoke(packet);
			int id = ((Number) g.i0.invoke(packet)).intValue(), progress = ((Number) g.i1.invoke(packet)).intValue();
			if (!(pos instanceof BlockPos bp)) return;
			BlockPos p = bp.immutable();
			run(() -> {
				activityEvents++;
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null) Tracker.INSTANCE.onBlockBreaking(mc.level, id, p, progress);
			});
		} catch (Throwable t) {
			g.broken = true;
			Perf.error("block crack hook", t);
		}
	}

	/** Whether the activity hooks have worked this session (for the Performance page). */
	public static String activityStatus() {
		Getters a = blockEventGetters, b = destructionGetters;
		if ((a != null && a.broken) || (b != null && b.broken)) return "§cchanged on this version (partly off)";
		return activityEvents > 0 ? "§aworking §7(" + activityEvents + " events)" : "§7not seen yet";
	}

	// ---- sound locator. The server's sound packet is sent to everyone near it; its getters are found once
	// by reflection, like the chunk packet's, so a rename on a new version switches the feature off, not the build.

	public static volatile long soundEvents = 0;

	private static volatile java.lang.reflect.Method sndSource, sndSound, sndX, sndY, sndZ;
	private static volatile boolean sndResolved, sndBroken;

	/** A sound the server sent to everyone near it (a player hurt, a block broken, a mob). */
	public static void sound(Object packet) {
		if (packet == null || sndBroken) return;
		if (Perf.stealth || !Config.INSTANCE.detectionEnabled || !Config.INSTANCE.soundLocator) return;
		try {
			if (!sndResolved) resolveSoundPacket(packet.getClass());
			if (sndSource == null || sndSound == null || sndX == null || sndY == null || sndZ == null) return;
			Object src = sndSource.invoke(packet);
			if (!(src instanceof net.minecraft.sounds.SoundSource source)) return;
			// only the sources that say someone is there: players, blocks, and the mobs that live with them
			if (source != net.minecraft.sounds.SoundSource.BLOCKS && source != net.minecraft.sounds.SoundSource.PLAYERS
				&& source != net.minecraft.sounds.SoundSource.HOSTILE && source != net.minecraft.sounds.SoundSource.NEUTRAL) return;
			Object holder = sndSound.invoke(packet);
			String name = soundName(holder);
			BlockPos p = BlockPos.containing(((Number) sndX.invoke(packet)).doubleValue(),
				((Number) sndY.invoke(packet)).doubleValue(), ((Number) sndZ.invoke(packet)).doubleValue());
			run(() -> {
				soundEvents++;
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null) Tracker.INSTANCE.onSound(mc.level, p, name, source.name());
			});
		} catch (Throwable t) {
			TraceScoutClient.LOGGER.warn("Trace Scout: sound packet hook failed, disabling sound locator: {}", t.toString());
			sndBroken = true;
		}
	}

	/** The sound's name from its registry key, or empty when it cannot be found. */
	private static String soundName(Object holder) {
		try {
			if (holder instanceof net.minecraft.core.Holder<?>) {
				@SuppressWarnings("unchecked")
				net.minecraft.sounds.SoundEvent ev =
					(net.minecraft.sounds.SoundEvent) ((net.minecraft.core.Holder<?>) holder).value();
				var key = net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.getKey(ev);
				if (key != null) return key.getPath();
			}
		} catch (Throwable ignored) {
		}
		return "";
	}

	private static synchronized void resolveSoundPacket(Class<?> c) {
		if (sndResolved) return;
		sndSource = byName(c, "getSource", "source", net.minecraft.sounds.SoundSource.class);
		sndSound = byName(c, "getSound", "sound", net.minecraft.core.Holder.class);
		sndX = byName(c, "getX", "x", double.class);
		sndY = byName(c, "getY", "y", double.class);
		sndZ = byName(c, "getZ", "z", double.class);
		if (sndSource == null || sndSound == null || sndX == null || sndY == null || sndZ == null) sndBroken = true;
		sndResolved = true;
	}

	private static java.lang.reflect.Method byName(Class<?> c, String name, String alt, Class<?> ret) {
		for (String n : new String[] {name, alt}) {
			try {
				java.lang.reflect.Method m = c.getMethod(n);
				if (ret.isPrimitive() ? m.getReturnType() == ret : ret.isAssignableFrom(m.getReturnType())) return m;
			} catch (NoSuchMethodException ignored) {
			}
		}
		return null;
	}

	// The chunk packet's coordinate getters have been renamed between versions (getX/getZ, x/z, a ChunkPos), so they
	// are found once by reflection. If none fit, the hook stays quiet and chunk loads are still noticed by scanning.
	private static volatile java.lang.reflect.Method cpX, cpZ, cpPos;
	private static volatile boolean cpResolved, cpBroken;

	public static void chunkPacket(Object packet) {
		if (packet == null || cpBroken) return;
		if (Perf.stealth || !Config.INSTANCE.detectionEnabled) return;
		try {
			if (!cpResolved) resolveChunkPacket(packet.getClass());
			if (cpX != null && cpZ != null) {
				chunk(((Number) cpX.invoke(packet)).intValue(), ((Number) cpZ.invoke(packet)).intValue());
			} else if (cpPos != null) {
				Object pos = cpPos.invoke(packet);
				if (pos instanceof net.minecraft.world.level.ChunkPos cp) chunk(cp.x(), cp.z());
			}
		} catch (Throwable t) {
			cpBroken = true;
		}
	}

	private static synchronized void resolveChunkPacket(Class<?> c) {
		if (cpResolved) return;
		cpX = intGetter(c, "getX", "x", "chunkX");
		cpZ = intGetter(c, "getZ", "z", "chunkZ");
		if (cpX == null || cpZ == null) {
			cpX = cpZ = null;
			for (java.lang.reflect.Method m : c.getMethods()) {
				if (m.getParameterCount() == 0 && m.getReturnType() == net.minecraft.world.level.ChunkPos.class) { cpPos = m; break; }
			}
		}
		if (cpX == null && cpPos == null) cpBroken = true;
		cpResolved = true;
	}

	private static java.lang.reflect.Method intGetter(Class<?> c, String... names) {
		for (String n : names) {
			try {
				java.lang.reflect.Method m = c.getMethod(n);
				if (m.getReturnType() == int.class) return m;
			} catch (NoSuchMethodException ignored) {
			}
		}
		return null;
	}

	public static void chunk(int cx, int cz) {
		if (Perf.stealth || !Config.INSTANCE.detectionEnabled) return;
		run(() -> {
			chunkEvents++;
			Minecraft mc = Minecraft.getInstance();
			if (mc.level != null) Tracker.INSTANCE.onChunkLoaded(mc.level, cx, cz);
		});
	}

	private static void run(Runnable r) {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc.isSameThread()) r.run();
			else mc.execute(r);
		} catch (RuntimeException e) {
			Perf.error("block events", e);
		}
	}
}
