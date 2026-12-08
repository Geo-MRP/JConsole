/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service;

import com.gmrp.JConsole.core.DataEnvelope;
import io.reactivex.rxjava3.core.Flowable;

import java.util.Map;
import java.util.function.Function;

/**
 * Output port for data leaving the wrapper.
 *
 * <p>
 * Live outputs can subscribe to the supplied stream. On-demand callers can
 * obtain the current snapshot from the wrapper instead.
 * </p>
 */
public interface Service extends AutoCloseable {
	/** Protocol-neutral metadata associated with this output adapter. */
	default Map<String, String> subscriberMeta() {
		return Map.of();
	}

	/** Connects this output to its plugin-filtered stream of distinct snapshots. */
	default void connect(Flowable<DataEnvelope> updates, Map<String, String> subscriberMeta) {
		// On-demand adapters may not need a continuous stream.
	}

	/**
	 * Connects push and pull output capabilities. Pull adapters call
	 * {@code pullData.apply(callerMeta)} when a request arrives.
	 */
	default void connect(
			Flowable<DataEnvelope> updates,
			Map<String, String> subscriberMeta,
			Function<Map<String, String>, DataEnvelope> pullData) {
		connect(updates, subscriberMeta);
	}

	@Override
	default void close() {
		// Adapters with resources should override this method.
	}
}
