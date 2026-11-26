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
package io.actor4j.core.actors;

/**
 * Optional: an actor that implements this interface has a version number (e.g. "1.2.0"). An update of actors
 * ({@code updateActors}) is then only carried out with a higher version.
 * <p>
 * Format: numbers separated by dots (e.g. "2", "1.0", "0.9.12"), compared numerically part by part: 1.10 is
 * higher than 1.9, missing parts count as 0 (1.0 equals 1).
 */
public interface ActorVersionNumber {
	public String versionNumber();
	
	/**
	 * Compares two version numbers.
	 * 
	 * @return negative, zero or positive, like {@link Comparable#compareTo(Object)}
	 * @throws IllegalArgumentException if a version number is not valid
	 */
	public static int compare(String versionNumber, String otherVersionNumber) {
		int[] version = parse(versionNumber);
		int[] other = parse(otherVersionNumber);
		for (int i=0; i<Math.max(version.length, other.length); i++) {
			int result = Integer.compare(i<version.length ? version[i] : 0, i<other.length ? other[i] : 0);
			if (result!=0)
				return result;
		}
		return 0;
	}
	
	private static int[] parse(String versionNumber) {
		if (versionNumber==null || !versionNumber.trim().matches("\\d+(\\.\\d+)*"))
			throw new IllegalArgumentException("invalid version number: "+versionNumber);
		String[] parts = versionNumber.trim().split("\\.");
		int[] result = new int[parts.length];
		for (int i=0; i<parts.length; i++)
			result[i] = Integer.parseInt(parts[i]);
		return result;
	}
	
	/** True if {@code newVersionNumber} is higher than {@code oldVersionNumber}, false if not or if one is not valid. */
	public static boolean isHigher(String newVersionNumber, String oldVersionNumber) {
		try {
			return compare(newVersionNumber, oldVersionNumber)>0;
		}
		catch (IllegalArgumentException e) {
			return false;
		}
	}
}
