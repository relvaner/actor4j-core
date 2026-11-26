/*
 * Copyright (c) 2015-2026, David A. Bauer. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.actor4j.core.pods.loader;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PodWorkDirectoryTest {
	@Rule
	public final TemporaryFolder folder = new TemporaryFolder();

	@Test
	public void test_directory() {
		Path base = folder.getRoot().toPath();
		PodWorkDirectory workDirectory = new PodWorkDirectory(base);
		assertEquals(base.resolve(String.valueOf(ProcessHandle.current().pid())), workDirectory.directory());
		assertEquals(PodWorkDirectory.DEFAULT_BASE, new PodWorkDirectory().base());
	}

	@Test
	public void test_cleanUp() throws Exception {
		Path base = folder.getRoot().toPath();
		// a process that no longer runs (left after a crash), with a copy in it
		long stalePid = Long.MAX_VALUE;
		assumeTrue(ProcessHandle.of(stalePid).isEmpty());
		Path stale = Files.createDirectories(base.resolve(String.valueOf(stalePid)));
		Files.writeString(stale.resolve("actor4j-pod-1.jar"), "x");
		// still running: this JVM and its parent process
		Path own = Files.createDirectories(base.resolve(String.valueOf(ProcessHandle.current().pid())));
		Path running = ProcessHandle.current().parent()
			.map(p -> base.resolve(String.valueOf(p.pid())))
			.orElse(null);
		if (running!=null)
			Files.createDirectories(running);
		// not a process directory: stays
		Path other = Files.createDirectories(base.resolve("other"));
		Path file = Files.writeString(base.resolve("123"), "a file, not a directory");

		new PodWorkDirectory(base).cleanUp();

		assertFalse(Files.exists(stale));
		assertTrue(Files.exists(own));
		if (running!=null)
			assertTrue(Files.exists(running));
		assertTrue(Files.exists(other));
		assertTrue(Files.exists(file));
	}

	@Test
	public void test_cleanUp_without_base() {
		// nothing deployed so far: no directory, no exception
		new PodWorkDirectory(folder.getRoot().toPath().resolve("missing")).cleanUp();
	}

	@Test
	public void test_deleteIfEmpty() throws Exception {
		PodWorkDirectory workDirectory = new PodWorkDirectory(folder.getRoot().toPath());
		Path directory = workDirectory.prepare();
		assertTrue(Files.exists(directory.resolve(PodWorkDirectory.LOCK_FILE)));
		Path jar = Files.writeString(directory.resolve("actor4j-pod-1.jar"), "x");

		// still a copy in it: stays
		workDirectory.deleteIfEmpty();
		assertTrue(Files.exists(directory));

		// only the lock file left: released and deleted with the directory
		Files.delete(jar);
		workDirectory.deleteIfEmpty();
		assertFalse(Files.exists(directory));
		// prepared again later (e.g. a restart of the actor system)
		workDirectory.prepare();
		assertTrue(Files.exists(directory.resolve(PodWorkDirectory.LOCK_FILE)));
		workDirectory.deleteIfEmpty();
	}

	@Test
	public void test_cleanUp_lock() throws Exception {
		Path base = folder.getRoot().toPath();
		// left over: a lock file that nobody holds (the process has ended), even if the process id is in use again
		Path leftOver = Files.createDirectories(base.resolve(String.valueOf(ProcessHandle.current().parent().map(ProcessHandle::pid).orElse(1L))));
		Files.writeString(leftOver.resolve(PodWorkDirectory.LOCK_FILE), "");
		Files.writeString(leftOver.resolve("actor4j-pod-1.jar"), "x");
		// in use: the lock is held (here by this JVM, like by another running JVM)
		Path inUse = Files.createDirectories(base.resolve("999999999"));
		try (FileChannel channel = FileChannel.open(Files.writeString(inUse.resolve(PodWorkDirectory.LOCK_FILE), ""), StandardOpenOption.WRITE);
			FileLock lock = channel.lock()) {
			new PodWorkDirectory(base).cleanUp();

			assertFalse(Files.exists(leftOver));
			assertTrue(Files.exists(inUse));
		}
	}
}
