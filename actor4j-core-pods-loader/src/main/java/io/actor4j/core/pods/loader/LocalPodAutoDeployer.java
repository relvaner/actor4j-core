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
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import io.actor4j.core.ActorSystem;
import io.actor4j.core.pods.PodConfiguration;
import io.actor4j.core.runtime.InternalActorSystem;
import io.actor4j.core.runtime.pods.PodReplicationController;

/**
 * Deploys pods automatically from a directory (like the deployment directory of an application server). Each pod
 * is described by a properties file in the directory, which names its jar:
 * <pre>
 * # greeting.properties
 * jar=greeting-1.0.jar                  (required, relative to the directory)
 * domain=greeting                       (required)
 * className=example.pod.GreetingPod     (required, a Pod or a PodFactory)
 * shards=1                              (optional, default 1)
 * minReplica=1                          (optional, default 1)
 * maxReplica=3                          (optional, default minReplica)
 * version=1.0                           (optional)
 * allowDowngrade=true                   (optional, default false: also a version that is not higher, e.g. a rollback)
 * </pre>
 * Both the properties file and its jar are tracked:
 * <ul>
 * <li>new: {@code deployPods} (as soon as the jar exists)</li>
 * <li>only minReplica/maxReplica changed: {@code updateReplicaLimits}, without restarting the pods</li>
 * <li>otherwise changed (jar, another jar, class, shards, version): {@code updatePods} (with the check of the
 * version number)</li>
 * <li>another domain: the old domain is undeployed, the new one deployed</li>
 * <li>the properties file removed: {@code undeployPods}</li>
 * <li>the jar removed: only reported, the pods keep running (they use a copy of the jar), e.g. while the old jar is
 * deleted before the properties file names the new one</li>
 * </ul>
 * The directory is scanned at fixed intervals (also works on network drives). Changes are taken over only when both
 * files are unchanged between two scans (size, modification time and, if the file system provides it, the file key),
 * so that a file that is still being copied is not used. A jar replaced by one of the same size within the time
 * resolution of the file system (e.g. 2 s with FAT32) is only recognized by its file key (e.g. copied and renamed
 * under Linux), so it is best replaced by a jar of another name. An invalid properties file is reported once and
 * tried again after it has changed. A properties file for a domain that is already deployed by another one waits
 * until the domain is free.
 * <p>
 * The jar must be inside of the directory (subdirectories allowed).
 * <p>
 * Needs the {@link LocalJarPodReplicationController} as pod replication controller of the actor system.
 */
public class LocalPodAutoDeployer implements AutoCloseable {
	public static final String JAR = "jar";
	public static final String DOMAIN = "domain";
	public static final String CLASS_NAME = "className";
	public static final String SHARDS = "shards";
	public static final String MIN_REPLICA = "minReplica";
	public static final String MAX_REPLICA = "maxReplica";
	public static final String VERSION = "version";
	public static final String ALLOW_DOWNGRADE = "allowDowngrade";

	public static final long DEFAULT_INTERVAL_MS = 2_000;
	public static final long CLOSE_TIMEOUT_MS = 30_000;

	/** The content of a properties file: the jar, the configuration of its pods, whether a downgrade is allowed. */
	public record Deployment(Path jar, PodConfiguration podConfiguration, boolean allowDowngrade) {
	}

	// size, modification time and file key (null if not provided, e.g. under Windows) of a file, null: missing
	protected record Signature(long size, long lastModified, Object fileKey) {
	}

	// a properties file: the signatures of the last scan, whether they are taken over, what has been deployed
	protected static final class Entry {
		Signature properties;
		Signature jar;
		boolean done;
		Deployment deployed;
		Signature deployedJar;
		boolean conflict; // the domain is deployed by another properties file: tried again when it is free
	}

	protected final ActorSystem system;
	protected final Path directory;
	protected final long intervalMs;

	protected final Map<Path, Entry> entries;
	protected final ReentrantLock lock;
	protected ScheduledExecutorService executor;

	public LocalPodAutoDeployer(ActorSystem system, Path directory) {
		this(system, directory, DEFAULT_INTERVAL_MS);
	}

	public LocalPodAutoDeployer(ActorSystem system, Path directory, long intervalMs) {
		if (!(((InternalActorSystem)system).getPodReplicationController() instanceof LocalJarPodReplicationController))
			throw new IllegalStateException("the actor system needs the LocalJarPodReplicationController");
		this.system = system;
		this.directory = directory.toAbsolutePath().normalize();
		this.intervalMs = intervalMs;
		entries = new HashMap<>();
		lock = new ReentrantLock();
	}

	public Path directory() {
		return directory;
	}

	/** Scans the directory at fixed intervals (the first scan at once), creates it if needed. */
	public LocalPodAutoDeployer start() throws IOException {
		lock.lock();
		try {
			if (executor==null) {
				Files.createDirectories(directory);
				executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
					Thread thread = new Thread(runnable, "actor4j-pod-autodeploy");
					thread.setDaemon(true);
					return thread;
				});
				executor.scheduleWithFixedDelay(this::scan, 0, intervalMs, TimeUnit.MILLISECONDS);
				systemLogger().log(INFO, String.format("[REPLICATION] Auto deployment of '%s' started", directory));
			}
		}
		finally {
			lock.unlock();
		}
		return this;
	}

	/**
	 * Stops the scanning (the deployed pods keep running). A scan in progress is finished (not interrupted in the
	 * middle of a deployment), waits at most {@link #CLOSE_TIMEOUT_MS}.
	 */
	@Override
	public void close() {
		ScheduledExecutorService stopping;
		lock.lock();
		try {
			stopping = executor;
			executor = null;
		}
		finally {
			lock.unlock();
		}
		if (stopping==null)
			return;
		// outside of the lock: the scan in progress needs it to finish
		stopping.shutdown();
		try {
			if (!stopping.awaitTermination(CLOSE_TIMEOUT_MS, TimeUnit.MILLISECONDS))
				systemLogger().log(WARN, String.format("[REPLICATION] Auto deployment of '%s': scan not finished within %d ms", directory, CLOSE_TIMEOUT_MS));
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		systemLogger().log(INFO, String.format("[REPLICATION] Auto deployment of '%s' stopped", directory));
	}

	/** One scan of the directory (also callable directly, e.g. in tests). */
	public void scan() {
		lock.lock();
		try {
			Set<Path> present = new HashSet<>();
			try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, "*.properties")) {
				for (Path file : stream)
					if (Files.isRegularFile(file)) {
						present.add(file);
						check(file);
					}
			}
			catch (IOException e) {
				systemLogger().log(WARN, String.format("[REPLICATION] Auto deployment: directory '%s' not readable (%s)", directory, e.getMessage()));
				return;
			}

			// removed properties files
			for (Path file : Set.copyOf(entries.keySet()))
				if (!present.contains(file)) {
					Entry entry = entries.remove(file);
					if (entry.deployed!=null)
						undeploy(file, entry, "removed");
				}
		}
		catch (RuntimeException e) {
			// the scanning goes on
			systemLogger().log(ERROR, String.format("[REPLICATION] Auto deployment of '%s' failed (%s)", directory, e));
		}
		finally {
			lock.unlock();
		}
	}

	protected void check(Path file) {
		Entry entry = entries.computeIfAbsent(file, k -> new Entry());
		Signature properties = signature(file);
		if (properties==null)
			return; // removed meanwhile

		Deployment deployment;
		try {
			deployment = deployment(file);
		}
		catch (IOException | IllegalArgumentException e) {
			if (!properties.equals(entry.properties)) { // reported once per version of the file
				entry.properties = properties;
				entry.done = true;
				systemLogger().log(ERROR, String.format("[REPLICATION] Auto deployment: '%s' invalid (%s)", file.getFileName(), e.getMessage()));
			}
			return;
		}
		Signature jar = signature(deployment.jar());

		if (!properties.equals(entry.properties) || !Objects.equals(jar, entry.jar)) {
			// new or changed: taken over at the next scan, if unchanged until then (copying finished)
			entry.properties = properties;
			entry.jar = jar;
			entry.done = false;
			entry.conflict = false;
			return;
		}
		if (entry.done) {
			// waits for the domain deployed by another properties file: taken over as soon as it is free
			if (entry.conflict && jar!=null && !controller().getPodReplicationMap().containsKey(deployment.podConfiguration().domain())) {
				entry.conflict = false;
				apply(file, entry, deployment, jar);
			}
			return;
		}
		entry.done = true; // also on an error: tried again after the next change

		if (jar==null) {
			// the pods keep running (they use a copy), e.g. the old jar deleted before the properties name the new one
			if (entry.deployed!=null)
				systemLogger().log(WARN, String.format("[REPLICATION] Auto deployment: '%s' jar '%s' missing, domain '%s' keeps running", file.getFileName(), deployment.jar().getFileName(), entry.deployed.podConfiguration().domain()));
			else
				systemLogger().log(WARN, String.format("[REPLICATION] Auto deployment: '%s' waits for jar '%s'", file.getFileName(), deployment.jar().getFileName()));
			return;
		}
		apply(file, entry, deployment, jar);
	}

	protected void apply(Path file, Entry entry, Deployment deployment, Signature jar) {
		PodReplicationController controller = controller();
		PodConfiguration podConfiguration = deployment.podConfiguration();
		String domain = podConfiguration.domain();

		// another domain than before: the old one is removed
		if (entry.deployed!=null && !entry.deployed.podConfiguration().domain().equals(domain))
			undeploy(file, entry, "now domain '"+domain+"'");

		if (entry.deployed==null) {
			if (controller.getPodReplicationMap().containsKey(domain)) {
				systemLogger().log(ERROR, String.format("[REPLICATION] Auto deployment: '%s' waits, domain '%s' already deployed otherwise", file.getFileName(), domain));
				entry.conflict = true;
				return;
			}
			systemLogger().log(INFO, String.format("[REPLICATION] Auto deployment: '%s' deploying domain '%s'", file.getFileName(), domain));
			controller.deployPods(deployment.jar().toFile(), podConfiguration);
		}
		else if (entry.deployed.jar().equals(deployment.jar()) && entry.deployed.podConfiguration().equals(podConfiguration) && jar.equals(entry.deployedJar)) {
			entry.deployed = deployment; // nothing to deploy (e.g. only allowDowngrade changed)
			return;
		}
		else if (onlyReplicaLimits(entry.deployed, deployment) && jar.equals(entry.deployedJar)) {
			systemLogger().log(INFO, String.format("[REPLICATION] Auto deployment: '%s' replica limits of domain '%s'", file.getFileName(), domain));
			controller.updateReplicaLimits(domain, podConfiguration.minReplica(), podConfiguration.maxReplica());
		}
		else {
			systemLogger().log(INFO, String.format("[REPLICATION] Auto deployment: '%s' updating domain '%s'", file.getFileName(), domain));
			controller.updatePods(deployment.jar().toFile(), podConfiguration, deployment.allowDowngrade());
		}

		// taken over if the controller runs it now (e.g. not if the version number was not higher)
		var tuple = controller.getPodReplicationMap().get(domain);
		if (tuple!=null && tuple.podConfiguration().equals(podConfiguration)) {
			entry.deployed = deployment;
			entry.deployedJar = jar;
		}
	}

	protected void undeploy(Path file, Entry entry, String reason) {
		String domain = entry.deployed.podConfiguration().domain();
		systemLogger().log(INFO, String.format("[REPLICATION] Auto deployment: '%s' %s, domain '%s' undeploying", file.getFileName(), reason, domain));
		controller().undeployPods(domain);
		entry.deployed = null;
		entry.deployedJar = null;
	}

	// the same pods, only other replica limits
	protected static boolean onlyReplicaLimits(Deployment deployed, Deployment deployment) {
		PodConfiguration before = deployed.podConfiguration();
		PodConfiguration after = deployment.podConfiguration();
		return deployed.jar().equals(deployment.jar())
			&& before.domain().equals(after.domain())
			&& before.className().equals(after.className())
			&& before.shardCount()==after.shardCount()
			&& Objects.equals(before.versionNumber(), after.versionNumber())
			&& (before.minReplica()!=after.minReplica() || before.maxReplica()!=after.maxReplica());
	}

	protected PodReplicationController controller() {
		return ((InternalActorSystem)system).getPodReplicationController();
	}

	protected static Signature signature(Path path) {
		try {
			BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
			return attributes.isRegularFile() ? new Signature(attributes.size(), attributes.lastModifiedTime().toMillis(), attributes.fileKey()) : null;
		}
		catch (IOException e) {
			return null; // missing
		}
	}

	/**
	 * The jar and the configuration of its pods from a properties file (the jar relative to its directory).
	 *
	 * @throws IOException if the file can not be read
	 * @throws IllegalArgumentException if a required property is missing, a value is invalid or the jar is outside of
	 * the directory
	 */
	public static Deployment deployment(Path file) throws IOException {
		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			properties.load(reader);
		}
		Path directory = file.toAbsolutePath().normalize().getParent();
		Path jar = directory.resolve(required(properties, JAR)).normalize();
		if (!jar.startsWith(directory))
			throw new IllegalArgumentException("jar '"+properties.getProperty(JAR)+"' outside of the directory");
		String domain = required(properties, DOMAIN);
		String className = required(properties, CLASS_NAME);
		int shards = number(properties, SHARDS, 1);
		int minReplica = number(properties, MIN_REPLICA, 1);
		int maxReplica = number(properties, MAX_REPLICA, minReplica);
		String version = properties.getProperty(VERSION);
		boolean allowDowngrade = Boolean.parseBoolean(properties.getProperty(ALLOW_DOWNGRADE, "false").trim());
		return new Deployment(jar, new PodConfiguration(domain, className, shards, minReplica, maxReplica,
			version!=null && !version.isBlank() ? version.trim() : null), allowDowngrade);
	}

	protected static String required(Properties properties, String name) {
		String value = properties.getProperty(name);
		if (value==null || value.isBlank())
			throw new IllegalArgumentException("property '"+name+"' missing");
		return value.trim();
	}

	protected static int number(Properties properties, String name, int defaultValue) {
		String value = properties.getProperty(name);
		if (value==null || value.isBlank())
			return defaultValue;
		try {
			return Integer.parseInt(value.trim());
		}
		catch (NumberFormatException e) {
			throw new IllegalArgumentException("property '"+name+"' is no number: "+value);
		}
	}
}
