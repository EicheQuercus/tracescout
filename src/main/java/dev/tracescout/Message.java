package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** The one place that shows messages to you (local action-bar text only, never sent to the server). */
public final class Message {
	private Message() {}

	/** Shows a message unless panic mode or quiet mode is on. */
	public static void say(String text) {
		if (Perf.stealth || Config.INSTANCE.quietMessages) return;
		force(text);
	}

	/**
	 * A line in your own chat window (never sent to the server). The method for this has changed name between versions,
	 * so the known ones are tried in turn; if none exists the text goes to the action bar instead. Returns true if it
	 * reached the chat window.
	 */
	public static boolean chat(String text) {
		if (Perf.stealth) return false;
		Minecraft mc = Minecraft.getInstance();
		if (mc == null || mc.player == null) return false;
		Component c = Component.literal(text);
		try { // the chat window itself is the surest way; it never sends anything
			Object gui = Minecraft.class.getField("gui").get(mc);
			Object chat = null;
			// 26.2 / 26.3: mc.gui.hud.getChat()
			try {
				Object hud = gui.getClass().getField("hud").get(gui);
				if (hud != null) chat = hud.getClass().getMethod("getChat").invoke(hud);
			} catch (ReflectiveOperationException | RuntimeException ignored) {
				// older versions: mc.gui.getChat()
				chat = gui.getClass().getMethod("getChat").invoke(gui);
			}
			if (chat != null) {
				for (String name : new String[] {"addClientSystemMessage", "addMessage"}) {
					for (java.lang.reflect.Method m : chat.getClass().getMethods()) {
						if (m.getName().equals(name) && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(c)) {
							m.invoke(chat, c);
							return true;
						}
					}
				}
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			// try the player's own message methods
		}
		try {
			for (java.lang.reflect.Method m : mc.player.getClass().getMethods()) {
				if (m.getName().equals("sendSystemMessage") && m.getParameterCount() == 1 && m.getParameterTypes()[0].isInstance(c)) {
					m.invoke(mc.player, c);
					return true;
				}
				if (m.getName().equals("displayClientMessage") && m.getParameterCount() == 2 && m.getParameterTypes()[0].isInstance(c)
					&& m.getParameterTypes()[1] == boolean.class) {
					m.invoke(mc.player, c, false);
					return true;
				}
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			// fall through to the action bar
		}
		force(text.startsWith("[Trace Scout] ") ? text.substring("[Trace Scout] ".length()) : text);
		return false;
	}

	/** Shows a message even in quiet mode (used for answers to something you just pressed). */
	public static void force(String text) {
		if (Perf.stealth) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.player != null) mc.player.sendOverlayMessage(Component.literal("[Trace Scout] " + text));
	}
}
