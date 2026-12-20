/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

/** Livery selection metadata for an aircraft. */
public record Livery(String aircraftPath, Integer liveryIndex, String sourceUrl) {
	public Livery(String aircraftPath, Integer liveryIndex) {
		this(aircraftPath, liveryIndex, null);
	}
}
