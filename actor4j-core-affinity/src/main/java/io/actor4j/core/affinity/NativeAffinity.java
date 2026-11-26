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

import static java.lang.foreign.ValueLayout.*;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.util.BitSet;
import java.util.Locale;

/**
 * Thread affinity of the current thread with the FFM API (Java 22+), without native libraries of its own:
 * <ul>
 * <li>Linux: {@code sched_setaffinity}/{@code sched_getaffinity} (libc, up to 1024 CPUs)</li>
 * <li>Windows: {@code SetThreadGroupAffinity}/{@code GetThreadGroupAffinity} (kernel32), also with more than 64
 * logical CPUs (processor groups). CPU number = group * 64 + number in the group, as in {@link CpuTopology}. A
 * thread runs in one group, so all CPUs of one {@link #setAffinity(BitSet)} must be in the same group.</li>
 * <li>other systems (e.g. macOS): not supported, {@link #setAffinity(BitSet)} returns null</li>
 * </ul>
 * After a failed call {@link #lastError()} gives the error code ({@code errno} or {@code GetLastError}).
 * <p>
 * Needs {@code --enable-native-access=ALL-UNNAMED} (or {@code Enable-Native-Access: ALL-UNNAMED} in the manifest of
 * an executable jar), otherwise the JVM prints a warning.
 */
public final class NativeAffinity {
	private enum Os { LINUX, WINDOWS, OTHER }

	// cpu_set_t of glibc: 1024 bits
	private static final int LINUX_CPU_SET_BYTES = 128;
	// Windows: CPUs per processor group (KAFFINITY), GROUP_AFFINITY: +0 KAFFINITY Mask, +8 WORD Group, +10 WORD Reserved[3]
	static final int GROUP_SIZE = 64;
	private static final long GROUP_AFFINITY_BYTES = 16;

	private static final Os OS;
	private static final String UNSUPPORTED_REASON;
	private static final StructLayout CAPTURE_LAYOUT;
	private static final VarHandle CAPTURED_ERROR;
	private static final MethodHandle SCHED_SETAFFINITY, SCHED_GETAFFINITY;
	private static final MethodHandle GET_CURRENT_THREAD, SET_THREAD_GROUP_AFFINITY, GET_THREAD_GROUP_AFFINITY;
	private static final MethodHandle GET_CURRENT_PROCESS, GET_PROCESS_AFFINITY_MASK, GET_PROCESS_GROUP_AFFINITY, GET_ACTIVE_PROCESSOR_GROUP_COUNT;
	private static final MethodHandle GET_LOGICAL_PROCESSOR_INFORMATION_EX;

	private static final ThreadLocal<int[]> LAST_ERROR = ThreadLocal.withInitial(() -> new int[1]);

	static {
		String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		Os os = name.contains("linux") ? Os.LINUX : name.contains("windows") ? Os.WINDOWS : Os.OTHER;
		String reason = os==Os.OTHER ? "not supported on "+System.getProperty("os.name") : null;
		StructLayout captureLayout = null;
		VarHandle capturedError = null;
		MethodHandle setAffinity = null, getAffinity = null;
		MethodHandle currentThread = null, setGroupAffinity = null, getGroupAffinity = null;
		MethodHandle currentProcess = null, processMask = null, processGroups = null, groupCount = null, processorInformation = null;
		try {
			Linker linker = Linker.nativeLinker();
			captureLayout = Linker.Option.captureStateLayout();
			if (os==Os.LINUX) {
				capturedError = captureLayout.varHandle(MemoryLayout.PathElement.groupElement("errno"));
				Linker.Option errno = Linker.Option.captureCallState("errno");
				SymbolLookup libc = linker.defaultLookup();
				FunctionDescriptor descriptor = FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, ADDRESS);
				setAffinity = linker.downcallHandle(libc.find("sched_setaffinity").orElseThrow(), descriptor, errno);
				getAffinity = linker.downcallHandle(libc.find("sched_getaffinity").orElseThrow(), descriptor, errno);
			}
			else if (os==Os.WINDOWS) {
				capturedError = captureLayout.varHandle(MemoryLayout.PathElement.groupElement("GetLastError"));
				Linker.Option lastError = Linker.Option.captureCallState("GetLastError");
				SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
				currentThread = linker.downcallHandle(kernel32.find("GetCurrentThread").orElseThrow(), FunctionDescriptor.of(ADDRESS));
				setGroupAffinity = linker.downcallHandle(kernel32.find("SetThreadGroupAffinity").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), lastError);
				getGroupAffinity = linker.downcallHandle(kernel32.find("GetThreadGroupAffinity").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), lastError);
				currentProcess = linker.downcallHandle(kernel32.find("GetCurrentProcess").orElseThrow(), FunctionDescriptor.of(ADDRESS));
				processMask = linker.downcallHandle(kernel32.find("GetProcessAffinityMask").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
				processGroups = linker.downcallHandle(kernel32.find("GetProcessGroupAffinity").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
				groupCount = linker.downcallHandle(kernel32.find("GetActiveProcessorGroupCount").orElseThrow(), FunctionDescriptor.of(JAVA_SHORT));
				processorInformation = linker.downcallHandle(kernel32.find("GetLogicalProcessorInformationEx").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
			}
		}
		catch (Throwable t) {
			os = Os.OTHER;
			reason = "native access not available: "+t;
			System.getLogger(NativeAffinity.class.getName()).log(System.Logger.Level.WARNING, "[AFFINITY] "+reason);
		}
		OS = os;
		UNSUPPORTED_REASON = reason;
		CAPTURE_LAYOUT = captureLayout;
		CAPTURED_ERROR = capturedError;
		SCHED_SETAFFINITY = setAffinity;
		SCHED_GETAFFINITY = getAffinity;
		GET_CURRENT_THREAD = currentThread;
		SET_THREAD_GROUP_AFFINITY = setGroupAffinity;
		GET_THREAD_GROUP_AFFINITY = getGroupAffinity;
		GET_CURRENT_PROCESS = currentProcess;
		GET_PROCESS_AFFINITY_MASK = processMask;
		GET_PROCESS_GROUP_AFFINITY = processGroups;
		GET_ACTIVE_PROCESSOR_GROUP_COUNT = groupCount;
		GET_LOGICAL_PROCESSOR_INFORMATION_EX = processorInformation;
	}

	private NativeAffinity() {
	}

	public static boolean isSupported() {
		return OS!=Os.OTHER;
	}

	// why not supported (null if supported)
	public static String unsupportedReason() {
		return UNSUPPORTED_REASON;
	}

	// the error code of the last failed call in this thread: errno (Linux) or GetLastError (Windows), 0 without
	public static int lastError() {
		return LAST_ERROR.get()[0];
	}

	/** The CPUs the current thread may run on (Windows: in its processor group), null if not supported. */
	public static BitSet getAffinity() {
		try (Arena arena = Arena.ofConfined()) {
			switch (OS) {
				case LINUX:
					return linuxAffinity(arena, 0);
				case WINDOWS: {
					MemorySegment capture = arena.allocate(CAPTURE_LAYOUT);
					MemorySegment affinity = arena.allocate(GROUP_AFFINITY_BYTES, 8);
					if ((int)GET_THREAD_GROUP_AFFINITY.invokeExact(capture, (MemorySegment)GET_CURRENT_THREAD.invokeExact(), affinity)==0)
						return failed(capture);
					return toGlobal(affinity);
				}
				default:
					return null;
			}
		}
		catch (Throwable t) {
			throw new IllegalStateException("[AFFINITY] getAffinity failed", t);
		}
	}

	/**
	 * The CPUs the process may use (its mask with {@code taskset}, {@code start /affinity} or a container cpuset),
	 * null if not supported or not limited to known CPUs (Windows: a process with threads in more than one
	 * processor group, it may use all of them).
	 */
	public static BitSet processAffinity() {
		try (Arena arena = Arena.ofConfined()) {
			switch (OS) {
				case LINUX:
					// the mask of the main thread (thread id = process id), also if the calling thread is pinned
					return linuxAffinity(arena, (int)ProcessHandle.current().pid());
				case WINDOWS: {
					MemorySegment process = (MemorySegment)GET_CURRENT_PROCESS.invokeExact();
					MemorySegment count = arena.allocate(JAVA_SHORT);
					count.set(JAVA_SHORT, 0, (short)256);
					MemorySegment groups = arena.allocate(JAVA_SHORT, 256);
					if ((int)GET_PROCESS_GROUP_AFFINITY.invokeExact(process, count, groups)==0 || Short.toUnsignedInt(count.get(JAVA_SHORT, 0))!=1)
						return null;
					// one group: the mask of the process in it
					MemorySegment processMask = arena.allocate(JAVA_LONG), systemMask = arena.allocate(JAVA_LONG);
					if ((int)GET_PROCESS_AFFINITY_MASK.invokeExact(process, processMask, systemMask)==0 || processMask.get(JAVA_LONG, 0)==0)
						return null;
					// with more than one group the threads of a process start in its primary group (Windows 10, and
					// Windows 11 until they spread): the whole group is no limit, the threads may be pinned in all groups
					// (only a narrower mask, e.g. start /affinity, limits the process)
					if (processMask.get(JAVA_LONG, 0)==systemMask.get(JAVA_LONG, 0) && Short.toUnsignedInt((short)GET_ACTIVE_PROCESSOR_GROUP_COUNT.invokeExact())>1)
						return null;
					return toGlobal(processMask.get(JAVA_LONG, 0), Short.toUnsignedInt(groups.get(JAVA_SHORT, 0)));
				}
				default:
					return null;
			}
		}
		catch (Throwable t) {
			throw new IllegalStateException("[AFFINITY] processAffinity failed", t);
		}
	}

	/**
	 * Pins the current thread to the CPUs, returns the affinity before (null if not supported or refused, see
	 * {@link #lastError()}). Windows: all CPUs in one processor group.
	 */
	public static BitSet setAffinity(BitSet cpus) {
		if (cpus.isEmpty())
			throw new IllegalArgumentException("empty CPU set");
		try (Arena arena = Arena.ofConfined()) {
			switch (OS) {
				case LINUX: {
					if (cpus.length()>LINUX_CPU_SET_BYTES*8)
						throw new IllegalArgumentException("CPU "+(cpus.length()-1)+" above "+(LINUX_CPU_SET_BYTES*8-1));
					// without the mask before no pinning: it could not be restored (lastError from sched_getaffinity)
					BitSet previous = linuxAffinity(arena, 0);
					if (previous==null)
						return null;
					MemorySegment capture = arena.allocate(CAPTURE_LAYOUT);
					MemorySegment mask = arena.allocate(LINUX_CPU_SET_BYTES);
					long[] words = cpus.toLongArray();
					for (int i=0; i<words.length; i++)
						mask.setAtIndex(JAVA_LONG, i, words[i]);
					if ((int)SCHED_SETAFFINITY.invokeExact(capture, 0, (long)LINUX_CPU_SET_BYTES, mask)!=0)
						return failed(capture);
					return previous;
				}
				case WINDOWS: {
					int group = cpus.nextSetBit(0)/GROUP_SIZE;
					if ((cpus.length()-1)/GROUP_SIZE!=group)
						throw new IllegalArgumentException("CPUs "+cpus+" in more than one processor group");
					MemorySegment capture = arena.allocate(CAPTURE_LAYOUT);
					MemorySegment affinity = arena.allocate(GROUP_AFFINITY_BYTES, 8);
					affinity.set(JAVA_LONG, 0, cpus.get(group*GROUP_SIZE, (group+1)*GROUP_SIZE).toLongArray()[0]);
					affinity.set(JAVA_SHORT, 8, (short)group);
					MemorySegment previous = arena.allocate(GROUP_AFFINITY_BYTES, 8);
					if ((int)SET_THREAD_GROUP_AFFINITY.invokeExact(capture, (MemorySegment)GET_CURRENT_THREAD.invokeExact(), affinity, previous)==0)
						return failed(capture);
					return toGlobal(previous);
				}
				default:
					return null;
			}
		}
		catch (IllegalArgumentException e) {
			throw e;
		}
		catch (Throwable t) {
			throw new IllegalStateException("[AFFINITY] setAffinity failed", t);
		}
	}

	/** Pins the current thread to one CPU, returns the affinity before (null if not supported or refused, see {@link #lastError()}). */
	public static BitSet setAffinity(int cpu) {
		BitSet cpus = new BitSet();
		cpus.set(cpu);
		return setAffinity(cpus);
	}

	// Linux: the mask of a thread (0: the calling thread), null if refused
	private static BitSet linuxAffinity(Arena arena, int tid) throws Throwable {
		MemorySegment capture = arena.allocate(CAPTURE_LAYOUT);
		MemorySegment mask = arena.allocate(LINUX_CPU_SET_BYTES);
		if ((int)SCHED_GETAFFINITY.invokeExact(capture, tid, (long)LINUX_CPU_SET_BYTES, mask)!=0)
			return failed(capture);
		return BitSet.valueOf(mask.toArray(JAVA_LONG));
	}

	// Windows: GROUP_AFFINITY -> CPU numbers group * 64 + bit
	private static BitSet toGlobal(MemorySegment affinity) {
		return toGlobal(affinity.get(JAVA_LONG, 0), Short.toUnsignedInt(affinity.get(JAVA_SHORT, 8)));
	}

	static BitSet toGlobal(long mask, int group) {
		BitSet result = new BitSet();
		BitSet bits = BitSet.valueOf(new long[] {mask});
		bits.stream().forEach(bit -> result.set(group*GROUP_SIZE+bit));
		return result;
	}

	private static BitSet failed(MemorySegment capture) {
		LAST_ERROR.get()[0] = (int)CAPTURED_ERROR.get(capture, 0L);
		return null;
	}

	/** Windows: the raw records of {@code GetLogicalProcessorInformationEx(RelationAll)}, null on other systems. */
	static byte[] logicalProcessorInformation() {
		if (OS!=Os.WINDOWS)
			return null;
		final int relationAll = 0xFFFF;
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment length = arena.allocate(JAVA_INT);
			// first call: the needed length (fails with ERROR_INSUFFICIENT_BUFFER)
			int _ = (int)GET_LOGICAL_PROCESSOR_INFORMATION_EX.invokeExact(relationAll, MemorySegment.NULL, length);
			int bytes = length.get(JAVA_INT, 0);
			if (bytes<=0)
				return null;
			MemorySegment buffer = arena.allocate(bytes, 8);
			if ((int)GET_LOGICAL_PROCESSOR_INFORMATION_EX.invokeExact(relationAll, buffer, length)==0)
				return null;
			return buffer.asSlice(0, length.get(JAVA_INT, 0)).toArray(JAVA_BYTE);
		}
		catch (Throwable t) {
			throw new IllegalStateException("[AFFINITY] GetLogicalProcessorInformationEx failed", t);
		}
	}
}
