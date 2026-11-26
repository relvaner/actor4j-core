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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Properties;
import java.util.stream.IntStream;

import org.junit.Test;

import static io.actor4j.core.affinity.Topologies.*;

public class CpuTopologyTest {
	static int[] range(int from, int to, int step) {
		return IntStream.iterate(from, i -> i<to, i -> i+step).toArray();
	}

	static int[] concat(int[]... parts) {
		return Arrays.stream(parts).flatMapToInt(Arrays::stream).toArray();
	}

	@Test
	public void test_counts() {
		CpuTopology topology = topology(16, 2, Siblings.ADJACENT);
		assertEquals(32, topology.cpus());
		assertEquals(16, topology.cores());
		assertEquals(2, topology.l3Groups());
		assertEquals(1, topology.sockets());
		assertEquals(topology.core(30), topology.core(31));
		assertNotEquals(topology.l3Group(15), topology.l3Group(16));

		assertEquals(32, topology(32, 8, Siblings.OFFSET).cores());
		assertEquals(8, topology(32, 8, Siblings.OFFSET).l3Groups());
	}

	@Test
	public void test_plan_siblings_adjacent() {
		CpuTopology topology = topology(16, 2, Siblings.ADJACENT);
		// fits into one L3 group: the group without CPU 0, one thread per physical core
		assertArrayEquals(new int[] {16, 18, 20, 22}, topology.plan(4));
		assertArrayEquals(range(16, 32, 2), topology.plan(8));
		// then the other group, CPU 0 stays free
		assertArrayEquals(concat(range(16, 32, 2), new int[] {2, 4}), topology.plan(10));
		// each physical core once
		assertArrayEquals(concat(range(16, 32, 2), range(2, 16, 2), new int[] {0}), topology.plan(16));
		// then the sibling CPUs, the sibling of CPU 0 at the end
		assertEquals(17, topology.plan(17)[16]);
		assertEquals(1, topology.plan(32)[31]);
	}

	@Test
	public void test_plan_siblings_offset() {
		CpuTopology topology = topology(16, 2, Siblings.OFFSET);
		assertArrayEquals(new int[] {8, 9, 10, 11}, topology.plan(4));
		assertArrayEquals(concat(range(8, 16, 1), range(1, 8, 1), new int[] {0}), topology.plan(16));
		assertArrayEquals(concat(range(8, 16, 1), range(1, 8, 1), new int[] {0}, range(24, 32, 1), range(17, 24, 1), new int[] {16}), topology.plan(32));
	}

	@Test
	public void test_plan_eight_l3_groups() {
		CpuTopology topology = topology(32, 8, Siblings.OFFSET);
		// group 0 has only 3 free cores (core 0 for the operating system), group 1 comes first
		assertArrayEquals(new int[] {4, 5, 6, 7}, topology.plan(4));
		assertArrayEquals(range(4, 12, 1), topology.plan(8));
		assertArrayEquals(concat(range(4, 32, 1), new int[] {1, 2, 3}), topology.plan(31));
		assertEquals(0, topology.plan(32)[31]);
	}

	@Test
	public void test_plan_spread() {
		// two L3 groups in turn, group 1 first (8 free cores, group 0 only 7 without the core of CPU 0)
		assertArrayEquals(new int[] {16, 2, 18, 4}, topology(16, 2, Siblings.ADJACENT).planSpread(4));
		assertArrayEquals(new int[] {16, 2, 18, 4, 20, 6, 22, 8}, topology(16, 2, Siblings.ADJACENT).planSpread(8));
		// all physical cores, the core of CPU 0 last, then the sibling CPUs in the same order
		assertArrayEquals(new int[] {16, 2, 18, 4, 20, 6, 22, 8, 24, 10, 26, 12, 28, 14, 30, 0}, topology(16, 2, Siblings.ADJACENT).planSpread(16));
		assertEquals(17, topology(16, 2, Siblings.ADJACENT).planSpread(17)[16]);
		assertEquals(1, topology(16, 2, Siblings.ADJACENT).planSpread(32)[31]);
		// the same shape with sibling CPUs at n and n+16
		assertArrayEquals(new int[] {8, 1, 9, 2}, topology(16, 2, Siblings.OFFSET).planSpread(4));
		// 8 L3 groups: one thread per group, group 0 (only 3 free cores) last
		assertArrayEquals(new int[] {4, 8, 12, 16, 20, 24, 28, 1}, topology(32, 8, Siblings.OFFSET).planSpread(8));
		// one L3 group: the same as plan
		assertArrayEquals(CpuTopology.fallback(6).plan(6), CpuTopology.fallback(6).planSpread(6));
	}
	
	@Test
	public void test_plan_compact() {
		// all logical CPUs of a core before the next core, the core of CPU 0 last
		assertArrayEquals(new int[] {16, 17, 18, 19}, topology(16, 2, Siblings.ADJACENT).planCompact(4));
		assertArrayEquals(new int[] {8, 24, 9, 25}, topology(16, 2, Siblings.OFFSET).planCompact(4));
		assertEquals(1, topology(16, 2, Siblings.ADJACENT).planCompact(32)[31]);
		assertEquals(0, topology(16, 2, Siblings.ADJACENT).planCompact(32)[30]);
	}
	
	@Test
	public void test_windows_records() {
		// 4 CPUs: cores 0/1 and 2/3, one package, L1 per core, one L3, plus an unknown record (7, processor module)
		java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(5*48+2*56+64).order(java.nio.ByteOrder.LITTLE_ENDIAN);
		for (long mask : new long[] {0b0011, 0b1100})
			processor(buffer, CpuTopology.RELATION_PROCESSOR_CORE, mask);
		processor(buffer, CpuTopology.RELATION_PROCESSOR_PACKAGE, 0b1111);
		cache(buffer, 1, 0b0011);
		cache(buffer, 3, 0b1111);
		int start = buffer.position();
		buffer.putInt(7).putInt(64).position(start+64);
		CpuTopology topology = CpuTopology.fromWindowsRecords(Arrays.copyOf(buffer.array(), buffer.position()));
		assertEquals(4, topology.cpus());
		assertEquals(2, topology.cores());
		assertEquals(1, topology.l3Groups());
		assertEquals(1, topology.sockets());
		assertEquals(topology.core(2), topology.core(3));
		assertArrayEquals(new int[] {2, 0, 3, 1}, topology.plan(4));
	}
	
	// PROCESSOR_RELATIONSHIP with one GROUP_AFFINITY (48 bytes) in group 0
	static void processor(java.nio.ByteBuffer buffer, int relationship, long mask) {
		processor(buffer, relationship, new long[] {mask}, new int[] {0});
	}

	// PROCESSOR_RELATIONSHIP with one GROUP_AFFINITY per group (32+16*n bytes)
	static void processor(java.nio.ByteBuffer buffer, int relationship, long[] masks, int[] groups) {
		int start = buffer.position();
		int size = 32+16*masks.length;
		buffer.putInt(relationship).putInt(size);
		buffer.putShort(start+30, (short)masks.length);
		for (int i=0; i<masks.length; i++) {
			buffer.putLong(start+32+16*i, masks[i]);
			buffer.putShort(start+32+16*i+8, (short)groups[i]);
		}
		buffer.position(start+size);
	}

	// CACHE_RELATIONSHIP with one GROUP_AFFINITY (56 bytes) in group 0
	static void cache(java.nio.ByteBuffer buffer, int level, long mask) {
		cache(buffer, level, mask, 0);
	}

	static void cache(java.nio.ByteBuffer buffer, int level, long mask, int group) {
		int start = buffer.position();
		buffer.putInt(CpuTopology.RELATION_CACHE).putInt(56);
		buffer.put(start+8, (byte)level);
		buffer.putShort(start+38, (short)1);
		buffer.putLong(start+40, mask);
		buffer.putShort(start+48, (short)group);
		buffer.position(start+56);
	}

	@Test
	public void test_windows_efficiency_class() {
		// 2 P-cores (CPUs 0/1, 2/3, EfficiencyClass 1) and 2 E-cores (CPUs 4, 5, EfficiencyClass 0), one L3
		java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(512).order(java.nio.ByteOrder.LITTLE_ENDIAN);
		for (long mask : new long[] {0b000011, 0b001100, 0b010000, 0b100000}) {
			int start = buffer.position();
			processor(buffer, CpuTopology.RELATION_PROCESSOR_CORE, mask);
			buffer.put(start+9, (byte)(mask<0b010000 ? 1 : 0));
		}
		cache(buffer, 3, 0b111111);
		CpuTopology topology = CpuTopology.fromWindowsRecords(Arrays.copyOf(buffer.array(), buffer.position()));
		assertTrue(topology.efficienciesDiffer());
		assertEquals(1, topology.efficiency(3));
		assertEquals(0, topology.efficiency(4));
		assertEquals("{0, 1, 2, 3}", topology.scope("perf").toString());
		assertEquals("{4, 5}", topology.scope("eff").toString());
	}
	
	@Test
	public void test_sysfs_hybrid() throws IOException {
		// Intel hybrid under Linux: /sys/devices/cpu_core/cpus (P-cores) and /sys/devices/cpu_atom/cpus (E-cores)
		Path devices = Files.createTempDirectory("devices");
		Path dir = Files.createDirectories(devices.resolve("system/cpu"));
		Files.writeString(dir.resolve("online"), "0-3\n");
		for (int cpu=0; cpu<4; cpu++) {
			Path topology = Files.createDirectories(dir.resolve("cpu"+cpu+"/topology"));
			Files.writeString(topology.resolve("thread_siblings_list"), cpu<2 ? "0-1\n" : cpu+"\n");
		}
		Files.createDirectories(devices.resolve("cpu_core"));
		Files.writeString(devices.resolve("cpu_core/cpus"), "0-1\n");
		Files.createDirectories(devices.resolve("cpu_atom"));
		Files.writeString(devices.resolve("cpu_atom/cpus"), "2-3\n");
		CpuTopology topology = CpuTopology.fromSysfs(dir);
		assertEquals(3, topology.cores());
		assertEquals("{0, 1}", topology.scope("perf").toString());
		assertEquals("{2, 3}", topology.scope("eff").toString());
	}
	
	@Test
	public void test_sysfs_cpu_capacity() throws IOException {
		// e.g. ARM big.LITTLE: cpu_capacity of each CPU
		Path dir = Files.createTempDirectory("cpu");
		Files.writeString(dir.resolve("online"), "0-1\n");
		for (int cpu=0; cpu<2; cpu++) {
			Path topology = Files.createDirectories(dir.resolve("cpu"+cpu+"/topology"));
			Files.writeString(topology.resolve("thread_siblings_list"), cpu+"\n");
			Files.writeString(dir.resolve("cpu"+cpu+"/cpu_capacity"), cpu==0 ? "1024\n" : "446\n");
		}
		CpuTopology topology = CpuTopology.fromSysfs(dir);
		assertEquals("{0}", topology.scope("perf").toString());
		assertEquals("{1}", topology.scope("eff").toString());
	}
	
	@Test
	public void test_windows_processor_groups() {
		// 2 processor groups with 4 CPUs each (like bcdedit /set groupsize 4): CPUs 0-3 and 64-67, cores 0/1, 2/3,
		// 64/65, 66/67, one package over both groups, one L3 per group
		java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(1024).order(java.nio.ByteOrder.LITTLE_ENDIAN);
		processor(buffer, CpuTopology.RELATION_PROCESSOR_CORE, new long[] {0b0011}, new int[] {0});
		processor(buffer, CpuTopology.RELATION_PROCESSOR_CORE, new long[] {0b1100}, new int[] {0});
		processor(buffer, CpuTopology.RELATION_PROCESSOR_CORE, new long[] {0b0011}, new int[] {1});
		processor(buffer, CpuTopology.RELATION_PROCESSOR_CORE, new long[] {0b1100}, new int[] {1});
		processor(buffer, CpuTopology.RELATION_PROCESSOR_PACKAGE, new long[] {0b1111, 0b1111}, new int[] {0, 1});
		cache(buffer, 3, 0b1111, 0);
		cache(buffer, 3, 0b1111, 1);
		CpuTopology topology = CpuTopology.fromWindowsRecords(Arrays.copyOf(buffer.array(), buffer.position()));
		// CPU numbers 0 .. 67, 4 .. 63 unused (offline)
		assertEquals(68, topology.cpus());
		assertEquals(8, topology.online().cardinality());
		assertFalse(topology.isOnline(4));
		assertTrue(topology.isOnline(64));
		assertEquals(4, topology.cores());
		assertEquals(2, topology.l3Groups());
		assertEquals(1, topology.sockets());
		assertEquals(topology.core(64), topology.core(65));
		// group 1 has more free cores (the core of CPU 0 in group 0): first
		assertArrayEquals(new int[] {64, 66, 2, 0}, topology.plan(4));
		assertArrayEquals(new int[] {64, 66, 2, 0, 65, 67, 3, 1}, topology.plan(8));
		assertNull(topology.plan(9));
	}

	@Test
	public void test_windows_group_numbers() {
		BitSet cpus = NativeAffinity.toGlobal(0b101, 1);
		assertEquals("{64, 66}", cpus.toString());
		assertEquals("{3}", NativeAffinity.toGlobal(0b1000, 0).toString());
	}
	
	@Test
	public void test_plan_each_cpu_once() {
		for (CpuTopology topology : new CpuTopology[] {topology(16, 2, Siblings.ADJACENT), topology(16, 2, Siblings.OFFSET), topology(32, 8, Siblings.OFFSET), CpuTopology.fallback(6)})
			for (int threads=1; threads<=topology.cpus(); threads++) {
				for (int[] plan : new int[][] {topology.plan(threads), topology.planCompact(threads), topology.planSpread(threads)}) {
					assertEquals(threads, plan.length);
					assertEquals(topology+" threads="+threads, threads, Arrays.stream(plan).distinct().count());
				}
			}
	}

	@Test
	public void test_plan_too_many_threads() {
		assertNull(topology(16, 2, Siblings.ADJACENT).plan(33));
		assertNull(topology(16, 2, Siblings.ADJACENT).plan(0));
	}

	@Test
	public void test_fallback() {
		// without layout: CPU 0 last
		assertArrayEquals(new int[] {1, 2, 3, 0}, CpuTopology.fallback(4).plan(4));
	}

	@Test
	public void test_properties() {
		Properties properties = new Properties();
		properties.setProperty("cpu.0", "0,0,0");
		properties.setProperty("cpu.1", "0,0,0");
		properties.setProperty("cpu.2", "0,1,1");
		properties.setProperty("cpu.3", "0,1,1");
		CpuTopology topology = CpuTopology.fromProperties(properties);
		assertEquals(2, topology.cores());
		assertEquals(2, topology.l3Groups());
		assertArrayEquals(new int[] {2, 0, 3, 1}, topology.plan(4));
	}

	@Test
	public void test_sysfs() throws IOException {
		// 4 CPUs, 2 cores with the siblings 0/2 and 1/3, one L3
		Path dir = Files.createTempDirectory("cpu");
		Files.writeString(dir.resolve("online"), "0-3\n");
		for (int cpu=0; cpu<4; cpu++) {
			Path topology = Files.createDirectories(dir.resolve("cpu"+cpu+"/topology"));
			Files.writeString(topology.resolve("physical_package_id"), "0\n");
			Files.writeString(topology.resolve("thread_siblings_list"), cpu%2==0 ? "0,2\n" : "1,3\n");
			Path l1 = Files.createDirectories(dir.resolve("cpu"+cpu+"/cache/index0"));
			Files.writeString(l1.resolve("level"), "1\n");
			Files.writeString(l1.resolve("shared_cpu_list"), cpu+"\n");
			Path l3 = Files.createDirectories(dir.resolve("cpu"+cpu+"/cache/index3"));
			Files.writeString(l3.resolve("level"), "3\n");
			Files.writeString(l3.resolve("shared_cpu_list"), "0-3\n");
		}
		CpuTopology topology = CpuTopology.fromSysfs(dir);
		assertEquals("linux", topology.source());
		assertEquals(2, topology.cores());
		assertEquals(1, topology.l3Groups());
		assertEquals(topology.core(0), topology.core(2));
		assertArrayEquals(new int[] {1, 0, 3, 2}, topology.plan(4));
	}

	@Test
	public void test_parse_list() {
		assertEquals(Arrays.asList(0, 1, 2, 3, 8), CpuTopology.parseList("0-3,8"));
		// order of the list, ; like , (JMH)
		assertEquals(Arrays.asList(8, 2, 4), CpuTopology.parseList("8;2,4"));
	}

	@Test
	public void test_plan_allowed() {
		CpuTopology topology = topology(16, 2, Siblings.OFFSET);
		// taskset -c 16-31 under Linux: only the sibling CPUs of all cores (16 = sibling of 0)
		BitSet siblings = new BitSet();
		siblings.set(16, 32);
		assertArrayEquals(new int[] {24, 25, 26, 27}, topology.plan(4, siblings));
		assertArrayEquals(concat(range(24, 32, 1), range(17, 24, 1), new int[] {16}), topology.plan(16, siblings));
		assertNull(topology.plan(17, siblings));
		// without CPU 0: its sibling CPU 16 still last
		BitSet withoutZero = new BitSet();
		withoutZero.set(1, 32);
		assertEquals(31, Arrays.stream(topology.plan(31, withoutZero)).distinct().count());
		assertNull(topology.plan(32, withoutZero));
	}

	@Test
	public void test_sysfs_offline() throws IOException {
		// CPUs 0, 1, 3 online, CPU 2 offline: one core per CPU
		Path dir = Files.createTempDirectory("cpu");
		Files.writeString(dir.resolve("online"), "0-1,3\n");
		for (int cpu : new int[] {0, 1, 3}) {
			Path topology = Files.createDirectories(dir.resolve("cpu"+cpu+"/topology"));
			Files.writeString(topology.resolve("thread_siblings_list"), cpu+"\n");
		}
		CpuTopology topology = CpuTopology.fromSysfs(dir);
		assertEquals(4, topology.cpus());
		assertFalse(topology.isOnline(2));
		assertEquals(3, topology.cores());
		// CPU 2 never in a plan
		assertArrayEquals(new int[] {1, 3, 0}, topology.plan(3));
		assertNull(topology.plan(4));
	}

	@Test
	public void test_properties_offline() {
		Properties properties = new Properties();
		properties.setProperty("cpu.0", "0,0,0");
		properties.setProperty("cpu.2", "0,2,0");
		CpuTopology topology = CpuTopology.fromProperties(properties);
		assertFalse(topology.isOnline(1));
		assertArrayEquals(new int[] {2, 0}, topology.plan(2));
	}

	@Test
	public void test_detected_once() {
		// once per JVM: the same object for all actor systems
		assertSame(CpuTopology.detected(), CpuTopology.detected());
	}
	
	@Test
	public void test_detect() {
		CpuTopology topology = CpuTopology.detect();
		BitSet allowed = NativeAffinity.processAffinity();
		System.out.printf("CpuTopologyTest: %s, allowed %s, plan(4) = %s%n", topology, allowed, Arrays.toString(topology.plan(4, allowed)));
		// the CPU numbers of the process (taskset, container) are part of the topology
		if (allowed!=null)
			assertTrue(allowed.length()<=topology.cpus());
		assertTrue(topology.cores()<=topology.cpus());
	}
}
