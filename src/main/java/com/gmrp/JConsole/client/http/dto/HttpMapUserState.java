/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HttpMapUserState(
		@JsonDeserialize(using = HttpMapGroundedDeserializer.class) Integer gr,
		@JsonDeserialize(using = HttpMapNullableIntegerDeserializer.class) Integer as,
		HttpMapUserStateLivery lv) {
}
