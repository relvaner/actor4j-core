/*
 * Copyright (c) 2015-2022, David A. Bauer. All rights reserved.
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
package io.actor4j.core.runtime.loom;

import static io.actor4j.core.utils.ActorUtils.actorLabel;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.actor4j.core.actors.ResourceActor;
import io.actor4j.core.id.ActorId;
import io.actor4j.core.runtime.ActorExecutionUnitPool;
import io.actor4j.core.runtime.ActorExecutionUnitPoolHandler;
import io.actor4j.core.runtime.InternalActorCell;
import io.actor4j.core.runtime.InternalActorRuntimeSystem;
import io.actor4j.core.runtime.utils.ProcessingTimeStatistics;

public class VirtualActorRunnablePool implements ActorExecutionUnitPool<VirtualActorRunnable> {
	protected final InternalActorRuntimeSystem system;
	
	protected final List<VirtualActorRunnableMetrics> metricsList = new ArrayList<>();
	
	protected final Map<ActorId, Thread> virtualThreads;
	protected final VirtualActorRunnablePoolHandler virtualActorRunnablePoolHandler;
	
	protected final AtomicBoolean started;
	
	// number of metrics in metricsList: the runnables get them round robin on registration
	protected final int metricsSlots;
	protected final AtomicInteger nextMetricsSlot = new AtomicInteger();

	public VirtualActorRunnablePool(InternalActorRuntimeSystem system, VirtualActorRunnablePoolHandlerFactory factory, boolean onlyResourceActors) {
		super();
		
		this.system = system;
		this.virtualActorRunnablePoolHandler = factory.apply(this);
		
		virtualThreads = new ConcurrentHashMap<>();
		started = new AtomicBoolean(false);
		
		metricsSlots = Runtime.getRuntime().availableProcessors();
		for (int i=0; i<metricsSlots; i++)
			metricsList.add(new VirtualActorRunnableMetrics());
		
		Function<InternalActorCell, Boolean> registerCells = (cell) -> {
			if (onlyResourceActors) {
				if (cell.getActor() instanceof ResourceActor)
					registerCell(cell);
			}
			else {
				if (!(cell.getActor() instanceof ResourceActor))
					registerCell(cell);
			}
			
			return false;
		};
		system.internal_iterateCell((InternalActorCell)system.UNKNOWN_ID(), registerCells);
		system.internal_iterateCell((InternalActorCell)system.SYSTEM_ID(), registerCells);
		system.internal_iterateCell((InternalActorCell)system.USER_ID(), registerCells);
		started.set(true);
		for (Thread t : virtualThreads.values())
			t.start();
	}
	
	@Override
	public List<VirtualActorRunnable> getExecutionUnitList() {
		return virtualActorRunnablePoolHandler.getVirtualActorRunnables().stream().collect(Collectors.toList());
	}
	
	@Override
	public ActorExecutionUnitPoolHandler<VirtualActorRunnable> getExecutionUnitPoolHandler() {
		return virtualActorRunnablePoolHandler;
	}
	
	public boolean isStarted() {
		return started.get();
	}

	@Override
	public void shutdown(Runnable onTermination, boolean await) {
		if (virtualThreads.size()>0) {
			for (Thread t : virtualThreads.values())
				t.interrupt();
			
			if (onTermination!=null || await) {
				Thread waitOnTermination = new Thread(new Runnable() {
					@Override
					public void run() {
						long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(system.getConfig().awaitTerminationTimeout());
						try {
							for (Thread t : virtualThreads.values()) {
								long remaining = deadline - System.nanoTime();
								if (remaining>0)
									t.join(Duration.ofNanos(remaining));
							}
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
						}
						
						if (onTermination!=null)
							onTermination.run();
						
						started.set(false);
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
			else
				started.set(false);
		}
		else {
			if (onTermination!=null)
				onTermination.run();
			
			started.set(false);	
		}
	}

	public VirtualActorRunnablePoolHandler getVirtualActorRunnablePoolHandler() {
		return virtualActorRunnablePoolHandler;
	}

	public void registerCell(InternalActorCell cell) {
		// round robin over the metrics, independent of the thread ids of the JVM (floorMod: also after an overflow)
		VirtualActorRunnableMetrics metrics = metricsList.get(Math.floorMod(nextMetricsSlot.getAndIncrement(), metricsSlots));
		VirtualActorRunnable virtualActorRunnable = virtualActorRunnablePoolHandler.registerCell(cell, metrics);
		Thread t = Thread.ofVirtual().name(actorLabel(cell.getActor())).unstarted(virtualActorRunnable);
		virtualThreads.put(virtualActorRunnable.id(), t);
		if (started.get())
			t.start();
	}
	
	public void unregisterCell(InternalActorCell cell) {
		VirtualActorRunnable virtualActorRunnable = ((VirtualInternalActorCell)cell.getId()).getVirtualRunnable();
		assert virtualActorRunnable!=null : "The runnable should be terminated only one times!";
		virtualActorRunnable.terminate();	
		((VirtualInternalActorCell)cell.getId()).setVirtualRunnable(null); // further messages -> undelivered
		virtualThreads.remove(cell.getId());	
	}
	
	@Override
	public long getCount() {
		long sum = 0;
		for (VirtualActorRunnableMetrics metrics : metricsList)
			sum += metrics.counter.longValue();
		
		return sum;
	}
	
	@Override
	public List<Long> getCounts() {
		List<Long> list = new ArrayList<>();
		for (VirtualActorRunnableMetrics metrics : metricsList)
			list.add(metrics.counter.longValue());
		return list;
	}

	@Override
	public List<Boolean> getExecutionUnitLoads() {
		return List.of();
	}
	
	@Override
	public List<ProcessingTimeStatistics> getProcessingTimeStatistics() {
		return getProcessingTimeStatistics(-1);
	}
	
	@Override
	public List<ProcessingTimeStatistics> getProcessingTimeStatistics(double zScoreThreshold) {
		List<ProcessingTimeStatistics> list = new ArrayList<>();
		for (VirtualActorRunnableMetrics metrics : metricsList) {
			ProcessingTimeStatistics result = ProcessingTimeStatistics.of(metrics.processingTimeSamples, zScoreThreshold);
			metrics.processingTimeSampleCount.set(0);
			list.add(result);
		}
		return list;
	}
	
	@Override
	public List<Double> getMeanProcessingTime() {
		List<Double> list = new ArrayList<>();
		for (VirtualActorRunnableMetrics metrics : metricsList) {
			double result = ProcessingTimeStatistics.calculateMean(metrics.processingTimeSamples);
			metrics.processingTimeSampleCount.set(0);
			list.add(result);
		}
		return list;
	}
	
	@Override
	public List<Double> getMedianProcessingTime() {
		List<Double> list = new ArrayList<>();
		for (VirtualActorRunnableMetrics metrics : metricsList) {
			double result = ProcessingTimeStatistics.calculateMedian(metrics.processingTimeSamples);
			metrics.processingTimeSamples.clear();
			metrics.processingTimeSampleCount.set(0);
			list.add(result);
		}
		return list;
	}
}
