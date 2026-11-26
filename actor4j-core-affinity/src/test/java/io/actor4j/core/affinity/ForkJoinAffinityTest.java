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
package io.actor4j.core.affinity;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import java.util.BitSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

import io.actor4j.core.ActorSystem;
import io.actor4j.core.ClassicActorRuntime;
import io.actor4j.core.HybridActorRuntime;
import io.actor4j.core.actors.Actor;
import io.actor4j.core.actors.PooledActor;
import io.actor4j.core.config.ActorSystemConfig;
import io.actor4j.core.messages.ActorMessage;

// the workers of a ForkJoin pool: classic runtime and the shared pool of the hybrid runtime
public class ForkJoinAffinityTest {
	protected static class MaskActor extends Actor {
		protected final Map<String, BitSet> masks;
		protected final CountDownLatch received;

		public MaskActor(Map<String, BitSet> masks, CountDownLatch received) {
			this.masks = masks;
			this.received = received;
		}

		@Override
		public void receive(ActorMessage<?> message) {
			masks.putIfAbsent(Thread.currentThread().getName(), NativeAffinity.getAffinity());
			received.countDown();
		}
	}

	protected static class PooledMaskActor extends MaskActor implements PooledActor {
		public PooledMaskActor(Map<String, BitSet> masks, CountDownLatch received) {
			super(masks, received);
		}
	}

	// sends messages to actors until enough threads have answered (the masks of the threads)
	protected static Map<String, BitSet> masks(ActorSystem system, boolean pooled, int messages) throws InterruptedException {
		Map<String, BitSet> masks = new ConcurrentHashMap<>();
		CountDownLatch received = new CountDownLatch(messages);
		for (int i=0; i<messages; i++) {
			var id = system.addActor(() -> pooled ? new PooledMaskActor(masks, received) : new MaskActor(masks, received));
			system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), id));
		}
		system.start();
		assertTrue(received.await(5, TimeUnit.SECONDS));
		return new TreeMap<>(masks);
	}

	@Test(timeout=10000)
	public void test_classic_core() throws InterruptedException {
		assumeTrue(NativeAffinity.isSupported());
		ThreadAffinity affinity = ThreadAffinity.core();
		ActorSystem system = ClassicActorRuntime.create(ActorSystemConfig.builder().parallelism(2).threadAffinity(affinity).build());
		Map<String, BitSet> masks = masks(system, false, 20);
		system.shutdownWithActors(true);

		int[] plan = affinity.pinning().plan(2);
		System.out.printf("ForkJoinAffinityTest classic: plan %s, masks %s%n", java.util.Arrays.toString(plan), masks);
		// each worker on one CPU of the plan
		Set<Integer> cpus = Set.of(plan[0], plan[1]);
		for (BitSet mask : masks.values()) {
			assertEquals(mask.toString(), 1, mask.cardinality());
			assertTrue(mask.toString(), cpus.contains(mask.nextSetBit(0)));
		}
	}

	@Test(timeout=10000)
	public void test_classic_set() throws InterruptedException {
		assumeTrue(NativeAffinity.isSupported());
		BitSet allowed = NativeAffinity.processAffinity();
		assumeTrue(allowed!=null && allowed.cardinality()>=2);
		// the two highest CPUs of the process
		int high = allowed.length()-1, low = allowed.previousSetBit(high-1);
		ThreadAffinity affinity = ThreadAffinity.set("cpus="+low+","+high);
		ActorSystem system = ClassicActorRuntime.create(ActorSystemConfig.builder().parallelism(2).threadAffinity(affinity).build());
		Map<String, BitSet> masks = masks(system, false, 20);
		system.shutdownWithActors(true);

		BitSet expected = new BitSet();
		expected.set(low);
		expected.set(high);
		System.out.printf("ForkJoinAffinityTest classic set: %s, masks %s%n", expected, masks);
		for (BitSet mask : masks.values())
			assertEquals(expected, mask);
	}

	@Test(timeout=10000)
	public void test_hybrid_pooled_set() throws InterruptedException {
		assumeTrue(NativeAffinity.isSupported());
		BitSet allowed = NativeAffinity.processAffinity();
		assumeTrue(allowed!=null && allowed.cardinality()>=2);
		int high = allowed.length()-1;
		// the shared pool explicitly on the highest CPU of the process
		ActorSystem system = HybridActorRuntime.create(ActorSystemConfig.builder().parallelism(2)
			.threadAffinity(ThreadAffinity.core()).pooledThreadAffinity(ThreadAffinity.set("cpus="+high)).build());
		Map<String, BitSet> masks = masks(system, true, 20);
		system.shutdownWithActors(true);

		assertFalse(masks.isEmpty());
		for (BitSet mask : masks.values())
			assertEquals("{"+high+"}", mask.toString());
	}

	@Test(timeout=10000)
	public void test_hybrid_pooled_none() throws InterruptedException {
		assumeTrue(NativeAffinity.isSupported());
		BitSet before = NativeAffinity.getAffinity();
		// NONE: the shared pool stays unpinned (the mask the workers get from the process)
		ActorSystem system = HybridActorRuntime.create(ActorSystemConfig.builder().parallelism(2)
			.threadAffinity(ThreadAffinity.core()).pooledThreadAffinity(io.actor4j.core.runtime.ActorThreadAffinity.NONE).build());
		Map<String, BitSet> masks = masks(system, true, 20);
		system.shutdownWithActors(true);

		assertFalse(masks.isEmpty());
		for (BitSet mask : masks.values())
			assertEquals(before, mask);
	}

	@Test(timeout=10000)
	public void test_hybrid_rest() throws InterruptedException {
		assumeTrue(NativeAffinity.isSupported());
		ThreadAffinity affinity = ThreadAffinity.core();
		// 2 thread bound threads (pinned 1:1), 2 workers in the shared pool (default: the remaining cores)
		ActorSystem system = HybridActorRuntime.create(ActorSystemConfig.builder().parallelism(2).threadAffinity(affinity).build());
		Map<String, BitSet> masks = masks(system, true, 20);
		system.shutdownWithActors(true);

		BitSet rest = affinity.remaining(2).pinning().usable();
		System.out.printf("ForkJoinAffinityTest hybrid: bound plan %s, rest %s, pooled masks %s%n", java.util.Arrays.toString(affinity.pinning().plan(2)), rest, masks);
		assertFalse(masks.isEmpty());
		for (BitSet mask : masks.values())
			assertEquals(rest, mask);
		// the CPUs of the bound threads are not in the rest
		for (int cpu : affinity.pinning().plan(2))
			assertFalse(rest.get(cpu));
	}
}
