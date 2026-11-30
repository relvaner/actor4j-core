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

import static io.actor4j.core.pods.loader.PodJars.POD_CLASS;
import static org.junit.Assert.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import io.actor4j.core.ActorSystem;
import io.actor4j.core.DefaultActorRuntime;
import io.actor4j.core.actors.Actor;
import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;
import io.actor4j.core.pods.PodConfiguration;
import io.actor4j.core.runtime.InternalActorSystem;
import io.actor4j.core.runtime.config.ActorRuntimeConfig;

public class LocalPodAutoDeployerTest {
	@ClassRule
	public static final TemporaryFolder jars = new TemporaryFolder();
	@Rule
	public final TemporaryFolder folder = new TemporaryFolder();

	static Path v1, v2;

	protected ActorSystem system;
	protected LocalJarPodReplicationController controller;
	protected ActorId client;
	protected BlockingQueue<String> replies;
	protected Path deployments;
	protected LocalPodAutoDeployer deployer;

	@BeforeClass
	public static void buildJars() throws Exception {
		Path dir = jars.getRoot().toPath();
		v1 = PodJars.build(dir, "greeting-v1", "v1", "greeting");
		v2 = PodJars.build(dir, "greeting-v2", "v2", "greeting");
	}

	@Before
	public void before() throws Exception {
		system = DefaultActorRuntime.create();
		((InternalActorSystem)system).setRuntimeConfig(ActorRuntimeConfig.builder()
			.podReplicationControllerFactory(LocalJarPodReplicationController.factory(folder.getRoot().toPath().resolve("work")))
			.build());
		controller = (LocalJarPodReplicationController)((InternalActorSystem)system).getPodReplicationController();

		replies = new LinkedBlockingQueue<>();
		client = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				replies.add(message.valueAsString());
			}
		});
		system.start();

		deployments = Files.createDirectories(folder.getRoot().toPath().resolve("deployments"));
		deployer = new LocalPodAutoDeployer(system, deployments);
	}

	@After
	public void after() {
		deployer.close();
		system.shutdownWithActors(true);
	}

	@Test
	public void test_deployment() throws Exception {
		LocalPodAutoDeployer.Deployment all = LocalPodAutoDeployer.deployment(properties("all", Map.of(
			"jar", "lib/greeting-1.2.jar", "domain", "greeting", "className", POD_CLASS,
			"shards", "2", "minReplica", "1", "maxReplica", "3", "version", "1.2")));
		// the jar relative to the directory of the properties file
		assertEquals(deployments.resolve("lib/greeting-1.2.jar").toAbsolutePath().normalize(), all.jar());
		assertEquals(new PodConfiguration("greeting", POD_CLASS, 2, 1, 3, "1.2"), all.podConfiguration());
		assertFalse(all.allowDowngrade());
		assertTrue(LocalPodAutoDeployer.deployment(properties("downgrade", Map.of(
			"jar", "greeting.jar", "domain", "greeting", "className", POD_CLASS, "allowDowngrade", "true"))).allowDowngrade());

		// defaults: one shard, one replica, maxReplica = minReplica, no version
		assertEquals(new PodConfiguration("greeting", POD_CLASS, 1, 1, 1, null), LocalPodAutoDeployer.deployment(properties("defaults", Map.of(
			"jar", "greeting.jar", "domain", "greeting", "className", POD_CLASS))).podConfiguration());
		assertEquals(2, LocalPodAutoDeployer.deployment(properties("min", Map.of(
			"jar", "greeting.jar", "domain", "greeting", "className", POD_CLASS, "minReplica", "2"))).podConfiguration().maxReplica());

		// required properties and numbers
		assertThrows(IllegalArgumentException.class, () -> LocalPodAutoDeployer.deployment(properties("no-jar", Map.of(
			"domain", "greeting", "className", POD_CLASS))));
		assertThrows(IllegalArgumentException.class, () -> LocalPodAutoDeployer.deployment(properties("no-domain", Map.of(
			"jar", "greeting.jar", "className", POD_CLASS))));
		assertThrows(IllegalArgumentException.class, () -> LocalPodAutoDeployer.deployment(properties("no-class", Map.of(
			"jar", "greeting.jar", "domain", "greeting"))));
		assertThrows(IllegalArgumentException.class, () -> LocalPodAutoDeployer.deployment(properties("shards", Map.of(
			"jar", "greeting.jar", "domain", "greeting", "className", POD_CLASS, "shards", "two"))));
		// the jar must be inside of the directory
		assertThrows(IllegalArgumentException.class, () -> LocalPodAutoDeployer.deployment(properties("outside", Map.of(
			"jar", "../greeting.jar", "domain", "greeting", "className", POD_CLASS))));
		assertThrows(IllegalArgumentException.class, () -> LocalPodAutoDeployer.deployment(properties("absolute", Map.of(
			"jar", v1.toAbsolutePath().toString().replace('\\', '/'), "domain", "greeting", "className", POD_CLASS))));
	}

	@Test(timeout=10000)
	public void test_deploy_update_undeploy() throws Exception {
		// new: taken over at the second scan (unchanged since the first one, the copying has finished)
		jar(v1, "greeting-1.0.jar");
		Path file = greeting("greeting-1.0.jar", "1.0", 1, 1);
		deployer.scan();
		assertNull(controller.jar("greeting"));
		deployer.scan();
		assertNotNull(controller.jar("greeting"));
		assertEquals("v1:jar:Test:1", request());

		// another jar with a higher version (the jar file name differs from the properties file)
		jar(v2, "greeting-2.0.jar");
		greeting("greeting-2.0.jar", "2.0", 1, 1);
		scans();
		assertEquals("v2:jar:Test:1", request());
		assertEquals("2.0", controller.getPodReplicationMap().get("greeting").podConfiguration().versionNumber());

		// the properties file removed: undeployed
		Files.delete(file);
		deployer.scan();
		assertNull(controller.jar("greeting"));
		assertFalse(controller.getPodReplicationMap().containsKey("greeting"));
	}

	@Test(timeout=10000)
	public void test_jar_changed() throws Exception {
		Path jar = jar(v1, "greeting.jar");
		greeting("greeting.jar", null, 1, 1);
		scans();
		assertEquals("v1:jar:Test:1", request());

		// the same file name, another content: updated (without version numbers always)
		jar(v2, "greeting.jar");
		scans();
		assertEquals("v2:jar:Test:1", request());

		// the jar removed: only reported, the pods keep running (they use a copy)
		PodJar loaded = controller.jar("greeting");
		Files.delete(jar);
		scans();
		assertSame(loaded, controller.jar("greeting"));
		assertEquals("v2:jar:Test:2", request());
	}

	@Test(timeout=10000)
	public void test_old_jar_deleted_first() throws Exception {
		// a change of version in the "wrong" order: the old jar deleted before the properties name the new one
		Path old = jar(v1, "greeting-1.0.jar");
		greeting("greeting-1.0.jar", "1.0", 1, 1);
		scans();
		assertEquals("v1:jar:Test:1", request());

		Files.delete(old);
		scans();
		assertEquals("v1:jar:Test:2", request()); // still reachable

		jar(v2, "greeting-2.0.jar");
		greeting("greeting-2.0.jar", "2.0", 1, 1);
		scans();
		assertEquals("v2:jar:Test:1", request());
	}

	@Test(timeout=10000)
	public void test_replica_limits() throws Exception {
		jar(v1, "greeting.jar");
		greeting("greeting.jar", "1.0", 1, 3);
		scans();
		assertEquals(1, pods());
		PodJar jar = controller.jar("greeting");

		// only the limits changed: adjusted without restarting the pods (the same jar is still loaded)
		greeting("greeting.jar", "1.0", 2, 3);
		scans();
		assertEquals(2, pods());
		assertSame(jar, controller.jar("greeting"));
		assertEquals(2, controller.getPodReplicationMap().get("greeting").podConfiguration().minReplica());
	}

	@Test(timeout=10000)
	public void test_waits_for_jar() throws Exception {
		// the properties file first: deployed as soon as its jar exists
		greeting("greeting-1.0.jar", "1.0", 1, 1);
		scans();
		scans();
		assertNull(controller.jar("greeting"));

		jar(v1, "greeting-1.0.jar");
		scans();
		assertEquals("v1:jar:Test:1", request());
	}

	@Test(timeout=10000)
	public void test_update_not_higher() throws Exception {
		jar(v1, "greeting-2.0.jar");
		greeting("greeting-2.0.jar", "2.0", 1, 1);
		scans();
		assertEquals("v1:jar:Test:1", request());

		// a version that is not higher: the running version stays
		jar(v2, "greeting-1.0.jar");
		greeting("greeting-1.0.jar", "1.0", 1, 1);
		scans();
		assertEquals("v1:jar:Test:2", request());
	}

	@Test(timeout=10000)
	public void test_rollback() throws Exception {
		jar(v1, "greeting-1.0.jar");
		jar(v2, "greeting-2.0.jar");
		greeting("greeting-2.0.jar", "2.0", 1, 1);
		scans();
		assertEquals("v2:jar:Test:1", request());

		// back to the older jar: only with allowDowngrade
		Map<String, String> rollback = new LinkedHashMap<>(Map.of("jar", "greeting-1.0.jar", "domain", "greeting", "className", POD_CLASS, "version", "1.0"));
		properties("greeting", rollback);
		scans();
		assertEquals("v2:jar:Test:2", request());

		rollback.put("allowDowngrade", "true");
		properties("greeting", rollback);
		scans();
		assertEquals("v1:jar:Test:1", request());
		assertEquals("1.0", controller.getPodReplicationMap().get("greeting").podConfiguration().versionNumber());

		// only allowDowngrade changed back: nothing is deployed again (the same jar stays loaded)
		PodJar jar = controller.jar("greeting");
		rollback.put("allowDowngrade", "false");
		properties("greeting", rollback);
		scans();
		assertSame(jar, controller.jar("greeting"));
	}

	@Test(timeout=10000)
	public void test_invalid_and_duplicate() throws Exception {
		jar(v1, "greeting.jar");
		// without className: not deployed (reported once), deployed after the file has been corrected
		properties("greeting", Map.of("jar", "greeting.jar", "domain", "greeting"));
		scans();
		scans();
		assertNull(controller.jar("greeting"));
		greeting("greeting.jar", "1.0", 1, 1);
		scans();
		assertEquals("v1:jar:Test:1", request());
		PodJar jar = controller.jar("greeting");

		// a second properties file for the same domain: waits, the first one stays
		jar(v2, "copy.jar");
		properties("copy", Map.of("jar", "copy.jar", "domain", "greeting", "className", POD_CLASS, "version", "9.0"));
		scans();
		assertSame(jar, controller.jar("greeting"));
		assertEquals("1.0", controller.getPodReplicationMap().get("greeting").podConfiguration().versionNumber());

		// the first one removed: the domain is free, the waiting one is deployed (without a change of its own)
		Files.delete(deployments.resolve("greeting.properties"));
		deployer.scan(); // undeployed
		deployer.scan(); // the waiting one deployed
		assertEquals("9.0", controller.getPodReplicationMap().get("greeting").podConfiguration().versionNumber());
		assertEquals("v2:jar:Test:1", request());
	}

	@Test(timeout=10000)
	public void test_started() throws Exception {
		// scanning at intervals: the pod dropped into the directory is deployed by itself
		deployer.close();
		deployer = new LocalPodAutoDeployer(system, deployments, 20).start();
		jar(v1, "greeting.jar");
		Path file = greeting("greeting.jar", "1.0", 1, 1);
		while (controller.jar("greeting")==null)
			Thread.sleep(10);
		assertEquals("v1:jar:Test:1", request());

		Files.delete(file);
		while (controller.jar("greeting")!=null)
			Thread.sleep(10);
	}

	@Test(expected=IllegalStateException.class)
	public void test_without_jar_controller() {
		ActorSystem other = DefaultActorRuntime.create();
		try {
			new LocalPodAutoDeployer(other, deployments);
		}
		finally {
			other.shutdown(true);
		}
	}

	// two scans: the change is seen, then taken over
	protected void scans() {
		deployer.scan();
		deployer.scan();
	}

	// a jar copied into the deployment directory (complete at once, like a copy that has finished)
	protected Path jar(Path source, String name) throws Exception {
		Thread.sleep(20); // another modification time than before
		Path temp = Files.copy(source, deployments.resolve(name+".tmp"), StandardCopyOption.REPLACE_EXISTING);
		return Files.move(temp, deployments.resolve(name), StandardCopyOption.REPLACE_EXISTING);
	}

	protected Path greeting(String jar, String version, int minReplica, int maxReplica) throws Exception {
		Map<String, String> values = new LinkedHashMap<>();
		values.put("jar", jar);
		values.put("domain", "greeting");
		values.put("className", POD_CLASS);
		values.put("minReplica", String.valueOf(minReplica));
		values.put("maxReplica", String.valueOf(maxReplica));
		if (version!=null)
			values.put("version", version);
		return properties("greeting", values);
	}

	protected Path properties(String name, Map<String, String> values) throws Exception {
		Thread.sleep(20); // another modification time than before
		StringBuilder content = new StringBuilder();
		values.forEach((key, value) -> content.append(key).append('=').append(value).append('\n'));
		return Files.writeString(deployments.resolve(name+".properties"), content);
	}

	protected int pods() {
		Queue<ActorId> queue = ((InternalActorSystem)system).getPodDomains().get("greeting");
		return queue!=null ? queue.size() : 0;
	}

	protected String request() throws InterruptedException {
		system.sendViaAlias(ActorMessage.create("Test", 0, client, null), "greeting");
		String result = replies.poll(5, TimeUnit.SECONDS);
		assertNotNull("no reply", result);
		return result;
	}
}
