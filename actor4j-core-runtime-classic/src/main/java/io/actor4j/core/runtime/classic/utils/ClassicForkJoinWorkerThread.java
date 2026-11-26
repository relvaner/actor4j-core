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
package io.actor4j.core.runtime.classic.utils;

import java.util.BitSet;
import java.util.Map;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.locks.ReentrantLock;

import io.actor4j.core.runtime.ActorThreadAffinity;
import io.actor4j.core.runtime.ActorThreadAffinityWarnings;
import io.actor4j.core.runtime.classic.ActorRunnableMetrics;

public class ClassicForkJoinWorkerThread extends ForkJoinWorkerThread {
	/**
	 * Dense numbers 0, 1, 2, ... for the workers of a pool (the lowest free one), for the thread affinity:
	 * getPoolIndex() is spread over the table of the pool, and workers come and go. Compensating workers (beyond
	 * the parallelism, e.g. while a worker blocks) get numbers from the size of the pool on.
	 */
	public static class Slots {
		protected final BitSet used = new BitSet();
		protected final ReentrantLock lock = new ReentrantLock();
		
		public int acquire() {
			lock.lock();
			try {
				int slot = used.nextClearBit(0);
				used.set(slot);
				return slot;
			}
			finally {
				lock.unlock();
			}
		}
		
		public void release(int slot) {
			lock.lock();
			try {
				used.clear(slot);
			}
			finally {
				lock.unlock();
			}
		}
	}

	protected final ActorThreadAffinity affinity;
	protected final Slots slots;
	protected final int poolSize;

	protected int slot = -1;
	protected AutoCloseable pinning;

	public ClassicForkJoinWorkerThread(ForkJoinPool pool, Map<Long, ActorRunnableMetrics> metricsMap) {
		this(pool, metricsMap, ActorThreadAffinity.NONE, null, pool.getParallelism());
	}

	public ClassicForkJoinWorkerThread(ForkJoinPool pool, Map<Long, ActorRunnableMetrics> metricsMap, ActorThreadAffinity affinity, Slots slots, int poolSize) {
		super(pool);

		this.affinity = affinity!=null ? affinity : ActorThreadAffinity.NONE;
		this.slots = slots;
		this.poolSize = Math.max(1, poolSize);

		metricsMap.put(threadId(), new ActorRunnableMetrics(threadId()));
	}

	// pinned by the worker itself, compensating workers share the CPUs (slot modulo the size of the pool)
	@Override
	protected void onStart() {
		super.onStart();
		if (affinity==ActorThreadAffinity.NONE || affinity==ActorThreadAffinity.DEFAULT || slots==null)
			return;
		slot = slots.acquire();
		try {
			pinning = affinity.acquire(slot%poolSize, poolSize);
		}
		catch (Exception | LinkageError e) {
			ActorThreadAffinityWarnings.failed("not pinned", this, e);
		}
	}

	@Override
	protected void onTermination(Throwable exception) {
		try {
			if (pinning!=null)
				pinning.close();
		}
		catch (Exception e) {
			ActorThreadAffinityWarnings.failed("not released", this, e);
		}
		finally {
			if (slot>=0)
				slots.release(slot);
			super.onTermination(exception);
		}
	}
}
