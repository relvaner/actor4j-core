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
package io.actor4j.core.messages;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

import io.actor4j.core.utils.Shareable;

public final class ActorMessageUtils {
	// @See Objects.equals
	public static <T> boolean equals(T a, T b) {	
		return (a == b) || (a != null && a.equals(b));
	}
	
	private static volatile Class<?>[] registeredTypes = new Class<?>[0];

	private static boolean isFixedType(Class<?> type) {
		return type==String.class || type==Integer.class || type==Long.class || type==Object.class
			|| type==UUID.class || type==Boolean.class || type==Double.class || type==Float.class
			|| type==Short.class || type==Byte.class || type==Character.class;
	}

	private static boolean isRegisteredType(Class<?> type) {
		for (Class<?> t : registeredTypes)
			if (t==type)
				return true;
		return false;
	}

	public static boolean isSupportedType(Class<?> type) {
		return isFixedType(type) || isRegisteredType(type);
	}

	public static synchronized void registerSupportedType(Class<?>... types) {
		Class<?>[] a = registeredTypes;
		for (Class<?> type : types)
			if (!isSupportedType(Objects.requireNonNull(type))) {
				a = Arrays.copyOf(a, a.length+1);
				a[a.length-1] = type;
			}
		registeredTypes = a;
	}

	public static boolean isShareable(Object value) {
		if (value==null)
			return true;
		Class<?> type = value.getClass();
		return isFixedType(type)
			|| value instanceof Shareable
			|| value instanceof Record
			|| value instanceof Enum
			|| isRegisteredType(type);
	}
}
