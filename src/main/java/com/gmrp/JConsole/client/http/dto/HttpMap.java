/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import java.util.List;

public record HttpMap(
		int userCount,
		List<HttpMapUser> users) {
}