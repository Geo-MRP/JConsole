/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

public record HttpMapUserState(
		int gr,
		int as,
		HttpMapUserStateLivery lv) {
}