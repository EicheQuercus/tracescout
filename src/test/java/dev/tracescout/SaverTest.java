package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaverTest {
	private static Path dir() throws Exception {
		return Files.createTempDirectory("tracescout-saver");
	}

	@Test
	void aSaveEndsUpOnDisk() throws Exception {
		Path f = dir().resolve("a.json");
		Saver.write(f, "one", "test");
		Saver.flush(5000);
		assertEquals("one", Files.readString(f));
		assertFalse(Saver.isPending(f));
	}

	@Test
	void readingSeesASaveThatIsStillWaiting() throws Exception {
		Path f = dir().resolve("b.json");
		Files.writeString(f, "old on disk");
		// a slow save: the text is only made on the saver thread, and it takes a while
		Saver.writeLater(f, () -> {
			sleep(300);
			return "new";
		}, "test");
		assertEquals("new", Saver.read(f), "the pending save, not the stale file");
		Saver.flush(5000);
		assertEquals("new", Files.readString(f));
	}

	@Test
	void theNewestSaveWins() throws Exception {
		Path f = dir().resolve("c.json");
		AtomicInteger made = new AtomicInteger();
		for (int i = 0; i < 50; i++) {
			int n = i;
			Saver.writeLater(f, () -> {
				made.incrementAndGet();
				return "v" + n;
			}, "test");
		}
		Saver.flush(5000);
		assertEquals("v49", Files.readString(f));
		assertTrue(made.get() < 50, "saves that were replaced before their turn are never written (" + made.get() + " were)");
	}

	@Test
	void aDeleteAfterASaveRemovesTheFile() throws Exception {
		Path f = dir().resolve("d.json");
		Files.writeString(f, "x");
		Saver.write(f, "y", "test");
		Saver.delete(f, "test");
		assertNull(Saver.read(f), "about to be deleted");
		Saver.flush(5000);
		assertFalse(Files.exists(f));
	}

	@Test
	void aSaveAfterADeleteBringsTheFileBack() throws Exception {
		Path f = dir().resolve("e.json");
		Files.writeString(f, "x");
		Saver.delete(f, "test");
		Saver.write(f, "z", "test");
		Saver.flush(5000);
		assertEquals("z", Files.readString(f));
	}

	@Test
	void flushWithNothingPendingReturnsTrueRightAway() throws Exception {
		Saver.flush(10_000); // wait out anything a previous test left behind
		assertTrue(Saver.flush(0), "nothing queued: flush(0) succeeds at once");
	}

	@Test
	void missingFilesReadAsNull() throws Exception {
		assertNull(Saver.read(dir().resolve("nothing.json")));
	}

	@Test
	void theSameFileUnderTwoSpellingsIsOneFile() throws Exception {
		Path d = dir();
		Path f = d.resolve("f.json");
		Saver.write(f, "1", "test");
		Saver.write(d.resolve("sub").resolve("..").resolve("f.json"), "2", "test");
		Saver.flush(5000);
		assertEquals("2", Files.readString(f));
	}

	@Test
	void aFailedSaveIsReportedAndDoesNotBlockOthers() throws Exception {
		Path d = dir();
		Path blocker = d.resolve("blocker");
		Files.writeString(blocker, "a file where a folder should be");
		List<String> errors = new ArrayList<>();
		var before = Saver.onError;
		Saver.onError = (msg, e) -> {
			synchronized (errors) {
				errors.add(msg);
			}
		};
		try {
			Saver.write(blocker.resolve("g.json"), "never", "the test file");
			Path ok = d.resolve("ok.json");
			Saver.write(ok, "fine", "test");
			Saver.flush(5000);
			assertEquals("fine", Files.readString(ok));
			synchronized (errors) {
				assertEquals(1, errors.size());
				assertTrue(errors.get(0).contains("the test file"));
			}
			assertFalse(Saver.isPending(blocker.resolve("g.json")), "a failed save is not retried forever");
		} finally {
			Saver.onError = before;
		}
	}

	@Test
	void manyThreadsSavingAtOnceLeaveAWholeFile() throws Exception {
		Path f = dir().resolve("h.json");
		List<Thread> threads = new ArrayList<>();
		String big = "x".repeat(200_000);
		for (int t = 0; t < 4; t++) {
			int id = t;
			Thread th = new Thread(() -> {
				for (int i = 0; i < 40; i++) Saver.write(f, id + ":" + i + ":" + big, "test");
			});
			threads.add(th);
			th.start();
		}
		for (Thread th : threads) th.join();
		Saver.flush(10_000);
		String s = Files.readString(f);
		assertTrue(s.endsWith(big) && s.matches("(?s)\\d:39:x+"), "one complete save, the last one of some thread");
		try (var list = Files.list(f.getParent())) {
			assertEquals(1, list.count(), "no temporary files left behind");
		}
	}

	@Test
	void logLinesAreAppendedInOrder() throws Exception {
		Path f = dir().resolve("logs").resolve("players.log");
		StringBuilder want = new StringBuilder();
		for (int i = 0; i < 300; i++) {
			Saver.append(f, i + "\n", Long.MAX_VALUE);
			want.append(i).append('\n');
		}
		Saver.flush(5000);
		assertEquals(want.toString(), Files.readString(f));
	}

	@Test
	void aLogStartsOverWhenItIsTooBig() throws Exception {
		Path f = dir().resolve("placements.log");
		Saver.append(f, "a".repeat(100) + "\n", 50);
		Saver.flush(5000);
		Saver.append(f, "b\n", 50);
		Saver.flush(5000);
		assertEquals("b\n", Files.readString(f));
		assertTrue(Files.readString(f.resolveSibling("placements.log.old")).startsWith("aaa"));
	}

	private static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	@Test
	void flushWaitsCleanlyForAnInFlightSlowSave() throws Exception {
		Path f = dir().resolve("slow.json");
		long start = System.nanoTime();
		Saver.writeLater(f, () -> {
			sleep(400);
			return "done";
		}, "test");
		assertTrue(Saver.flush(5000));
		assertEquals("done", Files.readString(f));
		assertTrue(System.nanoTime() - start < 4_000_000_000L, "flush returned promptly");
	}
}
