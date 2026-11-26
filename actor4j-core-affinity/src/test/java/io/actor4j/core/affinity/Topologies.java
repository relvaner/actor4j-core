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

import java.util.stream.IntStream;

/**
 * Generated topologies for the tests: only data, independent of the machine the tests run on. A shape is given by
 * the number of physical cores, the number of L3 groups (cores divided evenly, in ascending order) and the numbering
 * of the sibling CPUs.
 */
final class Topologies {
	static final long MB = 1024*1024;

	/** How the operating system numbers the logical CPUs of a core. */
	enum Siblings {
		/** one logical CPU per core: CPU n = core n */
		NONE,
		/** sibling CPUs side by side: CPUs 0/1 = core 0, 2/3 = core 1, ... (usual under Windows) */
		ADJACENT,
		/** sibling CPUs at n and n+cores: CPUs 0 and cores = core 0, ... (usual under Linux on many systems) */
		OFFSET
	}

	private Topologies() {
	}

	/** One socket, the cores divided evenly into l3Groups, without L3 sizes. */
	static CpuTopology topology(int cores, int l3Groups, Siblings siblings) {
		return topology(cores, l3Groups, siblings, null);
	}

	/** Like {@link #topology(int, int, Siblings)}, with the L3 size of each group in bytes (e.g. groups of different size). */
	static CpuTopology topology(int cores, int l3Groups, Siblings siblings, long... l3GroupBytes) {
		if (cores<=0 || l3Groups<=0 || cores%l3Groups!=0)
			throw new IllegalArgumentException(cores+" cores can not be divided into "+l3Groups+" L3 groups");
		if (l3GroupBytes!=null && l3GroupBytes.length!=l3Groups)
			throw new IllegalArgumentException("one L3 size per group");
		int coresPerGroup = cores/l3Groups;
		int cpus = siblings==Siblings.NONE ? cores : 2*cores;
		int[] core = IntStream.range(0, cpus).map(cpu -> coreOf(cpu, cores, siblings)).toArray();
		int[] l3 = IntStream.range(0, cpus).map(cpu -> core[cpu]/coresPerGroup).toArray();
		long[] bytes = l3GroupBytes!=null ? IntStream.range(0, cpus).mapToLong(cpu -> l3GroupBytes[l3[cpu]]).toArray() : null;
		return bytes!=null ? CpuTopology.of(new int[cpus], core, l3, bytes) : CpuTopology.of(new int[cpus], core, l3);
	}

	/** L3 groups of different size: coresPerGroup[g] cores in group g (e.g. {8, 6, 4}, like a CCD with disabled cores). */
	static CpuTopology uneven(int[] coresPerGroup, Siblings siblings) {
		int cores = IntStream.of(coresPerGroup).sum();
		int[] groupOfCore = new int[cores];
		for (int g=0, c=0; g<coresPerGroup.length; g++)
			for (int i=0; i<coresPerGroup[g]; i++)
				groupOfCore[c++] = g;
		int cpus = siblings==Siblings.NONE ? cores : 2*cores;
		int[] core = IntStream.range(0, cpus).map(cpu -> coreOf(cpu, cores, siblings)).toArray();
		int[] l3 = IntStream.range(0, cpus).map(cpu -> groupOfCore[core[cpu]]).toArray();
		return CpuTopology.of(new int[cpus], core, l3);
	}

	/**
	 * A hybrid CPU (like Intel): pCores fast cores with two logical CPUs each (side by
	 * side, CPUs 0 .. 2*pCores-1, class 1), then eCores efficient cores with one logical CPU each (class 0), one L3.
	 */
	static CpuTopology hybrid(int pCores, int eCores) {
		int cpus = 2*pCores+eCores;
		int[] core = IntStream.range(0, cpus).map(cpu -> cpu<2*pCores ? cpu/2 : pCores+(cpu-2*pCores)).toArray();
		int[] efficiency = IntStream.range(0, cpus).map(cpu -> cpu<2*pCores ? 1 : 0).toArray();
		return CpuTopology.of(new int[cpus], core, new int[cpus], null, efficiency);
	}

	/** The topology with the given CPUs offline (missing CPU numbers, like gaps in /sys/devices/system/cpu/online). */
	static CpuTopology withOffline(CpuTopology base, java.util.BitSet offline) {
		java.util.Properties properties = new java.util.Properties();
		for (int cpu=0; cpu<base.cpus(); cpu++)
			if (base.isOnline(cpu) && !offline.get(cpu))
				properties.setProperty("cpu."+cpu, base.socket(cpu)+","+base.core(cpu)+","+base.l3Group(cpu));
		if (properties.isEmpty())
			throw new IllegalArgumentException("all CPUs offline");
		return CpuTopology.fromProperties(properties);
	}

	static int coreOf(int cpu, int cores, Siblings siblings) {
		return switch (siblings) {
			case NONE -> cpu;
			case ADJACENT -> cpu/2;
			case OFFSET -> cpu%cores;
		};
	}
}
