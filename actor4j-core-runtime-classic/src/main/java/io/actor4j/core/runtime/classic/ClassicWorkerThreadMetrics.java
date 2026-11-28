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
package io.actor4j.core.runtime.classic;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;

public final class ClassicWorkerThreadMetrics {
	protected final long threadId;
	
	/*
	 * Message counter of the worker, padded against false sharing (like in ActorThread): COUNTER_INDEX slots
	 * (64 bytes) on each side of the counter. Only the own worker writes it (single writer, no CAS), other
	 * threads only read it.
	 */
	private final AtomicLongArray counter;
	protected static final int COUNTER_INDEX = 8;
	protected static final int COUNTER_ARRAY_LENGTH = 2 * COUNTER_INDEX + 1;
	
	protected final AtomicInteger processingTimeSampleCount;
	protected final Queue<Long> processingTimeSamples;

	protected final AtomicInteger cellsProcessingTimeSampleCount;

	public ClassicWorkerThreadMetrics(long threadId) {
		super();
		this.threadId = threadId;

		counter = new AtomicLongArray(COUNTER_ARRAY_LENGTH);
		
		processingTimeSampleCount = new AtomicInteger(0);
		processingTimeSamples = new ConcurrentLinkedQueue<>();
		
		cellsProcessingTimeSampleCount = new AtomicInteger(0);
	}

	// only from the own worker
	public void count(int processed) {
		counter.setOpaque(COUNTER_INDEX, counter.getPlain(COUNTER_INDEX) + processed);
	}

	public long getCount() {
		return counter.getOpaque(COUNTER_INDEX);
	}
}
