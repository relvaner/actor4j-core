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

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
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

public class LocalJarPodReplicationControllerTest {
	@ClassRule
	public static final TemporaryFolder folder = new TemporaryFolder();

	static Path v1, v2, other, privateConstructor, missingClass, failing, context, work;

	protected ActorSystem system;
	protected LocalJarPodReplicationController controller;
	protected ActorId client;
	protected BlockingQueue<String> replies;

	@BeforeClass
	public static void buildJars() throws Exception {
		Path dir = folder.getRoot().toPath();
		v1 = PodJars.build(dir, "greeting-v1", "v1", "greeting");
		v2 = PodJars.build(dir, "greeting-v2", "v2", "greeting");
		// the same class names as greeting, another domain
		other = PodJars.build(dir, "other", "v1", "other");
		work = dir.resolve("work");
		privateConstructor = PodJars.build(dir, "private", Map.of("example/pod/PrivatePod.java", """
			package example.pod;
			public class PrivatePod extends io.actor4j.core.pods.functions.FunctionPod {
				private PrivatePod() {
				}
				public io.actor4j.core.pods.functions.PodFunction createFunction(io.actor4j.core.actors.ActorRef host, io.actor4j.core.pods.PodContext context) {
					return null;
				}
				public String domain() {
					return "greeting";
				}
			}
			"""), null);
		// a constructor with a class that is missing in the jar
		missingClass = PodJars.build(dir, "missing", Map.of(
			"example/pod/Missing.java", "package example.pod; public class Missing {}",
			"example/pod/MissingPod.java", """
			package example.pod;
			public class MissingPod extends io.actor4j.core.pods.functions.FunctionPod {
				public MissingPod() {
				}
				public MissingPod(Missing missing) {
				}
				public io.actor4j.core.pods.functions.PodFunction createFunction(io.actor4j.core.actors.ActorRef host, io.actor4j.core.pods.PodContext context) {
					return null;
				}
				public String domain() {
					return "greeting";
				}
			}
			"""), "example/pod/Missing.class");
		// reports whether its classes are visible via the context class loader (in preStart and in receive)
		context = PodJars.build(dir, "context", Map.of("example/pod/ContextPod.java", """
			package example.pod;
			public class ContextPod extends io.actor4j.core.pods.functions.FunctionPod {
				static boolean visible() {
					try {
						Class.forName("example.pod.ContextPod", false, Thread.currentThread().getContextClassLoader());
						return true;
					}
					catch (ClassNotFoundException e) {
						return false;
					}
				}
				public io.actor4j.core.pods.functions.PodFunction createFunction(io.actor4j.core.actors.ActorRef host, io.actor4j.core.pods.PodContext context) {
					boolean inPreStart = visible(); // createFunction is called in preStart
					return new io.actor4j.core.pods.functions.PodFunction(host, context) {
						public io.actor4j.core.utils.Reply handle(io.actor4j.core.messages.ActorMessage<?> message, java.util.UUID interaction, boolean replyAllowed) {
							return io.actor4j.core.utils.Reply.of("preStart="+inPreStart+",receive="+visible(), 42);
						}
					};
				}
				public String domain() {
					return "context";
				}
			}
			"""), null);
		// a factory that fails from the third pod on (the first one is the probe)
		failing = PodJars.build(dir, "failing", Map.of("example/pod/FailingFactory.java", """
			package example.pod;
			import java.util.concurrent.atomic.AtomicInteger;
			public class FailingFactory implements io.actor4j.core.pods.PodFactory {
				final AtomicInteger created = new AtomicInteger();
				public io.actor4j.core.pods.Pod create() {
					if (created.incrementAndGet()>2)
						throw new IllegalStateException("broken");
					return new io.actor4j.core.pods.functions.FunctionPod() {
						public io.actor4j.core.pods.functions.PodFunction createFunction(io.actor4j.core.actors.ActorRef host, io.actor4j.core.pods.PodContext context) {
							return new io.actor4j.core.pods.functions.PodFunction(host, context) {
								public io.actor4j.core.utils.Reply handle(io.actor4j.core.messages.ActorMessage<?> message, java.util.UUID interaction, boolean replyAllowed) {
									return io.actor4j.core.utils.Reply.of("failing", 42);
								}
							};
						}
						public String domain() {
							return "greeting";
						}
					};
				}
			}
			"""), null);
	}

	@Before
	public void before() {
		system = DefaultActorRuntime.create();
		((InternalActorSystem)system).setRuntimeConfig(ActorRuntimeConfig.builder()
			.podReplicationControllerFactory(LocalJarPodReplicationController.factory(work))
			.build());
		controller = (LocalJarPodReplicationController)((InternalActorSystem)system).getPodReplicationController();

		replies = new LinkedBlockingQueue<>();
		client = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				replies.add(message.valueAsString());
			}
		});
	}

	@After
	public void after() {
		system.shutdownWithActors(true);
	}

	@Test(timeout=10000)
	public void test_deploy() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();

		// the library of the jar, not the one on the class path of the application (child-first)
		assertEquals("v1:jar:Test:1", request("greeting"));
		assertEquals("application", example.lib.Library.origin());
		// the pod class is only visible inside its jar
		assertThrows(ClassNotFoundException.class, () -> Class.forName(POD_CLASS));

		PodJar jar = controller.jar("greeting");
		assertEquals(jar.loader(), jar.factory().create().getClass().getClassLoader());
		assertTrue(controller.getPodReplicationMap().get("greeting").hasJarFile());
	}

	@Test(timeout=10000)
	public void test_isolation() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.deployPods(other.toFile(), new PodConfiguration("other", POD_CLASS));
		system.start();

		// the same class in two jars: two classes, each with its own static state
		assertEquals("v1:jar:a:1", request("greeting", "a"));
		assertEquals("v1:jar:b:2", request("greeting", "b"));
		assertEquals("v1:jar:c:1", request("other", "c"));

		Class<?> greeting = controller.jar("greeting").factory().create().getClass();
		Class<?> otherClass = controller.jar("other").factory().create().getClass();
		assertEquals(greeting.getName(), otherClass.getName());
		assertNotSame(greeting, otherClass);
	}

	@Test(timeout=10000)
	public void test_update() throws Exception {
		// the jar is replaced in place: possible, since the pods run from a copy
		Path file = folder.getRoot().toPath().resolve("greeting.jar");
		Files.copy(v1, file, StandardCopyOption.REPLACE_EXISTING);
		system.deployPods(file.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();
		assertEquals("v1:jar:Test:1", request("greeting"));

		PodJar old = controller.jar("greeting");
		Files.copy(v2, file, StandardCopyOption.REPLACE_EXISTING);
		((InternalActorSystem)system).getPodReplicationController().updatePods(file.toFile(), new PodConfiguration("greeting", POD_CLASS));

		// without interruption: every request is answered, first by the old pods, after the handover by the new ones
		// (new class loader: the count starts again)
		String reply;
		do
			reply = request("greeting");
		while (reply.startsWith("v1"));
		assertEquals("v2:jar:Test:1", reply);
		assertNotSame(old, controller.jar("greeting"));

		// the old jar is closed as soon as its pods have stopped
		await(old::isClosed);
		assertTrue(controller.retired().isEmpty());
	}

	@Test(timeout=10000)
	public void test_update_failed() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();
		assertEquals("v1:jar:Test:1", request("greeting"));

		// a class that is not in the jar: the old version keeps running
		controller.updatePods(v2.toFile(), new PodConfiguration("greeting", "example.pod.Missing"));
		assertEquals("v1:jar:Test:2", request("greeting"));
		assertFalse(controller.jar("greeting").isClosed());
	}

	@Test(timeout=10000)
	public void test_update_not_higher() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS, 1, 1, "2.0"));
		system.start();
		PodJar jar = controller.jar("greeting");

		// with a version number not higher: not loaded at all, the old version keeps running
		controller.updatePods(v2.toFile(), new PodConfiguration("greeting", POD_CLASS, 1, 1, "1.9"));
		assertSame(jar, controller.jar("greeting"));
		assertEquals("v1:jar:Test:1", request("greeting"));
	}

	@Test(timeout=10000)
	public void test_undeploy() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();
		assertEquals("v1:jar:Test:1", request("greeting"));

		PodJar jar = controller.jar("greeting");
		system.undeployPods("greeting");
		assertNull(controller.jar("greeting"));
		await(jar::isClosed);
	}

	@Test(timeout=10000)
	public void test_increase_and_decrease() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS, 1, 3));
		system.start();
		assertEquals(1, pods("greeting"));

		controller.increasePods("greeting", null, 2);
		assertEquals(3, pods("greeting"));
		controller.decreasePods("greeting", null, 1);
		assertEquals(2, pods("greeting"));
		// still the current version: the jar stays open
		assertFalse(controller.jar("greeting").isClosed());
	}

	@Test
	public void test_invalid() {
		// class not in the jar, class name missing, file missing: nothing deployed
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", "example.pod.Missing"));
		system.deployPods(v1.toFile(), new PodConfiguration("lib", "example.lib.Library"));
		system.deployPods(v1.toFile(), new PodConfiguration("app", LocalJarPodReplicationControllerTest.class.getName()));
		system.deployPods(new File(folder.getRoot(), "missing.jar"), new PodConfiguration("missing", POD_CLASS));

		assertTrue(controller.getPodReplicationMap().isEmpty());
		assertNull(controller.jar("greeting"));
		assertNull(((InternalActorSystem)system).getPodDomains().get("greeting"));
	}

	@Test(timeout=10000)
	public void test_deploy_twice() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();
		PodJar jar = controller.jar("greeting");

		// an existing domain is not deployed again (two versions side by side): updatePods
		system.deployPods(v2.toFile(), new PodConfiguration("greeting", POD_CLASS));
		assertSame(jar, controller.jar("greeting"));
		assertEquals(1, pods("greeting"));
		assertEquals("v1:jar:Test:1", request("greeting"));
	}

	@Test
	public void test_probe() throws Exception {
		// not creatable, a class of a constructor missing, another domain than the pods: rejected on loading
		system.deployPods(privateConstructor.toFile(), new PodConfiguration("greeting", "example.pod.PrivatePod"));
		system.deployPods(missingClass.toFile(), new PodConfiguration("greeting", "example.pod.MissingPod"));
		system.deployPods(v1.toFile(), new PodConfiguration("other", POD_CLASS));

		assertTrue(controller.getPodReplicationMap().isEmpty());
		assertNull(controller.jar("greeting"));
		assertNull(controller.jar("other"));
		// the copies are deleted again
		assertEquals(0, copies());
	}

	@Test(timeout=10000)
	public void test_deploy_failure() throws Exception {
		system.start();
		// the probe and the first pod work, the second pod fails
		system.deployPods(failing.toFile(), new PodConfiguration("greeting", "example.pod.FailingFactory", 2, 2));

		// nothing of the domain stays: the first pod is stopped, the jar closed after it
		assertTrue(controller.getPodReplicationMap().isEmpty());
		assertNull(controller.jar("greeting"));
		assertNull(((InternalActorSystem)system).getPodDomains().get("greeting"));
		await(() -> copies()==0);
	}

	@Test(timeout=10000)
	public void test_update_failure() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();
		assertEquals("v1:jar:Test:1", request("greeting"));
		PodJar jar = controller.jar("greeting");

		// fails with the second new pod: rolled back, the old pods keep running
		controller.updatePods(failing.toFile(), new PodConfiguration("greeting", "example.pod.FailingFactory", 2, 2));
		assertSame(jar, controller.jar("greeting"));
		assertEquals(POD_CLASS, controller.getPodReplicationMap().get("greeting").podConfiguration().className());
		assertEquals(1, pods("greeting"));
		// the new pod deployed before the failure is stopped (not reachable any more), its jar closed
		await(() -> copies()==1);
		for (int i=2; i<=10; i++)
			assertEquals("v1:jar:Test:"+i, request("greeting"));
	}

	@Test(timeout=10000)
	public void test_update_failure_without_interruption() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();
		assertEquals("v1:jar:Test:1", request("greeting"));

		// requests from another thread while an update fails and is rolled back: every one is answered (by the old
		// pod, or by the new one of the failing jar while it was reachable)
		AtomicBoolean sending = new AtomicBoolean(true);
		AtomicInteger sent = new AtomicInteger();
		Thread sender = Thread.ofPlatform().start(() -> {
			// about 100 requests per millisecond (a few thousand in all)
			while (sending.get()) {
				system.sendViaAlias(ActorMessage.create("Test", 0, client, null), "greeting");
				if (sent.incrementAndGet()%100==0)
					try {
						Thread.sleep(1);
					}
					catch (InterruptedException e) {
						return;
					}
			}
		});
		Thread.sleep(20);
		controller.updatePods(failing.toFile(), new PodConfiguration("greeting", "example.pod.FailingFactory", 2, 2));
		Thread.sleep(20);
		sending.set(false);
		sender.join();

		long deadline = System.currentTimeMillis()+5000;
		while (replies.size()<sent.get() && System.currentTimeMillis()<deadline)
			Thread.sleep(10);
		assertEquals("lost", sent.get(), replies.size());
		replies.clear();
		assertEquals(1, pods("greeting"));
		assertTrue(request("greeting").startsWith("v1:"));
	}

	@Test(timeout=10000)
	public void test_context_class_loader() throws Exception {
		// deployed before the start (preStart on start) and after it (preStart on deployment)
		system.deployPods(context.toFile(), new PodConfiguration("context", "example.pod.ContextPod"));
		system.start();
		assertEquals("preStart=true,receive=true", request("context"));
		controller.undeployPods("context");
		await(() -> pods("context")==0 && controller.retired().isEmpty());
		system.deployPods(context.toFile(), new PodConfiguration("context", "example.pod.ContextPod"));
		assertEquals("preStart=true,receive=true", request("context"));

		// the thread is not changed for others: the class is not visible outside of the pod
		assertThrows(ClassNotFoundException.class, () -> Class.forName("example.pod.ContextPod", false, Thread.currentThread().getContextClassLoader()));
	}

	@Test
	public void test_shutdown_closes_all() throws Exception {
		system.deployPods(v1.toFile(), new PodConfiguration("greeting", POD_CLASS));
		system.start();
		PodJar jar = controller.jar("greeting");
		// the copy in the subdirectory of this JVM
		Path directory = controller.workDirectory().directory();
		assertEquals(work.resolve(String.valueOf(ProcessHandle.current().pid())), directory);
		assertEquals(1, copies());

		system.shutdownWithActors(true);
		assertTrue(jar.isClosed());
		assertTrue(jar.isCopyDeleted());
		// all copies deleted, the directory too
		assertFalse(Files.exists(directory));
	}

	protected String request(String domain) throws InterruptedException {
		return request(domain, "Test");
	}

	protected String request(String domain, String value) throws InterruptedException {
		system.sendViaAlias(ActorMessage.create(value, 0, client, null), domain);
		String result = replies.poll(5, TimeUnit.SECONDS);
		assertNotNull("no reply from "+domain, result);
		return result;
	}

	// the copies of the jars in the work directory
	protected long copies() {
		Path directory = controller.workDirectory().directory();
		if (!Files.isDirectory(directory))
			return 0;
		try (var files = Files.list(directory)) {
			return files.filter(path -> path.toString().endsWith(".jar")).count();
		}
		catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	protected int pods(String domain) {
		var queue = ((InternalActorSystem)system).getPodDomains().get(domain);
		return queue!=null ? queue.size() : 0;
	}

	protected static void await(BooleanSupplier condition) throws InterruptedException {
		while (!condition.getAsBoolean())
			Thread.sleep(10);
	}
}
