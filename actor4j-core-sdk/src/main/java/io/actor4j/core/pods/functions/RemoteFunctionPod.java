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
package io.actor4j.core.pods.functions;

import io.actor4j.core.actors.ActorRef;
import io.actor4j.core.messages.ActorMessage;
import io.actor4j.core.pods.ActorPod;
import io.actor4j.core.pods.PodContext;
import io.actor4j.core.pods.PodEndpoint;
import io.actor4j.core.pods.actors.PodActor;
import io.actor4j.core.pods.functions.utils.RemoteFunctionPodProxyHandler;

public abstract class RemoteFunctionPod extends ActorPod {
	@Override
	public PodActor create() {
		class EndpointPodActor extends PodActor implements PodEndpoint {
			protected RemoteFunctionPodProxyHandler proxy;
			protected PodRemoteFunction podRemoteFunction;
			
			@Override
			public void preStart() {
				// ready first, then reachable via the alias (preStart may run on another thread than receive)
				register();
				
				setAlias(podAlias());
			}
			
			@Override
			public String podAlias() {
				return getContext().isShard() ? domain()+getContext().shardId() : domain();
			}
			
			@Override
			public void receive(ActorMessage<?> message) {
				proxy.apply(message);
			}
			
			@Override
			public void register() {
				podRemoteFunction = createFunction(this, getContext());
				proxy = new RemoteFunctionPodProxyHandler(this, podRemoteFunction);
			}				
		}
		return new EndpointPodActor();
	}
	
	public abstract PodRemoteFunction createFunction(ActorRef host, PodContext context);
}
