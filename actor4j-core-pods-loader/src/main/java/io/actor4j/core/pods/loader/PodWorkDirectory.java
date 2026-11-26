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

import static io.actor4j.core.logging.ActorLogger.*;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/**
 * The work directory for the copies of the pod jars (like the "work" directory of Tomcat):
 * {@code <base>/<pid>/actor4j-pod-*.jar}, one subdirectory per JVM (process id).
 * <p>
 * The copies are deleted when their jar is closed. After a crash of the JVM they would remain: therefore
 * {@link #cleanUp()} deletes the subdirectories that are no longer in use. A JVM holds a lock on
 * {@code <pid>/.lock} as long as it uses its subdirectory, the operating system releases the lock when the process
 * ends (also on a crash). So a subdirectory whose lock can be taken is left over, independent of a reused process
 * id. The ones of other running JVMs (e.g. a second actor system on the same machine) stay untouched.
 */
public class PodWorkDirectory {
	/** {@code ${java.io.tmpdir}/actor4j-work} */
	public static final Path DEFAULT_BASE = Path.of(System.getProperty("java.io.tmpdir"), "actor4j-work");
	public static final String LOCK_FILE = ".lock";

	// the locks held by this JVM, one per subdirectory (several actor systems may share one)
	protected static final Map<Path, FileLock> LOCKS = new ConcurrentHashMap<>();
	// creating and deleting the subdirectories of this JVM
	protected static final ReentrantLock LOCK = new ReentrantLock();

	protected final Path base;
	protected final Path directory;

	public PodWorkDirectory() {
		this(DEFAULT_BASE);
	}

	public PodWorkDirectory(Path base) {
		this.base = base.toAbsolutePath().normalize();
		directory = this.base.resolve(String.valueOf(ProcessHandle.current().pid()));
	}

	public Path base() {
		return base;
	}

	/** The subdirectory of this JVM. */
	public Path directory() {
		return directory;
	}

	/** Creates the subdirectory of this JVM if needed and takes its lock: before a copy is placed there. */
	public Path prepare() throws IOException {
		LOCK.lock();
		try {
			Files.createDirectories(directory);
			if (!LOCKS.containsKey(directory)) {
				FileChannel channel = FileChannel.open(directory.resolve(LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
				FileLock lock = channel.tryLock();
				if (lock==null) {
					channel.close();
					throw new IOException("work directory '"+directory+"' is locked by another process");
				}
				LOCKS.put(directory, lock);
			}
			return directory;
		}
		finally {
			LOCK.unlock();
		}
	}

	/** Deletes the subdirectories that are no longer in use (left after a crash). */
	public void cleanUp() {
		if (!Files.isDirectory(base))
			return;
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(base)) {
			for (Path path : stream)
				if (isProcessDirectory(path) && !path.equals(directory) && isLeftOver(path)) {
					delete(path);
					systemLogger().log(INFO, String.format("[REPLICATION] work directory '%s' removed (left over)", path));
				}
		}
		catch (IOException e) {
			systemLogger().log(WARN, String.format("[REPLICATION] work directory '%s' not cleaned up (%s)", base, e.getMessage()));
		}
	}

	/** Deletes the subdirectory of this JVM if no copy is left in it (all jars closed), and releases its lock. */
	public void deleteIfEmpty() {
		LOCK.lock();
		try (Stream<Path> files = Files.list(directory)) {
			if (files.anyMatch(path -> !path.getFileName().toString().equals(LOCK_FILE)))
				return; // a copy is still there: stays, removed by cleanUp() of a later start
			FileLock lock = LOCKS.remove(directory);
			if (lock!=null)
				lock.channel().close(); // releases the lock
			Files.deleteIfExists(directory.resolve(LOCK_FILE));
			Files.deleteIfExists(directory);
		}
		catch (DirectoryNotEmptyException e) {
			// created meanwhile: stays
		}
		catch (IOException e) {
			if (Files.exists(directory))
				systemLogger().log(WARN, String.format("[REPLICATION] work directory '%s' not removed (%s)", directory, e.getMessage()));
		}
		finally {
			LOCK.unlock();
		}
	}

	// left over: the lock can be taken (no process holds it), without a lock file: the process no longer runs
	protected static boolean isLeftOver(Path path) {
		Path lockFile = path.resolve(LOCK_FILE);
		if (!Files.exists(lockFile))
			return ProcessHandle.of(Long.parseLong(path.getFileName().toString())).isEmpty();
		try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.WRITE); FileLock lock = channel.tryLock()) {
			return lock!=null;
		}
		catch (OverlappingFileLockException e) {
			return false; // held by this JVM
		}
		catch (IOException e) {
			return false; // e.g. Windows: held by another process
		}
	}

	// a subdirectory named by a process id
	protected static boolean isProcessDirectory(Path path) {
		if (!Files.isDirectory(path))
			return false;
		try {
			return Long.parseLong(path.getFileName().toString())>0;
		}
		catch (NumberFormatException e) {
			return false;
		}
	}

	protected static void delete(Path path) throws IOException {
		try (Stream<Path> paths = Files.walk(path)) {
			for (Path p : paths.sorted(Comparator.reverseOrder()).toList())
				Files.deleteIfExists(p);
		}
	}

	@Override
	public String toString() {
		return directory.toString();
	}
}
