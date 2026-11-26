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

/**
 * Pins the actor threads to CPUs:
 * <ul>
 * <li>default and extended runtime: the threads of the thread pool ({@code threadAffinity})</li>
 * <li>classic runtime: the workers of the ForkJoin pool ({@code threadAffinity}, index = slot of the worker)</li>
 * <li>hybrid runtime: the thread bound threads ({@code threadAffinity}) and the workers of the shared ForkJoin pool
 * ({@code pooledThreadAffinity}, default: {@link #remaining(int)} of {@code threadAffinity})</li>
 * </ul>
 * The virtual runtime (loom) does not use it, the carrier threads belong to the JDK.
 * <p>
 * An implementation (FFM API, Linux and Windows) is in the module {@code actor4j-core-affinity} (Java 25).
 */
@FunctionalInterface
public interface ActorThreadAffinity {
	/** Pins nothing (default of threadAffinity). */
	public static final ActorThreadAffinity NONE = (index, threads) -> () -> {};

	/**
	 * Not set, the runtime decides (default of pooledThreadAffinity: with the hybrid runtime {@link #remaining(int)}
	 * of threadAffinity). Pins nothing itself, unlike {@link #NONE}, which means: not pinned.
	 */
	public static final ActorThreadAffinity DEFAULT = (index, threads) -> () -> {};

	/**
	 * Called by the actor thread itself before its loop (or at the start of a ForkJoin worker), the returned pinning is
	 * closed at the end of the thread.
	 *
	 * @param index the index of the actor thread in the pool (0 .. threads-1)
	 * @param threads the number of actor threads in the pool
	 * @return the pinning, close() restores the affinity before
	 */
	public AutoCloseable acquire(int index, int threads);

	/**
	 * The affinity for other threads next to the pinned ones: the CPUs this affinity does not use for so many
	 * threads (e.g. the shared ForkJoin pool of the hybrid runtime). Default: {@link #NONE}.
	 */
	public default ActorThreadAffinity remaining(int threads) {
		return NONE;
	}
}
