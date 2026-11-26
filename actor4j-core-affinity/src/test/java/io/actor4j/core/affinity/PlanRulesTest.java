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

import static io.actor4j.core.affinity.Topologies.*;
import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.Test;

/**
 * The rules of the plans (core, compact, spread) over many generated topologies: 1 to 64 cores, 1 to 8 L3 groups, all
 * numberings of the sibling CPUs, with all CPUs and with random masks of the process (fixed seed). Independent of
 * the machine: only data.
 */
public class PlanRulesTest {
	static final int[] CORES = {1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 64};
	static final int[] GROUPS = {1, 2, 3, 4, 8};
	static final int MASKS = 5;

	interface Planner {
		int[] plan(CpuTopology topology, int threads, BitSet allowed);
	}

	static final Planner CORE = (topology, threads, allowed) -> topology.plan(threads, allowed);
	static final Planner COMPACT = (topology, threads, allowed) -> topology.planCompact(threads, allowed);
	static final Planner SPREAD = (topology, threads, allowed) -> topology.planSpread(threads, allowed);

	// L3 groups of different size (cores per group)
	static final int[][] UNEVEN = {{8, 6, 4}, {4, 2}, {7, 1}, {3, 5, 2}, {1, 1, 1}, {2, 8}};

	// the shapes: every combination of cores and groups that divides evenly, groups of different size, with every
	// numbering, and some of them with offline CPUs (fixed seed)
	static List<CpuTopology> topologies() {
		List<CpuTopology> result = new ArrayList<>();
		for (int cores : CORES)
			for (int groups : GROUPS)
				if (cores%groups==0)
					for (Siblings siblings : Siblings.values())
						result.add(topology(cores, groups, siblings));
		for (int[] coresPerGroup : UNEVEN)
			for (Siblings siblings : Siblings.values())
				result.add(uneven(coresPerGroup, siblings));
		// offline CPUs: every third shape with more than one CPU, about a quarter of its CPUs offline (CPU 0 too at times)
		Random random = new Random(7);
		List<CpuTopology> offline = new ArrayList<>();
		for (int i=0; i<result.size(); i+=3) {
			CpuTopology base = result.get(i);
			if (base.cpus()<2)
				continue;
			BitSet cpus = new BitSet();
			for (int cpu=0; cpu<base.cpus(); cpu++)
				if (random.nextInt(4)==0)
					cpus.set(cpu);
			if (cpus.cardinality()<base.cpus())
				offline.add(withOffline(base, cpus));
		}
		result.addAll(offline);
		return result;
	}

	// null (all CPUs) and some random masks of the process, each with at least one CPU
	static List<BitSet> masks(CpuTopology topology, Random random) {
		List<BitSet> result = new ArrayList<>();
		result.add(null);
		for (int i=0; i<MASKS; i++) {
			BitSet mask = new BitSet();
			while (mask.isEmpty())
				for (int cpu=0; cpu<topology.cpus(); cpu++)
					if (random.nextInt(3)>0)
						mask.set(cpu);
			result.add(mask);
		}
		return result;
	}

	static BitSet usable(CpuTopology topology, BitSet allowed) {
		BitSet usable = topology.online();
		if (allowed!=null)
			usable.and(allowed);
		return usable;
	}

	// runs the check for every topology, mask and number of threads
	static void forAll(Planner planner, Check check) {
		Random random = new Random(42);
		int plans = 0;
		for (CpuTopology topology : topologies())
			for (BitSet allowed : masks(topology, random)) {
				BitSet usable = usable(topology, allowed);
				for (int threads=1; threads<=usable.cardinality(); threads++) {
					int[] plan = planner.plan(topology, threads, allowed);
					String context = String.format("%s, allowed %s, %d threads: %s", topology, allowed, threads, java.util.Arrays.toString(plan));
					assertNotNull(context, plan);
					assertEquals(context, threads, plan.length);
					check.check(topology, usable, plan, context);
					plans++;
				}
				// more threads than usable CPUs: no plan
				assertNull(planner.plan(topology, usable.cardinality()+1, allowed));
			}
		assertTrue("checked plans: "+plans, plans>1000);
	}

	interface Check {
		void check(CpuTopology topology, BitSet usable, int[] plan, String context);
	}

	// the lowest usable CPU of each core (the first CPU of a core in the plans of core and spread)
	static Set<Integer> primaries(CpuTopology topology, BitSet usable) {
		Map<Integer, Integer> lowest = new HashMap<>();
		usable.stream().forEach(cpu -> lowest.putIfAbsent(topology.core(cpu), cpu));
		return new HashSet<>(lowest.values());
	}

	// the core of CPU 0, if one of its CPUs is usable (else -1)
	static int osCore(CpuTopology topology, BitSet usable) {
		int osCore = topology.core(0);
		return usable.stream().anyMatch(cpu -> topology.core(cpu)==osCore) ? osCore : -1;
	}

	// the usable cores of each L3 group without the core of CPU 0
	static Map<Integer, Integer> freeCores(CpuTopology topology, BitSet usable) {
		Map<Integer, Set<Integer>> cores = new HashMap<>();
		int osCore = topology.core(0);
		usable.stream().filter(cpu -> topology.core(cpu)!=osCore)
			.forEach(cpu -> cores.computeIfAbsent(topology.l3Group(cpu), _ -> new HashSet<>()).add(topology.core(cpu)));
		Map<Integer, Integer> result = new HashMap<>();
		cores.forEach((group, set) -> result.put(group, set.size()));
		return result;
	}

	// rules of all plans: each CPU at most once, only usable CPUs
	static void checkCpus(CpuTopology topology, BitSet usable, int[] plan, String context) {
		Set<Integer> seen = new HashSet<>();
		for (int cpu : plan) {
			assertTrue(context+": CPU "+cpu+" twice", seen.add(cpu));
			assertTrue(context+": CPU "+cpu+" not usable", usable.get(cpu));
		}
	}

	// core and spread: one thread per physical core first, the core of CPU 0 as the last of them, then the sibling CPUs
	static void checkOnePerCore(CpuTopology topology, BitSet usable, int[] plan, String context) {
		Set<Integer> primaries = primaries(topology, usable);
		int cores = primaries.size();
		Set<Integer> coresSeen = new HashSet<>();
		for (int i=0; i<Math.min(plan.length, cores); i++) {
			assertTrue(context+": thread "+i+" not the first CPU of its core", primaries.contains(plan[i]));
			assertTrue(context+": core of thread "+i+" twice", coresSeen.add(topology.core(plan[i])));
		}
		int osCore = osCore(topology, usable);
		if (osCore>=0 && plan.length>=cores)
			assertEquals(context+": the core of CPU 0 not last", osCore, topology.core(plan[cores-1]));
		if (osCore>=0)
			for (int i=0; i<Math.min(plan.length, cores-1); i++)
				assertNotEquals(context+": the core of CPU 0 too early", osCore, topology.core(plan[i]));
	}

	@Test
	public void test_core() {
		forAll(CORE, (topology, usable, plan, context) -> {
			checkCpus(topology, usable, plan, context);
			checkOnePerCore(topology, usable, plan, context);
			// the L3 groups one after the other (blocks), the group with the most free cores first
			int osCore = osCore(topology, usable);
			List<Integer> groupOrder = new ArrayList<>();
			int cores = primaries(topology, usable).size();
			for (int i=0; i<Math.min(plan.length, cores); i++) {
				if (topology.core(plan[i])==osCore)
					continue;
				int group = topology.l3Group(plan[i]);
				if (groupOrder.isEmpty() || groupOrder.get(groupOrder.size()-1)!=group) {
					assertFalse(context+": L3 group "+group+" not in one block", groupOrder.contains(group));
					groupOrder.add(group);
				}
			}
			Map<Integer, Integer> free = freeCores(topology, usable);
			for (int i=1; i<groupOrder.size(); i++)
				assertTrue(context+": a group with fewer free cores first", free.get(groupOrder.get(i-1))>=free.get(groupOrder.get(i)));
		});
	}

	@Test
	public void test_spread() {
		forAll(SPREAD, (topology, usable, plan, context) -> {
			checkCpus(topology, usable, plan, context);
			checkOnePerCore(topology, usable, plan, context);
			// the L3 groups in turn: after k threads (without the core of CPU 0) as many groups as possible
			int osCore = osCore(topology, usable);
			Map<Integer, Integer> free = freeCores(topology, usable);
			Map<Integer, Integer> used = new HashMap<>();
			int cores = primaries(topology, usable).size();
			for (int i=0; i<Math.min(plan.length, cores); i++) {
				if (topology.core(plan[i])==osCore)
					continue;
				used.merge(topology.l3Group(plan[i]), 1, Integer::sum);
				// round robin: no group more than one ahead of a group that still has free cores
				int max = used.values().stream().mapToInt(Integer::intValue).max().orElse(0);
				for (Map.Entry<Integer, Integer> group : free.entrySet()) {
					int count = used.getOrDefault(group.getKey(), 0);
					if (count<group.getValue())
						assertTrue(context+": L3 group "+group.getKey()+" left behind", count>=max-1);
				}
			}
		});
	}

	@Test
	public void test_compact() {
		forAll(COMPACT, (topology, usable, plan, context) -> {
			checkCpus(topology, usable, plan, context);
			// all usable CPUs of a core one after the other: a core once left does not come back
			Set<Integer> left = new HashSet<>();
			for (int i=1; i<plan.length; i++) {
				int previous = topology.core(plan[i-1]), current = topology.core(plan[i]);
				if (previous!=current) {
					left.add(previous);
					assertFalse(context+": core "+current+" comes back", left.contains(current));
				}
			}
			// as few cores as possible: a core is left only when all its usable CPUs are in the plan
			for (int i=1; i<plan.length; i++)
				if (topology.core(plan[i-1])!=topology.core(plan[i])) {
					int core = topology.core(plan[i-1]);
					long inPlan = java.util.Arrays.stream(plan, 0, i).filter(cpu -> topology.core(cpu)==core).count();
					long ofCore = usable.stream().filter(cpu -> topology.core(cpu)==core).count();
					assertEquals(context+": core "+core+" left too early", ofCore, inPlan);
				}
			// the core of CPU 0 at the end
			int osCore = osCore(topology, usable);
			if (osCore>=0) {
				long osCpus = usable.stream().filter(cpu -> topology.core(cpu)==osCore).count();
				for (int i=0; i<plan.length; i++)
					if (topology.core(plan[i])==osCore)
						assertTrue(context+": the core of CPU 0 too early", i>=usable.cardinality()-osCpus);
			}
		});
	}

	@Test
	public void test_one_cpu_per_core() {
		// without sibling CPUs compact is the same as core
		for (int cores : CORES)
			for (int groups : GROUPS)
				if (cores%groups==0) {
					CpuTopology topology = topology(cores, groups, Siblings.NONE);
					for (int threads=1; threads<=cores; threads++)
						assertArrayEquals(topology+" "+threads, topology.plan(threads), topology.planCompact(threads));
				}
	}

	@Test
	public void test_one_l3_group() {
		// with one L3 group spread is the same as core
		for (int cores : CORES)
			for (Siblings siblings : Siblings.values()) {
				CpuTopology topology = topology(cores, 1, siblings);
				for (int threads=1; threads<=topology.cpus(); threads++)
					assertArrayEquals(topology+" "+threads, topology.plan(threads), topology.planSpread(threads));
			}
	}
}
