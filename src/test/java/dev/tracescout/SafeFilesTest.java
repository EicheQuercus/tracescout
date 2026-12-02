package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SafeFilesTest {
	@Test
	void writeReplacesAndLeavesNoTempFile() throws Exception {
		Path dir = Files.createTempDirectory("tracescout-test");
		Path f = dir.resolve("sub").resolve("areas.json");
		SafeFiles.write(f, "first");
		SafeFiles.write(f, "second");
		assertEquals("second", Files.readString(f));
		assertFalse(Files.exists(f.resolveSibling("areas.json.tmp")));
	}

	@Test
	void aFailedWriteLeavesNoTempFileBehind() throws Exception {
		Path dir = Files.createTempDirectory("tracescout-test");
		Path f = dir.resolve("areas.json");
		Files.createDirectory(f);
		Files.writeString(f.resolve("keepme"), "x"); // the move cannot replace a non-empty directory
		assertThrows(IOException.class, () -> SafeFiles.write(f, "x"));
		assertFalse(Files.exists(dir.resolve("areas.json.tmp")), "the failed write cleaned up its temp file");
	}

	@Test
	void brokenFilesAreKept() throws Exception {
		Path dir = Files.createTempDirectory("tracescout-test");
		Path f = dir.resolve("mutes.json");
		assertNull(SafeFiles.backupBroken(f));
		Files.writeString(f, "{not json");
		Path copy = SafeFiles.backupBroken(f);
		assertNotNull(copy);
		assertEquals("{not json", Files.readString(copy));
	}
}
