/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.Aircraft;
import com.gmrp.JConsole.model.AircraftState;
import com.gmrp.JConsole.model.ChatMessage;
import com.gmrp.JConsole.model.ChatSnapshot;
import com.gmrp.JConsole.model.GameSnapshot;
import com.gmrp.JConsole.model.MapSnapshot;
import com.gmrp.JConsole.model.User;
import com.gmrp.JConsole.wrapper.Wrapper;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpGmrpServiceTest {
	private static final ObjectMapper MAPPER = new ObjectMapper();

	@Test
	void getReturnsCurrentEnvelopeAndPassesCallerMetadata() throws Exception {
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/map");
		AtomicReference<Map<String, String>> receivedMetadata = new AtomicReference<>();
		Instant timestamp = Instant.parse("2026-01-02T03:04:05Z");
		User user = new User("17", 19, "TEST", null, null, null, 120,
				new Aircraft(2, "A", null, new AircraftState(false, true, false)), timestamp);
		DataEnvelope current = new DataEnvelope(List.of(user), Map.of("source", "test"), timestamp, 23);
		service.connect(Flowable.empty(), Map.of(), metadata -> {
			receivedMetadata.set(metadata);
			return current;
		});

		try {
			HttpResponse<String> response = request(service, "GET", "/map");

			assertEquals(200, response.statusCode());
			assertTrue(response.headers().firstValue("content-type").orElse("").startsWith("application/json"));
			JsonNode body = MAPPER.readTree(response.body());
			assertEquals("17", body.path("data").get(0).path("id").asText());
			assertEquals(timestamp.toString(), body.path("data").get(0).path("timestamp").asText());
			assertEquals("test", body.path("meta").path("attributes").path("source").asText());
			assertEquals(1, body.path("meta").path("apiVersion").asInt());
			assertEquals(timestamp.toString(), body.path("meta").path("snapshotTimestamp").asText());
			assertEquals(23, body.path("meta").path("sequenceId").asLong());
			assertEquals("http", receivedMetadata.get().get("transport"));
			assertEquals("GET", receivedMetadata.get().get("method"));
		} finally {
			service.close();
		}
	}

	@Test
	void getSerializesChatSnapshotsWithoutChatSpecificServiceChanges() throws Exception {
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/chat");
		ChatSnapshot chat = new ChatSnapshot(
				List.of(new ChatMessage("hello", "EAGLE1", "player-7", 17, "message",
						"{\"msg\":\"hello\",\"cs\":\"EAGLE1\",\"uid\":\"player-7\",\"acid\":17,\"rs\":\"message\"}")),
				18);
		service.connect(Flowable.empty(), Map.of(), metadata -> new DataEnvelope(chat));

		try {
			HttpResponse<String> response = request(service, "GET", "/chat");

			assertEquals(200, response.statusCode());
			JsonNode body = MAPPER.readTree(response.body());
			assertEquals(18, body.path("data").path("lastMessageId").asLong());
			assertEquals("hello", body.path("data").path("messages").get(0).path("message").asText());
			assertEquals("hello", body.path("data").path("messages").get(0)
					.path("payload").path("msg").asText());
		} finally {
			service.close();
		}
	}

	@Test
	void rejectsNonGetRequests() throws Exception {
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/map");
		AtomicReference<Boolean> pullCalled = new AtomicReference<>(false);
		service.connect(Flowable.empty(), Map.of(), metadata -> {
			pullCalled.set(true);
			return null;
		});

		try {
			HttpResponse<String> response = request(service, "POST", "/map");

			assertEquals(405, response.statusCode());
			assertEquals("GET", response.headers().firstValue("allow").orElseThrow());
			assertFalse(pullCalled.get());
		} finally {
			service.close();
		}
	}

	@Test
	void returnsServiceUnavailableWhenCoreHasNoData() throws Exception {
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/map");
		service.connect(Flowable.empty(), Map.of(), metadata -> null);

		try {
			HttpResponse<String> response = request(service, "GET", "/map");

			assertEquals(503, response.statusCode());
			assertEquals("No data is available yet", MAPPER.readTree(response.body()).path("error").asText());
		} finally {
			service.close();
		}
	}

	@Test
	void mapsCoreReadFailuresToServiceUnavailable() throws Exception {
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/map");
		service.connect(Flowable.empty(), Map.of(), metadata -> {
			throw new IllegalStateException("source is offline");
		});

		try {
			HttpResponse<String> response = request(service, "GET", "/map");

			assertEquals(503, response.statusCode());
			JsonNode body = MAPPER.readTree(response.body());
			assertEquals("data_unavailable", body.path("code").asText());
			assertEquals("Current data is unavailable", body.path("error").asText());
		} finally {
			service.close();
		}
	}

	@Test
	void requiresBearerAuthenticationWhenConfigured() throws Exception {
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/map", "test-token");
		service.connect(Flowable.empty(), Map.of(), metadata -> new DataEnvelope(List.of()));

		try {
			HttpResponse<String> unauthorized = request(service, "GET", "/map");
			HttpResponse<String> authorized = request(service, "GET", "/map", "Bearer test-token");

			assertEquals(401, unauthorized.statusCode());
			assertEquals(200, authorized.statusCode());
		} finally {
			service.close();
		}
	}

	@Test
	void rejectsNonLoopbackBindingWithoutBearerToken() {
		assertThrows(IllegalArgumentException.class, () -> new HttpGmrpService("0.0.0.0", 0, "/map"));
	}

	@Test
	void rateLimitsRequestsPerRemoteAddress() throws Exception {
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/map");
		service.connect(Flowable.empty(), Map.of(), metadata -> new DataEnvelope(new MapSnapshot(List.of())));
		HttpClient client = HttpClient.newHttpClient();

		try {
			for (int requestNumber = 0; requestNumber < 120; requestNumber++) {
				assertEquals(200, request(client, service, "GET", "/map").statusCode());
			}
			HttpResponse<String> limited = request(client, service, "GET", "/map");

			assertEquals(429, limited.statusCode());
			assertEquals("60", limited.headers().firstValue("retry-after").orElseThrow());
		} finally {
			service.close();
		}
	}

	@Test
	void getFetchesAndReturnsTheWrappersDomainSnapshot() throws Exception {
		Instant timestamp = Instant.parse("2026-01-02T03:04:05Z");
		User user = new User("player-17", null, "TEST", null, null, null, null,
				new Aircraft(null, "", null, new AircraftState(null, null, null)), timestamp);
		ChatSnapshot chat = new ChatSnapshot(
				List.of(new ChatMessage("live", "TEST", "player-17", null, null,
						"{\"msg\":\"live\",\"cs\":\"TEST\",\"uid\":\"player-17\"}")),
				24);
		Client client = new Client() {
			@Override
			public Single<InputUpdate> fetch(Map<String, String> callerMeta) {
				return Single.just(new InputUpdate(new DataEnvelope(
						new GameSnapshot(new MapSnapshot(List.of(user)), chat))));
			}

			@Override
			public boolean supportsFetch() {
				return true;
			}
		};
		HttpGmrpService service = new HttpGmrpService("127.0.0.1", 0, "/map");
		Wrapper wrapper = new Wrapper(client, service);
		wrapper.start();

		try {
			HttpResponse<String> response = request(service, "GET", "/map");

			assertEquals(200, response.statusCode());
			JsonNode api = MAPPER.readTree(response.body());
			assertEquals(1, api.path("data").path("map").path("count").asInt());
			assertEquals(24, api.path("data").path("chat").path("lastMessageId").asLong());
			assertEquals("live", api.path("data").path("chat").path("messages").get(0).path("message").asText());
			assertEquals("live", api.path("data").path("chat").path("messages").get(0)
					.path("payload").path("msg").asText());
			assertEquals("player-17", api.path("data").path("map").path("users").get(0).path("id").asText());
			assertFalse(api.path("data").path("map").path("users").get(0).has("isGrounded"));
			assertTrue(api.path("data").path("map").path("users").get(0).path("airspeed").isNull());
			assertTrue(api.path("data").path("map").path("users").get(0)
					.path("aircraft").path("state").path("gearDeployed").isNull());
			assertEquals(timestamp.toString(),
					api.path("data").path("map").path("users").get(0).path("timestamp").asText());
		} finally {
			wrapper.close();
		}
	}

	private static HttpResponse<String> request(HttpGmrpService service, String method, String path) throws Exception {
		return request(service, method, path, null);
	}

	private static HttpResponse<String> request(
			HttpGmrpService service,
			String method,
			String path,
			String authorization) throws Exception {
		return request(HttpClient.newHttpClient(), service, method, path, authorization);
	}

	private static HttpResponse<String> request(
			HttpClient client,
			HttpGmrpService service,
			String method,
			String path) throws Exception {
		return request(client, service, method, path, null);
	}

	private static HttpResponse<String> request(
			HttpClient client,
			HttpGmrpService service,
			String method,
			String path,
			String authorization) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder()
				.uri(URI.create("http://127.0.0.1:" + service.getPort() + path));
		if (authorization != null) {
			builder.header("Authorization", authorization);
		}
		HttpRequest request = builder.method(method, method.equals("GET")
				? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(""))
				.build();
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}
}
