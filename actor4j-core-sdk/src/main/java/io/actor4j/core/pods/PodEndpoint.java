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
package io.actor4j.core.pods;

/**
 * A contact of a pod: an actor that receives the messages sent to the pod from outside, via {@link #podAlias()}.
 * Depending on the kind of pod this is the pod actor itself (function pods) or one of its children (the handler of
 * the default pods, the shard proxy and the handlers of the sharded ones). Other actors of a pod are only reachable
 * inside of it.
 * <p>
 * A pod may have several endpoints: a sharded default pod has two, its shard proxy (alias of the domain, for the
 * callers) and its handler (alias of the domain with the shard id). The proxies of all pods forward to the handler of
 * the shard, usually from another pod, so it is reachable from outside of its pod too.
 * <p>
 * The alias is set when the endpoint is ready (at the end of preStart). On an update or rollback only the endpoints
 * are handed over to the new (or old) pods (see {@code LocalPodReplicationController}): a pod class of its own whose
 * contacts do not implement this interface is stopped without handover. The pod classes of the sdk (function pods,
 * {@code HandlerPodActor}, {@code ShardProxyPodActor}) implement it.
 */
public interface PodEndpoint {
	/** The alias under which the pod is reachable from outside, e.g. the domain or the domain with the shard id. */
	public String podAlias();
}
