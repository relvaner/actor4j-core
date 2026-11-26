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

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Failures of {@link ActorThreadAffinity} in the actor threads: logged with {@link System.Logger} (not with the
 * actor4j system logger, which benchmarks set to ERROR), once per cause instead of once per thread, so that a
 * thread that runs unpinned does not go unnoticed.
 */
public final class ActorThreadAffinityWarnings {
	private static final System.Logger LOGGER = System.getLogger(ActorThreadAffinity.class.getName());
	private static final Set<String> CAUSES = ConcurrentHashMap.newKeySet();

	private ActorThreadAffinityWarnings() {
	}

	/** A thread could not be pinned (or released), the cause is logged once. */
	public static void failed(String action, Thread thread, Throwable cause) {
		if (CAUSES.add(action+": "+cause))
			LOGGER.log(System.Logger.Level.WARNING, String.format("[AFFINITY] %s %s (further threads with the same cause not logged): %s", thread.getName(), action, cause));
	}
}
