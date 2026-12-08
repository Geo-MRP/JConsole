/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

public class HttpMapGroundedDeserializer extends JsonDeserializer<Integer> {
	@Override
	public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
		JsonToken token = parser.currentToken();
		if (token == JsonToken.VALUE_TRUE) {
			return 1;
		}
		if (token == JsonToken.VALUE_FALSE) {
			return 0;
		}
		if (token == JsonToken.VALUE_NUMBER_INT) {
			return parser.getIntValue();
		}
		if (token == JsonToken.VALUE_STRING) {
			String value = parser.getText().trim();
			if (value.equalsIgnoreCase("true")) {
				return 1;
			}
			if (value.equalsIgnoreCase("false") || value.isEmpty()) {
				return 0;
			}
			try {
				return Integer.valueOf(value);
			} catch (NumberFormatException exception) {
				return (Integer) context.handleWeirdStringValue(Integer.class, value, "Expected a boolean or integer");
			}
		}
		if (token == JsonToken.VALUE_NULL) {
			return 0;
		}
		return (Integer) context.handleUnexpectedToken(Integer.class, parser);
	}
}
