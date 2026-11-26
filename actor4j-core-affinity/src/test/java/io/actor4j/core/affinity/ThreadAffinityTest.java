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
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

import static io.actor4j.core.affinity.Topologies.*;

import io.actor4j.core.ActorSystem;
import io.actor4j.core.DefaultActorRuntime;
import io.actor4j.core.actors.Actor;
import io.actor4j.core.config.ActorSystemConfig;
import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;

public class ThreadAffinityTest {
	@Test
	public void test_of() {
		assertEquals(CpuPinning.Mode.CORE, ThreadAffinity.of("core").mode());
		assertEquals(CpuPinning.Mode.COMPACT, ThreadAffinity.of(" compact ").mode());
		assertEquals(CpuPinning.Mode.COMPACT, ThreadAffinity.of(" COMPACT ").mode());
		assertEquals(CpuPinning.Mode.CPUS, new ThreadAffinity(CpuPinning.of("cpus=2-4,8", topology(16, 2, Siblings.ADJACENT))).mode());
		assertEquals("cpus=2,3,4,8", new ThreadAffinity(CpuPinning.of("cpus=2-4,8", topology(16, 2, Siblings.ADJACENT))).toString());
		assertArrayEquals(new int[] {2, 3}, CpuPinning.of("cpus=2-4,8", topology(16, 2, Siblings.ADJACENT)).plan(2));
		assertEquals("core", ThreadAffinity.core().toString());
	}

	@Test(expected=IllegalArgumentException.class)
	public void test_of_unknown() {
		ThreadAffinity.of("socket");
	}

	@Test(expected=IllegalArgumentException.class)
	public void test_of_empty_list() {
		ThreadAffinity.of("cpus=");
	}

	@Test(timeout=10000)
	public void test_core() throws InterruptedException {
		final int threads = 2;
		ThreadAffinity affinity = ThreadAffinity.core();
		Map<String, String> masks = pinnedMasks(affinity, threads);

		int[] plan = affinity.pinning().plan(threads);
		System.out.printf("ThreadAffinityTest: %s, plan %d %s, masks %s%n", affinity.pinning().topology(), threads, java.util.Arrays.toString(plan), masks);
		// without support of the operating system (e.g. macOS) nothing is pinned
		assumeTrue(NativeAffinity.isSupported());
		// thread i on the i-th CPU of the plan
		for (int i=0; i<threads; i++)
			assertEquals("{"+plan[i]+"}", masks.get("actor4j-worker-thread-"+i));
	}

	@Test(timeout=10000)
	public void test_cpus() throws InterruptedException {
		assumeTrue(NativeAffinity.isSupported());
		// a CPU the process may use (e.g. also in a container with cpuset)
		int cpu = allowedCpu();
		Map<String, String> masks = pinnedMasks(ThreadAffinity.cpus(cpu), 2);
		assertEquals("{"+cpu+"}", masks.get("actor4j-worker-thread-0"));
		// not in the list: not pinned
		assertNotEquals("{"+cpu+"}", masks.get("actor4j-worker-thread-1"));
	}

	@Test
	public void test_pin_and_restore() throws Exception {
		assumeTrue(NativeAffinity.isSupported());
		BitSet before = NativeAffinity.getAffinity();
		int cpu = allowedCpu();
		AutoCloseable pinning = CpuPinning.cpus(cpu).acquire(0, 1);
		assertEquals("{"+cpu+"}", String.valueOf(NativeAffinity.getAffinity()));
		pinning.close();
		assertEquals(before, NativeAffinity.getAffinity());
	}

	@Test
	public void test_cpus_outside_the_process() throws Exception {
		assumeTrue(NativeAffinity.isSupported());
		BitSet before = NativeAffinity.getAffinity();
		// a CPU number above all CPUs of the process: not pinned, no exception
		AutoCloseable pinning = CpuPinning.cpus(before.length()).acquire(0, 1);
		assertEquals(before, NativeAffinity.getAffinity());
		pinning.close();
	}

	@Test
	public void test_allowed_cpus() {
		// the JVM only on L3 group 1 (start /affinity FFFF0000, taskset -c 16-31): the plan stays inside
		BitSet ccd1 = new BitSet();
		ccd1.set(16, 32);
		CpuPinning pinning = CpuPinning.of(CpuPinning.Mode.CORE, null, topology(16, 2, Siblings.ADJACENT), ccd1);
		assertArrayEquals(new int[] {16, 18, 20, 22}, pinning.plan(4));
		assertNull(pinning.plan(17));
		// only L3 group 0 (with CPU 0): CPU 0 still last
		BitSet ccd0 = new BitSet();
		ccd0.set(0, 16);
		pinning = CpuPinning.of(CpuPinning.Mode.CORE, null, topology(16, 2, Siblings.ADJACENT), ccd0);
		assertArrayEquals(new int[] {2, 4, 6, 8, 10, 12, 14, 0}, pinning.plan(8));
	}

	// the highest CPU of the process mask
	static int allowedCpu() {
		return NativeAffinity.getAffinity().length()-1;
	}
	
	// the affinity mask of each actor thread while it processes a message
	protected Map<String, String> pinnedMasks(ThreadAffinity affinity, int threads) throws InterruptedException {
		Map<String, String> masks = new ConcurrentHashMap<>();
		CountDownLatch received = new CountDownLatch(threads);

		ActorSystemConfig config = ActorSystemConfig.builder()
			.parallelism(threads)
			.threadAffinity(affinity)
			.build();
		ActorSystem system = DefaultActorRuntime.create(config);

		// one actor per thread (round robin), each records the mask of its thread once
		for (int i=0; i<threads; i++) {
			ActorId actor = system.addActor(() -> new Actor() {
				@Override
				public void receive(ActorMessage<?> message) {
					if (masks.putIfAbsent(Thread.currentThread().getName(), String.valueOf(NativeAffinity.getAffinity()))==null)
						received.countDown();
				}
			});
			system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), actor));
		}
		system.start();

		assertTrue(received.await(5, TimeUnit.SECONDS));
		system.shutdownWithActors(true);

		return new TreeMap<>(masks);
	}
}
