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

import static org.junit.Assert.*;

import java.io.IOException;
import java.net.URL;
import java.util.List;

import org.junit.Test;

public class PodClassLoaderTest {
	@Test
	public void test_shared() throws IOException {
		try (PodClassLoader loader = new PodClassLoader("test", new URL[0], getClass().getClassLoader(), List.of("io.actor4j.core.", "com.example.messages."))) {
			// the JDK: exactly the packages of its modules
			assertTrue(loader.isShared("java.lang.String"));
			assertTrue(loader.isShared("javax.sql.DataSource"));
			assertTrue(loader.isShared("org.w3c.dom.Node"));
			assertTrue(loader.isShared("jdk.internal.misc.Unsafe"));
			// libraries under javax./com.sun.: not shared (their own version in the jar)
			assertFalse(loader.isShared("javax.inject.Inject"));
			assertFalse(loader.isShared("javax.annotation.PostConstruct"));
			assertFalse(loader.isShared("com.sun.jna.Native"));
			// the actor4j API and the given packages
			assertTrue(loader.isShared("io.actor4j.core.pods.Pod"));
			assertTrue(loader.isShared("com.example.messages.Order"));
			assertFalse(loader.isShared("com.example.pod.OrderPod"));
			assertFalse(loader.isShared("example.lib.Library"));
		}
	}

	@Test
	public void test_resources() {
		assertEquals("io.actor4j.core.x", PodClassLoader.resourceToClassName("io/actor4j/core/Foo.class"));
		assertEquals("javax.sql.x", PodClassLoader.resourceToClassName("javax/sql/DataSource.class"));
		assertEquals("META-INF.x", PodClassLoader.resourceToClassName("META-INF/MANIFEST.MF"));
		assertEquals("top.txt", PodClassLoader.resourceToClassName("top.txt"));
	}
}
