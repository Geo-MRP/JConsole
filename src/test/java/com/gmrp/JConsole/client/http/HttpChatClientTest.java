/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.ChatSnapshot;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpChatClientTest {
	private static final ObjectMapper MAPPER = new ObjectMapper();

	@Test
	void fetchPostsAnEmptyMessagePollAndMapsReceivedMessages() throws Exception {
		AtomicReference<String> requestBody = new AtomicReference<>();
		AtomicReference<String> cookie = new AtomicReference<>();
		AtomicInteger requestCount = new AtomicInteger();
		HttpServer server = server(exchange -> {
			requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			cookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
			int requestIndex = requestCount.getAndIncrement();
			String response = requestIndex == 0
					? """
							{"myId":"client-7","lastMsgId":18,"serverTime":1700000000000,
							"chatMessages":[{"msg":"hello%20world%2B1","cs":"EAGLE1","uid":"client-7",
							"acid":4,"rs":"geofs-chat-message","futureField":true}]}
							"""
					: """
							{"myId":"client-7","lastMsgId":19,"serverTime":1700000000500,
							"chatMessages":[]}
							""";
			send(exchange, 200, response);
		});
		HttpChatClient client = client(server);

		try {
			InputUpdate update = client.fetch(Map.of()).blockingGet();
			ChatSnapshot snapshot = assertInstanceOf(ChatSnapshot.class, update.data().getPayload());
			JsonNode body = MAPPER.readTree(requestBody.get());

			assertEquals(18, snapshot.lastMessageId());
			assertEquals(1, snapshot.messages().size());
			assertEquals("hello world+1", snapshot.messages().getFirst().message());
			assertEquals("EAGLE1", snapshot.messages().getFirst().callsign());
			assertEquals("client-7", snapshot.messages().getFirst().userId());
			assertEquals(4, snapshot.messages().getFirst().accountId());
			assertEquals("geofs-chat-message", snapshot.messages().getFirst().style());
			assertTrue(MAPPER.readTree(snapshot.messages().getFirst().rawPayloadJson())
					.path("futureField").asBoolean());
			assertEquals("configured-origin", body.path("origin").asText());
			assertEquals(4, body.path("acid").asInt());
			assertEquals("", body.path("m").asText());
			assertTrue(body.path("st").has("ge"));
			assertTrue(body.path("st").has("ac"));
			assertTrue(body.path("st").has("op"));
			assertTrue(body.path("st").path("ge").isBoolean());
			assertTrue(body.path("st").path("ac").isBoolean());
			assertTrue(body.path("st").path("op").isBoolean());
			assertFalse(body.path("st").has("gr"));
			assertEquals("PHPSESSID=session-token", cookie.get());
			assertTrue(client.hasActiveUpdateStream());
			assertTrue(client.supportsFetch());

			ChatSnapshot next = assertInstanceOf(
					ChatSnapshot.class, client.fetch(Map.of()).blockingGet().data().getPayload());
			JsonNode nextBody = MAPPER.readTree(requestBody.get());
			assertEquals(19, next.lastMessageId());
			assertEquals("client-7", nextBody.path("id").asText());
			assertEquals(18, nextBody.path("ci").asLong());
		} finally {
			client.close();
			server.stop(0);
		}
	}

	@Test
	void fetchFailsOnNonSuccessStatus() throws Exception {
		HttpServer server = server(exchange -> send(exchange, 503, "unavailable"));
		HttpChatClient client = client(server);

		try {
			RuntimeException error = assertThrows(RuntimeException.class, () -> client.fetch(Map.of()).blockingGet());
			assertTrue(error.toString().contains("HTTP status 503"));
		} finally {
			client.close();
			server.stop(0);
		}
	}

	@Test
	void fetchFailsWhenMessageBatchIsNotAnArray() throws Exception {
		HttpServer server = server(exchange -> send(exchange, 200,
				"{\"myId\":\"client-7\",\"lastMsgId\":18,\"chatMessages\":{}}"));
		HttpChatClient client = client(server);

		try {
			RuntimeException error = assertThrows(RuntimeException.class, () -> client.fetch(Map.of()).blockingGet());
			assertTrue(error.toString().contains("not an array"));
		} finally {
			client.close();
			server.stop(0);
		}
	}

	@Test
	void sessionIdRejectsCookieHeaderInjection() {
		assertThrows(IllegalArgumentException.class, () -> new HttpChatClient(
				URI.create("http://localhost/chat"),
				"origin",
				"session;injected=value",
				4,
				Duration.ofSeconds(2),
				Duration.ofMillis(500),
				HttpClient.newHttpClient(),
				MAPPER));
	}

	private static HttpChatClient client(HttpServer server) {
		return new HttpChatClient(
				URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/chat"),
				"configured-origin",
				"session-token",
				4,
				Duration.ofSeconds(3),
				Duration.ofMillis(500),
				HttpClient.newHttpClient(),
				MAPPER);
	}

	private static HttpServer server(HttpHandler handler) throws IOException {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/chat", handler::handle);
		server.start();
		return server;
	}

	private static void send(HttpExchange exchange, int status, String body) throws IOException {
		byte[] response = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, response.length);
		exchange.getResponseBody().write(response);
		exchange.close();
	}

	@FunctionalInterface
	private interface HttpHandler {
		void handle(HttpExchange exchange) throws IOException;
	}
}
