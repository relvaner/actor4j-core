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
package io.actor4j.core.config;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import io.actor4j.core.persistence.drivers.PersistenceDriver;
import io.actor4j.core.pods.api.Caching;
import io.actor4j.core.pods.api.Database;
import io.actor4j.core.pods.api.Host;
import io.actor4j.core.runtime.ActorThreadAffinity;
import io.actor4j.core.runtime.ActorThreadMode;

public class ActorSystemConfig {
	private final String name;
	
	private final boolean debugUnhandled;
	private final boolean debugUndelivered;

	private final int parallelism;
	private final int parallelismFactor;
	
	private final int queueSize;
	private final int bufferQueueSize;

	private final int throughput;
	private final int maxSpins;
	private final ActorThreadMode threadMode;
	private final long sleepTime;

	private final int maxThreadRetries;
	private final ActorThreadAffinity threadAffinity;
	// the workers of the shared ForkJoin pool (hybrid runtime), DEFAULT: the cores not used by threadAffinity, NONE: not pinned
	private final ActorThreadAffinity pooledThreadAffinity;
	private final int maxResourceThreads;
	private final int timerThreads;
	private final boolean virtualResourceThreads;
	
	private final long awaitTerminationTimeout;
	
	// Supervisor
	private final int maxRetries;
	private final long withinTimeRange;
	
	// Persistence
	private final PersistenceDriver persistenceDriver;
	private final boolean persistenceMode;
	
	// Metrics
	private final AtomicBoolean counterEnabled;
	private final AtomicBoolean metricsEnabled;
	private final AtomicBoolean processingTimeEnabled;
	private final int maxProcessingTimeSamples;
	private final AtomicBoolean trackProcessingTimePerActor;
	private final AtomicBoolean trackRequestRatePerActor;
	
	// Pods
	private final boolean horizontalPodAutoscalerEnabled;
	private final long horizontalPodAutoscalerSyncTime;
	private final long horizontalPodAutoscalerMeasurementTime;
	private final Caching<?> podCaching;
	private final Database<?> podDatabase;
	private final Host<?> podHost;
	
	// Watchdog
	private final boolean watchdogEnabled;
	private final long watchdogSyncTime;
	private final long watchdogTimeout;
	
	// As Service
	private final boolean serverMode;
	
	public String name() {
		return name;
	}
	
	public boolean debugUnhandled() {
		return debugUnhandled;
	}
	
	public boolean debugUndelivered() {
		return debugUndelivered;
	}
	
	public int parallelism() {
		return parallelism;
	}
	
	public int parallelismFactor() {
		return parallelismFactor;
	}
	
	public int queueSize() {
		return queueSize;
	}
	
	public int bufferQueueSize() {
		return bufferQueueSize;
	}
	
	public int throughput() {
		return throughput;
	}
	
	public int maxSpins() {
		return maxSpins;
	}
	
	public ActorThreadMode threadMode() {
		return threadMode;
	}
	
	public long sleepTime() {
		return sleepTime;
	}

	public int maxThreadRetries() {
		return maxThreadRetries;
	}
	
	public ActorThreadAffinity threadAffinity() {
		return threadAffinity;
	}

	public ActorThreadAffinity pooledThreadAffinity() {
		return pooledThreadAffinity;
	}
	
	public int maxResourceThreads() {
		return maxResourceThreads;
	}
	
	public int timerThreads() {
		return timerThreads;
	}
	
	public boolean virtualResourceThreads() {
		return virtualResourceThreads;
	}
	
	public long awaitTerminationTimeout() {
		return awaitTerminationTimeout;
	}
	
	public int maxRetries() {
		return maxRetries;
	}
	
	public long withinTimeRange() {
		return withinTimeRange;
	}
	
	public PersistenceDriver persistenceDriver() {
		return persistenceDriver;
	}
	
	public boolean persistenceMode() {
		return persistenceMode;
	}
	
	public AtomicBoolean counterEnabled() {
		return counterEnabled;
	}
	
	public AtomicBoolean metricsEnabled() {
		return metricsEnabled;
	}
	
	public AtomicBoolean processingTimeEnabled() {
		return processingTimeEnabled;
	}
	
	public int maxProcessingTimeSamples() {
		return maxProcessingTimeSamples;
	}
	
	public AtomicBoolean trackProcessingTimePerActor() {
		return trackProcessingTimePerActor;
	}
	
	public AtomicBoolean trackRequestRatePerActor() {
		return trackRequestRatePerActor;
	}
	
	public boolean horizontalPodAutoscalerEnabled() {
		return horizontalPodAutoscalerEnabled;
	}
	
	public long horizontalPodAutoscalerSyncTime() {
		return horizontalPodAutoscalerSyncTime;
	}
	
	public long horizontalPodAutoscalerMeasurementTime() {
		return horizontalPodAutoscalerMeasurementTime;
	}
	
	public Caching<?> podCaching() {
		return podCaching;
	}
	
	public Database<?> podDatabase() {
		return podDatabase;
	}
	
	public Host<?> podHost() {
		return podHost;
	}
	
	public boolean watchdogEnabled() {
		return watchdogEnabled;
	}
	
	public long watchdogSyncTime() {
		return watchdogSyncTime;
	}
	
	public long watchdogTimeout() {
		return watchdogTimeout;
	}
	
	public boolean serverMode() {
		return serverMode;
	}
	
	public static abstract class Builder<T extends ActorSystemConfig> {
		protected String name;
		
		protected boolean debugUnhandled;
		protected boolean debugUndelivered;

		protected int parallelism;
		protected int parallelismFactor;
		
		protected int queueSize;
		protected int bufferQueueSize;

		protected int throughput;
		protected int maxSpins;
		protected ActorThreadMode threadMode;
		protected long sleepTime;
		
		protected int maxThreadRetries;
		protected ActorThreadAffinity threadAffinity;
		protected ActorThreadAffinity pooledThreadAffinity;
		protected int maxResourceThreads;
		protected int timerThreads;
		protected boolean virtualResourceThreads;
		
		protected long awaitTerminationTimeout;
		
		// Supervisor
		protected int maxRetries;
		protected long withinTimeRange;
		
		// Persistence
		protected PersistenceDriver persistenceDriver;
		protected boolean persistenceMode;

		// Metrics
		protected boolean counterEnabled;
		protected boolean metricsEnabled;
		protected boolean processingTimeEnabled;
		protected int maxProcessingTimeSamples;
		protected boolean trackProcessingTimePerActor;
		protected boolean trackRequestRatePerActor;
		
		// Pods
		protected boolean horizontalPodAutoscalerEnabled;
		protected long horizontalPodAutoscalerSyncTime;
		protected long horizontalPodAutoscalerMeasurementTime;
		protected Caching<?> podCaching;
		protected Database<?> podDatabase;
		protected Host<?> podHost;
		
		// Watchdog
		protected boolean watchdogEnabled;
		protected long watchdogSyncTime;
		protected long watchdogTimeout;
		
		// As Service
		protected boolean serverMode;

		public Builder() {
			super();

			name = "actor4j";
			
			debugUnhandled = true;
			debugUndelivered = true;
			
			parallelism(0);
			parallelismFactor = 1;
			
			queueSize = 50_000;
			bufferQueueSize = 10_000;
			
			throughput = 100;
			maxSpins = 100_000;
			threadMode = ActorThreadMode.PARK;
			sleepTime = 25;
			
			maxThreadRetries = 3;
			threadAffinity = ActorThreadAffinity.NONE;
			pooledThreadAffinity = ActorThreadAffinity.DEFAULT;
			maxResourceThreads = 200;
			
			awaitTerminationTimeout = 2_000;
			
			// Supervisor
			maxRetries = 3;
			withinTimeRange = 2_000;
			
			// Persistence
			persistenceMode = false;

			// Metrics
			counterEnabled = false;
			metricsEnabled = false;
			processingTimeEnabled = false;
			maxProcessingTimeSamples = 10_000;
			trackProcessingTimePerActor = false;
			trackRequestRatePerActor = false;

			// Pods
			horizontalPodAutoscalerEnabled = true;
			horizontalPodAutoscalerSyncTime = 15_000;
			horizontalPodAutoscalerMeasurementTime = 2_000;
			
			// Watchdog
			watchdogEnabled = true;
			watchdogSyncTime = 5_000;
			watchdogTimeout = 2_000;
		}
		
		public Builder(ActorSystemConfig config) {
			super();
			this.name = config.name();
			this.debugUnhandled = config.debugUnhandled();
			this.debugUndelivered = config.debugUndelivered();
			this.queueSize = config.queueSize();
			this.bufferQueueSize = config.bufferQueueSize();
			this.parallelism = config.parallelism();
			this.parallelismFactor = config.parallelismFactor();
			this.throughput = config.throughput();
			this.maxSpins = config.maxSpins();
			this.threadMode = config.threadMode();
			this.sleepTime = config.sleepTime();
			this.maxThreadRetries =  config.maxThreadRetries();
			this.threadAffinity = config.threadAffinity();
			this.pooledThreadAffinity = config.pooledThreadAffinity();
			this.maxResourceThreads = config.maxResourceThreads();
			this.timerThreads = config.timerThreads();
			this.virtualResourceThreads = config.virtualResourceThreads();
			this.awaitTerminationTimeout = config.awaitTerminationTimeout();
			this.maxRetries = config.maxRetries();
			this.withinTimeRange = config.withinTimeRange();
			this.persistenceDriver = config.persistenceDriver();
			this.persistenceMode = config.persistenceMode();
			this.counterEnabled = config.counterEnabled().get();
			this.metricsEnabled = config.metricsEnabled().get();
			this.processingTimeEnabled = config.processingTimeEnabled().get();
			this.maxProcessingTimeSamples = config.maxProcessingTimeSamples();
			this.trackProcessingTimePerActor = config.trackProcessingTimePerActor().get();
			this.trackRequestRatePerActor = config.trackRequestRatePerActor().get();
			this.horizontalPodAutoscalerEnabled = config.horizontalPodAutoscalerEnabled();
			this.horizontalPodAutoscalerSyncTime = config.horizontalPodAutoscalerSyncTime();
			this.horizontalPodAutoscalerMeasurementTime = config.horizontalPodAutoscalerMeasurementTime();
			this.podCaching = config.podCaching();
			this.podDatabase = config.podDatabase();
			this.podHost = config.podHost();
			this.watchdogEnabled = config.watchdogEnabled();
			this.watchdogSyncTime = config.watchdogSyncTime();
			this.watchdogTimeout = config.watchdogTimeout();
			this.serverMode = config.serverMode();
		}

		public Builder<T> name(String name) {
			if (name!=null)
				this.name = name;
			else
				this.name = "actor4j";

			return this;
		}
		
		public Builder<T> debugUnhandled(boolean debugUnhandled) {
			this.debugUnhandled = debugUnhandled;

			return this;
		}
		
		public Builder<T> debugUndelivered(boolean debugUndelivered) {
			this.debugUndelivered = debugUndelivered;

			return this;
		}
		
		public Builder<T> queueSize(int queueSize) {
			this.queueSize = requirePositive(queueSize, "queueSize");

			return this;
		}

		public Builder<T> bufferQueueSize(int bufferQueueSize) {
			this.bufferQueueSize = requirePositive(bufferQueueSize, "bufferQueueSize");

			return this;
		}

		public Builder<T> parallelism(int parallelism) {
			if (parallelism<=0)
				this.parallelism = Runtime.getRuntime().availableProcessors();
			else
				this.parallelism = parallelism;

			return this;
		}

		public Builder<T> parallelismFactor(int parallelismFactor) {
			this.parallelismFactor = requirePositive(parallelismFactor, "parallelismFactor");

			return this;
		}
		
		public Builder<T> throughput(int throughput) {
			this.throughput = requirePositive(throughput, "throughput");

			return this;
		}
		
		public Builder<T> maxSpins(int maxSpins) {
			this.maxSpins = requireNonNegative(maxSpins, "maxSpins");

			return this;
		}

		public Builder<T> parkMode() {
			threadMode = ActorThreadMode.PARK;

			return this;
		}

		public Builder<T> sleepMode() {
			threadMode = ActorThreadMode.SLEEP;

			return this;
		}

		public Builder<T> sleepMode(long sleepTime) {
			this.sleepTime = requireNonNegative(sleepTime, "sleepTime");
			threadMode = ActorThreadMode.SLEEP;

			return this;
		}

		public Builder<T> yieldMode() {
			threadMode = ActorThreadMode.YIELD;

			return this;
		}
		
		public Builder<T> hybridMode() {
			threadMode = ActorThreadMode.HYBRID;

			return this;
		}
		
		public Builder<T> maxThreadRetries(int maxThreadRetries) {
			this.maxThreadRetries = requirePositive(maxThreadRetries, "maxThreadRetries");

			return this;
		}
		
		// pins the actor threads to CPUs, e.g. with OpenHftThreadAffinity of actor4j-core-affinity (ActorThreadAffinity.NONE: no pinning)
		public Builder<T> threadAffinity(ActorThreadAffinity threadAffinity) {
			this.threadAffinity = Objects.requireNonNull(threadAffinity, "threadAffinity");

			return this;
		}

		// pins the workers of the shared ForkJoin pool of the hybrid runtime: ActorThreadAffinity.DEFAULT (default) the cores not
		// used by threadAffinity, NONE not pinned, e.g. ThreadAffinity.set("cache") (a 1:1 mode like core would start the
		// same plan as threadAffinity and share its first CPUs)
		public Builder<T> pooledThreadAffinity(ActorThreadAffinity pooledThreadAffinity) {
			this.pooledThreadAffinity = Objects.requireNonNull(pooledThreadAffinity, "pooledThreadAffinity");

			return this;
		}
		
		public Builder<T> maxResourceThreads(int maxResourceThreads) {
			this.maxResourceThreads = requirePositive(maxResourceThreads, "maxResourceThreads");

			return this;
		}
		
		public Builder<T> timerThreads(int timerThreads) {
			this.timerThreads = requirePositive(timerThreads, "timerThreads");

			return this;
		}
		
		// resource actors on virtual threads (one per task), maxResourceThreads limits how many run at once
		public Builder<T> virtualResourceThreads(boolean virtualResourceThreads) {
			this.virtualResourceThreads = virtualResourceThreads;

			return this;
		}
		
		public Builder<T> awaitTerminationTimeout(long awaitTerminationTimeout) {
			this.awaitTerminationTimeout = requireNonNegative(awaitTerminationTimeout, "awaitTerminationTimeout");
			
			return this;
		}
		
		public Builder<T> maxRetries(int maxRetries) {
			this.maxRetries = maxRetries;

			return this;
		}
		
		public Builder<T> withinTimeRange(long withinTimeRange) {
			this.withinTimeRange = requireNonNegative(withinTimeRange, "withinTimeRange");

			return this;
		}
		
		public Builder<T> persistenceMode(PersistenceDriver persistenceDriver) {
			this.persistenceDriver = persistenceDriver;
			this.persistenceMode = persistenceDriver!=null;

			return this;
		}
		
		public Builder<T> counterEnabled(boolean enabled) {
			counterEnabled = enabled;

			return this;
		}
		
		public Builder<T> metricsEnabled(boolean enabled) {
			metricsEnabled = enabled;

			return this;
		}

		public Builder<T> processingTimeEnabled(boolean enabled) {
			processingTimeEnabled = enabled;

			return this;
		}
		
		public Builder<T> maxProcessingTimeSamples(int maxProcessingTimeSamples) {
			this.maxProcessingTimeSamples = requirePositive(maxProcessingTimeSamples, "maxProcessingTimeSamples");
			
			return this;
		}
		
		public Builder<T> trackProcessingTimePerActor(boolean enabled) {
			trackProcessingTimePerActor = enabled;

			return this;
		}
		
		public Builder<T> trackRequestRatePerActor(boolean enabled) {
			trackRequestRatePerActor = enabled;

			return this;
		}
		
		public Builder<T> horizontalPodAutoscalerEnabled(boolean enabled) {
			this.horizontalPodAutoscalerEnabled = enabled;
			
			return this;
		}
		
		public Builder<T> horizontalPodAutoscalerSyncTime(long horizontalPodAutoscalerSyncTime) {
			this.horizontalPodAutoscalerSyncTime = requirePositive(horizontalPodAutoscalerSyncTime, "horizontalPodAutoscalerSyncTime");
			
			return this;
		}

		public Builder<T> horizontalPodAutoscalerMeasurementTime(long horizontalPodAutoscalerMeasurementTime) {
			this.horizontalPodAutoscalerMeasurementTime = requirePositive(horizontalPodAutoscalerMeasurementTime, "horizontalPodAutoscalerMeasurementTime");
			
			return this;
		}
		
		public Builder<T> podCaching(Caching<?> podCaching) {
			this.podCaching = podCaching;

			return this;
		}

		public Builder<T> podDatabase(Database<?> podDatabase) {
			this.podDatabase = podDatabase;

			return this;
		}
		
		public Builder<T> podHost(Host<?> podHost) {
			this.podHost = podHost;

			return this;
		}
		
		public Builder<T> watchdogEnabled(boolean enabled) {
			this.watchdogEnabled = enabled;
			
			return this;
		}
		
		public Builder<T> watchdogSyncTime(long watchdogSyncTime) {
			this.watchdogSyncTime = requirePositive(watchdogSyncTime, "watchdogSyncTime");
			
			return this;
		}
		
		public Builder<T> watchdogTimeout(long watchdogTimeout) {
			this.watchdogTimeout = requirePositive(watchdogTimeout, "watchdogTimeout");
			
			return this;
		}
		
		public Builder<T> serverMode() {
			serverMode = true;

			return this;
		}
		
		public abstract T build();
	}

	public ActorSystemConfig(Builder<?> builder) {
		super();
		this.name = builder.name;
		this.debugUnhandled = builder.debugUnhandled;
		this.debugUndelivered = builder.debugUndelivered;
		this.queueSize = builder.queueSize;
		this.bufferQueueSize = builder.bufferQueueSize;
		this.parallelism = builder.parallelism;
		this.parallelismFactor = builder.parallelismFactor;
		this.throughput = builder.throughput;
		this.maxSpins = builder.maxSpins;
		this.threadMode = builder.threadMode;
		this.sleepTime = builder.sleepTime;
		this.maxThreadRetries = builder.maxThreadRetries;
		this.threadAffinity = builder.threadAffinity;
		this.pooledThreadAffinity = builder.pooledThreadAffinity;
		this.maxResourceThreads = builder.maxResourceThreads;
		this.timerThreads = builder.timerThreads>0 ? builder.timerThreads : Math.max(1, builder.parallelism/4);
		this.virtualResourceThreads = builder.virtualResourceThreads;
		this.awaitTerminationTimeout = builder.awaitTerminationTimeout;
		this.maxRetries = builder.maxRetries;
		this.withinTimeRange = builder.withinTimeRange;
		this.persistenceDriver = builder.persistenceDriver;
		this.persistenceMode = builder.persistenceMode;
		this.counterEnabled = new AtomicBoolean(builder.counterEnabled);
		this.metricsEnabled = new AtomicBoolean(builder.metricsEnabled);
		this.processingTimeEnabled = new AtomicBoolean(builder.processingTimeEnabled);
		this.maxProcessingTimeSamples = builder.maxProcessingTimeSamples;
		this.trackProcessingTimePerActor = new AtomicBoolean(builder.trackProcessingTimePerActor);
		this.trackRequestRatePerActor = new AtomicBoolean(builder.trackRequestRatePerActor);
		this.horizontalPodAutoscalerEnabled = builder.horizontalPodAutoscalerEnabled;
		this.horizontalPodAutoscalerSyncTime = builder.horizontalPodAutoscalerSyncTime;
		this.horizontalPodAutoscalerMeasurementTime = builder.horizontalPodAutoscalerMeasurementTime;
		this.podCaching = builder.podCaching;
		this.podDatabase = builder.podDatabase;
		this.podHost = builder.podHost;
		this.watchdogEnabled = builder.watchdogEnabled;
		this.watchdogSyncTime = builder.watchdogSyncTime;
		this.watchdogTimeout = builder.watchdogTimeout;
		this.serverMode = builder.serverMode;
	}
	
	public static ActorSystemConfig create() {
		return new ActorSystemConfig(builder());
	}
	
	public static Builder<?> builder() {
		return new Builder<ActorSystemConfig>() {
			@Override
			public ActorSystemConfig build() {
				return new ActorSystemConfig(this);
			}
		};
	}
	
	public static Builder<?> builder(ActorSystemConfig config) {
		return new Builder<ActorSystemConfig>(config) {
			@Override
			public ActorSystemConfig build() {
				return new ActorSystemConfig(this);
			}
		};
	}
	
	@SuppressWarnings("unchecked")
	public <T> T podCacheManager() {
		if (podCaching!=null)
			return (T) podCaching.getCacheManager();
		else
			return null;
	}

	@SuppressWarnings("unchecked")
	public <T> T podDatabaseClient() {
		if (podDatabase!=null)
			return (T) podDatabase.getClient();
		else
			return null;
	}
	
	@SuppressWarnings("unchecked")
	public <T> T podHostInstance() {
		if (podHost!=null)
			return (T) podHost.getInstance();
		else
			return null;
	}
	
	protected static int requirePositive(int value, String name) {
		if (value<=0)
			throw new IllegalArgumentException(String.format("%s must be > 0: %d", name, value));
		return value;
	}
	
	protected static long requirePositive(long value, String name) {
		if (value<=0)
			throw new IllegalArgumentException(String.format("%s must be > 0: %d", name, value));
		return value;
	}
	
	protected static int requireNonNegative(int value, String name) {
		if (value<0)
			throw new IllegalArgumentException(String.format("%s must be >= 0: %d", name, value));
		return value;
	}

	protected static long requireNonNegative(long value, String name) {
		if (value<0)
			throw new IllegalArgumentException(String.format("%s must be >= 0: %d", name, value));
		return value;
	}
}
