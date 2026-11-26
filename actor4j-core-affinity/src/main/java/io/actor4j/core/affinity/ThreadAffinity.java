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

import java.util.Objects;

import io.actor4j.core.runtime.ActorThreadAffinity;

/**
 * Pins the actor threads to CPUs (FFM API, Linux and Windows), see {@link CpuPinning} for the modes:
 * <ul>
 * <li>{@link #core()}: one thread per physical core first, the L3 groups (e.g. CCDs, sockets) one after the
 * other, the core of CPU 0 as late as possible (layout of {@link CpuTopology})</li>
 * <li>{@link #compact()}: like core, but compact: all logical CPUs of a core (sibling CPUs, SMT on AMD,
 * Hyper-Threading on Intel) before the next core, as few cores as possible (with one logical CPU per core the
 * same as core)</li>
 * <li>{@link #spread()}: like core, but the L3 groups (e.g. CCDs) in turn: as many L3 groups as possible</li>
 * <li>{@link #set(String)}: all threads on the CPUs of a scope, no 1:1 (e.g. for ForkJoin workers)</li>
 * <li>{@link #cpus(int...)}: a fixed list</li>
 * <li>{@link #of(String)}: e.g. {@code core@cache} (e.g. the V-Cache CCD of an AMD X3D CPU), {@code core@freq}, {@code set@l3=1}</li>
 * </ul>
 * Usage: {@code ActorSystemConfig.builder().threadAffinity(ThreadAffinity.core())}, the JVM needs
 * {@code --enable-native-access=ALL-UNNAMED}. Runtimes: default and extended (thread pool), classic (ForkJoin
 * workers), hybrid (thread bound threads with {@code threadAffinity}, the shared pool with
 * {@code pooledThreadAffinity}, default: {@link #remaining(int)}, the cores the bound threads do not use).
 * <p>
 * Only the CPUs the process may use count ({@code taskset}, {@code start /affinity}, container cpuset), see
 * {@link CpuPinning}. One pinned actor system per JVM: two systems would get the same CPUs.
 */
public final class ThreadAffinity implements ActorThreadAffinity {
	private final CpuPinning pinning;

	public ThreadAffinity(CpuPinning pinning) {
		this.pinning = Objects.requireNonNull(pinning, "pinning");
	}

	public static ThreadAffinity core() {
		return new ThreadAffinity(CpuPinning.core());
	}

	public static ThreadAffinity compact() {
		return new ThreadAffinity(CpuPinning.compact());
	}
	
	public static ThreadAffinity spread() {
		return new ThreadAffinity(CpuPinning.spread());
	}

	public static ThreadAffinity cpus(int... cpus) {
		return new ThreadAffinity(CpuPinning.cpus(cpus));
	}

	// all threads on the CPUs of the scope (e.g. "cache", "freq", "l3=1", "cpus=0-15"), null: all CPUs of the process
	public static ThreadAffinity set(String scope) {
		return new ThreadAffinity(CpuPinning.set(scope));
	}

	// core, compact, spread, set (each also with @scope) or cpus=2,4,6 (case insensitive), e.g. for command line options
	public static ThreadAffinity of(String mode) {
		return new ThreadAffinity(CpuPinning.of(mode));
	}

	// the CPUs this affinity does not use for so many threads (whole cores), as set
	@Override
	public ThreadAffinity remaining(int threads) {
		return new ThreadAffinity(pinning.remaining(threads));
	}

	public CpuPinning.Mode mode() {
		return pinning.mode();
	}

	public CpuPinning pinning() {
		return pinning;
	}

	@Override
	public AutoCloseable acquire(int index, int threads) {
		return pinning.acquire(index, threads);
	}

	@Override
	public String toString() {
		return pinning.toString();
	}
}
