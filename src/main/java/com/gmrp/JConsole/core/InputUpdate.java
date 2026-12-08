/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.core;

import java.util.Map;
import java.util.Objects;

/** An input value and its adapter-provided, protocol-neutral metadata. */
public record InputUpdate(DataEnvelope data, Map<String, String> sourceMeta) {
	public InputUpdate {
		Objects.requireNonNull(data);
		sourceMeta = Map.copyOf(Objects.requireNonNull(sourceMeta));
	}

	public InputUpdate(DataEnvelope data) {
		this(data, Map.of());
	}
}
