package dev.tracescout;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TraceScoutClient implements ClientModInitializer {
	public static final String MOD_ID = "tracescout";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static KeyMapping keyMenu, keyToggle, keyHud, keyArrow, keyInvestigate, keyCopy, keyPanic, keyMute, keyFull, keyFollow, keyGoto, keyReal, keyFalse, keySummary, keyWorldMap, keyDelta;

	@Override
	public void onInitializeClient() {
		Saver.onError = (msg, e) -> LOGGER.warn(msg, e);
		Config.load();

		KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		keyMenu = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.menu", McCompat.KEY_TYPE, InputConstants.KEY_X, cat));
		keyFull = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.full_menu", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyToggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.toggle_detection", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyHud = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.toggle_hud", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyArrow = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.cycle_arrow", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyInvestigate = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.investigate", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyCopy = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.copy", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyPanic = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.panic", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyMute = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.mute_here", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyFollow = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.follow", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyGoto = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.goto", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keySummary = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.summary", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		// M: not used by vanilla. Xaero's World Map also defaults to M; Controls shows the clash in red if both are installed.
		keyWorldMap = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.world_map", McCompat.KEY_TYPE, InputConstants.KEY_M, cat));
		// N: not used by vanilla.
		keyDelta = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.terrain_delta", McCompat.KEY_TYPE, InputConstants.KEY_N, cat));
		keyReal = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.mark_real", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));
		keyFalse = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.tracescout.mark_false", McCompat.KEY_TYPE, InputConstants.UNKNOWN.getValue(), cat));

		HudElementRegistry.attachElementAfter(VanillaHudElements.CHAT, Identifier.fromNamespaceAndPath(MOD_ID, "hud"), Hud::render);

		ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			try {
				TrailFollower.stop(null);
				stopWalk();
				Tracker.INSTANCE.onJoin();
				String key = AreaMemory.serverKey(client);
				Config.enterServer(key);
				Tracker.INSTANCE.setLogKey(key);
				Tracker.INSTANCE.resetSession();
				JourneyMapBridge.resetSession();
				XaeroBridge.resetSession();
				BaritoneBridge.resetSession();
				Sightings.INSTANCE.reset();
				PlayerLog.INSTANCE.reset();
				AreaMemory.INSTANCE.onJoin();
				Mutes.INSTANCE.onJoin();
				Perf.resetSession();
				openNext = null;
			} catch (RuntimeException e) {
				Perf.error("join", e);
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			try {
				TrailFollower.stop("disconnected");
				stopWalk();
				openNext = null;
				JourneyMapBridge.resetSession();
				XaeroBridge.resetSession();
				Sightings.INSTANCE.reset();
				PlayerLog.INSTANCE.reset();
				Tracker.INSTANCE.onDisconnect();
				Tracker.INSTANCE.reset();
				AreaMemory.INSTANCE.onJoin();
				Mutes.INSTANCE.onJoin();
				LogFiles.flush();
				Config.leaveServer();
			} catch (RuntimeException e) {
				Perf.error("disconnect", e);
			}
		});

		// Saves are written in the background (see Saver). When the game closes, write whatever is still waiting.
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			try {
				ChunkMapTexture.instance().close();
				Tracker.INSTANCE.saveAges();
				Tracker.INSTANCE.saveLearning();
				AreaMemory.INSTANCE.save();
				Mutes.INSTANCE.save();
				LogFiles.flush();
			} catch (RuntimeException e) {
				Perf.error("closing", e);
			}
			Saver.flush(5000);
		});

		Commands.register();
	}

	/** A screen to open on the next tick (a command's chat screen closes after the command, which would close it). */
	private static volatile java.util.function.Supplier<net.minecraft.client.gui.screens.Screen> openNext;

	public static void openLater(java.util.function.Supplier<net.minecraft.client.gui.screens.Screen> screen) {
		openNext = screen;
	}

	private void onTick(Minecraft mc) {
		try {
			java.util.function.Supplier<net.minecraft.client.gui.screens.Screen> next = openNext;
			if (next != null) {
				openNext = null;
				if (!Perf.stealth) mc.setScreenAndShow(next.get());
			}
			if (walkStarted && System.currentTimeMillis() - walkStartedAt > 3_000L && !BaritoneBridge.isPathing()) {
				walkStarted = false;
			}
			handleKeys(mc);
			Tracker.INSTANCE.tick(mc);
		} catch (RuntimeException e) {
			Perf.error("tick", e);
		}
	}

	/** Sends Baritone to the arrow target. Returns the message to show. */
	public static String walkToTarget(Minecraft mc) {
		if (mc.player == null) return "Not in a world";
		if (!BaritoneBridge.available()) return "Walking to the target needs Baritone, and it is not installed";
		Tracker.Target t = Tracker.INSTANCE.target(mc.player);
		if (t == null) return "Nothing to walk to yet";
		TrailFollower.stop(null); // one goal at a time
		boolean ok = BaritoneBridge.goNear(t.pos(), 3);
		if (ok) {
			walkStarted = true;
			walkStartedAt = System.currentTimeMillis();
		}
		return ok ? "Baritone: walking to " + t.label() : "Baritone did not accept the goal";
	}

	/** True when the panic key is bound in vanilla Controls (unbound by default). */
	public static boolean panicKeyBound() {
		return keyPanic != null && !keyPanic.isUnbound();
	}

	/** Hides everything: stealth, stops following and walking, closes Trace Scout screens, flushes logs. */
	public static void enterPanic(Minecraft mc) {
		Perf.stealth = true;
		TrailFollower.stop(null);
		stopWalk();
		openNext = null;
		Object open = Labels.currentScreen(mc);
		if (open != null && open.getClass().getName().startsWith("dev.tracescout.")) mc.setScreenAndShow(null);
		LogFiles.flush();
	}

	/** True after "walk to target" handed Baritone a goal, so panic can cancel it. */
	private static boolean walkStarted = false;
	private static long walkStartedAt = 0;

	/** Cancels a "walk to target" that Trace Scout started. Called on panic and when detection is off. */
	public static void stopWalk() {
		if (!walkStarted) return;
		walkStarted = false;
		BaritoneBridge.cancel();
	}

	private void handleKeys(Minecraft mc) {
		Config cfg = Config.INSTANCE;

		while (keyPanic.consumeClick()) {
			Perf.stealth = !Perf.stealth;
			if (Perf.stealth) {
				enterPanic(mc);
			} else {
				Message.force("Panic mode off, Trace Scout is active again");
			}
		}
		if (Perf.stealth) { // while hidden, nothing else reacts (presses are thrown away so they do not fire later)
			while (keyMenu.consumeClick() | keyFull.consumeClick() | keyToggle.consumeClick() | keyHud.consumeClick() | keyArrow.consumeClick()
				| keyInvestigate.consumeClick() | keyCopy.consumeClick() | keyMute.consumeClick() | keyFollow.consumeClick() | keyGoto.consumeClick()
				| keyReal.consumeClick() | keyFalse.consumeClick() | keySummary.consumeClick() | keyWorldMap.consumeClick() | keyDelta.consumeClick()) {
				// discard
			}
			return;
		}

		while (keyMenu.consumeClick()) {
			mc.setScreenAndShow(cfg.rulesAcknowledged ? new QuickMenuScreen() : new HelpScreen(null, true));
		}
		while (keyFull.consumeClick()) {
			mc.setScreenAndShow(cfg.rulesAcknowledged ? new TraceScoutMenu() : new HelpScreen(null, true));
		}
		while (keyToggle.consumeClick()) {
			cfg.detectionEnabled = !cfg.detectionEnabled;
			cfg.changed();
			cfg.save();
			Message.force("Detection " + (cfg.detectionEnabled ? "on" : "off"));
		}
		while (keyHud.consumeClick()) {
			cfg.hudVisible = !cfg.hudVisible;
			cfg.save();
			Message.force("HUD " + (cfg.hudVisible ? "shown" : "hidden"));
		}
		while (keyArrow.consumeClick()) {
			cfg.arrowDefault.mode = cfg.arrowDefault.mode.next();
			cfg.save();
			Message.force("Arrow: " + cfg.arrowDefault.mode.label());
		}
		while (keyInvestigate.consumeClick()) {
			if (mc.player != null) {
				boolean ok = Tracker.INSTANCE.toggleInvestigation(mc.player);
				Message.force(!ok ? "Nothing to investigate yet" : (cfg.investigationMode ? "Investigation locked on" : "Investigation off"));
			}
		}
		while (keyCopy.consumeClick()) {
			if (mc.player == null) continue;
			Tracker.Target t = Tracker.INSTANCE.target(mc.player);
			if (t == null) {
				Message.force("Nothing to copy yet");
			} else {
				String text = t.pos().getX() + " " + t.pos().getY() + " " + t.pos().getZ();
				Message.force(Util.copyToClipboard(mc, text) ? "Copied " + text : "Could not copy to clipboard: " + text);
			}
		}
		while (keyFollow.consumeClick()) {
			Tools.Tool t = Tools.byId("follow");
			t.set(!t.on());
		}
		while (keyWorldMap.consumeClick()) {
			mc.setScreenAndShow(cfg.rulesAcknowledged ? new WorldMapScreen(null) : new HelpScreen(null, true));
		}
		while (keyDelta.consumeClick()) {
			if (mc.player != null && mc.level != null && cfg.detectionEnabled && cfg.terrainDelta) {
				TerrainDelta.INSTANCE.run(mc.level, mc.player.getX(), mc.player.getZ(), Tracker.INSTANCE.clusters);
				Message.force(TerrainDelta.INSTANCE.clusterCount() + " delta clusters");
			}
		}
		while (keySummary.consumeClick()) {
			mc.setScreenAndShow(cfg.rulesAcknowledged ? new ReportScreen(null) : new HelpScreen(null, true));
		}
		while (keyReal.consumeClick()) {
			if (mc.player != null) Message.force(Tracker.INSTANCE.markArea(mc.player, true));
		}
		while (keyFalse.consumeClick()) {
			if (mc.player != null) Message.force(Tracker.INSTANCE.markArea(mc.player, false));
		}
		while (keyGoto.consumeClick()) {
			if (mc.player != null) Message.force(walkToTarget(mc));
		}
		while (keyMute.consumeClick()) {
			if (mc.player == null) continue;
			Tracker.Cluster c = Tracker.INSTANCE.clusterInView(mc.player);
			if (c == null) {
				Message.force("No detected area in front of you to mute");
			} else {
				if (mc.level != null) Mutes.INSTANCE.ensureLoaded(mc);
				Mutes.INSTANCE.add(Tracker.INSTANCE.dimension(), (int) Math.round(c.x), (int) Math.round(c.y), (int) Math.round(c.z), cfg.muteRadius, c.label, false);
				Message.force("Muted " + c.label + ". Undo it in the menu under Library > Muted spots");
			}
		}
	}
}
