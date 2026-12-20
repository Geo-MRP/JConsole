/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http.dto;

import java.util.List;
import java.util.Map;

/** Wire request used to poll the remote chat stream. */
public record HttpChatPollRequest(
		String origin,
		int acid,
		String sid,
		String id,
		Map<String, Integer> ro,
		String ac,
		List<Double> co,
		List<Integer> ve,
		State st,
		long ti,
		String m,
		long ci) {
	public HttpChatPollRequest {
		ro = Map.copyOf(ro);
		co = List.copyOf(co);
		ve = List.copyOf(ve);
	}

	public record State(boolean ge, boolean ac, boolean op, int as) {
	}
}
