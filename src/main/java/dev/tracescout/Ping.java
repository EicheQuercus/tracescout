package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

/**
 * Local-only notification when a new strong area shows up: an action-bar message and a short sound.
 * Kept in its own file so any sound API change in a new Minecraft version only touches this class.
 */
public final class Ping {
	private Ping() {}

	public static void notifyArea(String text) {
		if (Perf.stealth) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		if (!Config.INSTANCE.quietMessages) mc.player.sendOverlayMessage(Component.literal("[Trace Scout] " + text));
		if (Config.INSTANCE.pingSound && mc.level != null) {
			try {
				mc.level.playLocalSound(mc.player.getX(), mc.player.getY(), mc.player.getZ(),
					SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.MASTER, 0.6f, 1.2f, false);
			} catch (RuntimeException ignored) {
				// sound is optional
			}
		}
	}
}
