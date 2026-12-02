package dev.tracescout;

import net.minecraft.core.BlockPos;

import java.lang.reflect.Method;

/**
 * Optional link to Baritone, through its public API and reflection, so Trace Scout neither needs Baritone to build nor
 * to run. Goals are handed to Baritone's API directly; nothing is ever typed into chat (a "#goto" line would go to the
 * server as a public message if Baritone were missing).
 */
public final class BaritoneBridge {
	private BaritoneBridge() {}

	private static Boolean present = null;
	private static boolean broken = false;

	/** True if Baritone's API is on the class path and has not failed this session. */
	public static boolean available() {
		if (present == null) {
			try {
				Class.forName("baritone.api.BaritoneAPI");
				present = true;
			} catch (ClassNotFoundException | LinkageError e) {
				present = false;
			}
		}
		return present && !broken;
	}

	public static void resetSession() {
		broken = false;
	}

	private static Object primary() throws ReflectiveOperationException {
		Class<?> api = Class.forName("baritone.api.BaritoneAPI");
		Object provider = api.getMethod("getProvider").invoke(null);
		return Class.forName("baritone.api.IBaritoneProvider").getMethod("getPrimaryBaritone").invoke(provider);
	}

	private static Object goalProcess(Object baritone) throws ReflectiveOperationException {
		return Class.forName("baritone.api.IBaritone").getMethod("getCustomGoalProcess").invoke(baritone);
	}

	private static Object pathing(Object baritone) throws ReflectiveOperationException {
		return Class.forName("baritone.api.IBaritone").getMethod("getPathingBehavior").invoke(baritone);
	}

	private static boolean setGoal(Object goal) throws ReflectiveOperationException {
		Object proc = goalProcess(primary());
		Class<?> goalType = Class.forName("baritone.api.pathing.goals.Goal");
		Method m = Class.forName("baritone.api.process.ICustomGoalProcess").getMethod("setGoalAndPath", goalType);
		m.invoke(proc, goal);
		return true;
	}

	/** Walks towards an x/z column (any height). */
	public static boolean goXZ(int x, int z) {
		if (!available()) return false;
		try {
			Object goal = Class.forName("baritone.api.pathing.goals.GoalXZ").getConstructor(int.class, int.class).newInstance(x, z);
			return setGoal(goal);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			fail(e);
			return false;
		}
	}

	/** Walks to within {@code range} blocks of a position. */
	public static boolean goNear(BlockPos pos, int range) {
		if (!available()) return false;
		try {
			Object goal = Class.forName("baritone.api.pathing.goals.GoalNear").getConstructor(BlockPos.class, int.class).newInstance(pos, range);
			return setGoal(goal);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			fail(e);
			return false;
		}
	}

	/** Stops whatever Baritone is doing. */
	public static void cancel() {
		if (!available()) return;
		try {
			Object pb = pathing(primary());
			Class.forName("baritone.api.behavior.IPathingBehavior").getMethod("cancelEverything").invoke(pb);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			fail(e);
		}
	}

	public static boolean isPathing() {
		if (!available()) return false;
		try {
			Object pb = pathing(primary());
			Object r = Class.forName("baritone.api.behavior.IPathingBehavior").getMethod("isPathing").invoke(pb);
			return r instanceof Boolean b && b;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			fail(e);
			return false;
		}
	}

	private static void fail(Throwable e) {
		broken = true;
		TraceScoutClient.LOGGER.warn("Baritone link failed (its API may have changed); disabled for this session", e);
	}
}
