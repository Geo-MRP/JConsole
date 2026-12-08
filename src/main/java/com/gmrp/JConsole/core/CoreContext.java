/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.core;

import java.util.Objects;
import java.util.concurrent.ExecutorService;

/** Shared services available to plugins without exposing adapter details. */
public final class CoreContext {
	private final ExecutorService executor;

	public CoreContext(ExecutorService executor) {
		this.executor = Objects.requireNonNull(executor);
	}

	public ExecutorService executor() {
		return executor;
	}
}
