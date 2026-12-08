/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

/** Discovers plugins and owns their ordered, fault-isolated lifecycle hooks. */
public final class PluginManager implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger(PluginManager.class);

	private final CopyOnWriteArrayList<WrapperPlugin> plugins = new CopyOnWriteArrayList<>();
	private final CoreContext context;
	private final AtomicBoolean started = new AtomicBoolean();
	private final AtomicBoolean closed = new AtomicBoolean();

	public PluginManager(ExecutorService executor) {
		context = new CoreContext(executor);
		discoverPlugins();
	}

	/** Registers a plugin manually, or starts it immediately if already running. */
	public synchronized void register(WrapperPlugin plugin) {
		Objects.requireNonNull(plugin);
		if (closed.get()) {
			throw new IllegalStateException("Plugin manager is closed");
		}
		if (plugins.contains(plugin)) {
			return;
		}
		plugins.add(plugin);
		plugins.sort(Comparator.comparingInt(this::orderOf));
		if (started.get()) {
			invoke(plugin, "onStartup", Map.of(), () -> plugin.onStartup(context));
		}
	}

	/** Starts plugins in priority order. Repeated calls have no effect. */
	public void start() {
		if (closed.get()) {
			throw new IllegalStateException("Plugin manager is closed");
		}
		if (!started.compareAndSet(false, true)) {
			return;
		}
		for (WrapperPlugin plugin : plugins) {
			invoke(plugin, "onStartup", Map.of(), () -> plugin.onStartup(context));
		}
	}

	/**
	 * Runs pre-ingest filters in order. A false result or hook exception rejects
	 * the update; mutations from successful hooks become the next hook's input.
	 */
	public Optional<DataEnvelope> beforeIngest(DataEnvelope incoming, Map<String, String> sourceMeta) {
		DataEnvelope current = incoming.copy();
		for (WrapperPlugin plugin : plugins) {
			DataEnvelope candidate = current.copy();
			try {
				if (!plugin.onBeforeIngest(candidate, sourceMeta)) {
					return Optional.empty();
				}
				current = candidate;
			} catch (Throwable error) {
				reportError("onBeforeIngest", error, pluginContext(plugin, sourceMeta));
				return Optional.empty();
			}
		}
		return Optional.of(current);
	}

	/**
	 * Runs enrichment hooks in order. A failed hook's partial mutations are
	 * discarded; later plugins still receive the last successful envelope.
	 */
	public DataEnvelope dataChanged(
			DataEnvelope previous,
			DataEnvelope incoming,
			Map<String, String> sourceMeta) {
		DataEnvelope current = incoming.copy();
		for (WrapperPlugin plugin : plugins) {
			DataEnvelope candidate = current.copy();
			try {
				plugin.onDataChanged(previous == null ? null : previous.copy(), candidate, sourceMeta);
				current = candidate;
			} catch (Throwable error) {
				reportError("onDataChanged", error, pluginContext(plugin, sourceMeta));
			}
		}
		return current;
	}

	/**
	 * Failed view transforms leave the last successful requested view unchanged.
	 */
	public DataEnvelope dataRequested(Map<String, String> callerMeta, DataEnvelope snapshot) {
		DataEnvelope current = snapshot.copy();
		for (WrapperPlugin plugin : plugins) {
			try {
				DataEnvelope transformed = plugin.onDataRequested(callerMeta, current.copy());
				if (transformed == null) {
					throw new IllegalStateException("Plugin returned null from onDataRequested");
				}
				current = transformed.copy();
			} catch (Throwable error) {
				reportError("onDataRequested", error, pluginContext(plugin, callerMeta));
			}
		}
		return current;
	}

	/** Runs ordered per-subscriber filters. A failed filter skips that dispatch. */
	public Optional<DataEnvelope> beforeDispatch(
			String subscriberId,
			Map<String, String> subscriberMeta,
			DataEnvelope snapshot) {
		DataEnvelope current = snapshot.copy();
		for (WrapperPlugin plugin : plugins) {
			DataEnvelope candidate = current.copy();
			try {
				if (!plugin.onBeforeDispatch(subscriberId, subscriberMeta, candidate)) {
					return Optional.empty();
				}
				current = candidate;
			} catch (Throwable error) {
				reportError("onBeforeDispatch", error, pluginContext(plugin, subscriberMeta));
				return Optional.empty();
			}
		}
		return Optional.of(current);
	}

	public void subscriberAdded(String subscriberId, Map<String, String> subscriberMeta) {
		forEach("onSubscriberAdded", subscriberMeta,
				plugin -> plugin.onSubscriberAdded(subscriberId, subscriberMeta));
	}

	public void subscriberRemoved(String subscriberId) {
		Map<String, String> metadata = Map.of("subscriberId", subscriberId);
		forEach("onSubscriberRemoved", metadata, plugin -> plugin.onSubscriberRemoved(subscriberId));
	}

	/** Reports a non-plugin failure through the same guarded error hook path. */
	public void reportFailure(String stage, Throwable error, Map<String, String> context) {
		reportError(stage, error, context);
	}

	private void discoverPlugins() {
		try {
			ServiceLoader.load(WrapperPlugin.class).forEach(this::register);
		} catch (ServiceConfigurationError | RuntimeException error) {
			reportError("plugin.discovery", error, Map.of());
		}
	}

	private void forEach(String stage, Map<String, String> metadata, PluginAction action) {
		for (WrapperPlugin plugin : plugins) {
			invoke(plugin, stage, pluginContext(plugin, metadata), () -> action.run(plugin));
		}
	}

	private void invoke(WrapperPlugin plugin, String stage, Map<String, String> metadata, Runnable action) {
		try {
			action.run();
		} catch (Throwable error) {
			reportError(stage, error, pluginContext(plugin, metadata));
		}
	}

	private int orderOf(WrapperPlugin plugin) {
		try {
			return plugin.getOrder();
		} catch (Throwable error) {
			reportError("getOrder", error, pluginContext(plugin, Map.of()));
			return 0;
		}
	}

	private void reportError(String stage, Throwable error, Map<String, String> metadata) {
		LOGGER.error("Plugin/core failure at stage {}", stage, error);
		for (WrapperPlugin plugin : plugins) {
			try {
				plugin.onError(stage, error, Map.copyOf(metadata));
			} catch (Throwable errorHookFailure) {
				LOGGER.error("Plugin {} failed inside onError for stage {}", plugin.getClass().getName(), stage,
						errorHookFailure);
			}
		}
	}

	private Map<String, String> pluginContext(WrapperPlugin plugin, Map<String, String> metadata) {
		java.util.HashMap<String, String> context = new java.util.HashMap<>(metadata);
		context.put("plugin", plugin.getClass().getName());
		return Map.copyOf(context);
	}

	@Override
	public void close() {
		if (!closed.compareAndSet(false, true) || !started.get()) {
			return;
		}
		for (WrapperPlugin plugin : plugins) {
			invoke(plugin, "onShutdown", Map.of(), plugin::onShutdown);
		}
	}

	@FunctionalInterface
	private interface PluginAction {
		void run(WrapperPlugin plugin);
	}
}
