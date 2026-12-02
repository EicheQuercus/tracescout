package dev.tracescout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Writes the mod's files on a background thread, so a slow disk (or a virus scanner looking at every file) never
 * freezes the game. Every save of every file goes through here.
 *
 * <ul>
 * <li><b>Newest wins.</b> Each file has at most one pending write. Saving it again before that write has happened
 * replaces the text, so clicking through a setting ten times writes the file once or twice, not ten times.</li>
 * <li><b>Reads see pending saves.</b> {@link #read} returns the text still waiting to be written, so going back to a
 * server or dimension right after leaving it loads what was just saved, not the older file on disk.</li>
 * <li><b>Deletes are ordered.</b> A delete is just another pending operation on that file: a save asked for after a
 * delete brings the file back, a save asked for before it does not.</li>
 * <li><b>Logs are appended in order.</b> {@link #append} collects lines per file and adds them to its end on the
 * saver thread, starting a new file (the old one kept as.old) when it grows past its limit.</li>
 * <li><b>Nothing is lost on exit.</b> {@link #flush} writes whatever is still pending; it is called when the game
 * closes. Writes themselves go through {@link SafeFiles#write}, so a crash mid-write leaves the old file intact.</li>
 * </ul>
 *
 * <p>Text can be given ready-made or as a supplier that runs on the saver thread (for big files whose snapshot is
 * cheap to take but slow to turn into text, like the chunk ages). A supplier must only use data that no longer changes.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class Saver {
	private Saver() {}

	/** Where problems are reported. The mod points this at its logger; tests can watch it. */
	public static volatile BiConsumer<String, Throwable> onError = (msg, e) -> {
		System.err.println("[Trace Scout] " + msg);
		if (e != null) e.printStackTrace();
	};

	/** One pending operation on a file: write this text, or delete it. */
	private static final class Op {
		final Supplier<String> make;
		final String what;
		private String text;
		private boolean made;

		Op(Supplier<String> make, String what) {
			this.make = make;
			this.what = what;
		}

		boolean isDelete() {
			return make == null;
		}

		/** The text, worked out once (by whichever thread asks first). */
		synchronized String text() {
			if (!made) {
				text = make.get();
				made = true;
			}
			return text;
		}
	}

	/** Pending operations by file. Guarded by {@code Saver.class}. */
	private static final Map<Path, Op> pending = new HashMap<>();
	/** Files that already have a task waiting on the thread. Guarded by {@code Saver.class}. */
	private static final Set<Path> scheduled = new HashSet<>();
	/** Log lines waiting to be added to the end of their file, and the size at which the file is started over. Guarded by {@code Saver.class}. */
	private static final Map<Path, StringBuilder> appends = new HashMap<>();
	private static final Map<Path, Long> rotateAt = new HashMap<>();
	private static final Set<Path> appendScheduled = new HashSet<>();
	/** Held while touching the disk, so the saver thread and {@link #flush} never write the same file at once. */
	private static final Object IO = new Object();
	/** Operations being written right now, guarded by {@code Saver.class} (log lines leave the queue just before they are written). */
	private static int inFlight = 0;

	/**
	 * One thread that only lives while there is something to write (it ends 2 seconds after the last one). It is not a
	 * daemon, so the JVM waits for a write in progress; {@link #flush} covers the rest when the game closes.
	 */
	private static final ThreadPoolExecutor EXEC = new ThreadPoolExecutor(1, 1, 2, TimeUnit.SECONDS,
		new LinkedBlockingQueue<>(), r -> new Thread(r, "Trace Scout saver"));

	static {
		EXEC.allowCoreThreadTimeOut(true);
	}

	private static Path norm(Path p) {
		return p.toAbsolutePath().normalize();
	}

	/** Saves this text to the file soon. {@code what} names the file in error messages ("remembered areas"). */
	public static void write(Path file, String text, String what) {
		submit(file, new Op(() -> text, what));
	}

	/** Saves the supplier's text to the file soon; the supplier runs later, on the saver thread. */
	public static void writeLater(Path file, Supplier<String> text, String what) {
		submit(file, new Op(text, what));
	}

	/** Deletes the file soon (after any save asked for before this). */
	public static void delete(Path file, String what) {
		submit(file, new Op(null, what));
	}

	private static void submit(Path file, Op op) {
		Path p = norm(file);
		boolean schedule;
		synchronized (Saver.class) {
			pending.put(p, op);
			schedule = scheduled.add(p);
		}
		if (schedule) {
			try {
				EXEC.execute(() -> run(p));
			} catch (RuntimeException e) { // the executor refused (should not happen): write it right here instead
				synchronized (Saver.class) {
					scheduled.remove(p);
				}
				run(p);
			}
		}
	}

	/** Carries out the newest operation for one file. */
	private static void run(Path p) {
		Op op;
		synchronized (Saver.class) {
			scheduled.remove(p); // a save asked for from now on schedules a new task, which runs after this one
			op = pending.get(p);
		}
		if (op != null) perform(p, op);
	}

	/** Does one operation, then forgets it unless a newer one replaced it meanwhile. */
	private static void perform(Path p, Op op) {
		synchronized (IO) {
			synchronized (Saver.class) {
				if (pending.get(p) != op) return; // already done by flush, or replaced by a newer one that will run
				inFlight++;
			}
			try {
				if (op.isDelete()) Files.deleteIfExists(p);
				else {
					String text = op.text();
					if (text != null) SafeFiles.write(p, text);
				}
			} catch (Exception e) {
				onError.accept("Could not " + (op.isDelete() ? "delete " : "save ") + op.what + " (" + p.getFileName() + ")", e);
			} finally {
				synchronized (Saver.class) {
					inFlight--;
					if (pending.get(p) == op) pending.remove(p);
					Saver.class.notifyAll();
				}
			}
		}
	}

	/**
	 * Adds text to the end of a file soon, in the order given. When the file is already bigger than
	 * {@code rotateBytes}, it is renamed to "name.old" (replacing an older one) and a new file is started.
	 */
	public static void append(Path file, String text, long rotateBytes) {
		if (text == null || text.isEmpty()) return;
		Path p = norm(file);
		boolean schedule;
		synchronized (Saver.class) {
			appends.computeIfAbsent(p, k -> new StringBuilder()).append(text);
			rotateAt.put(p, rotateBytes);
			schedule = appendScheduled.add(p);
		}
		if (schedule) {
			try {
				EXEC.execute(() -> runAppend(p));
			} catch (RuntimeException e) {
				synchronized (Saver.class) {
					appendScheduled.remove(p);
				}
				runAppend(p);
			}
		}
	}

	private static void runAppend(Path p) {
		synchronized (IO) {
			String text;
			long rotate;
			synchronized (Saver.class) {
				appendScheduled.remove(p);
				StringBuilder sb = appends.remove(p);
				if (sb == null) return;
				text = sb.toString();
				rotate = rotateAt.getOrDefault(p, Long.MAX_VALUE);
				inFlight++;
			}
			try {
				Path dir = p.getParent();
				if (dir != null) Files.createDirectories(dir);
				if (Files.exists(p) && Files.size(p) > rotate) {
					Files.move(p, p.resolveSibling(p.getFileName() + ".old"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
				Files.writeString(p, text, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
			} catch (Exception e) {
				onError.accept("Could not write the log " + p.getFileName(), e);
			} finally {
				synchronized (Saver.class) {
					inFlight--;
					Saver.class.notifyAll();
				}
			}
		}
	}

	/**
	 * Reads a file, including a save that is still waiting to be written. Returns null if the file does not exist (or
	 * is about to be deleted).
	 */
	public static String read(Path file) throws IOException {
		Path p = norm(file);
		Op op;
		synchronized (Saver.class) {
			op = pending.get(p);
		}
		if (op != null) return op.isDelete() ? null : op.text();
		// Nothing pending: release Saver.class and read the file under IO, so a read can never race a write of the
		// same file in progress (perform() takes IO first, so the lock order never clashes)
		synchronized (IO) {
			return Files.exists(p) ? Files.readString(p) : null;
		}
	}

	/** True if the file has a save or delete still waiting. */
	public static boolean isPending(Path file) {
		synchronized (Saver.class) {
			return pending.containsKey(norm(file));
		}
	}

	/**
	 * Writes everything still pending, right here, and returns true once it is on disk (or after {@code timeoutMs},
	 * whatever comes first). Called when the game closes.
	 */
	public static boolean flush(long timeoutMs) {
		long deadline = System.nanoTime() + Math.max(0, timeoutMs) * 1_000_000L;
		// Nothing queued and no write under way: done right away, so flush(0) succeeds immediately when idle
		synchronized (Saver.class) {
			if (pending.isEmpty() && appends.isEmpty() && inFlight == 0) return true;
		}
		boolean done;
		do {
			List<Map.Entry<Path, Op>> todo;
			List<Path> logs;
			synchronized (Saver.class) {
				todo = new ArrayList<>(pending.entrySet());
				logs = new ArrayList<>(appends.keySet());
			}
			for (Map.Entry<Path, Op> e : todo) {
				if (System.nanoTime() >= deadline) break;
				perform(e.getKey(), e.getValue());
			}
			for (Path p : logs) {
				if (System.nanoTime() >= deadline) break;
				runAppend(p);
			}
			synchronized (Saver.class) {
				done = pending.isEmpty() && appends.isEmpty() && inFlight == 0;
				if (!done && pending.isEmpty() && appends.isEmpty()) {
					long remMs = (deadline - System.nanoTime()) / 1_000_000L;
					if (remMs > 0) {
						try {
							Saver.class.wait(Math.min(remMs, 50L));
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
							break;
						}
					}
				}
			}
		} while (!done && System.nanoTime() < deadline);
		if (!done) {
			int left;
			synchronized (Saver.class) {
				left = pending.size() + appends.size() + inFlight;
			}
			if (left > 0) onError.accept("Gave up waiting for " + left + " file(s) to be saved", null);
		}
		return done;
	}
}
