package dev.tracescout;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.lang.reflect.Method;

/**
 * Moves and scales everything drawn between {@link #begin} and {@link #end}. It goes through reflection on purpose:
 * if this Minecraft version exposes the transform differently, resizing quietly turns off (boxes stay 100%) instead of
 * breaking the build or the HUD.
 */
public final class Gfx {
	private Gfx() {}

	private static int mode = 0; // 0 = not probed yet, 1 = matrix stack (push/pop Matrix), 2 = PoseStack, -1 = unavailable
	private static Method pose, push, pop, translate, scale;

	/** Looks up the transform methods once. Safe to call every frame. */
	public static void probe(GuiGraphicsExtractor g) {
		if (mode != 0) return;
		try {
			pose = g.getClass().getMethod("pose");
			Object stack = pose.invoke(g);
			Class<?> c = stack.getClass();
			try {
				push = c.getMethod("pushMatrix");
				pop = c.getMethod("popMatrix");
				translate = c.getMethod("translate", float.class, float.class);
				scale = c.getMethod("scale", float.class, float.class);
				mode = 1;
			} catch (NoSuchMethodException first) {
				push = c.getMethod("pushPose");
				pop = c.getMethod("popPose");
				translate = c.getMethod("translate", double.class, double.class, double.class);
				scale = c.getMethod("scale", float.class, float.class, float.class);
				mode = 2;
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			mode = -1;
			TraceScoutClient.LOGGER.warn("HUD resizing is not available on this version ({})", e.toString());
		}
	}

	/** True if boxes can be scaled. Only meaningful after {@link #probe}. */
	public static boolean scalable() {
		return mode > 0;
	}

	/** Starts a transform: everything drawn next is shifted to (x, y) and multiplied by s. Returns false if it could not. */
	public static boolean begin(GuiGraphicsExtractor g, double x, double y, double s) {
		if (mode <= 0) return false;
		boolean pushed = false;
		try {
			Object stack = pose.invoke(g);
			push.invoke(stack);
			pushed = true;
			if (mode == 1) {
				translate.invoke(stack, (float) x, (float) y);
				scale.invoke(stack, (float) s, (float) s);
			} else {
				translate.invoke(stack, x, y, 0.0);
				scale.invoke(stack, (float) s, (float) s, 1.0f);
			}
			return true;
		} catch (ReflectiveOperationException | RuntimeException e) {
			if (pushed) {
				try {
					pop.invoke(pose.invoke(g));
				} catch (ReflectiveOperationException | RuntimeException ignored) {
					// nothing more to do
				}
			}
			mode = -1;
			TraceScoutClient.LOGGER.warn("HUD resizing stopped working ({})", e.toString());
			return false;
		}
	}

	/** Ends the transform started by a successful {@link #begin}. */
	public static void end(GuiGraphicsExtractor g) {
		if (mode <= 0) return;
		try {
			pop.invoke(pose.invoke(g));
		} catch (ReflectiveOperationException | RuntimeException e) {
			mode = -1;
		}
	}
}
