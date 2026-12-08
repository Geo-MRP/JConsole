/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.controller;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.DataListener;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.core.PluginManager;
import com.gmrp.JConsole.core.WrapperPlugin;
import com.gmrp.JConsole.service.Service;
import io.reactivex.rxjava3.core.BackpressureStrategy;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.processors.FlowableProcessor;
import io.reactivex.rxjava3.processors.PublishProcessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/** Reactive state cache and adapter coordinator. */
public class Wrapper implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger(Wrapper.class);
	private static final int OUTPUT_QUEUE_CAPACITY = 256;
	public static final Duration DEFAULT_CACHE_TTL = Duration.ofSeconds(30);

	private final Client client;
	private final Service service;
	private final Duration cacheTtl;
	private final AtomicReference<DataEnvelope> latestData = new AtomicReference<>();
	private final AtomicReference<DataEnvelope> latestInput = new AtomicReference<>();
	private final FlowableProcessor<Throwable> inputErrors = PublishProcessor.<Throwable>create().toSerialized();
	private final ConcurrentHashMap<String, Subscriber> subscribers = new ConcurrentHashMap<>();
	private final ExecutorService pluginExecutor = Executors.newFixedThreadPool(
			Math.max(2, Runtime.getRuntime().availableProcessors()), daemonThreadFactory("jconsole-plugin-worker"));
	private final ThreadPoolExecutor dispatchExecutor = createDispatchExecutor();
	private final PluginManager pluginManager = new PluginManager(pluginExecutor);
	private final CompositeDisposable subscriptions = new CompositeDisposable();
	private final ReentrantLock pipelineLock = new ReentrantLock();
	private final AtomicBoolean started = new AtomicBoolean();
	private final AtomicBoolean closed = new AtomicBoolean();

	public Wrapper(Client client, Service service) {
		this(client, service, DEFAULT_CACHE_TTL);
	}

	public Wrapper(Client client, Service service, Duration cacheTtl) {
		this.client = Objects.requireNonNull(client);
		this.service = Objects.requireNonNull(service);
		this.cacheTtl = Objects.requireNonNull(cacheTtl);
		if (cacheTtl.isNegative()) {
			throw new IllegalArgumentException("Cache TTL must not be negative");
		}
	}

	/** Starts plugins and connects the input and output ports once. */
	public void start() {
		if (closed.get()) {
			throw new IllegalStateException("Wrapper is closed");
		}
		if (!started.compareAndSet(false, true)) {
			return;
		}
		pluginManager.start();
		if (closed.get()) {
			return;
		}

		Map<String, String> outputMeta;
		try {
			outputMeta = Map.copyOf(service.subscriberMeta());
		} catch (Throwable error) {
			pluginManager.reportFailure("service.metadata", error, Map.of());
			outputMeta = Map.of();
		}
		try {
			service.connect(subscriberStream(outputMeta), outputMeta, this::getData);
		} catch (Throwable error) {
			pluginManager.reportFailure("service.connect", error, outputMeta);
		}

		try {
			Disposable inputSubscription = client.updates().subscribe(this::acceptUpdate, this::onInputError);
			subscriptions.add(inputSubscription);
		} catch (Throwable error) {
			pluginManager.reportFailure("input.subscribe", error, Map.of());
		}
	}

	/**
	 * Manually registers an optional extension; plugins may also use ServiceLoader.
	 */
	public void registerPlugin(WrapperPlugin plugin) {
		pluginManager.register(plugin);
	}

	/**
	 * Ingests a push/poll update. Hooks and state commits are serialized, then
	 * output delivery is queued so adapter callbacks run without holding the
	 * pipeline lock.
	 */
	public boolean putData(DataEnvelope incoming, Map<String, String> sourceMeta) {
		Objects.requireNonNull(incoming);
		Map<String, String> metadata = Map.copyOf(Objects.requireNonNull(sourceMeta));
		pipelineLock.lock();
		try {
			if (closed.get()) {
				return false;
			}
			Optional<DataEnvelope> prepared = pluginManager.beforeIngest(incoming, metadata);
			if (prepared.isEmpty()) {
				return false;
			}
			DataEnvelope currentInput = prepared.get();
			if (currentInput.hasSameContent(latestInput.get())) {
				return false;
			}

			DataEnvelope previous = latestData.get();
			DataEnvelope enriched = pluginManager.dataChanged(previous, currentInput, metadata);
			if (closed.get()) {
				return false;
			}

			latestInput.set(currentInput.copy().freeze());
			DataEnvelope committed = enriched.copy().freeze();
			latestData.set(committed);
			List<Map.Entry<String, Subscriber>> targets = snapshotSubscribers();
			if (!targets.isEmpty()) {
				queueDispatch(committed, targets);
			}
			return true;
		} catch (Throwable error) {
			pluginManager.reportFailure("putData", error, metadata);
			throw propagate(error);
		} finally {
			pipelineLock.unlock();
		}
	}

	/**
	 * Returns a defensive snapshot, fetching through the common ingest path when
	 * the input is pull-based or the cache has exceeded its configured TTL. Returns
	 * {@code null} if no snapshot exists and fetching is unsupported.
	 */
	public DataEnvelope getData(Map<String, String> callerMeta) {
		Map<String, String> metadata = Map.copyOf(Objects.requireNonNull(callerMeta));
		DataEnvelope current = latestData.get();
		try {
			boolean fetchRequired = client.supportsFetch()
					&& (!client.hasActiveUpdateStream() || isStale(current));
			if (fetchRequired) {
				DataEnvelope beforeFetch = current;
				InputUpdate fetched = client.fetch(metadata).blockingGet();
				if (latestData.get() == beforeFetch) {
					putData(fetched.data(), fetched.sourceMeta());
				}
			}
		} catch (Throwable error) {
			pluginManager.reportFailure("input.fetch", error, metadata);
			throw propagate(error);
		}

		pipelineLock.lock();
		try {
			current = latestData.get();
			return current == null ? null : pluginManager.dataRequested(metadata, current).copy();
		} catch (Throwable error) {
			pluginManager.reportFailure("getData", error, metadata);
			throw propagate(error);
		} finally {
			pipelineLock.unlock();
		}
	}

	/** Reactive pull helper. Fetched values still run through {@link #putData}. */
	public Single<DataEnvelope> fetchLatest() {
		return fetchLatest(Map.of());
	}

	/** Reactive fetch helper with caller metadata. */
	public Single<DataEnvelope> fetchLatest(Map<String, String> callerMeta) {
		Map<String, String> metadata = Map.copyOf(Objects.requireNonNull(callerMeta));
		return Single.defer(() -> client.fetch(metadata)).map(update -> {
			putData(update.data(), update.sourceMeta());
			DataEnvelope current = latestData.get();
			if (current == null) {
				throw new IllegalStateException("Fetched data was rejected and no cached value exists");
			}
			return current.copy();
		}).doOnError(error -> pluginManager.reportFailure("input.fetch", error, metadata));
	}

	/** Reactive output view; each subscription has registry identity and hooks. */
	public Flowable<DataEnvelope> updates() {
		return updates(Map.of());
	}

	/** Reactive output view with protocol-neutral subscriber metadata. */
	public Flowable<DataEnvelope> updates(Map<String, String> subscriberMeta) {
		return subscriberStream(Map.copyOf(Objects.requireNonNull(subscriberMeta)));
	}

	/** Errors from the input update stream. */
	public Flowable<Throwable> inputErrors() {
		return inputErrors;
	}

	/** Returns a defensive copy of the latest cached snapshot, if present. */
	public Optional<DataEnvelope> latestSnapshot() {
		DataEnvelope current = latestData.get();
		return current == null ? Optional.empty() : Optional.of(current.copy());
	}

	/** Registers a push listener with a generated ID and returns that ID. */
	public String subscribe(DataListener listener, Map<String, String> subscriberMeta) {
		return subscribe(UUID.randomUUID().toString(), listener, subscriberMeta);
	}

	/** Registers a push listener with a caller-provided ID. */
	public String subscribe(String subscriberId, DataListener listener, Map<String, String> subscriberMeta) {
		Objects.requireNonNull(subscriberId);
		Objects.requireNonNull(listener);
		return subscribeInternal(subscriberId, listener, subscriberMeta, () -> {
		});
	}

	private String subscribeInternal(
			String subscriberId,
			DataListener listener,
			Map<String, String> subscriberMeta,
			Runnable onClose) {
		Map<String, String> metadata = Map.copyOf(Objects.requireNonNull(subscriberMeta));
		pipelineLock.lock();
		try {
			if (closed.get()) {
				throw new IllegalStateException("Wrapper is closed");
			}
			Subscriber subscriber = new Subscriber(listener, metadata, onClose);
			if (subscribers.putIfAbsent(subscriberId, subscriber) != null) {
				throw new IllegalArgumentException("Subscriber already exists: " + subscriberId);
			}
			pluginManager.subscriberAdded(subscriberId, metadata);
			DataEnvelope current = latestData.get();
			if (current != null) {
				queueDispatch(current, List.of(Map.entry(subscriberId, subscriber)));
			}
			return subscriberId;
		} finally {
			pipelineLock.unlock();
		}
	}

	/** Removes a push listener and fires removal hooks. */
	public void unsubscribe(String subscriberId) {
		Subscriber removed;
		pipelineLock.lock();
		try {
			removed = subscribers.remove(subscriberId);
			if (removed != null) {
				pluginManager.subscriberRemoved(subscriberId);
			}
		} finally {
			pipelineLock.unlock();
		}
		if (removed != null) {
			closeSubscriber(subscriberId, removed);
		}
	}

	private Flowable<DataEnvelope> subscriberStream(Map<String, String> metadata) {
		return Flowable.defer(() -> Flowable.create(emitter -> {
			String subscriberId = UUID.randomUUID().toString();
			try {
				subscribeInternal(subscriberId, data -> {
					if (!emitter.isCancelled()) {
						emitter.onNext(data.copy());
					}
				}, metadata, emitter::onComplete);
				emitter.setCancellable(() -> unsubscribe(subscriberId));
			} catch (Throwable error) {
				emitter.onError(error);
			}
		}, BackpressureStrategy.LATEST));
	}

	private List<Map.Entry<String, Subscriber>> snapshotSubscribers() {
		List<Map.Entry<String, Subscriber>> current = new ArrayList<>();
		subscribers.forEach((id, subscriber) -> current.add(Map.entry(id, subscriber)));
		return List.copyOf(current);
	}

	private void queueDispatch(DataEnvelope data, List<Map.Entry<String, Subscriber>> targets) {
		try {
			dispatchExecutor.execute(() -> {
				if (!closed.get()) {
					dispatchToSubscribers(data, targets);
				}
			});
		} catch (Throwable error) {
			if (!closed.get()) {
				pluginManager.reportFailure("subscriber.queue", error, Map.of());
			}
		}
	}

	private void dispatchToSubscribers(DataEnvelope data, List<Map.Entry<String, Subscriber>> targets) {
		for (Map.Entry<String, Subscriber> entry : targets) {
			String subscriberId = entry.getKey();
			Subscriber subscriber = entry.getValue();
			if (closed.get() || subscribers.get(subscriberId) != subscriber) {
				continue;
			}

			Optional<DataEnvelope> prepared;
			pipelineLock.lock();
			try {
				if (closed.get() || subscribers.get(subscriberId) != subscriber) {
					continue;
				}
				prepared = pluginManager.beforeDispatch(subscriberId, subscriber.metadata(), data);
			} catch (Throwable error) {
				pluginManager.reportFailure("subscriber.dispatch", error, subscriber.metadata());
				continue;
			} finally {
				pipelineLock.unlock();
			}

			if (prepared.isEmpty() || subscribers.get(subscriberId) != subscriber) {
				continue;
			}
			try {
				subscriber.listener().onData(prepared.get().copy());
			} catch (Throwable error) {
				pluginManager.reportFailure("subscriber.callback", error, subscriber.metadata());
			}
		}
	}

	private void acceptUpdate(InputUpdate update) {
		try {
			putData(update.data(), update.sourceMeta());
		} catch (Throwable error) {
			pluginManager.reportFailure("input.ingest", error, update.sourceMeta());
		}
	}

	private void onInputError(Throwable error) {
		if (closed.get()) {
			return;
		}
		try {
			inputErrors.onNext(error);
		} catch (Throwable observerError) {
			LOGGER.error("Input error observer failed", observerError);
		}
		pluginManager.reportFailure("input.stream", error, Map.of());
	}

	private boolean isStale(DataEnvelope data) {
		return data == null || Instant.now().isAfter(data.getTimestamp().plus(cacheTtl));
	}

	private RuntimeException propagate(Throwable error) {
		if (error instanceof RuntimeException runtimeException) {
			return runtimeException;
		}
		if (error instanceof Error fatalError) {
			throw fatalError;
		}
		return new IllegalStateException("Wrapper operation failed", error);
	}

	private static ThreadFactory daemonThreadFactory(String name) {
		return runnable -> {
			Thread thread = new Thread(runnable, name);
			thread.setDaemon(true);
			return thread;
		};
	}

	private static ThreadPoolExecutor createDispatchExecutor() {
		return new ThreadPoolExecutor(
				1,
				1,
				0,
				TimeUnit.MILLISECONDS,
				new ArrayBlockingQueue<>(OUTPUT_QUEUE_CAPACITY),
				daemonThreadFactory("jconsole-output-dispatch"),
				(task, executor) -> {
					if (executor.isShutdown()) {
						throw new RejectedExecutionException("Output dispatcher is closed");
					}
					if (executor.getQueue().poll() != null) {
						LOGGER.warn("Output queue is full; discarding an older snapshot dispatch");
					}
					if (executor.isShutdown() || !executor.getQueue().offer(task)) {
						throw new RejectedExecutionException("Could not enqueue output dispatch");
					}
				});
	}

	private void closeSubscriber(String subscriberId, Subscriber subscriber) {
		try {
			subscriber.onClose().run();
		} catch (Throwable error) {
			pluginManager.reportFailure("subscriber.close", error, Map.of("subscriberId", subscriberId));
		}
	}

	@Override
	public void close() {
		if (!closed.compareAndSet(false, true)) {
			return;
		}
		subscriptions.dispose();
		try {
			client.close();
		} catch (Throwable error) {
			pluginManager.reportFailure("input.close", error, Map.of());
		}
		try {
			service.close();
		} catch (Throwable error) {
			pluginManager.reportFailure("service.close", error, Map.of());
		}
		for (String subscriberId : List.copyOf(subscribers.keySet())) {
			unsubscribe(subscriberId);
		}
		pluginManager.close();
		dispatchExecutor.shutdown();
		inputErrors.onComplete();
		pluginExecutor.shutdown();
	}

	private record Subscriber(DataListener listener, Map<String, String> metadata, Runnable onClose) {
	}
}
