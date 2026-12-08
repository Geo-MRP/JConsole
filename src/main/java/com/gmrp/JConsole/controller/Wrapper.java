/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.controller;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.service.Service;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.processors.BehaviorProcessor;
import io.reactivex.rxjava3.processors.FlowableProcessor;
import io.reactivex.rxjava3.processors.PublishProcessor;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Reactive core that keeps the latest input snapshot and relays distinct
 * snapshots to output adapters.
 */
public class Wrapper implements AutoCloseable {
	private final Client client;
	private final Service service;
	private final FlowableProcessor<Object> snapshots = BehaviorProcessor.<Object>create().toSerialized();
	private final FlowableProcessor<Throwable> inputErrors = PublishProcessor.<Throwable>create().toSerialized();
	private final AtomicReference<Object> latestSnapshot = new AtomicReference<>();
	private final AtomicBoolean hasSnapshot = new AtomicBoolean();
	private final AtomicBoolean started = new AtomicBoolean();
	private final AtomicBoolean closed = new AtomicBoolean();
	private final CompositeDisposable subscriptions = new CompositeDisposable();

	public Wrapper(Client client, Service service) {
		this.client = Objects.requireNonNull(client);
		this.service = Objects.requireNonNull(service);
	}

	/**
	 * Starts the input stream and connects it to the output. Calling this more than
	 * once has no effect.
	 */
	public void start() {
		if (closed.get()) {
			throw new IllegalStateException("Wrapper is closed");
		}
		if (!started.compareAndSet(false, true)) {
			return;
		}

		service.connect(updates());
		Disposable inputSubscription = client.updates().subscribe(this::acceptSnapshot, this::onInputError);
		subscriptions.add(inputSubscription);
	}

	/**
	 * Returns the stream of snapshots, replaying the latest value to new
	 * subscribers.
	 */
	public Flowable<Object> updates() {
		return snapshots.distinctUntilChanged().onBackpressureLatest();
	}

	/**
	 * Returns errors emitted by the input update stream.
	 */
	public Flowable<Throwable> inputErrors() {
		return inputErrors;
	}

	/**
	 * Returns the latest known snapshot, or empty before the first value arrives.
	 */
	public Optional<Object> latestSnapshot() {
		return hasSnapshot.get() ? Optional.of(latestSnapshot.get()) : Optional.empty();
	}

	/**
	 * Fetches from a pull-based input and publishes the result to live outputs.
	 */
	public Single<Object> fetchLatest() {
		return client.fetch().doOnSuccess(this::acceptSnapshot);
	}

	private synchronized void acceptSnapshot(Object snapshot) {
		latestSnapshot.set(snapshot);
		hasSnapshot.set(true);
		snapshots.onNext(snapshot);
	}

	private void onInputError(Throwable error) {
		inputErrors.onNext(error);
	}

	@Override
	public void close() {
		if (!closed.compareAndSet(false, true)) {
			return;
		}
		subscriptions.dispose();
		snapshots.onComplete();
		inputErrors.onComplete();
		try {
			client.close();
		} finally {
			service.close();
		}
	}
}
