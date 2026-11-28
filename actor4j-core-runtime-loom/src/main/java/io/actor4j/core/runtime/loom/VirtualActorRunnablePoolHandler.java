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

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;
import io.actor4j.core.runtime.ActorExecutionUnitPoolHandler;
import io.actor4j.core.runtime.InternalActorCell;
import io.actor4j.core.runtime.InternalActorSystem;

public abstract class VirtualActorRunnablePoolHandler implements ActorExecutionUnitPoolHandler<VirtualActorRunnable> {
	protected final InternalActorSystem system;
	protected final VirtualActorRunnablePool virtualActorRunnablePool;
	
	protected final Set<VirtualActorRunnable> virtualActorRunnables;
	
	public VirtualActorRunnablePoolHandler(InternalActorSystem system, VirtualActorRunnablePool virtualActorRunnablePool) {
		super();
		
		this.system = system;
		this.virtualActorRunnablePool = virtualActorRunnablePool;
		
		virtualActorRunnables = ConcurrentHashMap.newKeySet();
	}
	
	public boolean post(ActorMessage<?> message, boolean directive, boolean debugUndelivered) {
		VirtualActorRunnable virtualActorRunnable = null;
		if (message.dest()!=null) {
			VirtualInternalActorCell cell = (VirtualInternalActorCell)message.dest();
			virtualActorRunnable = cell.getVirtualRunnable();
			if (virtualActorRunnable!=null) {
				if (directive)
					virtualActorRunnable.directiveQueue().offer(message.copy());
				else
					virtualActorRunnable.outerQueue().offer(message.copy());
				// Resource actors belong to a different pool; using virtualActorRunnable.thread directly.
				// Original: virtualActorResourceRunnablePool.virtualThreads.get(message.dest())
				virtualActorRunnable.newMessage(virtualActorRunnable.thread/*virtualActorRunnablePool.virtualThreads.get(message.dest())*/);
			}
		}
		
		if (debugUndelivered && virtualActorRunnable==null)
			system.getMessageDispatcher().undelivered(message, message.source(), message.dest());
		
		return virtualActorRunnable!=null;
	}
	
	public boolean post(ActorMessage<?> message, ActorId dest, boolean directive, boolean debugUndelivered) {
		VirtualActorRunnable virtualActorRunnable = null;
		if (dest!=null) {
			VirtualInternalActorCell cell = (VirtualInternalActorCell)dest;
			virtualActorRunnable = cell.getVirtualRunnable();
			if (virtualActorRunnable!=null) {
				if (directive)
					virtualActorRunnable.directiveQueue().offer(message.copy(dest));
				else
					virtualActorRunnable.outerQueue().offer(message.copy(dest));
				// Resource actors belong to a different pool; using virtualActorRunnable.thread directly.
				// Original: virtualActorResourceRunnablePool.virtualThreads.get(message.dest())
				virtualActorRunnable.newMessage(virtualActorRunnable.thread/*virtualActorRunnablePool.virtualThreads.get(dest)*/);
			}
		}
		
		if (debugUndelivered && virtualActorRunnable==null) 
			system.getMessageDispatcher().undelivered(message, message.source(), dest);
		
		return virtualActorRunnable!=null;
	}
	
	@Override
	public void postPersistence(ActorMessage<?> message) {
		List<ActorId> ids = system.getExecutorService().getPersistenceService().persistenceActorIds();
		int index = ThreadLocalRandom.current().nextInt(ids.size());
		system.getExecutorService().getPersistenceService().getService().send(message.copy(ids.get(index)));
	}
	
	public Set<VirtualActorRunnable> getVirtualActorRunnables() {
		return virtualActorRunnables;
	}
	
	public abstract VirtualActorRunnable createVirtualActorRunnable(InternalActorSystem system, InternalActorCell cell, VirtualActorRunnableMetrics metrics);
	
	public VirtualActorRunnable registerCell(InternalActorCell cell, VirtualActorRunnableMetrics metrics) {
		VirtualActorRunnable result = createVirtualActorRunnable(system, cell, metrics);
		virtualActorRunnables.add(result);
		((VirtualInternalActorCell)cell).setVirtualRunnable(result);
		
		return result;
	}
	
	@Deprecated
	@Override
	public void registerCell(InternalActorCell cell) {
		// Not used!
	}
	
	@Deprecated
	@Override
	public void unregisterCell(InternalActorCell cell) {
		// Not used!
	}
	
	@Deprecated
	@Override
	public boolean isRegisteredCell(InternalActorCell cell) {
		return true;
	}
}
