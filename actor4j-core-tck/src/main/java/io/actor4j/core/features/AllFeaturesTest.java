/*
 * Copyright (c) 2015-2017, David A. Bauer. All rights reserved.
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
package io.actor4j.core.features;

import org.junit.runners.Suite;
import io.actor4j.core.ActorSystemFactory;
import io.actor4j.core.features.regression.RegressionRuntimeFeature;
import io.actor4j.core.features.regression.RegressionSdkFeature;

import org.junit.BeforeClass;
import org.junit.runner.RunWith;

import static io.actor4j.core.logging.ActorLogger.*;

@RunWith(Suite.class)
@Suite.SuiteClasses({
	ConfigFeature.class,
	
	ActorFeature.class,
	UpdateActorsFeature.class,
	LifeCycleFeature.class,
	BehaviourFeature.class,
	BehaviourFunctionalFeature.class,
	BehaviourEmbeddedFeature.class,
	AwaitFeature.class,
	MatcherFeature.class,
	HandlerFeature.class,
	FaultToleranceFeature.class,
	WatchdogFeature.class,
	
	EmbeddedActorFeature.class,
	EmbeddedActorLifeCycleFeature.class,
	EmbeddedModuleFeature.class,
	PseudoActorFeature.class,
	ConcurrentPseudoActorFeature.class,
	StatelessActorFeature.class,
	PrimarySecondaryActorFeature.class,
	ResourceActorFeature.class,
	
	ActorGroupMemberFeature.class,
	CacheFeature.class,
	CacheHandlerFeature.class,
	
	ServiceDiscoveyFeature.class,
	
	AskPatternFeature.class,
	CommPatternFeature.class,
	OptionalFeature.class,
	
	PodFeature.class,

	UnsafeFeature.class,

	RegressionSdkFeature.class,
	RegressionRuntimeFeature.class
})
public class AllFeaturesTest {
	@BeforeClass
	public static void beforeClass() {
		systemLogger().setLevel(ERROR);
		logger().setLevel(ERROR);
		
		System.out.println("### runtime() = " + runtime());
	}
	
	public static String runtime() {
		return System.getProperty("actor4j.runtime", "default");
	}

	// actor4j.runtime.factory: class with a static factory() (default: the ActorRuntime of the runtime module)
	public static ActorSystemFactory factory() {
		try {
			return (ActorSystemFactory) Class.forName(System.getProperty("actor4j.runtime.factory", "io.actor4j.core.ActorRuntime"))
				.getMethod("factory")
				.invoke(null);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("No Actor4j runtime on the classpath", e);
		}
	}
}
