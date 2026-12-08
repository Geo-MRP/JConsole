/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.controller;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.service.Service;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.processors.PublishProcessor;
import io.reactivex.rxjava3.subscribers.TestSubscriber;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WrapperTest {
	@Test
	void relaysOnlyDistinctUpdatesAndKeepsTheLatestSnapshot() {
		PublishProcessor<Object> source = PublishProcessor.create();
		CapturingService service = new CapturingService();
		Wrapper wrapper = new Wrapper(client(source), service);

		wrapper.start();
		source.onNext("first");
		source.onNext("first");
		source.onNext("second");

		service.subscriber.assertValues("first", "second");
		assertEquals(Optional.of("second"), wrapper.latestSnapshot());
		wrapper.close();
	}

	@Test
	void onDemandFetchUpdatesTheCacheAndIsReplayedToNewSubscribers() {
		CapturingService service = new CapturingService();
		Wrapper wrapper = new Wrapper(new Client() {
			@Override
			public Single<Object> fetch() {
				return Single.just("fetched");
			}
		}, service);

		assertEquals("fetched", wrapper.fetchLatest().blockingGet());
		assertEquals(Optional.of("fetched"), wrapper.latestSnapshot());

		wrapper.start();
		service.subscriber.assertValue("fetched");
		wrapper.close();
	}

	private Client client(Flowable<Object> updates) {
		return new Client() {
			@Override
			public Flowable<Object> updates() {
				return updates;
			}
		};
	}

	private static class CapturingService implements Service {
		private TestSubscriber<Object> subscriber;

		@Override
		public void connect(Flowable<Object> updates) {
			subscriber = updates.test();
		}
	}
}
