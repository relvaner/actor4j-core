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
package io.actor4j.core.pods.loader;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import io.actor4j.core.pods.Pod;

/**
 * Pod jars for the tests, compiled at test time (no prebuilt binaries in the repository). Each jar contains
 * {@value #POD_CLASS}, a function pod that answers "version:origin:value:count", and its own
 * {@code example.lib.Library} (also on the class path of the tests, there with the origin "application").
 */
final class PodJars {
	static final String POD_CLASS = "example.pod.GreetingPod";

	private PodJars() {
	}

	static Path build(Path dir, String name, String version, String domain) throws IOException {
		return build(dir, name, Map.of(
			"example/pod/GreetingPod.java", """
			package example.pod;

			import java.util.UUID;
			import java.util.concurrent.atomic.AtomicInteger;

			import io.actor4j.core.actors.ActorRef;
			import io.actor4j.core.messages.ActorMessage;
			import io.actor4j.core.pods.PodContext;
			import io.actor4j.core.pods.functions.FunctionPod;
			import io.actor4j.core.pods.functions.PodFunction;
			import io.actor4j.core.utils.Reply;

			public class GreetingPod extends FunctionPod {
				// static state: once per class loader
				static final AtomicInteger COUNT = new AtomicInteger();

				@Override
				public PodFunction createFunction(ActorRef host, PodContext context) {
					return new PodFunction(host, context) {
						@Override
						public Reply handle(ActorMessage<?> message, UUID interaction, boolean replyAllowed) {
							return Reply.of("%s:"+example.lib.Library.origin()+":"+message.value()+":"+COUNT.incrementAndGet(), 42);
						}
					};
				}

				@Override
				public String domain() {
					return "%s";
				}
			}
			""".formatted(version, domain),
			"example/lib/Library.java", """
			package example.lib;

			public final class Library {
				public static String origin() {
					return "jar";
				}
			}
			"""), null);
	}

	/**
	 * A jar from the given sources (path relative to the source root to content), compiled against the sdk.
	 *
	 * @param exclude a class file left out of the jar (e.g. "example/pod/Missing.class"), or null
	 */
	static Path build(Path dir, String name, Map<String, String> sources, String exclude) throws IOException {
		Path src = Files.createDirectories(dir.resolve(name+"-src"));
		Path classes = Files.createDirectories(dir.resolve(name+"-classes"));
		for (Map.Entry<String, String> source : sources.entrySet())
			write(src.resolve(source.getKey()), source.getValue());

		JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
		List<String> arguments = new java.util.ArrayList<>(List.of("-d", classes.toString(), "-classpath", sdkClassPath(), "-nowarn"));
		try (Stream<Path> files = Files.walk(src)) {
			files.filter(p -> p.toString().endsWith(".java")).forEach(p -> arguments.add(p.toString()));
		}
		if (compiler.run(null, null, null, arguments.toArray(String[]::new))!=0)
			throw new IllegalStateException("pod sources not compiled");

		Path jar = dir.resolve(name+".jar");
		try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar)); Stream<Path> files = Files.walk(classes)) {
			for (Path file : files.filter(Files::isRegularFile).toList()) {
				String entry = classes.relativize(file).toString().replace('\\', '/');
				if (entry.equals(exclude))
					continue;
				out.putNextEntry(new JarEntry(entry));
				out.write(Files.readAllBytes(file));
				out.closeEntry();
			}
		}
		return jar;
	}

	// only the actor4j API (actor4j-core-sdk), like a pod project with the sdk as "provided"
	static String sdkClassPath() {
		try {
			return Path.of(Pod.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
		}
		catch (URISyntaxException e) {
			throw new IllegalStateException(e);
		}
	}

	static void write(Path file, String content) throws IOException {
		Files.createDirectories(file.getParent());
		Files.writeString(file, content);
	}
}
