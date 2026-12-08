/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.mapper;

import com.fasterxml.jackson.databind.JsonNode;
import com.gmrp.JConsole.client.http.dto.HttpChatPollResponse;
import com.gmrp.JConsole.model.ChatMessage;
import com.gmrp.JConsole.model.ChatSnapshot;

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
			chatMessages.forEach(message -> messages.add(new ChatMessage(message)));
		}
		return new ChatSnapshot(messages, lastMessageId);
	}
}
