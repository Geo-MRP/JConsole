/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.mapper;

import com.fasterxml.jackson.databind.JsonNode;
import com.gmrp.JConsole.client.http.dto.HttpChatPollResponse;
import com.gmrp.JConsole.model.ChatMessage;
import com.gmrp.JConsole.model.ChatSnapshot;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class HttpChatMapper {
	private HttpChatMapper() {
	}

	public static ChatSnapshot toDomain(HttpChatPollResponse response, long lastMessageId) {
		List<ChatMessage> messages = new ArrayList<>();
		JsonNode chatMessages = response.chatMessages();
		if (chatMessages != null && !chatMessages.isNull()) {
			if (!chatMessages.isArray()) {
				throw new IllegalArgumentException("Chat response field is not an array");
			}
			chatMessages.forEach(message -> messages.add(toMessage(message)));
		}
		return new ChatSnapshot(messages, lastMessageId);
	}

	private static ChatMessage toMessage(JsonNode payload) {
		if (payload == null || !payload.isObject()) {
			throw new IllegalArgumentException("GeoFS chat message is not an object");
		}
		return new ChatMessage(
				decodeMessage(textField(payload, "msg")),
				textField(payload, "cs"),
				textField(payload, "uid"),
				integerField(payload, "acid"),
				textField(payload, "rs"),
				payload.toString());
	}

	private static String decodeMessage(String encodedMessage) {
		if (encodedMessage == null) {
			return null;
		}
		try {
			// GeoFS uses decodeURIComponent, which leaves '+' as a literal plus.
			return URLDecoder.decode(encodedMessage.replace("+", "%2B"), StandardCharsets.UTF_8);
		} catch (IllegalArgumentException error) {
			throw new IllegalArgumentException("GeoFS chat message has invalid percent encoding", error);
		}
	}

	private static String textField(JsonNode payload, String field) {
		JsonNode value = payload.get(field);
		if (value == null || value.isNull()) {
			return null;
		}
		if (!value.isValueNode()) {
			throw new IllegalArgumentException("GeoFS chat field " + field + " is not a scalar value");
		}
		return value.asText();
	}

	private static Integer integerField(JsonNode payload, String field) {
		JsonNode value = payload.get(field);
		if (value == null || value.isNull()) {
			return null;
		}
		if (value.isIntegralNumber() && value.canConvertToInt()) {
			return value.intValue();
		}
		if (value.isTextual()) {
			try {
				return Integer.valueOf(value.textValue());
			} catch (NumberFormatException error) {
				throw new IllegalArgumentException("GeoFS chat field " + field + " is not a valid integer", error);
			}
		}
		throw new IllegalArgumentException("GeoFS chat field " + field + " is not a valid integer");
	}
}
