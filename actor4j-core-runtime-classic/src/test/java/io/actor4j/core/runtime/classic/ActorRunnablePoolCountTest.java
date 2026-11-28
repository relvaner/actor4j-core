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

import static org.junit.Assert.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

import io.actor4j.core.ActorSystem;
import io.actor4j.core.ClassicActorRuntime;
import io.actor4j.core.actors.Actor;
import io.actor4j.core.config.ActorSystemConfig;
import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;
import io.actor4j.core.runtime.InternalActorSystem;

public class ActorRunnablePoolCountTest {
	@Test(timeout=10000)
	public void test_count() throws InterruptedException {
		final int actors = 4;
		final int messages = 1000;
		CountDownLatch received = new CountDownLatch(actors*messages);

		ActorSystemConfig config = ActorSystemConfig.builder()
			.parallelism(2)
			.counterEnabled(true)
			.build();
		ActorSystem system = ClassicActorRuntime.create(config);

		ActorId[] ids = new ActorId[actors];
		for (int i=0; i<actors; i++)
			ids[i] = system.addActor(() -> new Actor() {
				@Override
				public void receive(ActorMessage<?> message) {
					received.countDown();
				}
			});
		system.start();
		for (int j=0; j<messages; j++)
			for (ActorId id : ids)
				system.send(ActorMessage.create(null, 0, system.SYSTEM_ID(), id));

		assertTrue(received.await(5, TimeUnit.SECONDS));

		ActorRunnablePool pool = ((ClassicInternalActorExecutorService)((InternalActorSystem)system).getExecutorService()).getRunnablePool();
		// the count is written after the messages of a cell: wait until it is complete
		long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
		while (pool.getCount()<actors*messages && System.nanoTime()<deadline)
			Thread.onSpinWait();

		// each worker counts on its own metrics, the pool sums them up
		assertTrue(pool.getCount()>=actors*messages);
		assertEquals(pool.getCount(), pool.getCounts().stream().mapToLong(Long::longValue).sum());
		system.shutdownWithActors(true);
	}
}
