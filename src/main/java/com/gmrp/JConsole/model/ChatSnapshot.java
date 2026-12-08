/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

import java.util.List;
import java.util.Objects;

/** The received chat batch and cursor returned by one poll. */
public record ChatSnapshot(List<ChatMessage> messages, long lastMessageId) {
	public static ChatSnapshot empty() {
		return new ChatSnapshot(List.of(), 0);
	}

	public ChatSnapshot {
		messages = List.copyOf(Objects.requireNonNull(messages));
	}
}
