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
package io.actor4j.core.features;

import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.actor4j.core.ActorSystem;
import io.actor4j.core.actors.Actor;
import io.actor4j.core.utils.ActorFactory;
import io.actor4j.core.actors.ActorVersionNumber;
import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;
import io.actor4j.core.runtime.InternalActorCell;

/** {@code updateActors}, optionally versioned with {@link ActorVersionNumber}. */
public class UpdateActorsFeature {
	static class PlainActor extends Actor {
		@Override
		public void receive(ActorMessage<?> message) {
		}
	}

	static class VersionedActor extends PlainActor implements ActorVersionNumber {
		final String versionNumber;

		VersionedActor(String versionNumber) {
			this.versionNumber = versionNumber;
		}

		@Override
		public String versionNumber() {
			return versionNumber;
		}
	}

	protected ActorSystem system;

	@Before
	public void before() {
		system = ActorSystem.create(AllFeaturesTest.factory());
		system.start();
	}

	@After
	public void after() {
		system.shutdownWithActors(true);
	}

	@Test
	public void test_compare() {
		assertEquals(0, ActorVersionNumber.compare("1.0", "1"));
		assertEquals(0, ActorVersionNumber.compare(" 2.0.0 ", "2"));
		assertTrue(ActorVersionNumber.compare("1.10", "1.9")>0);
		assertTrue(ActorVersionNumber.compare("0.9", "1.0")<0);
		assertTrue(ActorVersionNumber.isHigher("1.0.1", "1.0"));
		assertFalse(ActorVersionNumber.isHigher("1.0", "1.0"));
		// invalid: never higher
		assertFalse(ActorVersionNumber.isHigher("2.0-beta", "1.0"));
		assertFalse(ActorVersionNumber.isHigher(null, "1.0"));
		assertFalse(ActorVersionNumber.isHigher("", "1.0"));
		assertThrows(IllegalArgumentException.class, () -> ActorVersionNumber.compare("1..0", "1"));
	}

	@Test(timeout=5000)
	public void test_without_version_numbers() throws InterruptedException {
		// as before: always
		assertTrue(system.updateActors("a", () -> new PlainActor(), 2));
		List<ActorId> old = awaitActors("a", 2);
		assertTrue(system.updateActors("a", () -> new PlainActor(), 3));
		List<ActorId> actors = awaitActors("a", 3);
		assertTrue(actors.stream().noneMatch(old::contains));
	}

	@Test(timeout=5000)
	public void test_higher_version() throws InterruptedException {
		// no versioning so far: the new actors start it
		assertTrue(system.updateActors("a", () -> new PlainActor()));
		awaitActors("a", 1);
		assertTrue(system.updateActors("a", () -> new VersionedActor("1.9"), 2));
		awaitActors("a", 2);
		// higher (numerically)
		assertTrue(system.updateActors("a", () -> new VersionedActor("1.10"), 2));
		List<ActorId> actors = awaitActors("a", 2);
		assertTrue(actors.stream().allMatch(id -> "1.10".equals(((VersionedActor)((InternalActorCell)id).getActor()).versionNumber())));
	}

	@Test(timeout=5000)
	public void test_not_higher() throws InterruptedException {
		assertTrue(system.updateActors("a", () -> new VersionedActor("1.1"), 2));
		List<ActorId> actors = awaitActors("a", 2);

		// lower, equal, invalid, without version number: not updated, the actors stay
		assertFalse(system.updateActors("a", () -> new VersionedActor("1.0")));
		assertFalse(system.updateActors("a", () -> new VersionedActor("1.1")));
		assertFalse(system.updateActors("a", () -> new VersionedActor("x")));
		assertFalse(system.updateActors("a", () -> new PlainActor()));
		assertFalse(system.updateActors("a", () -> new VersionedActor("2.0"), 0));
		assertEquals(actors, system.getActorsFromAlias("a"));
	}

	@Test(timeout=10000)
	public void test_without_interruption() throws InterruptedException {
		final int requests = 500;
		CountDownLatch replies = new CountDownLatch(requests);
		ActorId client = system.addActor(() -> new PlainActor() {
			@Override
			public void receive(ActorMessage<?> message) {
				replies.countDown();
			}
		});
		// the old actors are slow: many requests are still waiting in front of their STOP
		ActorFactory slow = () -> new PlainActor() {
			@Override
			public void receive(ActorMessage<?> message) {
				try {
					Thread.sleep(1);
				}
				catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				tell(null, 0, message.source());
			}
		};
		ActorFactory echo = () -> new PlainActor() {
			@Override
			public void receive(ActorMessage<?> message) {
				tell(null, 0, message.source());
			}
		};
		assertTrue(system.updateActors("a", slow, 2));
		
		// requests during the update: none gets lost (only the new actors in the alias, the old ones still answer
		// what has already been sent to them)
		for (int i=0; i<requests; i++) {
			system.sendViaAlias(ActorMessage.create(null, 0, client, null), "a");
			if (i==requests/2)
				assertTrue(system.updateActors("a", echo, 2));
		}
		assertTrue("lost: "+replies.getCount(), replies.await(5, TimeUnit.SECONDS));
	}

	// waits until only the new actors are left (the old ones stop asynchronously)
	protected List<ActorId> awaitActors(String alias, int count) throws InterruptedException {
		List<ActorId> result;
		while ((result = system.getActorsFromAlias(alias)).size()!=count)
			Thread.sleep(10);
		return result;
	}
}
