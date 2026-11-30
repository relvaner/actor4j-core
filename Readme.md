[![Maven Central](https://img.shields.io/maven-central/v/io.actor4j/actor4j-core-runtime?include_prereleases)](https://central.sonatype.com/namespace/io.actor4j)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)

## Actor4j - Core ##

Lightweight actor model framework for Java 21+: one SDK, four runtimes (default, classic, loom, hybrid). No external dependencies (except runtime-extended), GraalVM native-image ready. Optional modules add thread affinity (Java 25) and pods loaded from jar files (see [Optional modules](#optional-modules)).
**One API, four runtimes**: choose the execution model that fits your workload, without changing your code.

| Runtime | Artifact | Message queues | Best for |
|---|---|---|---|
| Default | `actor4j-core-runtime` | thread-bound | communicating actors grouped on the same thread |
| Classic | `actor4j-core-runtime-classic` | one per actor, work-stealing thread pool | any actor distribution |
| Loom | `actor4j-core-runtime-loom` | one per actor, on virtual threads | blocking I/O |
| Hybrid | `actor4j-core-runtime-hybrid` | thread-bound (default) and work-stealing pool (classic), chosen per actor | steady thread-bound work next to briefly active coordination |

See *Multi-Runtime Actor Model Implementation and Benchmarks* (IEEE IECON 2025) for the evaluation.

### Installation

**Developing actors or a library?** Depend only on the SDK. Your code stays runtime-independent:

```xml
<dependency>
    <groupId>io.actor4j</groupId>
    <artifactId>actor4j-core-sdk</artifactId>
    <version>2.5.0-beta.3</version>
</dependency>
```

**Running an application?** Add the runtime of your choice (it includes the SDK transitively):

```xml
<dependency>
    <groupId>io.actor4j</groupId>
    <artifactId>actor4j-core-runtime</artifactId> <!-- or -classic, -loom, -hybrid -->
    <version>2.5.0-beta.3</version>
</dependency>
```

Actors written against the SDK run unchanged on every runtime, so you can develop first and choose
(or switch) the runtime later, based on your workload.

#### Snapshots (JitPack)

The latest development version from `master` is available via JitPack:

```xml
<repositories>
	<repository>
		<id>jitpack.io</id>
		<url>https://jitpack.io</url>
	</repository>
</repositories>

<dependencies>
	<dependency>
		<groupId>io.actor4j</groupId>
		<artifactId>actor4j-core</artifactId>
		<version>master-SNAPSHOT</version>
	</dependency>
</dependencies>
```
### Hello World

```java
ActorSystem system = ActorSystem.create(ActorRuntime.factory());

ActorId greeter = system.addActor(() -> new Actor() {
    @Override
    public void receive(ActorMessage<?> message) {
        System.out.println("Hello, " + message.value() + "!");
    }
});

system.start();
system.send(ActorMessage.create("World", 0, system.SYSTEM_ID(), greeter));
```

### Hybrid runtime

The hybrid runtime combines the default and the classic runtime in one actor system: actors are thread-bound
as in the default runtime, actors chosen by a placement rule run in the work-stealing pool of the classic runtime.
This separates the work by its type, e.g. long-lived actors with steady load (actor pods, devices, groups of
communicating actors on one thread) stay on their threads, while coordinators that are only briefly active (scatter-gather, sagas, fan-out) run in the pool and do not queue up behind the steady load.

```java
// placement by marker
class Coordinator extends Actor implements PooledActor { ... }

// or by rule, without changing the actor code
ActorSystem system = HybridActorRuntime.create(HybridActorSystemConfig.builder()
    .pooledPlacement(actor -> actor.getClass().getName().startsWith("com.example.coordination."))
    .pooledParallelism(8)      // pooled threads, default max(2, thread-bound/2)
    .parallelism(16)           // thread-bound threads, default half of the cores
    .build());
```

Keep thread-bound + pooled threads at or below the number of logical cores: busy thread-bound threads would
otherwise delay the pooled ones. Without placement rule (no `PooledActor`), the hybrid runtime behaves like the
default runtime. Call the hybrid setters of the builder before the inherited ones.

### Optional modules

| Module | Artifact | Java | For |
|---|---|---|---|
| Thread affinity | `actor4j-core-affinity` | 25 | pinning the actor threads to CPUs, aware of the topology (cores, L3 groups, hybrid CPUs) |
| Pods loader | `actor4j-core-pods-loader` | 21 | pods from jar files, each with a class loader of its own, auto deployment from a directory (not yet on Maven Central, build it from source) |

#### Thread affinity

Pins the actor threads to CPUs via the FFM API (Linux, Windows also with more than 64 CPUs, macOS does not pin).
Requires **Java 25** and the JVM option `--enable-native-access=ALL-UNNAMED`. The other modules stay on Java 21.

```xml
<dependency>
    <groupId>io.actor4j</groupId>
    <artifactId>actor4j-core-affinity</artifactId>
    <version>2.5.0-beta.3</version>
</dependency>
```

```java
ActorSystem system = ActorSystem.create(ActorRuntime.factory(), ActorSystemConfig.builder()
    .parallelism(8)
    .threadAffinity(ThreadAffinity.core())   // one thread per physical core, L3 groups one after another
    .build());
```

Modes: `core` (one thread per physical core), `compact` (all logical CPUs of a core first), `spread` (L3 groups in
turn), `set` (all threads on the CPUs of a scope, e.g. for ForkJoin workers), `cpus=2-8`. Scopes, e.g.
`ThreadAffinity.of("core@cache")`: `@cache`/`@freq` (L3 groups with the larger L3 / the others), `@perf`/`@eff`
(P-/E-cores of hybrid CPUs), `@l3=N`, `@cpus=…`. Runtimes: default, extended, classic, hybrid
(`pooledThreadAffinity` for the pool), not loom. Diagnosis of the topology: `java --enable-native-access=ALL-UNNAMED
-cp … io.actor4j.core.affinity.CpuTopology`.

#### Pods from jar files

Deploys, updates and undeploys pods from jar files, each jar with a class loader of its own (its libraries in the
versions it needs). Not yet on Maven Central: build it from source (`mvn -pl actor4j-core-pods-loader -am install`).

```java
// before system.start(): replaces the default controller (LocalPodReplicationController, no jar support)
((InternalActorSystem)system).setRuntimeConfig(ActorRuntimeConfig.builder()
    .podReplicationControllerFactory(LocalJarPodReplicationController.factory())
    .build());
system.deployPods(new File("pods/greeting-1.0.jar"),
    new PodConfiguration("greeting", "com.example.GreetingPod", 1, 3, "1.0"));   // domain, class, min/max replica, version
```

The controller is not used automatically: without it `deployPods(File, …)` only reports "not implemented", set
it before `start()` (afterwards `setRuntimeConfig` changes nothing). The jar contains the pod (a `Pod` or
`PodFactory`) and its libraries, `actor4j-core-sdk` as `provided`. Message
types exchanged between pods of different jars belong in a package shared with the application.

**Auto deployment** from a directory, a properties file per pod naming its jar:

```properties
# deployments/greeting.properties
jar=greeting-1.0.jar
domain=greeting
className=com.example.GreetingPod
minReplica=1
maxReplica=3
version=1.0
# allowDowngrade=true   for a rollback to an older version
```

```java
LocalPodAutoDeployer deployer = new LocalPodAutoDeployer(system, Path.of("deployments")).start();
```

New or changed properties file or jar: deployed or updated, only `minReplica`/`maxReplica` changed: adjusted
without restarting the pods, properties file removed: undeployed. New version: put the new jar next to the old one,
then let `jar=` and `version=` name it.

The class loader separates the classes of the pods, it is no sandbox: untrusted jars need a process of their own.

### Updating actors and pods

Actors behind an alias and pods are replaced at runtime without interruption: the new ones are reachable before
the old ones stop, messages already sent to the old ones are still processed, late ones are forwarded.

```java
system.updateActors("worker", () -> new Worker(), 4);   // replaces the actors of the alias "worker"
```

Optionally versioned: an actor implementing `ActorVersionNumber` (or a pod with a version number in its
`PodConfiguration`) is only replaced by a higher version (`1.10` > `1.9`), a rollback to an older version of pods
needs `allowDowngrade`. A failed pod update is rolled back, the old pods keep running.
On classic and hybrid, updates of nested pods (endpoints with children, e.g. the sharded default pods) may lose the
messages queued in the children of the old pods.

### Learn more
- [Documentation](https://actor4j.io/documentation/)
- [Specification](https://github.com/relvaner/actor4j-spec)
- [Publications](https://actor4j.io/publications/)

Last updated: November 30, 2026
