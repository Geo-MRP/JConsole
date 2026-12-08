/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;
import java.math.BigInteger;

public class HttpMapGroundedDeserializer extends JsonDeserializer<Integer> {
	private static final BigInteger MIN_VALUE = BigInteger.valueOf(Integer.MIN_VALUE);
	private static final BigInteger MAX_VALUE = BigInteger.valueOf(Integer.MAX_VALUE);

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
			return toInteger(parser.getBigIntegerValue());
		}
		if (token == JsonToken.VALUE_STRING) {
			String value = parser.getText().trim();
			if (value.equalsIgnoreCase("true")) {
				return 1;
			}
			if (value.equalsIgnoreCase("false")) {
				return 0;
			}
			if (value.isEmpty()) {
				return null;
			}
			try {
				return toInteger(new BigInteger(value));
			} catch (NumberFormatException exception) {
				return null;
			}
		}
		if (token == JsonToken.VALUE_NULL) {
			return null;
		}
		return null;
	}

	private static Integer toInteger(BigInteger value) {
		if (value.compareTo(MIN_VALUE) < 0 || value.compareTo(MAX_VALUE) > 0) {
			return null;
		}
		return value.intValue();
	}
}
