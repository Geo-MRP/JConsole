/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.controller;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.core.WrapperPlugin;
import com.gmrp.JConsole.service.Service;
import com.gmrp.JConsole.wrapper.Wrapper;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.processors.PublishProcessor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WrapperTest {
	@Test
	void relaysOnlyChangedInputsAndAppliesEnrichmentInPluginOrder() throws InterruptedException {
		PublishProcessor<InputUpdate> source = PublishProcessor.create();
		CapturingService service = new CapturingService();
		Wrapper wrapper = new Wrapper(streamingClient(source), service);
		List<Integer> hookOrder = new ArrayList<>();
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public int getOrder() {
				return 10;
			}

			@Override
			public void onDataChanged(DataEnvelope previous, DataEnvelope current, Map<String, String> sourceMeta) {
				hookOrder.add(10);
				current.putAttribute("enriched", true);
			}
		});
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public int getOrder() {
				return -1;
			}

			@Override
			public void onDataChanged(DataEnvelope previous, DataEnvelope current, Map<String, String> sourceMeta) {
				hookOrder.add(-1);
			}
		});

		wrapper.start();
		source.onNext(new InputUpdate(new DataEnvelope("first"), Map.of("source", "stream")));
		source.onNext(new InputUpdate(new DataEnvelope("first"), Map.of("source", "stream")));
		source.onNext(new InputUpdate(new DataEnvelope("second"), Map.of("source", "stream")));

		assertEquals(List.of(-1, 10, -1, 10), hookOrder);
		assertTrue(service.received.await(1, TimeUnit.SECONDS));
		assertEquals(2, service.values.size());
		assertEquals("second", service.values.getLast().getPayload());
		assertEquals(Boolean.TRUE, service.values.getLast().getAttribute("enriched"));
		assertEquals("second", wrapper.latestSnapshot().orElseThrow().getPayload());
		wrapper.close();
	}

	@Test
	void rejectsInputsAndIsolatesFaultyHooks() {
		Wrapper wrapper = new Wrapper(new Client() {
		}, new CapturingService());
		AtomicInteger errors = new AtomicInteger();
		AtomicInteger changedHooks = new AtomicInteger();
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public boolean onBeforeIngest(DataEnvelope incoming, Map<String, String> sourceMeta) {
				throw new IllegalStateException("test plugin failure");
			}

			@Override
			public void onError(String stage, Throwable error, Map<String, String> context) {
				if ("onBeforeIngest".equals(stage)) {
					errors.incrementAndGet();
				}
			}
		});
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public void onDataChanged(DataEnvelope previous, DataEnvelope current, Map<String, String> sourceMeta) {
				changedHooks.incrementAndGet();
			}
		});

		assertFalse(wrapper.putData(new DataEnvelope("accepted"), Map.of()));
		assertEquals(1, errors.get());
		assertEquals(0, changedHooks.get());
		assertTrue(wrapper.latestSnapshot().isEmpty());
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public boolean onBeforeIngest(DataEnvelope incoming, Map<String, String> sourceMeta) {
				return false;
			}
		});
		assertFalse(wrapper.putData(new DataEnvelope("rejected"), Map.of()));
		assertTrue(wrapper.latestSnapshot().isEmpty());
		wrapper.close();
	}

	@Test
	void pullFetchRunsIngestAndRequestHooksWithMetadata() {
		AtomicInteger changes = new AtomicInteger();
		AtomicInteger requests = new AtomicInteger();
		Client client = new Client() {
			@Override
			public Single<InputUpdate> fetch(Map<String, String> callerMeta) {
				assertEquals("caller-1", callerMeta.get("caller"));
				return Single.just(new InputUpdate(new DataEnvelope("fetched"), Map.of("input", "rest")));
			}

			@Override
			public boolean supportsFetch() {
				return true;
			}
		};
		Wrapper wrapper = new Wrapper(client, new CapturingService());
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public void onDataChanged(DataEnvelope previous, DataEnvelope current, Map<String, String> sourceMeta) {
				assertEquals("rest", sourceMeta.get("input"));
				changes.incrementAndGet();
			}

			@Override
			public DataEnvelope onDataRequested(Map<String, String> callerMeta, DataEnvelope current) {
				requests.incrementAndGet();
				current.putAttribute("requestedBy", callerMeta.get("caller"));
				return current;
			}
		});

		DataEnvelope result = wrapper.getData(Map.of("caller", "caller-1"));

		assertNotNull(result);
		assertEquals("fetched", result.getPayload());
		assertEquals("caller-1", result.getAttribute("requestedBy"));
		assertEquals(1, changes.get());
		assertEquals(1, requests.get());
		assertNull(wrapper.latestSnapshot().orElseThrow().getAttribute("requestedBy"));
		wrapper.close();
	}

	@Test
	void pushSubscriptionsReceiveDefensivePluginFilteredData() throws InterruptedException {
		Wrapper wrapper = new Wrapper(new Client() {
		}, new CapturingService());
		AtomicInteger received = new AtomicInteger();
		CountDownLatch allowedDelivered = new CountDownLatch(1);
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public boolean onBeforeDispatch(
					String subscriberId,
					Map<String, String> subscriberMeta,
					DataEnvelope data) {
				if ("blocked".equals(subscriberMeta.get("kind"))) {
					return false;
				}
				data.putAttribute("dispatch", "filtered");
				return true;
			}
		});
		wrapper.putData(new DataEnvelope("value"), Map.of());
		wrapper.subscribe("allowed", data -> {
			received.incrementAndGet();
			assertEquals("filtered", data.getAttribute("dispatch"));
			data.putAttribute("listenerMutation", true);
			allowedDelivered.countDown();
		}, Map.of("kind", "allowed"));
		wrapper.subscribe("blocked", data -> received.addAndGet(100), Map.of("kind", "blocked"));

		assertTrue(allowedDelivered.await(1, TimeUnit.SECONDS));
		assertEquals(1, received.get());
		assertFalse(wrapper.latestSnapshot().orElseThrow().getAttributes().containsKey("listenerMutation"));
		wrapper.unsubscribe("allowed");
		wrapper.unsubscribe("blocked");
		wrapper.close();
	}

	@Test
	void serviceReceivesTheMetadataAwarePullHandler() {
		CapturingService service = new CapturingService();
		Client client = new Client() {
			@Override
			public Single<InputUpdate> fetch(Map<String, String> callerMeta) {
				return Single.just(new InputUpdate(new DataEnvelope(callerMeta.get("request"))));
			}

			@Override
			public boolean supportsFetch() {
				return true;
			}
		};
		Wrapper wrapper = new Wrapper(client, service);
		wrapper.start();

		DataEnvelope result = service.pullHandler.apply(Map.of("request", "from-service"));

		assertEquals("from-service", result.getPayload());
		wrapper.close();
	}

	@Test
	void enrichmentFailureDiscardsPartialMutationAndContinues() {
		Wrapper wrapper = new Wrapper(new Client() {
		}, new CapturingService());
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public void onDataChanged(DataEnvelope previous, DataEnvelope current, Map<String, String> sourceMeta) {
				current.putAttribute("partial", true);
				throw new IllegalStateException("incomplete enrichment");
			}
		});
		wrapper.registerPlugin(new WrapperPlugin() {
			@Override
			public void onDataChanged(DataEnvelope previous, DataEnvelope current, Map<String, String> sourceMeta) {
				assertNull(current.getAttribute("partial"));
				current.putAttribute("laterPlugin", true);
			}
		});

		assertTrue(wrapper.putData(new DataEnvelope("value"), Map.of()));
		DataEnvelope latest = wrapper.latestSnapshot().orElseThrow();
		assertNull(latest.getAttribute("partial"));
		assertEquals(Boolean.TRUE, latest.getAttribute("laterPlugin"));
		wrapper.close();
	}

	@Test
	void envelopeCopiesNestedCollectionValues() {
		Map<String, Object> nested = new java.util.HashMap<>();
		nested.put("count", 1);
		DataEnvelope original = new DataEnvelope("payload", Map.of("nested", nested));
		DataEnvelope copy = original.copy();
		@SuppressWarnings("unchecked")
		Map<String, Object> copiedNested = (Map<String, Object>) copy.getAttribute("nested");
		copiedNested.put("count", 2);

		assertEquals(1, original.getAttribute("nested") instanceof Map<?, ?> map ? map.get("count") : null);
		assertNotNull(original.getTimestamp());
		assertTrue(original.getSequenceId() > 0);
	}

	@Test
	void customPayloadCopierAndFrozenSnapshotsProtectCacheValues() {
		MutablePayload source = new MutablePayload(1);
		DataEnvelope envelope = new DataEnvelope(
				source,
				Map.of(),
				Instant.now(),
				7,
				value -> new MutablePayload(((MutablePayload) value).value));
		source.value = 2;
		MutablePayload returned = (MutablePayload) envelope.getPayload();
		returned.value = 3;

		assertEquals(1, ((MutablePayload) envelope.getPayload()).value);
		DataEnvelope frozen = envelope.copy().freeze();
		assertTrue(frozen.isFrozen());
		assertThrows(IllegalStateException.class, () -> frozen.putAttribute("x", true));
	}

	@Test
	void listenerCallbacksCanReenterTheWrapperWithoutHoldingThePipelineLock() throws Exception {
		Wrapper wrapper = new Wrapper(new Client() {
		}, new CapturingService());
		CountDownLatch secondValue = new CountDownLatch(1);
		wrapper.subscribe("reentrant", data -> {
			if ("first".equals(data.getPayload())) {
				assertTrue(wrapper.putData(new DataEnvelope("second"), Map.of()));
			} else if ("second".equals(data.getPayload())) {
				secondValue.countDown();
			}
		}, Map.of());

		assertTrue(wrapper.putData(new DataEnvelope("first"), Map.of()));
		assertTrue(secondValue.await(1, TimeUnit.SECONDS));
		wrapper.close();
	}

	private Client streamingClient(Flowable<InputUpdate> updates) {
		return new Client() {
			@Override
			public Flowable<InputUpdate> updates() {
				return updates;
			}

			@Override
			public boolean hasActiveUpdateStream() {
				return true;
			}
		};
	}

	private static class CapturingService implements Service {
		private final CopyOnWriteArrayList<DataEnvelope> values = new CopyOnWriteArrayList<>();
		private final CountDownLatch received = new CountDownLatch(2);
		private Function<Map<String, String>, DataEnvelope> pullHandler;

		@Override
		public void connect(Flowable<DataEnvelope> updates, Map<String, String> subscriberMeta) {
			updates.subscribe(data -> {
				values.add(data);
				received.countDown();
			});
		}

		@Override
		public void connect(
				Flowable<DataEnvelope> updates,
				Map<String, String> subscriberMeta,
				Function<Map<String, String>, DataEnvelope> pullData) {
			connect(updates, subscriberMeta);
			pullHandler = pullData;
		}
	}

	private static class MutablePayload {
		private int value;

		private MutablePayload(int value) {
			this.value = value;
		}
	}
}
