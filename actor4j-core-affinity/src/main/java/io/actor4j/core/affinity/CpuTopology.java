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

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The layout of the logical CPUs: physical core, L3 group and socket.
 * <ul>
 * <li>A physical core has one or more logical CPUs (hardware threads, SMT on AMD, Hyper-Threading on Intel). The
 * logical CPUs of the same core are called sibling CPUs here.</li>
 * <li>An L3 group are the CPUs that share one L3 cache, e.g. a CCD/CCX on AMD Ryzen, Threadripper and EPYC, a
 * socket on most Intel CPUs.</li>
 * </ul>
 * The operating systems give no common view of L3 groups, therefore here.
 * <p>
 * Sources ({@link #detect()}): a properties file ({@code -Dactor4j.cpu.topology=file}, see
 * {@link #fromProperties(Properties)}), Linux ({@code /sys/devices/system/cpu}, also with offline CPUs), Windows
 * ({@code GetLogicalProcessorInformationEx}, all processor groups: CPU number = group * 64 + number in the group), otherwise one core per CPU in one L3 group.
 * <p>
 * {@link #plan(int, BitSet)} gives the CPU of each actor thread, only from the CPUs the process may use.
 */
public final class CpuTopology {
	public static final String PROPERTY = "actor4j.cpu.topology";

	// per CPU number (0 .. cpus()-1): dense ids in the order of the lowest CPU, offline CPUs have ids of their own
	private final int[] socket;
	private final int[] core;
	private final int[] l3;
	// size of the L3 cache of each CPU in bytes, 0 if unknown
	private final long[] l3Bytes;
	// class of the core of each CPU, higher = faster (Intel hybrid: P-cores above E-cores), 0 if unknown or all the same
	private final int[] efficiency;
	private final BitSet online;
	private final String source;

	private CpuTopology(int[] socket, int[] core, int[] l3, long[] l3Bytes, int[] efficiency, BitSet online, String source) {
		if (socket.length==0 || socket.length!=core.length || socket.length!=l3.length || (l3Bytes!=null && l3Bytes.length!=l3.length))
			throw new IllegalArgumentException("socket, core, l3 (and l3Bytes) need one entry per CPU");
		this.socket = dense(socket);
		this.core = dense(core);
		this.l3 = dense(l3);
		this.l3Bytes = l3Bytes!=null ? l3Bytes.clone() : new long[l3.length];
		if (efficiency!=null && efficiency.length!=l3.length)
			throw new IllegalArgumentException("efficiency needs one entry per CPU");
		this.efficiency = efficiency!=null ? efficiency.clone() : new int[l3.length];
		this.online = online!=null ? (BitSet)online.clone() : all(socket.length);
		this.source = source;
	}

	/**
	 * @param socket socket per CPU
	 * @param core physical core per CPU (CPUs of the same core are sibling CPUs, SMT on AMD, Hyper-Threading on
	 * Intel), unique over all sockets
	 * @param l3 L3 group per CPU (CPUs with a shared L3 cache), unique over all sockets
	 */
	public static CpuTopology of(int[] socket, int[] core, int[] l3) {
		return new CpuTopology(socket.clone(), core.clone(), l3.clone(), null, null, null, "given");
	}

	/** Like {@link #of(int[], int[], int[])}, with the size of the L3 cache of each CPU in bytes (for {@code @cache}, {@code @freq}). */
	public static CpuTopology of(int[] socket, int[] core, int[] l3, long[] l3Bytes) {
		return new CpuTopology(socket.clone(), core.clone(), l3.clone(), l3Bytes, null, null, "given");
	}
	
	/**
	 * Like {@link #of(int[], int[], int[], long[])} (l3Bytes may be null), with the class of the core of each CPU,
	 * higher = faster (for {@code @perf}, {@code @eff}, e.g. P-cores 1 and E-cores 0 on Intel hybrid CPUs).
	 */
	public static CpuTopology of(int[] socket, int[] core, int[] l3, long[] l3Bytes, int[] efficiency) {
		return new CpuTopology(socket.clone(), core.clone(), l3.clone(), l3Bytes, efficiency, null, "given");
	}

	// the result of detect() for this JVM (the topology does not change at runtime), with its failure
	private static final ReentrantLock DETECTED_LOCK = new ReentrantLock();
	private static volatile CpuTopology detected;
	private static volatile RuntimeException detectedFailure;

	/**
	 * {@link #detect()} once per JVM: actor systems created one after the other (e.g. one per benchmark iteration)
	 * share the result instead of reading sysfs or calling the operating system each time. A failure (e.g. an
	 * unreadable -Dactor4j.cpu.topology file) is thrown again on each call.
	 */
	public static CpuTopology detected() {
		CpuTopology result = detected;
		if (result==null) {
			DETECTED_LOCK.lock();
			try {
				if (detected==null && detectedFailure==null)
					try {
						detected = detect();
					}
					catch (RuntimeException e) {
						detectedFailure = e;
					}
				if (detectedFailure!=null)
					throw detectedFailure;
				result = detected;
			}
			finally {
				DETECTED_LOCK.unlock();
			}
		}
		return result;
	}

	// first source that works: properties file, Linux, Windows, fallback (each call detects anew, see detected())
	public static CpuTopology detect() {
		String file = System.getProperty(PROPERTY);
		if (file!=null && !file.isBlank()) {
			try (InputStream in = Files.newInputStream(Paths.get(file))) {
				Properties properties = new Properties();
				properties.load(in);
				return fromProperties(properties);
			}
			catch (IOException e) {
				throw new IllegalArgumentException(String.format("%s=%s not readable: %s", PROPERTY, file, e), e);
			}
		}

		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		try {
			if (os.contains("linux")) {
				CpuTopology result = fromSysfs(Paths.get("/sys/devices/system/cpu"));
				if (result!=null)
					return result;
			}
			else if (os.contains("windows")) {
				CpuTopology result = fromWindows();
				if (result!=null)
					return result;
			}
		}
		catch (IOException | RuntimeException | LinkageError e) {
			System.getLogger(CpuTopology.class.getName()).log(System.Logger.Level.WARNING, "[AFFINITY] CPU topology not detected: "+e);
		}

		// the CPU numbers of the process mask (availableProcessors() is a count, not the highest number)
		BitSet allowed = NativeAffinity.processAffinity();
		return fallback(Math.max(Runtime.getRuntime().availableProcessors(), allowed!=null ? allowed.length() : 0));
	}

	// one core per CPU, one L3 group: no knowledge about sibling CPUs and L3 groups
	public static CpuTopology fallback(int cpus) {
		int[] zero = new int[cpus];
		return new CpuTopology(zero, IntStream.range(0, cpus).toArray(), zero.clone(), null, null, null, "fallback");
	}

	/**
	 * One line per CPU: {@code cpu.N=socket,core,l3[,l3 size in KB]}, e.g. {@code cpu.0=0,0,0,98304} and
	 * {@code cpu.1=0,0,0,98304} for two sibling CPUs of core 0 in L3 group 0 with 96 MB L3. A missing CPU number
	 * counts as offline.
	 */
	public static CpuTopology fromProperties(Properties properties) {
		int cpus = 0;
		for (String key : properties.stringPropertyNames())
			if (key.startsWith("cpu."))
				cpus = Math.max(cpus, Integer.parseInt(key.substring(4).trim())+1);
		if (cpus==0)
			throw new IllegalArgumentException("no cpu.N entries");
		int[] socket = new int[cpus], core = new int[cpus], l3 = new int[cpus];
		long[] l3Bytes = new long[cpus];
		int[] efficiency = new int[cpus];
		BitSet online = new BitSet(cpus);
		for (int cpu=0; cpu<cpus; cpu++) {
			String value = properties.getProperty("cpu."+cpu);
			if (value==null) {
				offline(cpu, socket, core, l3);
				continue;
			}
			String[] parts = value.split(",");
			if (parts.length<3 || parts.length>5)
				throw new IllegalArgumentException("cpu."+cpu+"="+value+" (expected: socket,core,l3[,l3 size in KB[,class of the core]])");
			socket[cpu] = Integer.parseInt(parts[0].trim());
			core[cpu] = Integer.parseInt(parts[1].trim());
			l3[cpu] = Integer.parseInt(parts[2].trim());
			if (parts.length>=4 && !parts[3].isBlank())
				l3Bytes[cpu] = Long.parseLong(parts[3].trim())*1024;
			if (parts.length==5)
				efficiency[cpu] = Integer.parseInt(parts[4].trim());
			online.set(cpu);
		}
		return new CpuTopology(socket, core, l3, l3Bytes, efficiency, online, "properties");
	}

	// Linux: cpuDir = /sys/devices/system/cpu, null without topology information
	static CpuTopology fromSysfs(Path cpuDir) throws IOException {
		Path onlineFile = cpuDir.resolve("online");
		if (!Files.isReadable(onlineFile))
			return null;
		BitSet online = new BitSet();
		for (int cpu : parseList(read(onlineFile)))
			online.set(cpu);
		int cpus = online.length();

		Map<String, Integer> sockets = new HashMap<>(), cores = new HashMap<>(), groups = new HashMap<>();
		int[] socket = new int[cpus], core = new int[cpus], l3 = new int[cpus];
		long[] l3Bytes = new long[cpus];
		for (int cpu=0; cpu<cpus; cpu++) {
			if (!online.get(cpu)) {
				offline(cpu, socket, core, l3);
				continue;
			}
			Path dir = cpuDir.resolve("cpu"+cpu);
			String pkg = readOrNull(dir.resolve("topology/physical_package_id"));
			String siblings = readOrNull(dir.resolve("topology/thread_siblings_list"));
			if (siblings==null)
				siblings = readOrNull(dir.resolve("topology/core_cpus_list"));
			if (siblings==null)
				return null;
			String group = null;
			for (int index=0; index<16 && group==null; index++) {
				Path cache = dir.resolve("cache/index"+index);
				if ("3".equals(readOrNull(cache.resolve("level")))) {
					group = readOrNull(cache.resolve("shared_cpu_list"));
					l3Bytes[cpu] = parseSize(readOrNull(cache.resolve("size")));
				}
			}
			if (pkg==null)
				pkg = "0";
			// without L3 information (e.g. some VMs): the socket as L3 group
			String groupKey = group!=null ? normalize(group) : "socket "+pkg;
			socket[cpu] = sockets.computeIfAbsent(pkg, _ -> sockets.size());
			core[cpu] = cores.computeIfAbsent(normalize(siblings), _ -> cores.size());
			l3[cpu] = groups.computeIfAbsent(groupKey, _ -> groups.size());
		}
		return new CpuTopology(socket, core, l3, l3Bytes, efficiency(cpuDir, online, cpus), online, "linux");
	}
	
	/**
	 * Linux: the class of the core of each CPU. Intel hybrid CPUs: /sys/devices/cpu_core/cpus (P-cores, class 1) and
	 * /sys/devices/cpu_atom/cpus (E-cores, class 0), otherwise cpu_capacity of each CPU (e.g. ARM big.LITTLE), 0 for all
	 * without information.
	 */
	static int[] efficiency(Path cpuDir, BitSet online, int cpus) {
		int[] result = new int[cpus];
		Path devices = cpuDir.getParent()!=null && cpuDir.getParent().getParent()!=null ? cpuDir.getParent().getParent() : null;
		String pCores = devices!=null ? readOrNull(devices.resolve("cpu_core/cpus")) : null;
		String eCores = devices!=null ? readOrNull(devices.resolve("cpu_atom/cpus")) : null;
		if (pCores!=null && eCores!=null) {
			for (int cpu : parseList(pCores))
				if (cpu<cpus)
					result[cpu] = 1;
			return result;
		}
		for (int cpu=0; cpu<cpus; cpu++)
			if (online.get(cpu)) {
				String capacity = readOrNull(cpuDir.resolve("cpu"+cpu+"/cpu_capacity"));
				if (capacity!=null)
					try {
						result[cpu] = Integer.parseInt(capacity.trim());
					}
					catch (NumberFormatException e) {
						// unknown: 0
					}
			}
		return result;
	}

	// "32768K", "96M" (sysfs) -> bytes, 0 if unknown
	static long parseSize(String size) {
		if (size==null || size.isBlank())
			return 0;
		String value = size.trim().toUpperCase(Locale.ROOT);
		long factor = value.endsWith("K") ? 1024 : value.endsWith("M") ? 1024*1024 : value.endsWith("G") ? 1024L*1024*1024 : 1;
		try {
			return Long.parseLong(factor>1 ? value.substring(0, value.length()-1) : value)*factor;
		}
		catch (NumberFormatException e) {
			return 0;
		}
	}

	// an offline CPU: ids of its own (negative, so that they meet no real id), excluded from plans and counts
	private static void offline(int cpu, int[] socket, int[] core, int[] l3) {
		socket[cpu] = core[cpu] = l3[cpu] = -1-cpu;
	}

	// Windows: all processor groups (CPU number = group * 64 + number in the group), null without information
	static CpuTopology fromWindows() {
		byte[] records = NativeAffinity.logicalProcessorInformation();
		return records!=null ? fromWindowsRecords(records) : null;
	}
	
	// relationships of SYSTEM_LOGICAL_PROCESSOR_INFORMATION_EX
	static final int RELATION_PROCESSOR_CORE = 0;
	static final int RELATION_CACHE = 2;
	static final int RELATION_PROCESSOR_PACKAGE = 3;
	
	/**
	 * Parses the records of {@code GetLogicalProcessorInformationEx(RelationAll)} (x64 layout), other records (NUMA,
	 * groups, dies, modules) are skipped by their size:
	 * <pre>
	 * record:    +0 DWORD Relationship, +4 DWORD Size
	 * core, pkg: +8 BYTE Flags, +9 BYTE EfficiencyClass (core: higher = faster), +30 WORD GroupCount, +32 GROUP_AFFINITY[GroupCount]
	 * cache:     +8 BYTE Level, +38 WORD GroupCount (0: one, older Windows), +40 GROUP_AFFINITY[]
	 * GROUP_AFFINITY (16 bytes): +0 KAFFINITY Mask, +8 WORD Group
	 * </pre>
	 * All processor groups: CPU number = group * 64 + number in the group, unused numbers (a group with fewer than 64
	 * CPUs) are offline.
	 */
	static CpuTopology fromWindowsRecords(byte[] records) {
		ByteBuffer buffer = ByteBuffer.wrap(records).order(ByteOrder.LITTLE_ENDIAN);
		List<BitSet> coreSets = new ArrayList<>(), packageSets = new ArrayList<>(), l3Sets = new ArrayList<>();
		List<Long> l3Sizes = new ArrayList<>();
		List<Integer> coreClasses = new ArrayList<>();
		for (int offset=0; offset+8<=records.length; ) {
			int relationship = buffer.getInt(offset);
			int size = buffer.getInt(offset+4);
			if (size<8 || offset+size>records.length)
				break;
			if (relationship==RELATION_PROCESSOR_CORE || relationship==RELATION_PROCESSOR_PACKAGE) {
				(relationship==RELATION_PROCESSOR_CORE ? coreSets : packageSets).add(
					groupAffinities(buffer, offset, size, 32, Short.toUnsignedInt(buffer.getShort(offset+30))));
				if (relationship==RELATION_PROCESSOR_CORE)
					coreClasses.add(Byte.toUnsignedInt(buffer.get(offset+9))); // +9 BYTE EfficiencyClass
			}
			else if (relationship==RELATION_CACHE && buffer.get(offset+8)==3)
			{
				l3Sets.add(groupAffinities(buffer, offset, size, 40, Math.max(1, Short.toUnsignedInt(buffer.getShort(offset+38)))));
				l3Sizes.add(Integer.toUnsignedLong(buffer.getInt(offset+12))); // +12 DWORD CacheSize
			}
			offset += size;
		}
		
		BitSet online = new BitSet();
		for (BitSet set : coreSets)
			online.or(set);
		if (online.isEmpty())
			return null;
		int cpus = online.length();
		
		int[] socket = new int[cpus], core = new int[cpus], l3 = new int[cpus];
		Arrays.fill(socket, -1);
		Arrays.fill(l3, -1);
		for (int cpu=0; cpu<cpus; cpu++)
			if (!online.get(cpu))
				offline(cpu, socket, core, l3);
		assign(core, coreSets);
		assign(socket, packageSets);
		assign(l3, l3Sets);
		for (int cpu=0; cpu<cpus; cpu++)
			if (online.get(cpu)) {
				if (socket[cpu]<0)
					socket[cpu] = 0;
				if (l3[cpu]<0)
					l3[cpu] = 1_000_000+socket[cpu]; // without own L3: the socket
			}
		long[] l3Bytes = new long[cpus];
		for (int i=0; i<l3Sets.size(); i++) {
			final long bytes = l3Sizes.get(i);
			l3Sets.get(i).stream().filter(cpu -> cpu<cpus).forEach(cpu -> l3Bytes[cpu] = bytes);
		}
		int[] efficiency = new int[cpus];
		for (int i=0; i<coreSets.size(); i++) {
			final int coreClass = coreClasses.get(i);
			coreSets.get(i).stream().filter(cpu -> cpu<cpus).forEach(cpu -> efficiency[cpu] = coreClass);
		}
		return new CpuTopology(socket, core, l3, l3Bytes, efficiency, online, "windows");
	}
	
	// the GROUP_AFFINITY array of a record (at offset+first) as CPU numbers
	private static BitSet groupAffinities(ByteBuffer buffer, int offset, int size, int first, int count) {
		BitSet result = new BitSet();
		for (int i=0; i<count && first+16*(i+1)<=size; i++) {
			int at = offset+first+16*i;
			result.or(NativeAffinity.toGlobal(buffer.getLong(at), Short.toUnsignedInt(buffer.getShort(at+8))));
		}
		return result;
	}
	
	private static void assign(int[] target, List<BitSet> sets) {
		for (int id=0; id<sets.size(); id++) {
			final int value = id;
			sets.get(id).stream().filter(cpu -> cpu<target.length).forEach(cpu -> target[cpu] = value);
		}
	}

	// the CPU numbers: 0 .. cpus()-1 (with offline CPUs)
	public int cpus() {
		return core.length;
	}

	public BitSet online() {
		return (BitSet)online.clone();
	}

	public boolean isOnline(int cpu) {
		return online.get(cpu);
	}

	public int cores() {
		return count(core);
	}

	public int l3Groups() {
		return count(l3);
	}

	public int sockets() {
		return count(socket);
	}

	public int socket(int cpu) {
		return socket[cpu];
	}

	public int core(int cpu) {
		return core[cpu];
	}

	public int l3Group(int cpu) {
		return l3[cpu];
	}

	// the size of the L3 cache of the CPU in bytes, 0 if unknown
	public long l3Size(int cpu) {
		return l3Bytes[cpu];
	}

	// the class of the core of the CPU, higher = faster (e.g. P-core above E-core), 0 if unknown
	public int efficiency(int cpu) {
		return efficiency[cpu];
	}
	
	// true if the cores have different classes (e.g. Intel hybrid CPUs with P- and E-cores)
	public boolean efficienciesDiffer() {
		return online.stream().map(cpu -> efficiency[cpu]).distinct().count()>1;
	}
	
	// true if the L3 groups have different sizes (e.g. AMD X3D CPUs with two CCDs: one with 3D V-Cache)
	public boolean l3SizesDiffer() {
		return online.stream().mapToLong(cpu -> l3Bytes[cpu]).filter(bytes -> bytes>0).distinct().count()>1;
	}

	/**
	 * The CPUs of a scope (online CPUs only):
	 * <ul>
	 * <li>{@code cache}: the L3 group(s) with the largest L3 (e.g. the CCD with 3D V-Cache of an AMD X3D CPU)</li>
	 * <li>{@code freq}: the other L3 groups (there: the CCD with the higher clock)</li>
	 * <li>{@code perf}: the CPUs of the fastest class of cores (e.g. the P-cores of an Intel hybrid CPU)</li>
	 * <li>{@code eff}: the CPUs of the other cores (there: the E-cores)</li>
	 * <li>{@code l3=N}: L3 group N (in the order of the lowest CPU)</li>
	 * <li>{@code cpus=list}: the CPUs of the list ({@code 16-31}, {@code 0,2,4}, {@code ;} like {@code ,})</li>
	 * </ul>
	 * With L3 groups of the same size (or unknown sizes) {@code cache} and {@code freq} give all online CPUs, with
	 * one class of cores (no hybrid CPU) {@code perf} and {@code eff} as well.
	 */
	public BitSet scope(String scope) {
		String value = scope.trim().toLowerCase(Locale.ROOT);
		BitSet result = new BitSet();
		if (value.equals("cache") || value.equals("freq")) {
			if (!l3SizesDiffer())
				return online();
			long largest = online.stream().mapToLong(cpu -> l3Bytes[cpu]).max().orElse(0);
			boolean cache = value.equals("cache");
			online.stream().filter(cpu -> (l3Bytes[cpu]==largest)==cache).forEach(result::set);
		}
		else if (value.equals("perf") || value.equals("eff")) {
			if (!efficienciesDiffer())
				return online();
			int fastest = online.stream().map(cpu -> efficiency[cpu]).max().orElse(0);
			boolean perf = value.equals("perf");
			online.stream().filter(cpu -> (efficiency[cpu]==fastest)==perf).forEach(result::set);
		}
		else if (value.startsWith("l3=")) {
			int group = Integer.parseInt(value.substring(3).trim());
			if (group<0 || group>=l3Groups())
				throw new IllegalArgumentException(String.format("l3=%d: only L3 groups 0 .. %d", group, l3Groups()-1));
			online.stream().filter(cpu -> l3[cpu]==group).forEach(result::set);
		}
		else if (value.startsWith("cpus=")) {
			for (int cpu : parseList(value.substring(5)))
				result.set(cpu);
			result.and(online);
		}
		else
			throw new IllegalArgumentException("Unknown scope '"+scope+"' (cache, freq, perf, eff, l3=N, cpus=list)");
		return result;
	}

	public String source() {
		return source;
	}

	/** {@link #plan(int, BitSet)} with all online CPUs. */
	public int[] plan(int threads) {
		return plan(threads, null, Order.CORE);
	}

	/**
	 * The CPU of each actor thread (index = thread), only from the allowed CPUs (e.g. the mask of the process with
	 * {@code taskset} or {@code start /affinity}, null: all online CPUs), null for more threads than allowed CPUs (no
	 * pinning then), one thread per physical core first:
	 * <ol>
	 * <li>one thread per physical core, the core of CPU 0 stays free for the operating system as long as possible,</li>
	 * <li>the L3 groups (e.g. CCDs, sockets) one after the other, the group with the most free cores first: up to
	 * its size all threads share one L3 cache,</li>
	 * <li>then the core of CPU 0,</li>
	 * <li>then the sibling CPUs (SMT on AMD, Hyper-Threading on Intel) in the same order, the siblings of CPU 0 at
	 * the end.</li>
	 * </ol>
	 * With as many threads as allowed CPUs each of them has exactly one thread.
	 */
	public int[] plan(int threads, BitSet allowed) {
		return plan(threads, allowed, Order.CORE);
	}

	/** {@link #planCompact(int, BitSet)} with all online CPUs. */
	public int[] planCompact(int threads) {
		return plan(threads, null, Order.COMPACT);
	}
	
	/**
	 * Like {@link #plan(int, BitSet)} (L3 groups one after the other, the group with the most free cores first, the
	 * core of CPU 0 last), but compact: all logical CPUs of a core (its sibling CPUs, SMT on AMD, Hyper-Threading
	 * on Intel) before the next core. So the threads use as few physical cores and L3 groups as possible, two
	 * threads may share one core. With one logical CPU per core the same as {@link #plan(int, BitSet)}.
	 */
	public int[] planCompact(int threads, BitSet allowed) {
		return plan(threads, allowed, Order.COMPACT);
	}
	
	/** {@link #planSpread(int, BitSet)} with all online CPUs. */
	public int[] planSpread(int threads) {
		return plan(threads, null, Order.SPREAD);
	}
	
	/**
	 * Like {@link #plan(int, BitSet)} (one thread per physical core first, the core of CPU 0 last, the sibling CPUs
	 * at the end), but spread over the L3 groups: their cores in turn (the first core of each group, then the second
	 * one of each group, ...), the group with the most free cores first. So the threads use as many L3 groups (and
	 * so as much L3 cache) as possible, at the price of messages between the groups. With one L3 group the same as
	 * {@link #plan(int, BitSet)}.
	 */
	public int[] planSpread(int threads, BitSet allowed) {
		return plan(threads, allowed, Order.SPREAD);
	}
	
	// the order of the CPUs in a plan
	private enum Order {
		// one thread per physical core, the L3 groups one after the other
		CORE,
		// all logical CPUs of a core before the next core
		COMPACT,
		// one thread per physical core, the L3 groups in turn
		SPREAD
	}
	
	private int[] plan(int threads, BitSet allowed, Order mode) {
		BitSet usable = online();
		if (allowed!=null)
			usable.and(allowed);
		if (threads<=0 || threads>usable.cardinality())
			return null;

		// usable CPUs per core (ascending), first = primary, the others = sibling CPUs
		Map<Integer, List<Integer>> cpusOfCore = new LinkedHashMap<>();
		usable.stream().forEach(cpu -> cpusOfCore.computeIfAbsent(core[cpu], _ -> new ArrayList<>()).add(cpu));
		// the usable CPUs of the core of CPU 0 (operating system, interrupts) at the end, also if only a sibling CPU of it is usable
		List<Integer> osCpus = cpusOfCore.containsKey(core[0]) ? cpusOfCore.remove(core[0]) : List.of();

		// cores per L3 group, in the order of their first CPU
		Map<Integer, List<List<Integer>>> coresOfGroup = new LinkedHashMap<>();
		for (List<Integer> cpus : cpusOfCore.values())
			coresOfGroup.computeIfAbsent(l3[cpus.get(0)], _ -> new ArrayList<>()).add(cpus);
		List<List<List<Integer>>> groups = new ArrayList<>(coresOfGroup.values());
		// stable: with the same size the group with the lower CPUs first
		groups.sort(Comparator.comparingInt((List<List<Integer>> group) -> group.size()).reversed());

		List<Integer> order = new ArrayList<>(usable.cardinality());
		if (mode==Order.COMPACT) {
			for (List<List<Integer>> group : groups)
				for (List<Integer> cpus : group)
					order.addAll(cpus);
			order.addAll(osCpus);
		}
		else if (mode==Order.SPREAD) {
			// per level of sibling CPUs: the i-th core of each group in turn, then the core of CPU 0
			int maxCores = groups.stream().mapToInt(List::size).max().orElse(0);
			for (int sibling=0; order.size()<usable.cardinality(); sibling++) {
				for (int i=0; i<maxCores; i++)
					for (List<List<Integer>> group : groups)
						if (group.size()>i && group.get(i).size()>sibling)
							order.add(group.get(i).get(sibling));
				if (osCpus.size()>sibling)
					order.add(osCpus.get(sibling));
			}
		}
		else {
			for (int sibling=0; order.size()<usable.cardinality(); sibling++) {
				for (List<List<Integer>> group : groups)
					for (List<Integer> cpus : group)
						if (cpus.size()>sibling)
							order.add(cpus.get(sibling));
				if (osCpus.size()>sibling)
					order.add(osCpus.get(sibling));
			}
		}

		return order.stream().limit(threads).mapToInt(Integer::intValue).toArray();
	}

	@Override
	public String toString() {
		return String.format(Locale.ENGLISH, "%d CPUs, %d cores, %d L3 groups, %d socket(s) (%s)", online.cardinality(), cores(), l3Groups(), sockets(), source);
	}

	// the L3 groups with size and cores (CPUs of each core), one line per group
	public List<String> describeL3Groups() {
		Map<Integer, Map<Integer, List<Integer>>> groups = new LinkedHashMap<>();
		online.stream().forEach(cpu -> groups.computeIfAbsent(l3[cpu], _ -> new LinkedHashMap<>())
			.computeIfAbsent(core[cpu], _ -> new ArrayList<>()).add(cpu));
		List<String> result = new ArrayList<>();
		for (Map.Entry<Integer, Map<Integer, List<Integer>>> group : groups.entrySet()) {
			int first = group.getValue().values().iterator().next().get(0);
			StringBuilder cores = new StringBuilder();
			for (List<Integer> cpus : group.getValue().values())
				cores.append(cores.length()>0 ? " " : "").append(cpus.stream().map(String::valueOf).collect(Collectors.joining("/")));
			result.add(String.format(Locale.ENGLISH, "L3 group %d (%s, socket %d, %d cores): %s", group.getKey(),
				l3Bytes[first]>0 ? (l3Bytes[first]/(1024*1024))+" MB" : "size unknown", socket[first], group.getValue().size(), cores));
		}
		return result;
	}

	/**
	 * Diagnosis: the detected topology, the CPUs of the process and the plans.
	 * <pre>
	 * java --enable-native-access=ALL-UNNAMED -cp actor4j-core-affinity.jar io.actor4j.core.affinity.CpuTopology [threads ...] [affinity ...]
	 * e.g. ... CpuTopology 4 8 16 core core@cache cpu set@freq
	 * </pre>
	 * Without arguments: half of the cores, all cores, all CPUs with core, compact and spread (and core@cache,
	 * core@freq with L3 groups of different sizes, core@perf, core@eff with different classes of cores).
	 */
	public static void main(String[] args) {
		CpuTopology topology = detect();
		List<Integer> threads = new ArrayList<>();
		List<String> specs = new ArrayList<>();
		for (String arg : args)
			if (arg.matches("\\d+"))
				threads.add(Integer.parseInt(arg));
			else
				specs.add(arg);
		if (threads.isEmpty())
			threads.addAll(new LinkedHashSet<>(List.of(Math.max(1, topology.cores()/2), topology.cores(), topology.online.cardinality())));
		if (specs.isEmpty()) {
			specs.addAll(List.of("core", "compact", "spread"));
			if (topology.l3SizesDiffer())
				specs.addAll(List.of("core@cache", "core@freq"));
			if (topology.efficienciesDiffer())
				specs.addAll(List.of("core@perf", "core@eff"));
		}

		System.out.printf("Topology: %s%n", topology);
		System.out.printf("Pinning: %s%n", NativeAffinity.isSupported() ? "supported ("+System.getProperty("os.name")+")" : NativeAffinity.unsupportedReason());
		BitSet allowed = NativeAffinity.processAffinity();
		System.out.printf("CPUs of the process: %s%n", allowed!=null ? allowed : "all");
		for (String line : topology.describeL3Groups())
			System.out.printf("  %s%n", line);
		if (topology.efficienciesDiffer()) {
			// classes of cores, the fastest first (e.g. P-cores, then E-cores)
			java.util.TreeMap<Integer, BitSet> classes = new java.util.TreeMap<>(Comparator.reverseOrder());
			topology.online.stream().forEach(cpu -> classes.computeIfAbsent(topology.efficiency[cpu], _ -> new BitSet()).set(cpu));
			classes.forEach((efficiency, cpus) -> System.out.printf("  class %d of cores%s: %s%n", efficiency, efficiency==classes.firstKey() ? " (perf)" : " (eff)", cpus));
		}
		for (String spec : specs) {
			CpuPinning pinning = CpuPinning.of(spec);
			for (int n : threads) {
				int[] plan = pinning.plan(n);
				System.out.printf("%-14s %3d threads: %s%n", pinning, n, plan!=null ? Arrays.toString(plan)
					: pinning.mode()==CpuPinning.Mode.SET ? "all threads on "+pinning.usable() : "not pinned (more threads than CPUs)");
			}
		}
	}

	// "0-3,8" -> [0, 1, 2, 3, 8] in the order of the list (cpus=8,2), also ";" as separator (JMH splits parameter values at commas)
	static List<Integer> parseList(String list) {
		LinkedHashSet<Integer> result = new LinkedHashSet<>();
		for (String part : list.trim().split("[,;]")) {
			if (part.isBlank())
				continue;
			String[] range = part.trim().split("-");
			int from = Integer.parseInt(range[0].trim());
			int to = range.length>1 ? Integer.parseInt(range[1].trim()) : from;
			for (int i=from; i<=to; i++)
				result.add(i);
		}
		if (result.isEmpty())
			throw new IllegalArgumentException("empty CPU list: "+list);
		return new ArrayList<>(result);
	}

	private static String normalize(String list) {
		return new TreeSet<>(parseList(list)).toString();
	}

	private static String read(Path file) throws IOException {
		return Files.readString(file).trim();
	}

	private static String readOrNull(Path file) {
		try {
			return Files.isReadable(file) ? read(file) : null;
		}
		catch (IOException e) {
			return null;
		}
	}

	private static BitSet all(int cpus) {
		BitSet result = new BitSet(cpus);
		result.set(0, cpus);
		return result;
	}

	// distinct ids of the online CPUs
	private int count(int[] ids) {
		return (int)online.stream().map(cpu -> ids[cpu]).distinct().count();
	}

	// ids in the order of the lowest CPU: 0, 1, 2, ... (negative ids of offline CPUs stay apart)
	private static int[] dense(int[] ids) {
		Map<Integer, Integer> mapping = new HashMap<>();
		int[] result = new int[ids.length];
		for (int cpu=0; cpu<ids.length; cpu++)
			result[cpu] = ids[cpu]<0 ? ids[cpu] : mapping.computeIfAbsent(ids[cpu], _ -> mapping.size());
		return result;
	}
}
