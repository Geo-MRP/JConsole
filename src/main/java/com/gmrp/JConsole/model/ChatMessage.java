/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonRawValue;

import java.util.Objects;

/**
 * A received GeoFS chat message with immutable mapped values and its original
 * payload.
 */
public record ChatMessage(
		String message,
		String callsign,
		String userId,
		Integer accountId,
		String style,
		@JsonIgnore String rawPayloadJson) {
	public ChatMessage {
		Objects.requireNonNull(rawPayloadJson);
	}

	/**
	 * Retains the wire payload shape in serialized API responses without keeping a
	 * mutable JSON tree in the domain model.
	 */
	@JsonProperty("payload")
	@JsonRawValue
	public String payload() {
		return rawPayloadJson;
	}
}
