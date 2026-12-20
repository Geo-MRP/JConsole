/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

public record Aircraft(
		Integer id,
		String name,
		Livery livery,
		AircraftState state) {
	public Aircraft(Integer id, String name) {
		this(id, name, null, null);
	}
}
