/*
 * Copyright (c) 2015-2021, David A. Bauer. All rights reserved.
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
package io.actor4j.core.pods.actors;

import java.util.Map;
import java.util.UUID;

import io.actor4j.core.messages.ActorMessage;
import io.actor4j.core.pods.PodContext;
import io.actor4j.core.pods.PodEndpoint;
import io.actor4j.core.pods.Shard;
import io.actor4j.core.runtime.InternalActorSystem;
import io.actor4j.core.runtime.config.InternalServerProxy;
import io.actor4j.core.runtime.pods.PodReplicationTuple;

// One-Way
public abstract class ShardProxyPodActor extends PodChildActor implements Shard, PodEndpoint {
	protected final String alias;
	protected int shardCount;
	
	public ShardProxyPodActor(String alias, UUID groupId, PodContext context) {
		super(groupId, context);
		
		this.alias = alias;
	}
	
	@Override
	public void preStart() {
		// ready first (receive needs shardCount), then reachable via the alias (preStart may run on another thread)
		Map<String, PodReplicationTuple> podReplicationMap = ((InternalActorSystem)getSystem()).getPodReplicationController().getPodReplicationMap();
		shardCount = podReplicationMap.get(context.domain()).podSystemConfiguration().currentShardCount(); 
		
		// while the domain is deployed into a running system: reachable only when the handlers of all shards exist,
		// then the pod replication controller sets the alias
		if (!((InternalActorSystem)getSystem()).getPodReplicationController().isDeploying(context.domain()))
			setAlias(alias, false);
	}
	
	/** The alias of the domain (set in the constructor, not changed afterwards, so also readable from other threads). */
	@Override
	public String podAlias() {
		return alias;
	}

	@Override
	public void receive(ActorMessage<?> message) {
		InternalServerProxy internalServerProxy = ((InternalActorSystem)getSystem()).getRuntimeConfig().internalServerProxy();
		if (internalServerProxy!=null)
			internalServerProxy.accept(message, context.domain(), shardId(message, shardCount));
		else
			forward(message, getShardAlias(shardId(message, shardCount)));
	}
	
	public String getShardAlias(String shardId) {
		return alias+shardId;
	}
}
