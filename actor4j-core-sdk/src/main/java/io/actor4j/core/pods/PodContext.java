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
package io.actor4j.core.pods;

import java.util.function.Function;

/**
 * @param classLoader the class loader of the pod (e.g. of its jar): the context class loader while its actors run,
 * null: unchanged
 */
public record PodContext(String domain, boolean isShard, String shardId, boolean primaryReplica,
	Function<String, Boolean> function, ClassLoader classLoader) {

	/**
	 * Exists on this actor system a running primary replica of this pod?
	 */
	public boolean hasPrimaryReplica() {
		return function.apply(domain);
	}
}
