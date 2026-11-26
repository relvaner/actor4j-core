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

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.actor4j.core.pods.Pod;
import io.actor4j.core.pods.PodConfiguration;
import io.actor4j.core.pods.PodFactory;

/**
 * A loaded pod jar: its class loader and the factory of its pods.
 * <p>
 * The jar is copied first and loaded from the copy. So the original file can be replaced at any time (e.g. by the
 * next version, under Windows an open jar is locked), and the running pods keep the version they were started with.
 * {@link #close()} closes the class loader and deletes the copy: only when no pod of the jar runs any more, since
 * classes not loaded yet can not be loaded afterwards.
 * <p>
 * The class name of the {@link PodConfiguration} names either a {@link Pod} (with a constructor without
 * parameters) or a {@link PodFactory}. The class must be in the jar itself.
 */
public class PodJar implements AutoCloseable {
	protected final String domain;
	protected final File file;
	protected final Path copy;
	protected final PodClassLoader loader;
	protected final PodFactory factory;
	protected final AtomicBoolean closed;

	protected PodJar(String domain, File file, Path copy, PodClassLoader loader, PodFactory factory) {
		this.domain = domain;
		this.file = file;
		this.copy = copy;
		this.loader = loader;
		this.factory = factory;
		closed = new AtomicBoolean();
	}

	/** With the default work directory ({@link PodWorkDirectory#DEFAULT_BASE}). */
	public static PodJar open(File file, PodConfiguration podConfiguration, ClassLoader parent) throws IOException {
		return open(file, podConfiguration, parent, PodClassLoader.DEFAULT_SHARED_PACKAGES);
	}

	/** With the default work directory ({@link PodWorkDirectory#DEFAULT_BASE}). */
	public static PodJar open(File file, PodConfiguration podConfiguration, ClassLoader parent, List<String> sharedPackages) throws IOException {
		return open(file, podConfiguration, parent, sharedPackages, new PodWorkDirectory().prepare());
	}

	/**
	 * Loads the jar and checks it with one probe pod (created once, not deployed): it must be creatable and its
	 * {@link Pod#domain()} must be the domain of the configuration (the alias of the pods).
	 *
	 * @param directory where the copy is placed, usually {@link PodWorkDirectory#prepare()}
	 * @throws IOException if the jar can not be read or copied
	 * @throws IllegalArgumentException if the class is missing, is not in the jar, is neither a pod nor a factory, if
	 * no pod can be created or if its domain differs
	 */
	public static PodJar open(File file, PodConfiguration podConfiguration, ClassLoader parent, List<String> sharedPackages, Path directory) throws IOException {
		String domain = podConfiguration.domain();
		String className = podConfiguration.className();
		if (className==null || className.isBlank())
			throw new IllegalArgumentException("no class name for domain '"+domain+"'");
		if (!file.isFile())
			throw new IOException("jar file not found: "+file);

		Path copy = Files.createTempFile(directory, "actor4j-pod-", ".jar");
		PodClassLoader loader = null;
		try {
			Files.copy(file.toPath(), copy, StandardCopyOption.REPLACE_EXISTING);
			loader = new PodClassLoader("pod:"+domain, new URL[] {copy.toUri().toURL()}, parent, sharedPackages);
			PodFactory factory = factory(loader, className);
			probe(factory, domain, className);
			return new PodJar(domain, file, copy, loader, factory);
		}
		catch (IOException | RuntimeException | LinkageError e) {
			if (loader!=null)
				loader.close();
			Files.deleteIfExists(copy);
			throw e;
		}
	}

	protected static PodFactory factory(PodClassLoader loader, String className) {
		Class<?> clazz;
		try {
			clazz = Class.forName(className, true, loader);
		}
		catch (ClassNotFoundException | LinkageError e) {
			throw new IllegalArgumentException("class '"+className+"' can not be loaded from the jar", e);
		}
		if (clazz.getClassLoader()!=loader)
			throw new IllegalArgumentException("class '"+className+"' is not in the jar (shared package or class path of the application)");

		try {
			Constructor<?> constructor = clazz.getDeclaredConstructor();
			if (PodFactory.class.isAssignableFrom(clazz))
				return (PodFactory)constructor.newInstance();
			if (Pod.class.isAssignableFrom(clazz))
				return () -> {
					try {
						return (Pod)constructor.newInstance();
					}
					catch (ReflectiveOperationException e) {
						throw new IllegalStateException("pod '"+className+"' can not be created", e);
					}
				};
		}
		catch (ReflectiveOperationException | LinkageError e) {
			// LinkageError: e.g. a class of a constructor missing in the jar
			throw new IllegalArgumentException("class '"+className+"' needs a public constructor without parameters ("+e+")", e);
		}
		throw new IllegalArgumentException("class '"+className+"' is neither a Pod nor a PodFactory");
	}

	// one pod, so that errors show here and not only on deployment (with half of the pods deployed)
	protected static void probe(PodFactory factory, String domain, String className) {
		Pod probe;
		try {
			probe = factory.create();
		}
		catch (RuntimeException | LinkageError e) {
			throw new IllegalArgumentException("pod '"+className+"' can not be created ("+e+")", e);
		}
		if (probe==null)
			throw new IllegalArgumentException("factory '"+className+"' creates no pod");
		if (!domain.equals(probe.domain()))
			throw new IllegalArgumentException("pod '"+className+"' has the domain '"+probe.domain()+"', not '"+domain+"' (the alias of its pods)");
	}

	public String domain() {
		return domain;
	}

	/** The original jar file. */
	public File file() {
		return file;
	}

	public PodClassLoader loader() {
		return loader;
	}

	public PodFactory factory() {
		return factory;
	}

	public boolean isClosed() {
		return closed.get();
	}

	/** False if the copy could not be deleted on {@link #close()} (removed at a later start, see {@link PodWorkDirectory#cleanUp()}). */
	public boolean isCopyDeleted() {
		return !Files.exists(copy);
	}

	/**
	 * Closes the class loader and deletes the copy, only once. The copy may remain if a file handle outside of the
	 * class loader still holds it (e.g. a cached {@code JarURLConnection} under Windows), see {@link #isCopyDeleted()}.
	 *
	 * @throws IOException if the class loader can not be closed
	 */
	@Override
	public void close() throws IOException {
		if (closed.compareAndSet(false, true))
			try {
				loader.close();
			}
			finally {
				try {
					Files.deleteIfExists(copy);
				}
				catch (IOException e) {
					// stays, see isCopyDeleted()
				}
			}
	}

	@Override
	public String toString() {
		return "PodJar[domain="+domain+", file="+file+"]";
	}
}
