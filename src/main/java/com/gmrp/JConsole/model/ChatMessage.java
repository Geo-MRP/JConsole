/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Objects;

/**
 * A received chat message, preserving its wire fields until they are mapped.
 */
public record ChatMessage(JsonNode payload) {
	public ChatMessage {
		payload = Objects.requireNonNull(payload).deepCopy();
	}

	@Override
	public JsonNode payload() {
		return payload.deepCopy();
	}
}
