package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** One-click sensitivity presets, per-server settings and a full reset. */
public final class ProfilesScreen extends BaseMenu {
	private static Config.Preset selected = Config.Preset.BALANCED;
	private boolean confirmReset = false;

	public ProfilesScreen(Screen previous) {
		super("Presets and profiles", previous);
	}

	private static String describe(Config.Preset p) {
		return switch (p) {
			case QUIET -> "Few, strong alerts only. Good for busy servers.";
			case SMP -> "Slightly strict, for survival servers.";
			case ANARCHY -> "Sensitive: more alerts, lower thresholds.";
			default -> "The standard settings.";
		};
	}

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		boolean inWorld = Minecraft.getInstance().level != null;
		int l = left(), r = right(), w = CELL_W;
		int full = w * 2 + GAP;
		int y = top(6);

		nav(l, y, w, "Preset: " + selected.label, () -> selected = selected.next());
		nav(r, y, w, "Apply preset", () -> cfg.applyPreset(selected));
		y += ROW_H;

		info(l, y, full, describe(selected));
		y += ROW_H;

		String key = AreaMemory.serverKey(Minecraft.getInstance());
		nav(l, y, w, "Settings per server: " + onOff(cfg.perServerProfiles), () -> {
			if (!inWorld) {
				Message.force("Join a world first");
				return;
			}
			Config.setPerServer(!Config.INSTANCE.perServerProfiles, key);
		});
		info(r, y, w, "Now: " + clip(cfg.profileKey != null ? cfg.profileKey : "shared settings", 20));
		y += ROW_H;

		info(l, y, full, "Presets only change thresholds, not your points.");
		y += ROW_H;

		nav(l, y, w, confirmReset ? "Click again to RESET" : "Reset all settings", () -> {
			if (confirmReset) {
				Config.INSTANCE.resetAll();
				confirmReset = false;
			} else {
				confirmReset = true;
			}
		});
		backButton(r, y, w);
	}
}
