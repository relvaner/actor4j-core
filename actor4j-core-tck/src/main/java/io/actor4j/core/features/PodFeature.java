/*
 * Copyright (c) 2015-2020, David A. Bauer. All rights reserved.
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
package io.actor4j.core.features;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Before;
import org.junit.Ignore;
import org.junit.Test;

import io.actor4j.core.ActorService;
import io.actor4j.core.ActorSystem;
import io.actor4j.core.actors.Actor;
import io.actor4j.core.actors.ActorRef;
import io.actor4j.core.config.ActorSystemConfig;
import io.actor4j.core.features.pod.ExampleDefaultActorPod;
import io.actor4j.core.features.pod.ExampleDefaultRemoteActorPod;
import io.actor4j.core.features.pod.ExampleDefaultRemoteShardActorPod;
import io.actor4j.core.features.pod.ExampleDefaultShardActorPod;
import io.actor4j.core.features.pod.ExampleFailureFunctionPod;
import io.actor4j.core.features.pod.ExampleFailureRemoteFunctionPod;
import io.actor4j.core.features.pod.ExampleReplicationWithActorPod;
import io.actor4j.core.features.pod.ExampleReplicationWithFunctionPod;
import io.actor4j.core.features.pod.ExampleReplicationWithRemoteActorPodWithRequest;
import io.actor4j.core.features.pod.ExampleReplicationWithRemoteFunctionPod;
import io.actor4j.core.features.pod.ExampleShardingWithActorPod;
import io.actor4j.core.id.ActorId;
import io.actor4j.core.id.GlobalId;
import io.actor4j.core.messages.ActorMessage;
import io.actor4j.core.pods.PodConfiguration;
import io.actor4j.core.pods.PodContext;
import io.actor4j.core.pods.PodDeployment;
import io.actor4j.core.pods.PodFactory;
import io.actor4j.core.pods.RemotePodMessage;
import io.actor4j.core.pods.RemotePodMessageDTO;
import io.actor4j.core.pods.functions.FunctionPod;
import io.actor4j.core.pods.functions.PodFunction;
import io.actor4j.core.pods.utils.PodRequestMethod;
import io.actor4j.core.pods.utils.PodStatus;
import io.actor4j.core.runtime.InternalActorSystem;
import io.actor4j.core.runtime.config.ActorRuntimeConfig;
import io.actor4j.core.runtime.config.InternalServerCallback;
import io.actor4j.core.runtime.config.InternalServerRequest;
import io.actor4j.core.runtime.pods.PodReplicationController;
import io.actor4j.core.utils.Reply;
import io.actor4j.core.utils.ActorGroupSet;

import static io.actor4j.core.logging.ActorLogger.*;
import static org.junit.Assert.*;

public class PodFeature {
	protected ActorSystem system;

	@Before
	public void before() {
		system = ActorSystem.create(AllFeaturesTest.factory(), ActorSystemConfig.builder().serverMode().build());
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleReplicationWithActorPod() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleReplicationWithActorPod(), 
				new PodConfiguration("ExampleReplicationWithActorPod", ExampleReplicationWithActorPod.class.getName(), 1, 1));
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleReplicationWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				testDone.countDown();
			}
		});
		system.start();
		system.sendViaAlias(ActorMessage.create("Test", 0, client, null), "ExampleReplicationWithActorPod");
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}
		
	@Test(timeout=5000)
	public void test_factory_ExampleReplicationWithActorPod_more() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleReplicationWithActorPod(), 
				new PodConfiguration("ExampleReplicationWithActorPod", ExampleReplicationWithActorPod.class.getName(), 3, 3));
		
		ActorId client = system.addActor(() -> new Actor() {
			protected Set<ActorId> handlers;
			
			@Override
			public void preStart() {
				handlers = new HashSet<>();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleReplicationWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				handlers.add(message.source());
				if (handlers.size()==3)
					testDone.countDown();
			}
		});
		ActorId starter = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				List<ActorId> handlers = ((InternalActorSystem)system).getActorsFromAlias("ExampleReplicationWithActorPod");
				system.broadcast(ActorMessage.create("Test", 0, client, null), new ActorGroupSet(handlers));
			}
		});
		system.start();
		system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), starter));
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleReplicationWithActorPod_more_undeploy() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleReplicationWithActorPod(), 
				new PodConfiguration("ExampleReplicationWithActorPod", ExampleReplicationWithActorPod.class.getName(), 3, 3));
		
		ActorId client = system.addActor(() -> new Actor() {
			protected Set<ActorId> handlers;
			
			@Override
			public void preStart() {
				handlers = new HashSet<>();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleReplicationWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				handlers.add(message.source());
				if (handlers.size()==3)
					testDone.countDown();
			}
		});
		ActorId starter = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				List<ActorId> handlers = ((InternalActorSystem)system).getActorsFromAlias("ExampleReplicationWithActorPod");
				system.broadcast(ActorMessage.create("Test", 0, client, null), new ActorGroupSet(handlers));
			}
		});
		system.start();
		system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), starter));
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		
		CountDownLatch testDone2 = new CountDownLatch(1);
		CountDownLatch testDone3 = new CountDownLatch(1);
		
		system.addActor(() -> new Actor() {
			protected Set<ActorId> pods_precondition = new HashSet<>();
			protected Set<ActorId> pods_postcondition = new HashSet<>();
			
			@Override
			public void preStart() {
				Queue<ActorId> queue = ((InternalActorSystem)system).getPodDomains().get("ExampleReplicationWithActorPod");
				Iterator<ActorId> iterator = queue.iterator();
				while (iterator.hasNext()) {
					ActorId pod = iterator.next();
					pods_precondition.add(pod);
					watch(pod);
				}
				testDone2.countDown();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				if (message.tag()==TERMINATED)
					pods_postcondition.add(message.source());
				
				if (pods_postcondition.size()==3) {
					assertEquals(pods_precondition.size(), 3);
					assertEquals(pods_precondition, pods_postcondition);
					testDone3.countDown();
				}
			}
		});
		
		try {
			testDone2.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		
		system.undeployPods("ExampleReplicationWithActorPod");
		
		try {
			testDone3.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
	
		
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleReplicationWithRemoteActorPodWithRequest() {
		CountDownLatch testDone = new CountDownLatch(2);
		
		system.deployPods(
				() -> new ExampleReplicationWithRemoteActorPodWithRequest(), 
				new PodConfiguration("ExampleReplicationWithRemoteActorPodWithRequest", ExampleReplicationWithRemoteActorPodWithRequest.class.getName(), 1, 1));
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleReplicationWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().equals("Hello Test!"));
				testDone.countDown();
			}
		});
		
		InternalServerRequest internalServerRequest = (msg, tag, source, interaction, params, pod) -> {
			if (interaction!=null) {
				RemotePodMessage remotePodMessage = new RemotePodMessage(new RemotePodMessageDTO("Hello "+msg.toString()+"!", 0, "ExampleReplicationWithRemoteActorPodWithRequest", false), source, null, true);
				system.send(ActorMessage.create(remotePodMessage, 0, system.SYSTEM_ID(), pod, interaction));
			}
			else {
				assertTrue(msg.toString().equals("Test Moin!"));
				testDone.countDown();
			}
		};
		ActorRuntimeConfig runtimeConfig = ActorRuntimeConfig.builder()
			.internalServerRequest(internalServerRequest)
			.build();
		
		((InternalActorSystem)system).setRuntimeConfig(runtimeConfig);
		system.start();
		
		system.sendViaAlias(ActorMessage.create("Test Moin!", PodRequestMethod.ACTION_1, client, null), "ExampleReplicationWithRemoteActorPodWithRequest");
		system.sendViaAlias(ActorMessage.create("Test", PodRequestMethod.ACTION_2, client, null, UUID.randomUUID()), "ExampleReplicationWithRemoteActorPodWithRequest");
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}
	
	//----------------------------------------------------------------------------------------------------------------------------------------------

	@Test(timeout=5000)
	public void test_updatePods_without_pods() {
		// the domain has no pods yet: the update deploys them (no NullPointerException)
		((InternalActorSystem)system).getPodReplicationController().updatePods(
				"ExampleReplicationWithFunctionPod",
				() -> new ExampleReplicationWithFunctionPod(),
				new PodConfiguration("ExampleReplicationWithFunctionPod", ExampleReplicationWithFunctionPod.class.getName(), 1, 1));

		Queue<ActorId> queue = ((InternalActorSystem)system).getPodDomains().get("ExampleReplicationWithFunctionPod");
		assertNotNull(queue);
		assertEquals(1, queue.size());
	}

	// function pods that answer every message, optionally slowly
	static PodFactory echoPods(String domain, long delayMs) {
		return () -> new FunctionPod() {
			@Override
			public PodFunction createFunction(ActorRef host, PodContext context) {
				return new PodFunction(host, context) {
					@Override
					public Reply handle(ActorMessage<?> message, UUID interaction, boolean replyAllowed) {
						if (delayMs>0)
							try {
								Thread.sleep(delayMs);
							}
							catch (InterruptedException e) {
								Thread.currentThread().interrupt();
							}
						return Reply.of(message.value(), 42);
					}
				};
			}
			
			@Override
			public String domain() {
				return domain;
			}
		};
	}
	
	@Test(timeout=10000)
	public void test_updatePods_without_interruption() throws InterruptedException {
		String domain = "EchoPod";
		PodConfiguration podConfiguration = new PodConfiguration(domain, FunctionPod.class.getName(), 2, 2);
		
		final int requests = 500;
		CountDownLatch replies = new CountDownLatch(requests);
		// the old pods are slow: many requests are still waiting in front of their STOP
		system.deployPods(echoPods(domain, 1), podConfiguration);
		ActorId client = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				replies.countDown();
			}
		});
		system.start();
		
		// requests during the update: none gets lost (only the new pods in the alias, the old ones still answer what
		// has already been sent to them)
		for (int i=0; i<requests; i++) {
			system.sendViaAlias(ActorMessage.create("Test", 0, client, null), domain);
			if (i==requests/2)
				((InternalActorSystem)system).getPodReplicationController().updatePods(domain, echoPods(domain, 0), podConfiguration);
		}
		assertTrue("lost: "+replies.getCount(), replies.await(5, TimeUnit.SECONDS));
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=10000)
	public void test_updatePods_failed_without_interruption() throws InterruptedException {
		String domain = "EchoPod";
		PodConfiguration podConfiguration = new PodConfiguration(domain, FunctionPod.class.getName(), 2, 2);
		
		AtomicInteger replies = new AtomicInteger();
		// the old pods are slow: many requests are still waiting while the update fails
		system.deployPods(echoPods(domain, 1), podConfiguration);
		ActorId client = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				replies.incrementAndGet();
			}
		});
		system.start();
		
		// requests during an update that fails with the second new pod (rolled back): none gets lost, neither
		// with the old pods nor with the new pod that was reachable for a short time
		PodFactory echo = echoPods(domain, 0);
		AtomicInteger created = new AtomicInteger();
		PodFactory failing = () -> {
			if (created.incrementAndGet()>1)
				throw new IllegalStateException("broken");
			return echo.create();
		};
		final int requests = 500;
		for (int i=0; i<requests; i++) {
			system.sendViaAlias(ActorMessage.create("Test", 0, client, null), domain);
			if (i==requests/2)
				((InternalActorSystem)system).getPodReplicationController().updatePods(domain, failing, podConfiguration);
		}
		long deadline = System.currentTimeMillis()+5000;
		while (replies.get()<requests && System.currentTimeMillis()<deadline)
			Thread.sleep(10);
		assertEquals("lost", requests, replies.get());
		// rolled back: the old pods are left
		assertEquals(2, ((InternalActorSystem)system).getPodDomains().get(domain).size());
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=10000)
	public void test_deployPods_sharded_while_running() throws InterruptedException {
		String domain = "ExampleDefaultShardActorPod";
		AtomicInteger replies = new AtomicInteger();
		ActorId client = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				replies.incrementAndGet();
			}
		});
		system.start();
		
		// requests from another thread while the shards are deployed one after another: as soon as the domain is
		// reachable, every request is answered (no shard proxy forwards to a shard that does not exist yet)
		InternalActorSystem internal = (InternalActorSystem)system;
		AtomicBoolean sending = new AtomicBoolean(true);
		AtomicInteger sent = new AtomicInteger();
		Thread sender = Thread.ofPlatform().start(() -> {
			for (int i=0; sending.get(); i++) {
				ActorId dest = internal.internal_resolveAlias(domain);
				if (dest!=null) {
					system.send(ActorMessage.create("v"+i, 0, client, dest));
					sent.incrementAndGet();
				}
				if (i%100==0)
					try {
						Thread.sleep(1);
					}
					catch (InterruptedException e) {
						return;
					}
			}
		});
		Thread.sleep(10);
		system.deployPods(() -> new ExampleDefaultShardActorPod(), new PodConfiguration(domain, ExampleDefaultShardActorPod.class.getName(), 3, 1, 1));
		Thread.sleep(30);
		sending.set(false);
		sender.join();
		
		long deadline = System.currentTimeMillis()+5000;
		while (replies.get()<sent.get() && System.currentTimeMillis()<deadline)
			Thread.sleep(10);
		assertTrue(sent.get()>0);
		assertEquals("lost", sent.get(), replies.get());
		system.shutdownWithActors(true);
	}
	
	@Ignore("open: StopProtocol stops the children via the directive queue, before their queued messages")
	@Test(timeout=10000)
	public void test_updatePods_sharded_without_interruption() throws InterruptedException {
		String domain = "ExampleDefaultShardActorPod";
		PodConfiguration podConfiguration = new PodConfiguration(domain, ExampleDefaultShardActorPod.class.getName(), 3, 1, 1);
		
		final int requests = 500;
		CountDownLatch replies = new CountDownLatch(requests);
		system.deployPods(() -> new ExampleDefaultShardActorPod(), podConfiguration);
		ActorId client = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				replies.countDown();
			}
		});
		system.start();
		
		// the aliases are held by the children (shard proxies, handlers): they are handed over too
		for (int i=0; i<requests; i++) {
			system.sendViaAlias(ActorMessage.create("v"+i, 0, client, null), domain);
			if (i==requests/2)
				((InternalActorSystem)system).getPodReplicationController().updatePods(domain, () -> new ExampleDefaultShardActorPod(), podConfiguration);
		}
		assertTrue("lost: "+replies.getCount(), replies.await(5, TimeUnit.SECONDS));
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=5000)
	public void test_updatePods_versionNumber() {
		String domain = "ExampleReplicationWithFunctionPod";
		String className = ExampleReplicationWithFunctionPod.class.getName();
		PodFactory factory = () -> new ExampleReplicationWithFunctionPod();
		PodReplicationController controller = ((InternalActorSystem)system).getPodReplicationController();
		
		// without a version number so far: the update with one starts the versioning
		system.deployPods(factory, new PodConfiguration(domain, className, 1, 1));
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1, "1.0"));
		assertEquals("1.0", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());
		// lower or equal: not updated, the running version stays
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1, "0.9"));
		assertEquals("1.0", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1, "1.0"));
		assertEquals("1.0", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());
		// higher (numerically: 1.10 > 1.9 > 1.0)
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1, "1.9"));
		assertEquals("1.9", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1, "1.10"));
		assertEquals("1.10", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());
		// versioned so far, the new one without a version number: not updated
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1));
		assertEquals("1.10", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());

		// back to an older version (rollback): only with allowDowngrade
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1, "1.9"), false);
		assertEquals("1.10", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());
		controller.updatePods(domain, factory, new PodConfiguration(domain, className, 1, 1, "1.9"), true);
		assertEquals("1.9", controller.getPodReplicationMap().get(domain).podConfiguration().versionNumber());
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleReplicationWithFunctionPod() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleReplicationWithFunctionPod(), 
				new PodConfiguration("ExampleReplicationWithFunctionPod", ExampleReplicationWithFunctionPod.class.getName(), 1, 1));
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleReplicationWithFunctionPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				testDone.countDown();
			}
		});
		system.start();
		
		system.sendViaAlias(ActorMessage.create("Test", 0, client, null), "ExampleReplicationWithFunctionPod");
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleReplicationWithFunctionPod_more() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleReplicationWithFunctionPod(), 
				new PodConfiguration("ExampleReplicationWithFunctionPod", ExampleReplicationWithFunctionPod.class.getName(), 3, 3));
		
		ActorId client = system.addActor(() -> new Actor() {
			protected Set<ActorId> handlers;
			
			@Override
			public void preStart() {
				handlers = new HashSet<>();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleReplicationWithFunctionPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				handlers.add(message.source());
				if (handlers.size()==3)
					testDone.countDown();
			}
		});
		ActorId starter = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				List<ActorId> handlers = ((InternalActorSystem)system).getActorsFromAlias("ExampleReplicationWithFunctionPod");
				system.broadcast(ActorMessage.create("Test", 0, client, null), new ActorGroupSet(handlers));
			}
		});
		system.start();
		system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), starter));
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleReplicationWithRemoteFunctionPod_and_ExampleReplicationWithFunctionPod() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleReplicationWithFunctionPod(), 
				new PodConfiguration("ExampleReplicationWithFunctionPod", ExampleReplicationWithFunctionPod.class.getName(), 1, 1));
		system.deployPods(
				() -> new ExampleReplicationWithRemoteFunctionPod(), 
				new PodConfiguration("ExampleReplicationWithRemoteFunctionPod", ExampleReplicationWithRemoteFunctionPod.class.getName(), 1, 1));
		
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void preStart() {
				expose();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleReplicationWithRemoteFunctionPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				testDone.countDown();
			}
		});
		
		InternalServerCallback internalServerCallback = (replyTo, result, tag)
			-> ((ActorService)system).sendAsServer(ActorMessage.create(result, tag, system.SYSTEM_ID(), GlobalId.of((String)replyTo)));
		ActorRuntimeConfig runtimeConfig = ActorRuntimeConfig.builder()
			.internalServerCallback(internalServerCallback)
			.build();
			
		((InternalActorSystem)system).setRuntimeConfig(runtimeConfig);
		system.start();
		
		RemotePodMessage remotePodMessage = new RemotePodMessage(new RemotePodMessageDTO("Test", 0, "ExampleReplicationWithRemoteFunctionPod", true), client.globalId().toString(), null);
		system.sendViaAlias(ActorMessage.create(remotePodMessage, 0, system.SYSTEM_ID(), null), "ExampleReplicationWithRemoteFunctionPod");
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleFailureFunctionPod() {
		CountDownLatch testDone = new CountDownLatch(3);
		Map<Object, Integer> tags = new ConcurrentHashMap<>();

		system.deployPods(
				() -> new ExampleFailureFunctionPod(),
				new PodConfiguration("ExampleFailureFunctionPod", ExampleFailureFunctionPod.class.getName(), 1, 1));
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s', %d) from ExampleFailureFunctionPod", message.value(), message.tag()));
				// locally the Throwable stays the value
				tags.put(message.value() instanceof IllegalStateException e ? e.getMessage() : message.value(), message.tag());
				testDone.countDown();
			}
		});
		system.start();

		system.sendViaAlias(ActorMessage.create("ok", 0, client, null), "ExampleFailureFunctionPod");
		system.sendViaAlias(ActorMessage.create("fail", 0, client, null), "ExampleFailureFunctionPod");
		system.sendViaAlias(ActorMessage.create("throw", 0, client, null), "ExampleFailureFunctionPod");

		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);

		assertEquals(Integer.valueOf(PodStatus.OK), tags.get("OK"));
		assertEquals(Integer.valueOf(PodStatus.BAD_REQUEST), tags.get("Invalid request"));
		assertEquals(Integer.valueOf(PodStatus.INTERNAL_SERVER_ERROR), tags.get("Function failed"));
	}

	@Test(timeout=5000)
	public void test_factory_ExampleFailureRemoteFunctionPod() {
		CountDownLatch testDone = new CountDownLatch(3);
		Map<Object, Integer> tags = new ConcurrentHashMap<>();

		system.deployPods(
				() -> new ExampleFailureRemoteFunctionPod(),
				new PodConfiguration("ExampleFailureRemoteFunctionPod", ExampleFailureRemoteFunctionPod.class.getName(), 1, 1));
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void preStart() {
				expose();
			}

			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s', %d) from ExampleFailureRemoteFunctionPod", message.value(), message.tag()));
				// remotely only the message of the Throwable is sent
				tags.put(message.value(), message.tag());
				testDone.countDown();
			}
		});

		InternalServerCallback internalServerCallback = (replyTo, result, tag)
			-> ((ActorService)system).sendAsServer(ActorMessage.create(result, tag, system.SYSTEM_ID(), GlobalId.of((String)replyTo)));
		((InternalActorSystem)system).setRuntimeConfig(ActorRuntimeConfig.builder().internalServerCallback(internalServerCallback).build());
		system.start();

		for (String payload : List.of("ok", "fail", "throw")) {
			RemotePodMessage remotePodMessage = new RemotePodMessage(new RemotePodMessageDTO(payload, 0, "ExampleFailureRemoteFunctionPod", true), client.globalId().toString(), null);
			system.sendViaAlias(ActorMessage.create(remotePodMessage, 0, system.SYSTEM_ID(), null), "ExampleFailureRemoteFunctionPod");
		}

		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);

		assertEquals(Integer.valueOf(PodStatus.OK), tags.get("OK"));
		assertEquals(Integer.valueOf(PodStatus.BAD_REQUEST), tags.get("Invalid request"));
		assertEquals(Integer.valueOf(PodStatus.INTERNAL_SERVER_ERROR), tags.get("Function failed"));
	}

	//----------------------------------------------------------------------------------------------------------------------------------------------
	
	@Test(timeout=5000)
	public void test_factory_ExampleShardingWithActorPod() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleShardingWithActorPod(), 
				new PodConfiguration("ExampleShardingWithActorPod", ExampleShardingWithActorPod.class.getName(), 1, 1, 1));
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleShardingWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				testDone.countDown();
			}
		});
		system.start();
		
		system.sendViaAlias(ActorMessage.create("Test", 0, client, null), "ExampleShardingWithActorPod");
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}
	
	@Test(timeout=5000)
	public void test_factory_ExampleShardingWithActorPod_more() {
		CountDownLatch testDone = new CountDownLatch(1);
		
		system.deployPods(
				() -> new ExampleShardingWithActorPod(), 
				new PodConfiguration("ExampleShardingWithActorPod", ExampleShardingWithActorPod.class.getName(), 3, 1, 1));
		
		ActorId client = system.addActor(() -> new Actor() {
			protected Set<ActorId> handlers;
			
			@Override
			public void preStart() {
				handlers = new HashSet<>();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleShardingWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				handlers.add(message.source());
				if (handlers.size()==1)
					testDone.countDown();
			}
		});
		ActorId starter = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				List<ActorId> handlers = ((InternalActorSystem)system).getActorsFromAlias("ExampleShardingWithActorPod");
				assertEquals(3, handlers.size());
				system.broadcast(ActorMessage.create("Test", 0, client, null), new ActorGroupSet(handlers));
			}
		});
		system.start();
		system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), starter));
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}	
		
	@Test(timeout=5000)
	public void test_factory_ExampleShardingWithActorPod_more_replicas() {
		CountDownLatch testDone = new CountDownLatch(3);
		
		system.deployPods(
				() -> new ExampleShardingWithActorPod(), 
				new PodConfiguration("ExampleShardingWithActorPod", ExampleShardingWithActorPod.class.getName(), 3, 3, 3));
		
		ActorId clientA = system.addActor(() -> new Actor() {
			protected Set<ActorId> handlers;
			
			@Override
			public void preStart() {
				handlers = new HashSet<>();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleShardingWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				assertTrue(message.valueAsString().contains("shardId:2"));
				handlers.add(message.source());
				if (handlers.size()==3)
					testDone.countDown();
			}
		});
		ActorId clientB = system.addActor(() -> new Actor() {
			protected Set<ActorId> handlers;
			
			@Override
			public void preStart() {
				handlers = new HashSet<>();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleShardingWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello Zzzz!"));
				assertTrue(message.valueAsString().contains("shardId:0"));
				handlers.add(message.source());
				if (handlers.size()==3)
					testDone.countDown();
			}
		});
		ActorId clientC = system.addActor(() -> new Actor() {
			protected Set<ActorId> handlers;
			
			@Override
			public void preStart() {
				handlers = new HashSet<>();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				logger().log(DEBUG, String.format("client received a message ('%s') from ExampleShardingWithActorPod", message.value()));
				
				assertEquals(42, message.tag());
				assertTrue(message.value()!=null);
				assertTrue(message.value() instanceof String);
				assertTrue(message.valueAsString().startsWith("Hello aaaa!"));
				assertTrue(message.valueAsString().contains("shardId:1"));
				handlers.add(message.source());
				if (handlers.size()==3)
					testDone.countDown();
			}
		});
		ActorId starter = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				List<ActorId> handlers = ((InternalActorSystem)system).getActorsFromAlias("ExampleShardingWithActorPod");
				assertEquals(3*3, handlers.size());
				system.broadcast(ActorMessage.create("Test", 0, clientA, null), new ActorGroupSet(handlers));
				system.broadcast(ActorMessage.create("Zzzz", 0, clientB, null), new ActorGroupSet(handlers));
				system.broadcast(ActorMessage.create("aaaa", 0, clientC, null), new ActorGroupSet(handlers));
			}
		});
		system.start();
		system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), starter));
		
		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}

	// value with negative hash code ("actor4j".hashCode() == -1161623701, % 3 == -1): shard id must stay in 0..n-1
	protected static final String NEGATIVE_HASH = "actor4j";

	protected void assertHello(PodFactory factory, PodConfiguration podConfiguration, String value) {
		CountDownLatch testDone = new CountDownLatch(1);

		system.deployPods(factory, podConfiguration);
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void receive(ActorMessage<?> message) {
				assertEquals(42, message.tag());
				assertTrue(message.valueAsString().startsWith("Hello "+value+"!"));
				testDone.countDown();
			}
		});
		system.start();
		system.sendViaAlias(ActorMessage.create(value, 0, client, null), podConfiguration.domain());

		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}

	@Test(timeout=5000)
	public void test_factory_ExampleDefaultActorPod() {
		assertHello(() -> new ExampleDefaultActorPod(), 
			new PodConfiguration("ExampleDefaultActorPod", ExampleDefaultActorPod.class.getName(), 1, 1), "Test");
	}

	@Test(timeout=5000)
	public void test_factory_ExampleDefaultShardActorPod() {
		assertHello(() -> new ExampleDefaultShardActorPod(), 
			new PodConfiguration("ExampleDefaultShardActorPod", ExampleDefaultShardActorPod.class.getName(), 3, 1, 1), NEGATIVE_HASH);
	}

	@Test(timeout=5000)
	public void test_factory_ExampleShardingWithActorPod_negative_hash() {
		assertHello(() -> new ExampleShardingWithActorPod(), 
			new PodConfiguration("ExampleShardingWithActorPod", ExampleShardingWithActorPod.class.getName(), 3, 1, 1), NEGATIVE_HASH);
	}

	// request from outside (RemotePodMessage), the answer goes back via InternalServerCallback
	protected void assertRemoteHello(PodFactory factory, PodConfiguration podConfiguration, String value) {
		CountDownLatch testDone = new CountDownLatch(1);

		system.deployPods(factory, podConfiguration);
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void preStart() {
				expose();
			}

			@Override
			public void receive(ActorMessage<?> message) {
				assertEquals(42, message.tag());
				assertTrue(message.valueAsString().startsWith("Hello "+value+"!"));
				testDone.countDown();
			}
		});

		InternalServerCallback internalServerCallback = (replyTo, result, tag)
			-> ((ActorService)system).sendAsServer(ActorMessage.create(result, tag, system.SYSTEM_ID(), GlobalId.of((String)replyTo)));
		((InternalActorSystem)system).setRuntimeConfig(ActorRuntimeConfig.builder().internalServerCallback(internalServerCallback).build());
		system.start();

		RemotePodMessage remotePodMessage = new RemotePodMessage(new RemotePodMessageDTO(value, 0, podConfiguration.domain(), true), client.globalId().toString(), null);
		system.sendViaAlias(ActorMessage.create(remotePodMessage, 0, system.SYSTEM_ID(), null), podConfiguration.domain());

		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		system.shutdownWithActors(true);
	}

	@Test(timeout=5000)
	public void test_factory_ExampleDefaultRemoteActorPod() {
		assertHello(() -> new ExampleDefaultRemoteActorPod(), 
			new PodConfiguration("ExampleDefaultRemoteActorPod", ExampleDefaultRemoteActorPod.class.getName(), 1, 1), "Test");
	}

	@Test(timeout=5000)
	public void test_factory_ExampleDefaultRemoteActorPod_remote() {
		assertRemoteHello(() -> new ExampleDefaultRemoteActorPod(), 
			new PodConfiguration("ExampleDefaultRemoteActorPod", ExampleDefaultRemoteActorPod.class.getName(), 1, 1), "Test");
	}

	@Test(timeout=5000)
	public void test_factory_ExampleDefaultRemoteShardActorPod_remote() {
		assertRemoteHello(() -> new ExampleDefaultRemoteShardActorPod(), 
			new PodConfiguration("ExampleDefaultRemoteShardActorPod", ExampleDefaultRemoteShardActorPod.class.getName(), 3, 1, 1), NEGATIVE_HASH);
	}

	// PodDeployment: domain and class name come from the pod (probe object), not from the user
	@Test(timeout=5000)
	public void test_deployPods_with_PodDeployment() {
		CountDownLatch testDone = new CountDownLatch(1);

		system.deployPods(() -> new ExampleDefaultActorPod(), new PodDeployment(3, 3));
		ActorId client = system.addActor(() -> new Actor(){
			@Override
			public void receive(ActorMessage<?> message) {
				assertEquals(42, message.tag());
				assertTrue(message.valueAsString().startsWith("Hello Test!"));
				testDone.countDown();
			}
		});
		ActorId starter = system.addActor(() -> new Actor() {
			@Override
			public void receive(ActorMessage<?> message) {
				// three replicas, the probe object is not registered
				assertEquals(3, ((InternalActorSystem)system).getActorsFromAlias("ExampleDefaultActorPod").size());
				system.sendViaAlias(ActorMessage.create("Test", 0, client, null), "ExampleDefaultActorPod");
			}
		});
		system.start();
		system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), starter));

		try {
			testDone.await();
		} catch (InterruptedException e) {
			e.printStackTrace();
		}
		PodConfiguration podConfiguration = ((InternalActorSystem)system).getPodReplicationController().getPodReplicationMap()
			.get("ExampleDefaultActorPod").podConfiguration();
		system.shutdownWithActors(true);

		assertEquals("ExampleDefaultActorPod", podConfiguration.domain());
		assertEquals(ExampleDefaultActorPod.class.getName(), podConfiguration.className());
		assertEquals(new PodDeployment(3, 3), podConfiguration.deployment());
	}

	@Test(timeout=5000)
	public void test_deployPods_with_default_deployment() {
		system.deployPods(() -> new ExampleDefaultActorPod());
		system.start();
		PodConfiguration podConfiguration = ((InternalActorSystem)system).getPodReplicationController().getPodReplicationMap()
			.get("ExampleDefaultActorPod").podConfiguration();
		system.shutdownWithActors(true);

		assertEquals(new PodDeployment(1, 1, 1, null), podConfiguration.deployment());
	}

	@Test
	public void test_PodConfiguration_and_PodDeployment() {
		PodDeployment deployment = new PodDeployment(2, 1, 3, "1.0");
		PodConfiguration podConfiguration = new PodConfiguration("domain", "className", deployment);

		assertEquals("domain", podConfiguration.domain());
		assertEquals("className", podConfiguration.className());
		assertEquals(2, podConfiguration.shardCount());
		assertEquals(1, podConfiguration.minReplica());
		assertEquals(3, podConfiguration.maxReplica());
		assertEquals("1.0", podConfiguration.versionNumber());
		assertEquals(deployment, podConfiguration.deployment());
		assertEquals(new PodDeployment(1, 1, 1, null), new PodDeployment());

		assertThrows(IllegalArgumentException.class, () -> new PodDeployment(0, 1, 1));		// shardCount < 1
		assertThrows(IllegalArgumentException.class, () -> new PodDeployment(3, 2));		// maxReplica < minReplica
		assertThrows(IllegalArgumentException.class, () -> new PodConfiguration("domain", "className", 0, 1));
	}
}
