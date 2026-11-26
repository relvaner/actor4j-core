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

import static org.junit.Assert.*;

import java.util.BitSet;
import java.util.Properties;

import org.junit.Test;

import static io.actor4j.core.affinity.Topologies.*;

public class CpuPinningTest {

	// two L3 groups of different size: group 0 (CPUs 0-15) with 96 MB, group 1 (CPUs 16-31) with 32 MB
	static CpuTopology differentL3() {
		return topology(16, 2, Siblings.ADJACENT, 96*MB, 32*MB);
	}

	static BitSet range(int from, int to) {
		BitSet result = new BitSet();
		result.set(from, to);
		return result;
	}

	static BitSet all32() {
		return range(0, 32);
	}

	@Test
	public void test_of() {
		assertEquals("core@cache", CpuPinning.of("CORE@cache", differentL3()).toString());
		assertEquals(CpuPinning.Mode.SET, CpuPinning.of("set@cpus=0-15", differentL3()).mode());
		assertEquals("cpus=0-15", CpuPinning.of("set@cpus=0-15", differentL3()).scope());
		assertEquals("set", CpuPinning.of("set").toString());
		assertEquals("spread@cache", CpuPinning.of("SPREAD@cache", differentL3()).toString());
		assertEquals(CpuPinning.Mode.SPREAD, CpuPinning.of("spread").mode());
		assertEquals("compact@l3=1", CpuPinning.of("compact@l3=1", differentL3()).toString());
	}

	@Test(expected=IllegalArgumentException.class)
	public void test_of_unknown_scope() {
		CpuPinning.of("core@fast", differentL3());
	}

	@Test(expected=IllegalArgumentException.class)
	public void test_of_unknown_mode() {
		CpuPinning.of("socket@cache", differentL3());
	}

	// checked against the topology when parsed, not first in the threads (where a failure went unnoticed)
	@Test(expected=IllegalArgumentException.class)
	public void test_of_unknown_l3_group() {
		CpuPinning.of("core@l3=5", differentL3());
	}
	
	@Test(expected=IllegalArgumentException.class)
	public void test_of_scope_without_cpus() {
		CpuPinning.of("set@cpus=40-47", differentL3());
	}
	
	@Test(expected=IllegalArgumentException.class)
	public void test_of_unknown_cpu() {
		CpuPinning.of("cpus=2,40", differentL3());
	}
	
	@Test
	public void test_scopes_l3_sizes_differ() {
		CpuTopology topology = differentL3();
		assertTrue(topology.l3SizesDiffer());
		assertEquals(96*MB, topology.l3Size(0));
		assertEquals(range(0, 16), topology.scope("cache"));
		assertEquals(range(16, 32), topology.scope("freq"));
		assertEquals(range(16, 32), topology.scope("l3=1"));
		assertEquals(range(4, 8), topology.scope("cpus=4-7"));
	}

	@Test
	public void test_scopes_same_size() {
		// L3 groups of the same size: cache and freq give all CPUs
		CpuTopology topology = topology(16, 2, Siblings.ADJACENT);
		assertFalse(topology.l3SizesDiffer());
		assertEquals(all32(), topology.scope("cache"));
		assertEquals(all32(), topology.scope("freq"));
	}

	@Test(expected=IllegalArgumentException.class)
	public void test_scope_l3_unknown() {
		differentL3().scope("l3=2");
	}

	@Test
	public void test_plans_in_scope() {
		CpuTopology topology = differentL3();
		// the group with the larger L3: CPU 0 (core 0) last
		assertArrayEquals(new int[] {2, 4, 6, 8}, CpuPinning.of(CpuPinning.Mode.CORE, "cache", topology, all32()).plan(4));
		assertArrayEquals(new int[] {2, 4, 6, 8, 10, 12, 14, 0}, CpuPinning.of(CpuPinning.Mode.CORE, "cache", topology, all32()).plan(8));
		// the other group
		assertArrayEquals(new int[] {16, 18, 20, 22}, CpuPinning.of(CpuPinning.Mode.CORE, "freq", topology, all32()).plan(4));
		assertArrayEquals(new int[] {16, 17, 18, 19}, CpuPinning.of(CpuPinning.Mode.COMPACT, "freq", topology, all32()).plan(4));
		// spread over both groups, inside one group the same as core
		assertArrayEquals(new int[] {16, 2, 18, 4}, CpuPinning.of(CpuPinning.Mode.SPREAD, null, topology, all32()).plan(4));
		assertArrayEquals(new int[] {16, 18, 20, 22}, CpuPinning.of(CpuPinning.Mode.SPREAD, "freq", topology, all32()).plan(4));
		// more threads than CPUs in the scope
		assertNull(CpuPinning.of(CpuPinning.Mode.CORE, "freq", topology, all32()).plan(17));
		// scope and process mask together
		assertArrayEquals(new int[] {20, 22}, CpuPinning.of(CpuPinning.Mode.CORE, "freq", topology, range(20, 24)).plan(2));
	}

	@Test
	public void test_scopes_hybrid() {
		// 8 P-cores (CPUs 0-15, two each), 16 E-cores (CPUs 16-31), one L3
		CpuTopology topology = hybrid(8, 16);
		assertTrue(topology.efficienciesDiffer());
		assertFalse(topology.l3SizesDiffer());
		assertEquals(range(0, 16), topology.scope("perf"));
		assertEquals(range(16, 32), topology.scope("eff"));
		// the P-cores: one thread per core, the core of CPU 0 last
		assertArrayEquals(new int[] {2, 4, 6, 8}, CpuPinning.of(CpuPinning.Mode.CORE, "perf", topology, all32()).plan(4));
		// the E-cores (one CPU each)
		assertArrayEquals(new int[] {16, 17, 18, 19}, CpuPinning.of(CpuPinning.Mode.CORE, "eff", topology, all32()).plan(4));
		assertEquals(range(16, 32), CpuPinning.of(CpuPinning.Mode.SET, "eff", topology, all32()).usable());
		// without the scope core takes the cores in the order of their CPUs: the P-cores first here (no guarantee)
		assertArrayEquals(new int[] {2, 4, 6, 8}, CpuPinning.of(CpuPinning.Mode.CORE, null, topology, all32()).plan(4));
		assertEquals("core@perf", CpuPinning.of("core@perf", topology).toString());
		assertEquals("set@eff", CpuPinning.of("SET@eff", topology).toString());
	}
	
	@Test
	public void test_scopes_one_class() {
		// no hybrid CPU: perf and eff give all CPUs
		CpuTopology topology = topology(16, 2, Siblings.ADJACENT);
		assertFalse(topology.efficienciesDiffer());
		assertEquals(all32(), topology.scope("perf"));
		assertEquals(all32(), topology.scope("eff"));
	}
	
	@Test
	public void test_efficiency_from_properties() {
		Properties properties = new Properties();
		properties.setProperty("cpu.0", "0,0,0,,1");
		properties.setProperty("cpu.1", "0,1,0,,0");
		CpuTopology topology = CpuTopology.fromProperties(properties);
		assertEquals(1, topology.efficiency(0));
		assertEquals(range(0, 1), topology.scope("perf"));
		assertEquals(range(1, 2), topology.scope("eff"));
	}
	
	@Test
	public void test_set() {
		CpuPinning set = CpuPinning.of(CpuPinning.Mode.SET, "cache", differentL3(), all32());
		assertNull(set.plan(4));
		assertEquals(range(0, 16), set.usable());
	}

	@Test
	public void test_remaining() {
		// thread bound threads 1:1 in group 1, the rest: whole cores not used by them
		CpuPinning bound = CpuPinning.of(CpuPinning.Mode.CORE, "freq", differentL3(), all32());
		CpuPinning rest = bound.remaining(4);
		assertEquals(CpuPinning.Mode.SET, rest.mode());
		assertEquals("set@rest(core@freq)", rest.toString());
		// plan 16, 18, 20, 22 = cores 8-11 = CPUs 16-23, their sibling CPUs 17, 19, 21, 23 too
		BitSet expected = all32();
		expected.clear(16, 24);
		assertEquals(expected, rest.usable());
		// all cores used: only the CPUs of the plan are excluded
		CpuPinning allCores = CpuPinning.of(CpuPinning.Mode.CORE, null, differentL3(), all32());
		BitSet siblings = allCores.remaining(16).usable();
		assertEquals(16, siblings.cardinality());
		for (int cpu : allCores.plan(16))
			assertFalse(siblings.get(cpu));
	}

	@Test
	public void test_l3_sizes_from_properties() {
		Properties properties = new Properties();
		properties.setProperty("cpu.0", "0,0,0,98304");
		properties.setProperty("cpu.1", "0,1,1,32768");
		CpuTopology topology = CpuTopology.fromProperties(properties);
		assertEquals(96*MB, topology.l3Size(0));
		assertEquals(range(0, 1), topology.scope("cache"));
	}

	@Test
	public void test_parse_size() {
		assertEquals(32*MB, CpuTopology.parseSize("32768K"));
		assertEquals(96*MB, CpuTopology.parseSize("96M"));
		assertEquals(0, CpuTopology.parseSize(null));
		assertEquals(0, CpuTopology.parseSize("x"));
	}
}
