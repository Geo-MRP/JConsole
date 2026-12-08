/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

import java.util.List;
import java.util.Objects;

/**
 * A complete domain snapshot of current map users and the latest chat batch.
 */
public record MapSnapshot(List<User> users, int count, ChatSnapshot chat) {
	public MapSnapshot(List<User> users) {
		this(Objects.requireNonNull(users), users.size(), ChatSnapshot.empty());
	}

	public MapSnapshot(List<User> users, int count) {
		this(users, count, ChatSnapshot.empty());
	}

	public MapSnapshot(List<User> users, ChatSnapshot chat) {
		this(Objects.requireNonNull(users), users.size(), chat);
	}

	public MapSnapshot {
		users = List.copyOf(Objects.requireNonNull(users));
		Objects.requireNonNull(chat);
		if (count != users.size()) {
			throw new IllegalArgumentException("Map count must match the user list size");
		}
	}
}
