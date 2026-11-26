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

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Pins the threads of a pool, without dependency on actor4j-core (also for other runtimes).
 * <ul>
 * <li>{@code core}: {@link CpuTopology#plan(int, BitSet)}, one thread per physical core first (L3 groups one after
 * the other, sibling CPUs at the end: the other logical CPUs of a core, SMT on AMD, Hyper-Threading on Intel)</li>
 * <li>{@code compact}: {@link CpuTopology#planCompact(int, BitSet)}, like core, but compact: all logical CPUs of a
 * core (sibling CPUs, SMT on AMD, Hyper-Threading on Intel) before the next core, as few cores as possible (with
 * one logical CPU per core the same as core)</li>
 * <li>{@code spread}: {@link CpuTopology#planSpread(int, BitSet)}, like core, but the L3 groups in turn instead of
 * one after the other: as many L3 groups (and as much L3 cache) as possible</li>
 * <li>{@code set}: all threads on all CPUs of the scope, the operating system distributes them (no 1:1, e.g. for a
 * ForkJoin pool, whose threads come and go)</li>
 * <li>{@code cpus=2,4,6}: thread i on the i-th CPU of the list</li>
 * </ul>
 * {@code core}, {@code compact}, {@code spread} and {@code set} take a scope: {@code @cache} (L3 group(s) with the
 * largest L3, e.g. the CCD with 3D V-Cache of an AMD X3D CPU), {@code @freq} (the other L3 groups), {@code @l3=N},
 * {@code @perf} (the fastest class of cores, e.g. the P-cores of an Intel hybrid CPU), {@code @eff} (the other cores,
 * there the E-cores), {@code @cpus=16-31}, see {@link CpuTopology#scope(String)}. Example: {@code core@freq},
 * {@code set@cache}, {@code core@perf}.
 * <p>
 * Only the CPUs the process may use count (its mask with {@code taskset}, {@code start /affinity} or a container
 * cpuset), read once ({@link NativeAffinity#processAffinity()}). So {@code start /affinity} or {@code taskset} (e.g.
 * the JVM in one L3 group) and {@code core} (the threads on its cores) work together. Windows with more than 64 logical
 * CPUs: the CPU numbers go over all processor groups (group * 64 + number in the group), each thread is pinned in
 * the group of its CPU.
 * <p>
 * {@link #acquire(int, int)} is called by the thread itself ({@link NativeAffinity}), closing the returned pinning restores
 * the previous affinity. Two pinned pools in one JVM get the same CPUs, except with {@link #remaining(int)}.
 * Problems are logged once per cause.
 */
public final class CpuPinning {
	public enum Mode {
		CORE, COMPACT, SPREAD, SET, CPUS
	}

	public static final String MODES = "core|compact|spread|set[@cache|@freq|@perf|@eff|@l3=N|@cpus=list], cpus=list";

	private static final System.Logger LOGGER = System.getLogger(CpuPinning.class.getName());
	private static final AutoCloseable UNPINNED = () -> {};

	private final Mode mode;
	private final int[] cpus;
	private final String scope;
	// remaining(): the CPUs of this pinning for so many threads are excluded
	private final CpuPinning excluded;
	private final int excludedThreads;

	private volatile CpuTopology topology;
	private volatile RuntimeException topologyFailure;
	private volatile BitSet allowed;
	private volatile boolean allowedRead;
	private volatile BitSet usable;
	private final ReentrantLock lock = new ReentrantLock();
	private final Map<Integer, int[]> plans = new ConcurrentHashMap<>();
	// causes already logged (once per cause, not per thread)
	private final Set<String> warned = ConcurrentHashMap.newKeySet();

	private CpuPinning(Mode mode, int[] cpus, String scope, CpuTopology topology, BitSet allowed, CpuPinning excluded, int excludedThreads) {
		this.mode = mode;
		this.cpus = cpus;
		this.scope = scope;
		this.topology = topology;
		this.allowed = allowed;
		this.excluded = excluded;
		this.excludedThreads = excludedThreads;
	}

	public static CpuPinning core() {
		return new CpuPinning(Mode.CORE, null, null, null, null, null, 0);
	}

	public static CpuPinning compact() {
		return new CpuPinning(Mode.COMPACT, null, null, null, null, null, 0);
	}
	
	public static CpuPinning spread() {
		return new CpuPinning(Mode.SPREAD, null, null, null, null, null, 0);
	}

	/** All threads on all CPUs of the scope (null: all CPUs of the process). */
	public static CpuPinning set(String scope) {
		return new CpuPinning(Mode.SET, null, scope, null, null, null, 0);
	}

	/**
	 * With a given topology, scope (null: all) and allowed CPUs (null: the mask of the process) instead of the
	 * detected ones, e.g. tests.
	 */
	public static CpuPinning of(Mode mode, String scope, CpuTopology topology, BitSet allowed) {
		if (mode==Mode.CPUS)
			throw new IllegalArgumentException("cpus: use cpus(int...)");
		if (scope!=null)
			Objects.requireNonNull(topology, "topology").scope(scope); // checks the scope
		return new CpuPinning(mode, null, scope, Objects.requireNonNull(topology, "topology"), allowed!=null ? (BitSet)allowed.clone() : null, null, 0);
	}

	public static CpuPinning cpus(int... cpus) {
		if (cpus.length==0)
			throw new IllegalArgumentException("cpus: empty list");
		for (int cpu : cpus)
			if (cpu<0)
				throw new IllegalArgumentException("cpus: negative CPU "+cpu);
		return new CpuPinning(Mode.CPUS, cpus.clone(), null, null, null, null, 0);
	}

	/**
	 * {@code core}, {@code compact}, {@code spread}, {@code set}, each with an optional scope ({@code core@cache}, {@code set@cpus=0-15}),
	 * or {@code cpus=2,4,6} (also ranges {@code cpus=2-8} and {@code ;} instead of {@code ,}), case insensitive.
	 */
	public static CpuPinning of(String spec) {
		return of(spec, null);
	}

	/**
	 * Like {@link #of(String)}, checked against the topology (null: the detected one): an unknown L3 group, a scope
	 * without online CPUs or a CPU that does not exist fail here, before the threads start (and not silently in them).
	 */
	public static CpuPinning of(String spec, CpuTopology topology) {
		String value = spec.trim().toLowerCase(Locale.ROOT);
		try {
			if (value.startsWith("cpus=")) {
				List<Integer> list = CpuTopology.parseList(value.substring(5));
				CpuTopology checked = topology!=null ? topology : CpuTopology.detected();
				for (int cpu : list)
					if (cpu>=checked.cpus() || !checked.isOnline(cpu))
						throw new IllegalArgumentException(String.format("CPU %d does not exist or is offline (%s)", cpu, checked));
				return cpus(list.stream().mapToInt(Integer::intValue).toArray());
			}
			int at = value.indexOf('@');
			String name = at<0 ? value : value.substring(0, at);
			String scope = at<0 ? null : value.substring(at+1);
			Mode mode = switch (name) {
				case "core" -> Mode.CORE;
				case "compact" -> Mode.COMPACT;
				case "spread" -> Mode.SPREAD;
				case "set" -> Mode.SET;
				default -> throw new IllegalArgumentException("unknown mode '"+name+"'");
			};
			CpuTopology checked = null;
			if (scope!=null) {
				checkScope(scope);
				checked = topology!=null ? topology : CpuTopology.detected();
				if (checked.scope(scope).isEmpty())
					throw new IllegalArgumentException(String.format("no online CPUs in '%s' (%s)", scope, checked));
			}
			return new CpuPinning(mode, null, scope, checked, null, null, 0);
		}
		catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(String.format("Invalid affinity '%s' (%s): %s", spec, MODES, e.getMessage()));
		}
	}

	// the syntax of a scope, without topology (the L3 group of l3=N is checked with the topology)
	private static void checkScope(String scope) {
		if (scope.equals("cache") || scope.equals("freq") || scope.equals("perf") || scope.equals("eff"))
			return;
		if (scope.startsWith("l3=") && scope.substring(3).trim().matches("\\d+"))
			return;
		if (scope.startsWith("cpus=")) {
			CpuTopology.parseList(scope.substring(5));
			return;
		}
		throw new IllegalArgumentException("unknown scope '"+scope+"' (cache, freq, perf, eff, l3=N, cpus=list)");
	}

	/**
	 * All threads on the CPUs of this pinning (scope and process) without those its plan uses for so many threads,
	 * e.g. the shared ForkJoin pool next to the thread bound threads of the hybrid runtime.
	 */
	public CpuPinning remaining(int threads) {
		return new CpuPinning(Mode.SET, null, null, topology, allowed, this, threads);
	}

	public Mode mode() {
		return mode;
	}

	public String scope() {
		return scope;
	}

	/** The detected topology (once), null if the detection failed (e.g. an unreadable -Dactor4j.cpu.topology file). */
	public CpuTopology topology() {
		CpuTopology result = topology;
		if (result==null && topologyFailure==null) {
			lock.lock();
			try {
				if (topology==null && topologyFailure==null)
					try {
						topology = excluded!=null ? excluded.topology() : CpuTopology.detected();
						if (topology==null)
							topologyFailure = new IllegalStateException("no topology");
					}
					catch (RuntimeException e) {
						topologyFailure = e;
						warnOnce("topology", "CPU topology not available, not pinned: "+e.getMessage());
					}
				result = topology;
			}
			finally {
				lock.unlock();
			}
		}
		return result;
	}
	
	/** The CPUs the process may use ({@link NativeAffinity#processAffinity()}, once), null if not limited (all CPUs). */
	public BitSet allowed() {
		if (!allowedRead) {
			lock.lock();
			try {
				if (!allowedRead) {
					if (allowed==null && NativeAffinity.isSupported())
						allowed = NativeAffinity.processAffinity();
					allowedRead = true;
				}
			}
			finally {
				lock.unlock();
			}
		}
		BitSet result = allowed;
		return result!=null ? (BitSet)result.clone() : null;
	}

	/** The CPUs for the threads: online, allowed for the process, in the scope (and without the excluded ones), null without topology. */
	public BitSet usable() {
		BitSet result = usable;
		if (result==null) {
			CpuTopology topology = topology();
			if (topology==null)
				return null;
			result = topology.online();
			BitSet allowed = allowed();
			if (allowed!=null)
				result.and(allowed);
			if (scope!=null) {
				result.and(topology.scope(scope));
				if ((scope.equals("cache") || scope.equals("freq")) && !topology.l3SizesDiffer())
					warnOnce("scope-same-size", String.format("%s: the L3 groups have the same size (or unknown sizes), all CPUs", this));
				if ((scope.equals("perf") || scope.equals("eff")) && !topology.efficienciesDiffer())
					warnOnce("scope-same-class", String.format("%s: all cores of one class (no P- and E-cores), all CPUs", this));
			}
			if (excluded!=null) {
				// whole cores of the plan (also their sibling CPUs), so that the other threads do not share them,
				// only the CPUs of the plan if no CPU would remain
				int[] plan = excluded.plan(excludedThreads);
				if (plan!=null) {
					BitSet withoutCores = (BitSet)result.clone();
					for (int cpu : plan) {
						int core = topology.core(cpu);
						for (int other=withoutCores.nextSetBit(0); other>=0; other=withoutCores.nextSetBit(other+1))
							if (topology.core(other)==core)
								withoutCores.clear(other);
					}
					if (!withoutCores.isEmpty())
						result = withoutCores;
					else
						for (int cpu : plan)
							result.clear(cpu);
				}
			}
			usable = result;
		}
		return (BitSet)result.clone();
	}

	/** The CPU of each thread, null for {@code set}, for more threads than usable CPUs or without topology. */
	public int[] plan(int threads) {
		if (mode==Mode.CPUS)
			return Arrays.copyOf(cpus, Math.min(cpus.length, threads));
		if (mode==Mode.SET)
			return null;
		CpuTopology topology = topology();
		if (topology==null)
			return null;
		// empty: more threads than usable CPUs
		int[] plan = plans.computeIfAbsent(threads, n -> {
			BitSet usable = usable();
			int[] p = switch (mode) {
				case COMPACT -> topology.planCompact(n, usable);
				case SPREAD -> topology.planSpread(n, usable);
				default -> topology.plan(n, usable);
			};
			return p!=null ? p : new int[0];
		});
		return plan.length>0 ? plan.clone() : null;
	}

	public AutoCloseable acquire(int index, int threads) {
		if (!NativeAffinity.isSupported()) {
			warnOnce("unsupported", NativeAffinity.unsupportedReason()+": not pinned");
			return UNPINNED;
		}
		switch (mode) {
			case CPUS: {
				if (index>=cpus.length) {
					warnOnce("cpus", String.format("%d threads, but only %d CPUs in %s: thread %d and above not pinned", threads, cpus.length, this, index));
					return UNPINNED;
				}
				BitSet allowed = allowed();
				if (allowed!=null && !allowed.get(cpus[index])) {
					warnOnce("cpus-allowed", String.format("CPU(s) of %s outside the CPUs of the process %s: not pinned", this, allowed));
					return UNPINNED;
				}
				return pin(single(cpus[index]));
			}
			case SET: {
				BitSet usable = usable();
				if (usable==null)
					return UNPINNED;
				if (usable.isEmpty()) {
					warnOnce("set-empty", String.format("no CPUs for %s: not pinned", this));
					return UNPINNED;
				}
				// Windows: a thread runs in one processor group, the group of the first CPU
				int group = usable.nextSetBit(0)/NativeAffinity.GROUP_SIZE;
				if (isWindows() && (usable.length()-1)/NativeAffinity.GROUP_SIZE!=group) {
					warnOnce("set-groups", String.format("CPUs of %s in more than one processor group: only group %d", this, group));
					usable = usable.get(0, (group+1)*NativeAffinity.GROUP_SIZE);
				}
				return pin(usable);
			}
			default: {
				int[] plan = plan(threads);
				if (plan==null) {
					if (topology()!=null)
						warnOnce("threads", String.format("%d threads, but only %d CPUs for %s (%s): not pinned", threads, usable().cardinality(), this, topology()));
					return UNPINNED;
				}
				return pin(single(plan[index]));
			}
		}
	}

	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
	}

	private static BitSet single(int cpu) {
		BitSet result = new BitSet();
		result.set(cpu);
		return result;
	}

	// pins the current thread to the CPUs, closing the pinning restores the affinity before
	private AutoCloseable pin(BitSet cpus) {
		final Thread thread = Thread.currentThread();
		final BitSet before = NativeAffinity.setAffinity(cpus);
		if (before==null) {
			warnOnce("refused", String.format("CPU(s) %s refused by the operating system (error %d), e.g. %s: not pinned (further refusals not logged)",
				cpus, NativeAffinity.lastError(), thread.getName()));
			return UNPINNED;
		}
		return () -> {
			// only the pinned thread can restore its own affinity (the thread closes it at its end)
			if (Thread.currentThread()==thread && !before.isEmpty())
				NativeAffinity.setAffinity(before);
		};
	}

	private void warnOnce(String cause, String message) {
		if (warned.add(cause))
			LOGGER.log(System.Logger.Level.WARNING, "[AFFINITY] "+message);
	}

	@Override
	public String toString() {
		if (excluded!=null)
			return "set@rest("+excluded+")";
		String name = switch (mode) {
			case CORE -> "core";
			case COMPACT -> "compact";
			case SPREAD -> "spread";
			case SET -> "set";
			case CPUS -> "cpus="+String.join(",", Arrays.stream(cpus).mapToObj(String::valueOf).toList());
		};
		return scope!=null ? name+"@"+scope : name;
	}
}
