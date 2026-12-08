/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.math.BigDecimal;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HttpMapUser(
		String id,
		@JsonDeserialize(using = HttpMapNullableIntegerDeserializer.class) Integer acid,
		@JsonDeserialize(using = HttpMapNullableIntegerDeserializer.class) Integer ac,
		String cs,
		HttpMapUserState st,
		List<Double> co,
		List<Double> ve,
		BigDecimal ti) {
}
