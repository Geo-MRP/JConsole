/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;
import java.math.BigDecimal;

/**
 * Reads GeoFS boolean flags, which may be encoded as booleans or 0/1 values.
 */
public class HttpMapNullableBooleanDeserializer extends JsonDeserializer<Boolean> {
	@Override
	public Boolean deserialize(JsonParser parser, DeserializationContext context) throws IOException {
		JsonToken token = parser.currentToken();
		if (token == JsonToken.VALUE_TRUE) {
			return true;
		}
		if (token == JsonToken.VALUE_FALSE) {
			return false;
		}
		if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT) {
			return toBoolean(parser.getDecimalValue());
		}
		if (token == JsonToken.VALUE_STRING) {
			String value = parser.getText().trim();
			if (value.equalsIgnoreCase("true") || value.equals("1")) {
				return true;
			}
			if (value.equalsIgnoreCase("false") || value.equals("0")) {
				return false;
			}
		}
		return null;
	}

	private static Boolean toBoolean(BigDecimal value) {
		if (BigDecimal.ZERO.compareTo(value) == 0) {
			return false;
		}
		if (BigDecimal.ONE.compareTo(value) == 0) {
			return true;
		}
		return null;
	}
}
