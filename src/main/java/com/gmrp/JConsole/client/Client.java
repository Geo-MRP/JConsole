/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client;

import com.gmrp.JConsole.core.InputUpdate;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;

import java.util.Map;

/**
 * Input port for data entering the wrapper.
 *
 * <p>
 * Push-based clients emit updates as they arrive. Pull-based clients may leave
 * {@link #updates()} empty and implement {@link #fetch(Map)} instead. Clients
 * that need polling should expose that as an update stream, keeping its
 * scheduling and connection management inside the adapter.
 * </p>
 */
public interface Client extends AutoCloseable {
	/** Returns live or periodically polled updates. */
	default Flowable<InputUpdate> updates() {
		return Flowable.empty();
	}

	/** Fetches the current value on demand, when supported by this client. */
	default Single<InputUpdate> fetch(Map<String, String> callerMeta) {
		return Single.error(new UnsupportedOperationException("This client does not support fetching"));
	}

	/**
	 * Whether this client currently maintains an active push or polling stream.
	 * Active stream adapters should override this method.
	 */
	default boolean hasActiveUpdateStream() {
		return false;
	}

	/**
	 * Whether this input can provide an on-demand fetch in addition to updates.
	 * Pull-capable adapters should override this method.
	 */
	default boolean supportsFetch() {
		return false;
	}

	@Override
	default void close() {
		// Adapters with resources should override this method.
	}
}
