package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;

/** Small helpers with no heavy Minecraft API surface. */
public final class Util {
	private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
	private static final String[] GLYPH = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

	private Util() {}

	/** Own chunk key so we do not depend on ChunkPos packing method names. */
	public static long key(int cx, int cz) {
		return ChunkKey.of(cx, cz);
	}

	public static int keyX(long k) {
		return ChunkKey.x(k);
	}

	public static int keyZ(long k) {
		return ChunkKey.z(k);
	}

	/** "minecraft:overworld" style key, derived from the ResourceKey string so it does not depend on accessor names. */
	public static String dimKey(ClientLevel level) {
		String s = level.dimension().toString();
		int i = s.lastIndexOf("/ ");
		if (i >= 0 && s.endsWith("]")) {
			return s.substring(i + 2, s.length() - 1).trim();
		}
		return s;
	}

	public static String compass(double dx, double dz) {
		double angle = Math.toDegrees(Math.atan2(dx, -dz));
		int idx = (int) Math.round(angle / 45.0) & 7;
		return COMPASS[idx];
	}

	/** Arrow glyph pointing at the target relative to where the player is looking. */
	public static String arrow(Player p, BlockPos target) {
		double dx = target.getX() + 0.5 - p.getX();
		double dz = target.getZ() + 0.5 - p.getZ();
		double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
		double rel = targetYaw - p.getYRot();
		rel = ((rel % 360.0) + 540.0) % 360.0 - 180.0;
		int idx = (int) Math.round(rel / 45.0) & 7;
		return GLYPH[idx];
	}

	public static int distance(Player p, BlockPos pos) {
		double dx = pos.getX() + 0.5 - p.getX();
		double dy = pos.getY() + 0.5 - p.getY();
		double dz = pos.getZ() + 0.5 - p.getZ();
		return (int) Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz));
	}

	/** "(level)", "(12 above)" or "(100 below)" relative to the player's feet. */
	public static String vertical(Player p, BlockPos pos) {
		int dy = pos.getY() - (int) Math.floor(p.getY());
		if (Math.abs(dy) <= 2) return "(same level)";
		return dy > 0 ? "(" + dy + " above)" : "(" + (-dy) + " below)";
	}

	/** Copies text to the system clipboard; done by reflection so it survives renames in the input classes. */
	public static boolean copyToClipboard(Minecraft mc, String text) {
		try {
			Object handler = Minecraft.class.getField("keyboardHandler").get(mc);
			handler.getClass().getMethod("setClipboard", String.class).invoke(handler, text);
			return true;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	/** Reads the system clipboard; done by reflection so it survives renames in the input classes. */
	public static String fromClipboard(Minecraft mc) {
		try {
			Object handler = Minecraft.class.getField("keyboardHandler").get(mc);
			Object v = handler.getClass().getMethod("getClipboard").invoke(handler);
			return v == null ? null : v.toString();
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	public static String pretty(String id) {
		String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
		path = path.replace('_', ' ');
		return path.isEmpty() ? path : Character.toUpperCase(path.charAt(0)) + path.substring(1);
	}

	/** Unit vector of where the player is looking. */
	public static double[] lookVector(Player p) {
		double yaw = Math.toRadians(p.getYRot()), pitch = Math.toRadians(p.getXRot());
		return new double[] {-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch)};
	}

	/** The other player closest to the middle of your view (within about 12 degrees, up to 96 blocks), or null. */
	public static Player lookedAtPlayer(Minecraft mc) {
		if (mc.level == null || mc.player == null) return null;
		double[] f = lookVector(mc.player);
		Player best = null;
		double bestCos = Math.cos(Math.toRadians(12.0));
		for (Player o : mc.level.players()) {
			if (o == mc.player) continue;
			double dx = o.getX() - mc.player.getX(), dy = o.getY() + o.getBbHeight() / 2.0 - mc.player.getEyeY(), dz = o.getZ() - mc.player.getZ();
			double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (len < 0.5 || len > 96) continue;
			double cos = (dx * f[0] + dy * f[1] + dz * f[2]) / len;
			if (cos > bestCos) {
				bestCos = cos;
				best = o;
			}
		}
		return best;
	}

	/** Matching coordinates in the other dimension (Overworld x8 / Nether /8), or an empty string in the End. */
	public static String crossDim(String dim, double x, double z) {
		if (dim.endsWith("overworld")) return "Nether " + Math.round(x / 8.0) + ", " + Math.round(z / 8.0);
		if (dim.endsWith("the_nether")) return "Overworld " + Math.round(x * 8.0) + ", " + Math.round(z * 8.0);
		return "";
	}
}
