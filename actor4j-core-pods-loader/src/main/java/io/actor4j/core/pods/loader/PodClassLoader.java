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
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The class loader of one pod jar: classes and resources are looked up in the jar first, then in the parent
 * (child-first). So each pod brings its own libraries in the versions it needs, independent of the other pods and
 * of the application.
 * <p>
 * Shared packages are always taken from the parent: the packages of the JDK (exactly those of the modules of the
 * platform, e.g. {@code javax.sql}, but not {@code javax.inject} of a library) and the actor4j API, so that
 * {@code Pod}, {@code ActorMessage} and so on are the same classes for all pods. A copy of them in the jar is
 * ignored. Message types that pods of different jars exchange belong in a shared package too (see
 * {@link #DEFAULT_SHARED_PACKAGES}).
 */
public class PodClassLoader extends URLClassLoader {
	/** The actor4j API (the JDK is always shared, see {@link #PLATFORM_PACKAGES}). */
	public static final List<String> DEFAULT_SHARED_PACKAGES = List.of("io.actor4j.core.");

	/** The packages of the JDK: of the modules of the boot layer loaded by the bootstrap or platform class loader. */
	public static final Set<String> PLATFORM_PACKAGES = ModuleLayer.boot().modules().stream()
		.filter(module -> module.getClassLoader()==null || module.getClassLoader()==ClassLoader.getPlatformClassLoader())
		.flatMap(module -> module.getPackages().stream())
		.collect(Collectors.toUnmodifiableSet());

	static {
		registerAsParallelCapable();
	}

	protected final List<String> sharedPackages;

	public PodClassLoader(String name, URL[] urls, ClassLoader parent) {
		this(name, urls, parent, DEFAULT_SHARED_PACKAGES);
	}

	/**
	 * @param sharedPackages package prefixes taken from the parent (e.g. "com.example.messages."), usually
	 * {@link #DEFAULT_SHARED_PACKAGES} and the packages of the messages shared between pods
	 */
	public PodClassLoader(String name, URL[] urls, ClassLoader parent, List<String> sharedPackages) {
		super(name, urls, parent);
		this.sharedPackages = List.copyOf(sharedPackages);
	}

	public boolean isShared(String className) {
		if (className.startsWith("java."))
			return true;
		for (String prefix : sharedPackages)
			if (className.startsWith(prefix))
				return true;
		int dot = className.lastIndexOf('.');
		return dot>0 && PLATFORM_PACKAGES.contains(className.substring(0, dot));
	}

	@Override
	protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
		if (isShared(name))
			return super.loadClass(name, resolve); // parent first

		// the lock of the ClassLoader contract (one per class name, as in ClassLoader.loadClass)
		synchronized (getClassLoadingLock(name)) {
			Class<?> result = findLoadedClass(name);
			if (result==null)
				try {
					result = findClass(name); // the jar first
				}
				catch (ClassNotFoundException e) {
					result = getParent().loadClass(name);
				}
			if (resolve)
				resolveClass(result);
			return result;
		}
	}

	@Override
	public URL getResource(String name) {
		URL result = isShared(resourceToClassName(name)) ? null : findResource(name);
		return result!=null ? result : super.getResource(name);
	}

	@Override
	public Enumeration<URL> getResources(String name) throws IOException {
		if (isShared(resourceToClassName(name)))
			return super.getResources(name);
		// the jar first, then the parent
		List<URL> result = new ArrayList<>(Collections.list(findResources(name)));
		result.addAll(Collections.list(getParent().getResources(name)));
		return Collections.enumeration(result);
	}

	// a class name in the package of the resource, for the check of the shared packages:
	// "io/actor4j/core/Foo.class" -> "io.actor4j.core.x", "META-INF/x.txt" -> "META-INF.x"
	protected static String resourceToClassName(String resource) {
		int slash = resource.lastIndexOf('/');
		return slash<0 ? resource : resource.substring(0, slash).replace('/', '.')+".x";
	}
}
