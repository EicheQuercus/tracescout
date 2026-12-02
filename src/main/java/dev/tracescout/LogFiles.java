package dev.tracescout;

import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Path;
import java.util.Iterator;
import java.util.HashMap;
import java.util.Map;

/** Small buffered log writer: lines are collected in memory and written every few seconds, files rotate at 2 MB. */
public final class LogFiles {
	private static final Map<String, StringBuilder> BUF = new HashMap<>();
	private static long lastFlush = System.currentTimeMillis();
	private static final long MAX_BYTES = 2_000_000L;

	private LogFiles() {}

	public static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("logs");
	}

	public static synchronized void append(String fileName, String line) {
		BUF.computeIfAbsent(fileName, k -> new StringBuilder()).append(line).append('\n');
		if (BUF.get(fileName).length() > 64_000) flush();
	}

	public static synchronized void flushIfDue() {
		if (System.currentTimeMillis() - lastFlush > 10_000L) flush();
	}

	/** Hands the collected lines to the background saver, which adds them to the files (and rotates them) off the game thread. */
	public static synchronized void flush() {
		lastFlush = System.currentTimeMillis();
		if (BUF.isEmpty()) return;
		Path d;
		try {
			d = dir();
		} catch (Exception ex) {
			TraceScoutClient.LOGGER.warn("Could not write log files", ex);
			return;
		}
		Path dNorm = d.normalize();
		Iterator<Map.Entry<String, StringBuilder>> it = BUF.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, StringBuilder> e = it.next();
			Path target;
			try {
				target = d.resolve(e.getKey()).normalize();
			} catch (Exception ex) {
				it.remove(); // a name that cannot be a path is never usable again
				continue;
			}
			if (!target.startsWith(dNorm)) {
				it.remove(); // never write a file from outside the logs folder
				continue;
			}
			try {
				Saver.append(target, e.getValue().toString(), MAX_BYTES);
				it.remove(); // handed off: only drop the entry once the saver accepted it
			} catch (Exception ex) {
				TraceScoutClient.LOGGER.warn("Could not write log file " + e.getKey(), ex); // keep it buffered for the next flush
			}
		}
	}
}
