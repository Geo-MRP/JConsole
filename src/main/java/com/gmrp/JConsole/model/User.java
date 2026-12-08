/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

import java.time.Instant;

public record User(
		String id,
		Integer accountId,
		String callsign,

		GeoPose geoPose,
		Boolean isGrounded,
		Twist twist,
		Integer airspeed,

		Aircraft aircraft,

		Instant timestamp) {
}
