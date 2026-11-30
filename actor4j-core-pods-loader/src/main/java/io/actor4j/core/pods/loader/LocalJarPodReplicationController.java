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

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.actor4j.core.id.ActorId;
import io.actor4j.core.pods.PodConfiguration;
import io.actor4j.core.runtime.InternalActorSystem;
import io.actor4j.core.runtime.PodReplicationControllerFactory;
import io.actor4j.core.runtime.pods.LocalPodDeployment;
import io.actor4j.core.runtime.pods.LocalPodReplicationController;
import io.actor4j.core.runtime.pods.PodReplicationTuple;
import io.actor4j.core.runtime.pods.PodSystemConfiguration;
import io.actor4j.core.utils.ActorGroupSet;

/**
 * Pod replication with pods from jar files: {@code deployPods(File, ...)}, {@code updatePods(File, ...)},
 * {@code undeployPods}, {@code increasePods} and {@code decreasePods}. Each deployed jar gets a class loader of its
 * own ({@link PodJar}, {@link PodClassLoader}).
 * <p>
 * On an update the new version runs next to the old one until the old pods have stopped. The class loader of the
 * old version is closed only then (checked every {@link #CHECK_INTERVAL_MS} ms by a virtual thread), all others at
 * the {@link #reset()} of the actor system (shutdown).
 * <p>
 * Enabled via the runtime config:
 * <pre>{@code
 * ((InternalActorSystem)system).setRuntimeConfig(ActorRuntimeConfig.builder()
 *     .podReplicationControllerFactory(LocalJarPodReplicationController.factory())
 *     .build());
 * system.deployPods(new File("pods/example.jar"), new PodConfiguration("example", "com.example.ExamplePod"));
 * }</pre>
 */
public class LocalJarPodReplicationController extends LocalPodReplicationController {
	public static final long CHECK_INTERVAL_MS = 50;

	protected final ClassLoader parent;
	protected final List<String> sharedPackages;
	protected final PodWorkDirectory workDirectory;
	/** the current jar of each domain */
	protected final Map<String, PodJar> jars;
	/** old jars, open until their pods have stopped */
	protected final Set<PodJar> retired;

	public LocalJarPodReplicationController(InternalActorSystem system) {
		this(system, LocalJarPodReplicationController.class.getClassLoader(), PodClassLoader.DEFAULT_SHARED_PACKAGES, new PodWorkDirectory());
	}

	/**
	 * @param parent the parent of the class loaders, with the actor4j API and the shared message types
	 * @param sharedPackages the packages always taken from the parent (see {@link PodClassLoader})
	 * @param workDirectory where the copies of the jars are placed, left-overs of crashed processes are deleted here
	 */
	public LocalJarPodReplicationController(InternalActorSystem system, ClassLoader parent, List<String> sharedPackages, PodWorkDirectory workDirectory) {
		super(system);
		this.parent = parent;
		this.sharedPackages = List.copyOf(sharedPackages);
		this.workDirectory = workDirectory;
		jars = new ConcurrentHashMap<>();
		retired = ConcurrentHashMap.newKeySet();

		workDirectory.cleanUp();
	}

	public static PodReplicationControllerFactory factory() {
		return LocalJarPodReplicationController::new;
	}

	/** With another base of the work directory (default {@link PodWorkDirectory#DEFAULT_BASE}). */
	public static PodReplicationControllerFactory factory(Path workDirectory) {
		return system -> new LocalJarPodReplicationController(system, LocalJarPodReplicationController.class.getClassLoader(), PodClassLoader.DEFAULT_SHARED_PACKAGES, new PodWorkDirectory(workDirectory));
	}

	public PodWorkDirectory workDirectory() {
		return workDirectory;
	}

	/** The current jar of the domain, or null. */
	public PodJar jar(String domain) {
		return jars.get(domain);
	}

	/** The old jars whose pods are still stopping. */
	public Set<PodJar> retired() {
		return Set.copyOf(retired);
	}

	/** Only for a new domain: an existing one is changed with {@link #updatePods(File, PodConfiguration)}. */
	@Override
	public void deployPods(File jarFile, PodConfiguration podConfiguration) {
		lock.lock();
		try {
			if (podReplicationMap.containsKey(podConfiguration.domain()))
				systemLogger().log(WARN, String.format("[REPLICATION] Domain '%s' already deployed, not deployed again (use updatePods)", podConfiguration.domain()));
			else
				super.deployPods(jarFile, podConfiguration);
		}
		finally {
			lock.unlock();
		}
	}

	// called by deployPods(File, PodConfiguration) with the lock held, after the replication tuple has been stored
	@Override
	protected void deployPods(File jarFile, PodConfiguration podConfiguration, PodSystemConfiguration podSystemConfiguration, InternalActorSystem system) {
		String domain = podConfiguration.domain();
		PodJar jar = open(jarFile, podConfiguration);
		if (jar==null) {
			podReplicationMap.remove(domain);
			return;
		}
		try {
			deploy(jar, podConfiguration, podSystemConfiguration, Set.of());
		}
		catch (RuntimeException e) {
			// nothing of the domain stays: the pods deployed so far are stopped, the jar closed after them
			systemLogger().log(ERROR, String.format("[REPLICATION] Domain '%s' cannot be deployed (%s)", domain, e));
			Set<ActorId> pods = podIds(domain);
			system.getPodDomains().remove(domain);
			podReplicationMap.remove(domain);
			if (!pods.isEmpty())
				stopOutdated(domain, new ActorGroupSet(pods));
		}
	}

	/**
	 * With a version number only a higher version (see {@link #isHigherVersion(PodConfiguration)}), unless
	 * allowDowngrade (e.g. a rollback to an older jar). The new version
	 * is loaded first: if that fails, the old pods keep running. Otherwise the new pods are deployed,
	 * the old ones stopped and their jar closed after they have stopped.
	 */
	@Override
	public void updatePods(File jarFile, PodConfiguration podConfiguration, boolean allowDowngrade) {
		String domain = podConfiguration.domain();
		lock.lock();
		try {
			if (!isHigherVersion(podConfiguration, allowDowngrade))
				return;
			PodJar jar = open(jarFile, podConfiguration);
			if (jar==null)
				return;

			Set<ActorId> oldPods = podIds(domain);
			// on an exception the update is rolled back (old pods keep running, see LocalPodReplicationController)
			updatePods(domain, () -> {
				PodSystemConfiguration podSystemConfiguration = scalingAlgorithm(podConfiguration);
				deploy(jar, podConfiguration, podSystemConfiguration, oldPods);
				podReplicationMap.put(domain, new PodReplicationTuple(podConfiguration, podSystemConfiguration, jarFile.getAbsolutePath()));
			});
		}
		finally {
			lock.unlock();
		}
	}

	@Override
	public void undeployPods(String domain) {
		lock.lock();
		try {
			Set<ActorId> pods = podIds(domain);
			super.undeployPods(domain);
			retire(jars.remove(domain), pods);
		}
		finally {
			lock.unlock();
		}
	}

	/** Closes all jars at once (shutdown of the actor system, the actor threads have already terminated). */
	@Override
	public void reset() {
		lock.lock();
		try {
			super.reset();
			jars.values().forEach(this::close);
			jars.clear();
			retired.forEach(this::close);
			retired.clear();
			workDirectory.deleteIfEmpty();
		}
		finally {
			lock.unlock();
		}
	}

	protected PodJar open(File jarFile, PodConfiguration podConfiguration) {
		try {
			PodJar result = PodJar.open(jarFile, podConfiguration, parent, sharedPackages, workDirectory.prepare());
			systemLogger().log(INFO, String.format("[REPLICATION] Domain '%s': jar '%s' loaded", podConfiguration.domain(), jarFile));
			return result;
		}
		catch (IOException | RuntimeException e) {
			systemLogger().log(ERROR, String.format("[REPLICATION] Domain '%s' cannot be deployed (jar '%s': %s)", podConfiguration.domain(), jarFile, e.getMessage()));
			return null;
		}
	}

	/**
	 * Deploys the pods of the jar, then makes it the current jar of the domain (the old one is closed after its pods).
	 * On an exception nothing is taken over: the jar is closed after the pods deployed so far, which the caller stops.
	 */
	protected void deploy(PodJar jar, PodConfiguration podConfiguration, PodSystemConfiguration podSystemConfiguration, Set<ActorId> oldPods) {
		String domain = podConfiguration.domain();
		try {
			if (podSystemConfiguration!=null)
				deploying(domain, () -> LocalPodDeployment.deployPods(jar.factory(), podConfiguration, podSystemConfiguration, system, hasPrimaryReplica));
		}
		catch (RuntimeException e) {
			retire(jar, podIds(domain));
			throw e;
		}
		retire(jars.put(domain, jar), oldPods);
		registry.register(domain, jar.factory());
	}

	/** Closes the jar as soon as none of the pods is in the actor system any more. */
	protected void retire(PodJar jar, Set<ActorId> pods) {
		if (jar==null)
			return;
		retired.add(jar);
		Thread.ofVirtual().name("actor4j-pod-jar-"+jar.domain()).start(() -> {
			try {
				while (!jar.isClosed() && pods.stream().anyMatch(system.getPodCells()::containsKey))
					Thread.sleep(CHECK_INTERVAL_MS);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return; // stays open, closed at reset()
			}
			if (retired.remove(jar))
				close(jar);
		});
	}

	protected void close(PodJar jar) {
		try {
			jar.close();
			if (jar.isCopyDeleted())
				systemLogger().log(INFO, String.format("[REPLICATION] Domain '%s': jar '%s' closed", jar.domain(), jar.file()));
			else
				systemLogger().log(WARN, String.format("[REPLICATION] Domain '%s': jar '%s' closed, its copy is still in use and is removed at a later start", jar.domain(), jar.file()));
		}
		catch (IOException e) {
			systemLogger().log(WARN, String.format("[REPLICATION] Domain '%s': class loader of jar '%s' not closed (%s)", jar.domain(), jar.file(), e.getMessage()));
		}
	}
}
