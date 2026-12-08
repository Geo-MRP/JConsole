/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HttpMapUser(
		String id,
		int acid,
		int ac,
		String cs,
		HttpMapUserState st,
		List<Double> co,
		List<Double> ve,
		double ti) {
}
