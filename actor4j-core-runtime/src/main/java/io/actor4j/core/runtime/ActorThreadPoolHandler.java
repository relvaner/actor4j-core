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
package io.actor4j.core.runtime;

import java.util.function.BiConsumer;

import io.actor4j.core.id.ActorId;
import io.actor4j.core.messages.ActorMessage;

public class ActorThreadPoolHandler extends AbstractActorExecutionUnitPoolHandler<ActorThread> {
	public ActorThreadPoolHandler(InternalActorSystem system) {
		super(system);
	}
	
	public void unsafe_call(ActorMessage<?> message, ActorId dest, ActorThread t) {
		InternalActorCell cell = (InternalActorCell)dest;
		if (cell!=null) {
			if (system.getConfig().metricsEnabled().get())
				t.metrics(message, cell);
			else
				t.faultToleranceMethod(message, cell);
			
			if (system.getConfig().counterEnabled().get())
				t.counter.setOpaque(ActorThread.COUNTER_INDEX, t.counter.getPlain(ActorThread.COUNTER_INDEX) + 1);
		}
		else
			system.getMessageDispatcher().undelivered(message, message.source(), dest);
	}
	
	public boolean unsafe_postInnerOuter(ActorMessage<?> message, ActorId source) {
		boolean result = false; 
		
		if (system.getConfig().parallelism()==1 && system.getConfig().parallelismFactor()==1 && Thread.currentThread() instanceof ActorThread t) {
			long id_dest = ((InternalActorCell)message.dest()).getThreadId();
			if (id_dest>0) {
				unsafe_call(message.copy(), message.dest(), t);
				result = true;
			}
			else
				system.getMessageDispatcher().undelivered(message, source, message.dest());
		}
		else {
			long id_source = ((InternalActorCell)source).getThreadId();
			long id_dest   = ((InternalActorCell)message.dest()).getThreadId();
		
			if (id_dest>0) {
				Thread currentThread = null;
				if (id_source>0 && id_source==id_dest
						&& (currentThread=Thread.currentThread()).threadId()==id_source) {
					unsafe_call(message.copy(), message.dest(), (ActorThread)currentThread);	
				}
				else {
					ActorThread t = executionUnitMap.get(id_dest);
					t.outerQueue(message.copy());
					t.newMessage();
				}
				
				result = true;
			}
			else
				system.getMessageDispatcher().undelivered(message, source, message.dest());
		}
		
		return result;
	}
	
	public boolean unsafe_postInnerOuter(ActorMessage<?> message, ActorId source, ActorId dest) {
		boolean result = false;
		
		if (system.getConfig().parallelism()==1 && system.getConfig().parallelismFactor()==1 && Thread.currentThread() instanceof ActorThread) {
			long id_dest = ((InternalActorCell)dest).getThreadId();
			if (id_dest>0) {
				ActorThread t = ((ActorThread)Thread.currentThread());
				unsafe_call(message.copy(dest), dest, t);
				result = true;
			}
			else
				system.getMessageDispatcher().undelivered(message, source, dest);
		}
		else {
			long id_source = ((InternalActorCell)source).getThreadId();
			long id_dest   = ((InternalActorCell)dest).getThreadId();
		
			if (id_dest>0) {
				Thread currentThread = null;
				if (id_source>0 && id_source==id_dest
						&& (currentThread=Thread.currentThread()).threadId()==id_source)
					unsafe_call(message.copy(dest), dest, (ActorThread)currentThread);
				else {
					ActorThread t = executionUnitMap.get(id_dest);
					t.outerQueue(message.copy(dest));
					t.newMessage();
				}
				
				result = true;
			}	
			else
				system.getMessageDispatcher().undelivered(message, source, dest);
		}
		
		return result;
	}
	
	public boolean postInnerOuter(ActorMessage<?> message, ActorId source) {
		boolean result = false;
		
		if (system.getConfig().parallelism()==1 && system.getConfig().parallelismFactor()==1 && Thread.currentThread() instanceof ActorThread) {
			long id_dest = ((InternalActorCell)message.dest()).getThreadId();
			if (id_dest>0) {
				ActorThread t = ((ActorThread)Thread.currentThread());
				t.innerQueue(message.copy());
				t.newMessage();
				result = true;
			}
			else
				system.getMessageDispatcher().undelivered(message, source, message.dest());
		}
		else {
			long id_source = ((InternalActorCell)source).getThreadId();
			long id_dest   = ((InternalActorCell)message.dest()).getThreadId();
		
			if (id_dest>0) {
				ActorThread t = null;
				Thread currentThread = null;
				if (id_source>0 && id_source==id_dest
						&& (currentThread=Thread.currentThread()).threadId()==id_source) {
					t = (ActorThread)currentThread;
					t.innerQueue(message.copy());
				}
				else {
					t = executionUnitMap.get(id_dest);
					t.outerQueue(message.copy());
				}
				
				t.newMessage();
				result = true;
			}
			else
				system.getMessageDispatcher().undelivered(message, source, message.dest());
		}
		
		return result;
	}
	
	public boolean postInnerOuter(ActorMessage<?> message, ActorId source, ActorId dest) {
		boolean result = false;
		
		if (system.getConfig().parallelism()==1 && system.getConfig().parallelismFactor()==1 && Thread.currentThread() instanceof ActorThread) {
			long id_dest = ((InternalActorCell)dest).getThreadId();
			if (id_dest>0) {
				ActorThread t = ((ActorThread)Thread.currentThread());
				t.innerQueue(message.copy(dest));
				t.newMessage();
				result = true;
			}
			else
				system.getMessageDispatcher().undelivered(message, source, dest);
		}
		else {
			long id_source = ((InternalActorCell)source).getThreadId();
			long id_dest   = ((InternalActorCell)dest).getThreadId();
		
			if (id_dest>0) {
				ActorThread t = null;
				Thread currentThread = null;
				if (id_source>0 && id_source==id_dest
						&& (currentThread=Thread.currentThread()).threadId()==id_source) {
					t = (ActorThread)currentThread;
					t.innerQueue(message.copy(dest));
				}
				else {
					t = executionUnitMap.get(id_dest);
					t.outerQueue(message.copy(dest));
				}
				t.newMessage();
				result = true;
			}	
			else
				system.getMessageDispatcher().undelivered(message, source, dest);
		}
		
		return result;
	}
	
	public boolean postOuter(ActorMessage<?> message) {
		long id_dest = ((InternalActorCell)message.dest()).getThreadId();
		if (id_dest>0) {
			ActorThread t = executionUnitMap.get(id_dest);
			t.outerQueue(message.copy());
			t.newMessage();
		}
		else
			system.getMessageDispatcher().undelivered(message, message.source(), message.dest());
		
		return id_dest>0;
	}
	
	public boolean postOuter(ActorMessage<?> message, ActorId dest) {
		long id_dest = ((InternalActorCell)dest).getThreadId();
		if (id_dest>0) {
			ActorThread t = executionUnitMap.get(id_dest);
			t.outerQueue(message.copy(dest));
			t.newMessage();
		}
		else
			system.getMessageDispatcher().undelivered(message, message.source(), dest);
		
		return id_dest>0;
	}
	
	public boolean postServer(ActorMessage<?> message) {
		long id_dest = ((InternalActorCell)message.dest()).getThreadId();
		if (id_dest>0) {
			ActorThread t = executionUnitMap.get(id_dest);
			t.serverQueue(message.copy());
			t.newMessage();
		}
		else
			system.getMessageDispatcher().undelivered(message, message.source(), message.dest());
		
		return id_dest>0;
	}
	
	public boolean postServer(ActorMessage<?> message, ActorId dest) {
		long id_dest = ((InternalActorCell)dest).getThreadId();
		if (id_dest>0) {
			ActorThread t = executionUnitMap.get(id_dest);
			t.serverQueue(message.copy(dest));
			t.newMessage();
		}
		else
			system.getMessageDispatcher().undelivered(message, message.source(), dest);
		
		return id_dest>0;
	}
	
	public boolean postQueue(ActorMessage<?> message, BiConsumer<ActorThread, ActorMessage<?>> biconsumer) {
		long id_dest = ((InternalActorCell)message.dest()).getThreadId();
		if (id_dest>0) {
			ActorThread t = executionUnitMap.get(id_dest);
			biconsumer.accept(t, message.copy());
			t.newMessage();
		}
		else
			system.getMessageDispatcher().undelivered(message, message.source(), message.dest());
		
		return id_dest>0;
	}
	
	public boolean postQueue(ActorMessage<?> message, ActorId dest, BiConsumer<ActorThread, ActorMessage<?>> biconsumer) {
		long id_dest = ((InternalActorCell)dest).getThreadId();
		if (id_dest>0) {
			ActorThread t = executionUnitMap.get(id_dest);
			biconsumer.accept(t, message.copy(dest));
			t.newMessage();
		}
		else
			system.getMessageDispatcher().undelivered(message, message.source(), dest);
		
		return id_dest>0;
	}
}
