/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

import java.util.Objects;

/** A complete game snapshot containing independent map and chat state. */
public record GameSnapshot(MapSnapshot map, ChatSnapshot chat) {
	public GameSnapshot {
		Objects.requireNonNull(map);
		Objects.requireNonNull(chat);
	}
}
