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
package io.actor4j.core.runtime.classic;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinPool.ForkJoinWorkerThreadFactory;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;

import io.actor4j.core.runtime.AbstractActorExecutionUnitPool;
import io.actor4j.core.runtime.ActorSystemError;
import io.actor4j.core.runtime.ActorThreadAffinity;
import io.actor4j.core.runtime.InternalActorRuntimeSystem;
import io.actor4j.core.runtime.classic.utils.ClassicForkJoinPool;
import io.actor4j.core.runtime.classic.utils.ClassicForkJoinWorkerThread;
import io.actor4j.core.runtime.utils.ProcessingTimeStatistics;

import static io.actor4j.core.logging.ActorLogger.*;

public class ActorRunnablePool extends AbstractActorExecutionUnitPool<ActorRunnable> {
	protected final ExecutorService executorService;

	protected final ActorRunnable actorRunnable;
	protected final ConcurrentHashMap<Long, ClassicWorkerThreadMetrics> metricsMap; // threadId -> ActorRunnableMetrics
	// messages of the terminated workers (removed from metricsMap), so that getCount() does not drop
	protected final LongAdder terminatedCount;
	
	public ActorRunnablePool(InternalActorRuntimeSystem system) {
		this(system, system.getConfig().parallelism()*system.getConfig().parallelismFactor());
	}
	
	// poolSize: e.g. a smaller pool next to the thread pool of the default runtime (hybrid runtime), the workers are
	// pinned with threadAffinity (classic runtime), other pools pass their affinity with the next constructor
	public ActorRunnablePool(InternalActorRuntimeSystem system, int poolSize) {
		this(system, poolSize, system.getConfig().threadAffinity());
	}

	// affinity: pins the workers (classic runtime: threadAffinity, hybrid runtime: pooledThreadAffinity)
	public ActorRunnablePool(InternalActorRuntimeSystem system, int poolSize, ActorThreadAffinity affinity) {
		super(system, null);

		metricsMap = new ConcurrentHashMap<>();
		terminatedCount = new LongAdder();

		final ClassicForkJoinWorkerThread.Slots slots = new ClassicForkJoinWorkerThread.Slots();
		executorService = new ClassicForkJoinPool(poolSize,
			new ForkJoinWorkerThreadFactory() {
				@Override
				public ForkJoinWorkerThread newThread(ForkJoinPool pool) {
					ClassicForkJoinWorkerThread thread = new ClassicForkJoinWorkerThread(pool, ActorRunnablePool.this::workerThreadTerminated, affinity, slots, poolSize);
					// the metrics of the worker (created by the worker) for reading: added here, removed in terminated
					metricsMap.put(thread.threadId(), thread.getMetrics());
					return thread;
				}
			});
		
		actorRunnable = new DefaultActorRunnable(system);
	}
	
	// workers come and go (idle timeout, compensation): the metrics of a terminated worker are removed, its
	// messages stay in getCount()
	protected void workerThreadTerminated(long threadId) {
		ClassicWorkerThreadMetrics metrics = metricsMap.remove(threadId);
		if (metrics!=null)
			terminatedCount.add(metrics.getCount());
	}
	
	// the metrics of the current worker, without lookup (null: not called on a worker of the pool)
	public ClassicWorkerThreadMetrics getWorkerThreadMetrics() {
		if (Thread.currentThread() instanceof ClassicForkJoinWorkerThread t)
			return t.getMetrics();
		return null;
	}
	
	public Collection<ClassicWorkerThreadMetrics> getAllMetrics() {
		return metricsMap.values();
	}
	
	public List<ClassicWorkerThreadMetrics> getAllMetricsSorted() {
		return metricsMap.entrySet()
			.stream()
			.sorted(Map.Entry.comparingByKey())
			.map(Map.Entry::getValue)
			.collect(Collectors.toList());
	}
	
	public void submit(ClassicInternalActorCell cell) {
		if (!executorService.isShutdown())
			try {
				if (Thread.currentThread() instanceof ClassicForkJoinWorkerThread) {
					ForkJoinTask<?> task = ForkJoinTask.adapt(() -> actorRunnable.run(cell));
					task.fork();
					
					if (((ForkJoinPool)executorService).hasQueuedSubmissions()) {
						ForkJoinTask<?> submission = ((ClassicForkJoinPool)executorService).pollSubmission();
						if (submission!=null)
							submission.fork();
					}
				}
				else
					executorService.submit(() -> actorRunnable.run(cell));
			}
			catch (RejectedExecutionException e) {
				system.getExecutorService().getFaultToleranceManager().notifyErrorHandler(e, ActorSystemError.EXECUTER_ACTOR, cell.getId());
			}
	}

	@Override
	public void shutdown(Runnable onTermination, boolean await) {
		executorService.shutdownNow();
		
		if (onTermination!=null || await) {
			Thread waitOnTermination = new Thread(new Runnable() {
				@Override
				public void run() {
					try {
						if (!executorService.awaitTermination(system.getConfig().awaitTerminationTimeout(), TimeUnit.MILLISECONDS))
							systemLogger().log(WARN, String.format("[SHUTDOWN] actor thread(s) not terminated within %d ms", system.getConfig().awaitTerminationTimeout()));
					} catch (InterruptedException e1) {
						Thread.currentThread().interrupt();
					}
					
//					try {
//						Thread.sleep(100);
//					} catch (InterruptedException e) {
//						Thread.currentThread().interrupt();
//					}

					if (onTermination!=null)
						onTermination.run();
				}
			});
			
			waitOnTermination.start();
			if (await)
				try {
					waitOnTermination.join();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
		}
	}
	
	@Override
	public long getCount() {
		long sum = terminatedCount.sum();
		for (ClassicWorkerThreadMetrics metrics : getAllMetrics())
			sum += metrics.getCount();
		
		return sum;
	}
	
	@Override
	public List<Long> getCounts() {
		List<Long> list = new ArrayList<>();
		for (ClassicWorkerThreadMetrics metrics : getAllMetricsSorted())
			list.add(metrics.getCount());
		return list;
	}
	
	@Override
	public List<ProcessingTimeStatistics> getProcessingTimeStatistics() {
		return getProcessingTimeStatistics(-1);
	}
	
	@Override
	public List<ProcessingTimeStatistics> getProcessingTimeStatistics(double zScoreThreshold) {
		List<ProcessingTimeStatistics> list = new ArrayList<>();
		for (ClassicWorkerThreadMetrics metrics : getAllMetrics()) {
			ProcessingTimeStatistics result = ProcessingTimeStatistics.of(metrics.processingTimeSamples, zScoreThreshold);
			metrics.processingTimeSampleCount.set(0);
			list.add(result);
		}
		return list;
	}
	
	@Override
	public List<Double> getMeanProcessingTime() {
		List<Double> list = new ArrayList<>();
		for (ClassicWorkerThreadMetrics metrics : getAllMetrics()) {
			double result = ProcessingTimeStatistics.calculateMean(metrics.processingTimeSamples);
			metrics.processingTimeSampleCount.set(0);
			list.add(result);
		}
		return list;
	}
	
	@Override
	public List<Double> getMedianProcessingTime() {
		List<Double> list = new ArrayList<>();
		for (ClassicWorkerThreadMetrics metrics : getAllMetrics()) {
			double result = ProcessingTimeStatistics.calculateMedian(metrics.processingTimeSamples);
			metrics.processingTimeSamples.clear();
			metrics.processingTimeSampleCount.set(0);
			list.add(result);
		}
		return list;
	}
}
