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
package io.actor4j.core.runtime.pods;

import java.io.File;
import java.util.Map;

import io.actor4j.core.pods.PodConfiguration;
import io.actor4j.core.pods.PodFactory;

public interface PodReplicationController {
	public Map<String, PodReplicationTuple> getPodReplicationMap();
	public void reset();
	
	public void deployPods(File jarFile, PodConfiguration podConfiguration);
	public void deployPods(PodFactory factory, PodConfiguration podConfiguration);
	
	public void undeployPod(String domain, String shardId, int instances);
	public void undeployPods(String domain);
	
	public void updatePods(File jarFile, PodConfiguration podConfiguration);
	public void updatePods(String domain, PodFactory factory, PodConfiguration podConfiguration);
	
	/**
	 * Like {@link #updatePods(File, PodConfiguration)}, with allowDowngrade also to a version that is not higher
	 * (e.g. a rollback to an older jar). Without an implementation of its own the version number is checked as usual.
	 */
	public default void updatePods(File jarFile, PodConfiguration podConfiguration, boolean allowDowngrade) {
		updatePods(jarFile, podConfiguration);
	}
	
	/** Like {@link #updatePods(String, PodFactory, PodConfiguration)}, with allowDowngrade also to a version that is not higher. */
	public default void updatePods(String domain, PodFactory factory, PodConfiguration podConfiguration, boolean allowDowngrade) {
		updatePods(domain, factory, podConfiguration);
	}
	
	public void increasePods(String domain, String shardId);
	public void increasePods(String domain, String shardId, int instances);
	
	public void decreasePods(String domain, String shardId);
	public void decreasePods(String domain, String shardId, int instances);
	
	public void updateReplicaLimits(String domain, int minReplica, int maxReplica);
	
	public void podStopped(String domain, String shardId, boolean primaryReplica);
	
	/**
	 * True while pods of the domain are deployed into a running actor system: shard proxies are made reachable only
	 * afterwards (see {@code ShardProxyPodActor}), when the handlers of all shards exist.
	 */
	public default boolean isDeploying(String domain) {
		return false;
	}
}
