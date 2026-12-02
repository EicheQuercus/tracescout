package dev.tracescout;

import net.minecraft.client.Minecraft;

import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.Map;

/**
 * Saves and loads what survives a session: chunk ages (per server and dimension) and the per-server learning from
 * "real base" / "false alarm" marks.
 */
final class PersistenceController {
	private static final com.google.gson.Gson GSON = new com.google.gson.GsonBuilder().create();
	private static final Type AGES_TYPE = new com.google.gson.reflect.TypeToken<Map<String, String>>() {}.getType();

	private final Tracker t;
	private final Learning learning;
	/** The file the current ages belong to (null until loaded), so they are never written to another server's file. */
	private Path agesFile = null;
	/** True once this dimension's saved ages were merged in. They are only read while "Remember chunk ages" is on. */
	private boolean agesLoaded = false;
	private String learnKey = null;

	PersistenceController(Tracker t, Learning learning) {
		this.t = t;
		this.learning = learning;
	}

	private Path agesFileFor(String server, String dimension) {
		String d = dimension.replace(':', '_').replaceAll("[^a-z0-9._-]", "_");
		return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("tracescout")
			.resolve("chunkages-" + server + "-" + d + ".json");
	}

	void loadAges() {
		agesFile = null;
		agesLoaded = false;
		if (t.dim.isEmpty()) return;
		try {
			agesFile = agesFileFor(AreaMemory.serverKey(Minecraft.getInstance()), t.dim);
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Could not work out where chunk ages are saved", e);
			return;
		}
		if (Config.INSTANCE.rememberChunkAges) readAges();
	}

	/** Merges the saved ages into the ones found this session (what this session found wins). */
	private void readAges() {
		agesLoaded = true;
		try {
			String text = Saver.read(agesFile); // includes a save still waiting (leaving and coming back quickly)
			if (text != null) {
				Map<String, String> data = GSON.fromJson(text, AGES_TYPE);
				t.ages.loadData(data);
				t.dataChanged();
			}
		} catch (Exception e) {
			Path copy = SafeFiles.backupBroken(agesFile);
			TraceScoutClient.LOGGER.warn("Could not read saved chunk ages" + (copy != null ? "; kept a copy as " + copy.getFileName() : ""), e);
		}
	}

	/**
	 * Writes the chunk ages to their file, if anything changed. Only a copy is taken here; turning it into text and
	 * writing it happen on the background saver (after a long trip the file can be several megabytes).
	 */
	void saveAges() {
		if (agesFile == null || !t.ages.dirty() || !Config.INSTANCE.rememberChunkAges) return;
		if (!agesLoaded) readAges(); // the setting was switched on after this dimension was entered: keep what was saved before
		Map<Long, byte[]> copy = t.ages.snapshot();
		Saver.writeLater(agesFile, () -> GSON.toJson(ChunkAges.encode(copy), AGES_TYPE), "chunk ages");
	}

	/** Forgets the chunk ages of this server and dimension, in memory and on disk. */
	void forgetAges() {
		t.ages.clear();
		t.clearCachedTrail();
		t.dataChanged();
		// replaces any save still waiting, so the file does not come back
		if (agesFile != null) Saver.delete(agesFile, "saved chunk ages");
	}

	private Path learnFile(String server) {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("learn-" + server + ".json");
	}

	void ensureLearning(Minecraft mc) {
		if (mc == null || mc.level == null) return;
		ensureLearning(AreaMemory.serverKey(mc));
	}

	void ensureLearning(String server) {
		if (server.equals(learnKey)) return;
		saveLearning();
		learnKey = server;
		try {
			String text = Saver.read(learnFile(server)); // includes a save still waiting to be written
			learning.load(text != null ? GSON.fromJson(text, Learning.Data.class) : null);
		} catch (Exception e) {
			learning.load(null);
			SafeFiles.backupBroken(learnFile(server));
			TraceScoutClient.LOGGER.warn("Could not read learned points", e);
		}
		t.dataChanged();
	}

	void saveLearning() {
		if (learnKey == null || !learning.dirty()) return;
		try {
			Saver.write(learnFile(learnKey), GSON.toJson(learning.toData()), "learned points"); // written in the background
			learning.clean();
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Could not save learned points", e);
		}
	}

	void resetLearning() {
		ensureLearning(Minecraft.getInstance());
		learning.reset();
		saveLearning();
	}

	/** Saves what was learnt about this server and drops the file handles (joining a new server). */
	void onJoin() {
		saveAges();
		saveLearning();
		learnKey = null;
		agesFile = null;
	}

	/** Saves everything, forgets the learning and drops the file handles (leaving the server). */
	void onDisconnect() {
		saveAges();
		saveLearning();
		learning.load(null);
		learnKey = null;
		agesFile = null;
		agesLoaded = false;
	}

	/** Loads the saved ages if the setting was switched on while in this dimension. */
	void loadIfPending() {
		if (Config.INSTANCE.rememberChunkAges && !agesLoaded && agesFile != null) readAges();
	}
}
