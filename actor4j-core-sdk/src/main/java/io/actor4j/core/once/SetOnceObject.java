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
package io.actor4j.core.once;

public final class SetOnceObject<T> implements SetOnce<T> {
	private T value;
	private boolean set;

	@Override
	public boolean trySet(T newValue) {
		if (set)
			return false;
		value = newValue;
		return set = true;
	}

	@Override
	public void setOrThrow(T newValue) {
		if (set)
			throw new IllegalStateException("Value has already been set.");
		value = newValue;
		set = true;
	}

	@Override
	public T get() {
		return value;
	}

	@Override
	public boolean isSet() {
		return set;
	}
}
