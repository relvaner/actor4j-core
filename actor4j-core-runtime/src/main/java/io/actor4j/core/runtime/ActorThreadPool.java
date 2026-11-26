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
package io.actor4j.core.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;

import static io.actor4j.core.logging.ActorLogger.*;

public class ActorThreadPool extends AbstractActorExecutionUnitPool<ActorThread> {
	protected final CountDownLatch countDownLatch;
	
	public ActorThreadPool(DefaultInternalActorRuntimeSystem system) {
		this(system, system.getConfig().parallelism()*system.getConfig().parallelismFactor());
	}
	
	// threads: e.g. fewer threads next to the shared pool of the hybrid runtime
	public ActorThreadPool(DefaultInternalActorRuntimeSystem system, int threads) {
		super(system, new ActorThreadPoolHandler(system));
		
		countDownLatch = new CountDownLatch(threads);
		DefaultActorThreadFactory defaultActorThreadFactory = new DefaultActorThreadFactory(system.getConfig().name());
		for (int i=0; i<threads; i++) {
			try {
				ActorThread t = defaultActorThreadFactory.newThread(system);
				t.affinityIndex = i;
				t.affinityThreads = threads;
				t.onTermination = new Runnable() {
					@Override
					public void run() {
						countDownLatch.countDown();
					}
				};
				executionUnitList.add(t);
			}
			catch (Exception e) {
				e.printStackTrace();
				countDownLatch.countDown();
			}
		}
		
		((DefaultActorExecutionUnitPoolHandler<ActorThread>)executionUnitPoolHandler).beforeStart(executionUnitList);
		for (ActorThread t : executionUnitList)
			t.start();
	}
	
	public void shutdown(Runnable onTermination, boolean await) {
		if (executionUnitList.size()>0) {
			for (ActorThread t : executionUnitList)
				t.interrupt();
		}
		
		if (onTermination!=null || await) {
			Thread waitOnTermination = new Thread(new Runnable() {
				@Override
				public void run() {
					try {
						if (!countDownLatch.await(system.getConfig().awaitTerminationTimeout(), TimeUnit.MILLISECONDS))
							systemLogger().log(WARN, String.format("[SHUTDOWN] %d actor thread(s) not terminated within %d ms", countDownLatch.getCount(), system.getConfig().awaitTerminationTimeout()));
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
	
	public ActorThreadPoolHandler getThreadPoolHandler() {
		return (ActorThreadPoolHandler)executionUnitPoolHandler;
	}
	
	public boolean postInnerOuter(ActorMessage<?> message, ActorId source) {
		return getThreadPoolHandler().postInnerOuter(message, source);
	}
	
	public boolean postOuter(ActorMessage<?> message) {
		return getThreadPoolHandler().postOuter(message);
	}
	
	public boolean postQueue(ActorMessage<?> message, BiConsumer<ActorThread, ActorMessage<?>> biconsumer) {
		return getThreadPoolHandler().postQueue(message, biconsumer);
	}
	
	public void postPersistence(ActorMessage<?> message) {
		getThreadPoolHandler().postPersistence(message);
	}
	
	public List<Integer> getWorkerInnerQueueSizes() {
		List<Integer> list = new ArrayList<>();
		for (ActorThread t : executionUnitList)
			list.add(t.getInnerQueue().size());
		return list;
	}
	
	public List<Integer> getWorkerOuterQueueSizes() {
		List<Integer> list = new ArrayList<>();
		for (ActorThread t : executionUnitList)
			list.add(t.getOuterQueue().size());
		return list;
	}
}
