/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

@JsonDeserialize(using = HttpMapUserStateLiveryDeserializer.class)
public record HttpMapUserStateLivery(
		@JsonProperty("ac_path") String ac_path,
		@JsonProperty("idx") Integer idx,
		@JsonProperty("url") String url) {
	public HttpMapUserStateLivery(String acPath, Integer index) {
		this(acPath, index, null);
	}

	public String acPath() {
		return ac_path;
	}
}
