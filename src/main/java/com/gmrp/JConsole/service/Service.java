/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service;

import io.reactivex.rxjava3.core.Flowable;

/**
 * Output port for data leaving the wrapper.
 *
 * <p>
 * Live outputs can subscribe to the supplied stream. On-demand callers can
 * obtain the current snapshot from the wrapper instead.
 * </p>
 */
public interface Service extends AutoCloseable {
	/** Connects this output to the stream of distinct snapshots. */
	default void connect(Flowable<Object> updates) {
		// On-demand adapters may not need a continuous stream.
	}

	@Override
	default void close() {
		// Adapters with resources should override this method.
	}
}
