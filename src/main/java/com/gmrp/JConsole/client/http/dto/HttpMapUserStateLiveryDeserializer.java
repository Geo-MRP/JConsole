/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;

public class HttpMapUserStateLiveryDeserializer extends JsonDeserializer<HttpMapUserStateLivery> {

	@Override
	public HttpMapUserStateLivery deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
		JsonToken token = p.currentToken();
		if (token == JsonToken.VALUE_STRING) {
			String text = p.getText();
			if (text == null || text.isBlank()) {
				return null;
			}
			try {
				int idx = Integer.parseInt(text.trim());
				return new HttpMapUserStateLivery(null, idx, null);
			} catch (NumberFormatException ignored) {
				return new HttpMapUserStateLivery(text.trim(), null, null);
			}
		} else if (token == JsonToken.VALUE_NUMBER_INT) {
			return new HttpMapUserStateLivery(null, toInteger(p.getBigIntegerValue()), null);
		} else if (token == JsonToken.START_OBJECT) {
			JsonNode node = p.getCodec().readTree(p);
			String acPath = null;
			if (node.hasNonNull("ac_path")) {
				acPath = node.get("ac_path").asText();
			} else if (node.hasNonNull("acPath")) {
				acPath = node.get("acPath").asText();
			}

			Integer idx = null;
			if (node.hasNonNull("idx")) {
				idx = parseInteger(node.get("idx"));
			}
			String url = node.hasNonNull("url") ? node.get("url").asText() : null;
			return new HttpMapUserStateLivery(acPath, idx, url);
		} else if (token == JsonToken.VALUE_NULL) {
			return null;
		}
		return null;
	}

	private static Integer parseInteger(JsonNode node) {
		try {
			return toInteger(new BigDecimal(node.asText()).toBigIntegerExact());
		} catch (NumberFormatException | ArithmeticException exception) {
			return null;
		}
	}

	private static Integer toInteger(BigInteger value) {
		try {
			return value.intValueExact();
		} catch (ArithmeticException exception) {
			return null;
		}
	}
}
