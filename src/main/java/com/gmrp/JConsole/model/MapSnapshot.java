/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

import java.util.List;
import java.util.Objects;

/** A complete domain snapshot of the users currently present on the map. */
public record MapSnapshot(List<User> users, int count) {
	public MapSnapshot(List<User> users) {
		this(Objects.requireNonNull(users), users.size());
	}

	public MapSnapshot {
		users = List.copyOf(Objects.requireNonNull(users));
		if (count != users.size()) {
			throw new IllegalArgumentException("Map count must match the user list size");
		}
	}
}
