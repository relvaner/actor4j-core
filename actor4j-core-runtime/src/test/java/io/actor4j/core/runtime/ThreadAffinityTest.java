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
package io.actor4j.core.runtime;

import static org.junit.Assert.*;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

import io.actor4j.core.ActorSystem;
import io.actor4j.core.DefaultActorRuntime;
import io.actor4j.core.actors.Actor;
import io.actor4j.core.config.ActorSystemConfig;
import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;

public class ThreadAffinityTest {
	@Test
	public void test_default_none() {
		assertSame(ActorThreadAffinity.NONE, ActorSystemConfig.create().threadAffinity());
		// not set: the runtime decides (hybrid: the rest of threadAffinity)
		assertSame(ActorThreadAffinity.DEFAULT, ActorSystemConfig.create().pooledThreadAffinity());
		assertNotSame(ActorThreadAffinity.NONE, ActorThreadAffinity.DEFAULT);
	}

	@Test
	public void test_copy() {
		ActorThreadAffinity bound = (index, threads) -> () -> {};
		ActorThreadAffinity pooled = (index, threads) -> () -> {};
		ActorSystemConfig config = ActorSystemConfig.builder().threadAffinity(bound).pooledThreadAffinity(pooled).build();
		ActorSystemConfig copy = ActorSystemConfig.builder(config).build();
		assertSame(bound, copy.threadAffinity());
		assertSame(pooled, copy.pooledThreadAffinity());
	}

	@Test(expected=NullPointerException.class)
	public void test_pooled_null() {
		ActorSystemConfig.builder().pooledThreadAffinity(null);
	}

	@Test(expected=NullPointerException.class)
	public void test_null() {
		ActorSystemConfig.builder().threadAffinity(null);
	}

	@Test(timeout=10000)
	public void test_acquire_and_release() throws InterruptedException {
		final int threads = 3;
		Set<Integer> indices = ConcurrentHashMap.newKeySet();
		Set<String> threadNames = ConcurrentHashMap.newKeySet();
		AtomicInteger wrongThreads = new AtomicInteger();
		AtomicInteger released = new AtomicInteger();

		ActorSystemConfig config = ActorSystemConfig.builder()
			.parallelism(threads)
			.threadAffinity((index, n) -> {
				indices.add(index);
				if (n!=threads)
					wrongThreads.incrementAndGet();
				// called by the actor thread itself
				threadNames.add(Thread.currentThread().getName());
				return () -> released.incrementAndGet();
			})
			.build();

		ActorSystem system = DefaultActorRuntime.create(config);
		processOneMessage(system);
		system.shutdownWithActors(true);

		assertEquals(Set.of(0, 1, 2), indices);
		assertEquals(0, wrongThreads.get());
		assertEquals(threads, threadNames.size());
		assertTrue(threadNames.stream().allMatch(name -> name.contains("-worker-thread-")));
		assertEquals(threads, released.get());
	}

	@Test(timeout=10000)
	public void test_failing_affinity() throws InterruptedException {
		// without a CPU the actor threads run unpinned
		ActorSystemConfig config = ActorSystemConfig.builder()
			.parallelism(2)
			.threadAffinity((index, n) -> { throw new IllegalStateException("no free CPU"); })
			.build();

		ActorSystem system = DefaultActorRuntime.create(config);
		processOneMessage(system);
		system.shutdownWithActors(true);
	}

	protected void processOneMessage(ActorSystem system) throws InterruptedException {
		CountDownLatch received = new CountDownLatch(1);
		ActorId actor = system.addActor(() -> new Actor("actor") {
			@Override
			public void receive(ActorMessage<?> message) {
				received.countDown();
			}
		});
		system.start();
		system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), actor));
		assertTrue(received.await(5, TimeUnit.SECONDS));
	}
}
