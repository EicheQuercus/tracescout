package dev.tracescout;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Crash-safe file writes. The text goes to a temporary file next to the target first and is then moved over it in
 * one step, so a crash or power cut in the middle of a save leaves the old file intact instead of a half-written one.
 * No Minecraft classes are used here, so it can be tested on its own.
 */
public final class SafeFiles {
	private SafeFiles() {}

	public static void write(Path target, String text) throws IOException {
		Path dir = target.toAbsolutePath().getParent();
		if (dir != null) Files.createDirectories(dir);
		Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
		try {
			Files.writeString(tmp, text);
			try {
				Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException atomicFailed) {
				// some file systems cannot replace atomically; a plain replace is still better than writing in place
				Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			try {
				Files.deleteIfExists(tmp);
			} catch (IOException ignored) {}
			throw e;
		}
	}

	/**
	 * Keeps a copy of a file that could not be read, so a later save does not overwrite whatever could still be
	 * rescued from it. Returns the copy's path, or null if there was nothing to copy.
	 */
	public static Path backupBroken(Path file) {
		try {
			if (!Files.exists(file)) return null;
			Path copy = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
			Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
			return copy;
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}
}
