/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client;

import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;

/**
 * Input port for data entering the wrapper.
 *
 * <p>
 * Push-based clients emit updates as they arrive. Pull-based clients may leave
 * {@link #updates()} empty and implement {@link #fetch()} instead. Clients that
 * need polling should expose that as an update stream, keeping its scheduling
 * and connection management inside the adapter.
 * </p>
 */
public interface Client extends AutoCloseable {
	/** Returns live or periodically polled updates. */
	default Flowable<Object> updates() {
		return Flowable.empty();
	}

	/** Fetches the current value on demand, when supported by this client. */
	default Single<Object> fetch() {
		return Single.error(new UnsupportedOperationException("This client does not support fetching"));
	}

	@Override
	default void close() {
		// Adapters with resources should override this method.
	}
}
