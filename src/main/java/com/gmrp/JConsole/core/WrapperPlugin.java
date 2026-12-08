/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.core;

import java.util.Map;

/** Optional extension hooks for the wrapper's data and request lifecycles. */
public interface WrapperPlugin {
	/** Lower values execute first. */
	default int getOrder() {
		return 0;
	}

	default void onStartup(CoreContext context) {
	}

	default void onShutdown() {
	}

	default boolean onBeforeIngest(DataEnvelope incoming, Map<String, String> sourceMeta) {
		return true;
	}

	default void onDataChanged(DataEnvelope previous, DataEnvelope current, Map<String, String> sourceMeta) {
	}

	default DataEnvelope onDataRequested(Map<String, String> callerMeta, DataEnvelope current) {
		return current;
	}

	default void onSubscriberAdded(String subscriberId, Map<String, String> subscriberMeta) {
	}

	default void onSubscriberRemoved(String subscriberId) {
	}

	default boolean onBeforeDispatch(
			String subscriberId,
			Map<String, String> subscriberMeta,
			DataEnvelope data) {
		return true;
	}

	default void onError(String stage, Throwable error, Map<String, String> context) {
	}
}
