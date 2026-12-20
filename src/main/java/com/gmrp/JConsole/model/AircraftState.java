/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

/** Optional animated aircraft state reported by GeoFS. */
public record AircraftState(
		Boolean gearDeployed,
		Boolean accessoryDeployed,
		Boolean optionalAnimatedPartDeployed) {
}
