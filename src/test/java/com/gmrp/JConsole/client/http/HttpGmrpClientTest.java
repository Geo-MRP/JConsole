/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.ChatSnapshot;
import com.gmrp.JConsole.model.GameSnapshot;
import com.gmrp.JConsole.model.MapSnapshot;
import com.gmrp.JConsole.model.User;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HttpGmrpClientTest {
	private static final URI MAP_URI = URI.create("http://localhost/map");
	private static final String MAP_RESPONSE = """
			{
			  "userCount": 1,
			  "users": [{
			    "id": "42",
			    "acid": 99,
			    "ac": 3,
			    "cs": "TEST",
			    "ad": true,
			    "st": {"ge": 1, "ac": 0, "op": 1, "as": 120},
			    "co": [48.0, 2.0, 1000.0, 0.0, 0.0, 90.0],
			    "ve": [120.0, 0.0, 0.0, 0.0, 0.0, 0.0],
			    "ti": 1700000000.0
			  }, null]
			}
			""";

	@Test
	void fetchReturnsMappedUsersInAnInputUpdate() {
		HttpClient httpClient = mock(HttpClient.class);
		HttpResponse<String> response = response(200, MAP_RESPONSE);
		when(httpClient.sendAsync(isA(HttpRequest.class),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
				.thenReturn(CompletableFuture.completedFuture(response));
		HttpGmrpClient client = new HttpGmrpClient(
				MAP_URI, Duration.ofSeconds(5), httpClient, new ObjectMapper(), mockChatClient());

		InputUpdate update = client.fetch(Map.of("requester", "test")).blockingGet();

		assertTrue(client.supportsFetch());
		GameSnapshot snapshot = assertInstanceOf(GameSnapshot.class, update.data().getPayload());
		MapSnapshot mapSnapshot = snapshot.map();
		List<User> users = mapSnapshot.users();
		assertEquals(1, mapSnapshot.count());
		User user = users.getFirst();
		assertEquals("42", user.id());
		assertEquals(99, user.accountId());
		assertEquals("TEST", user.callsign());
		assertEquals(Boolean.TRUE, user.isTraffic());
		assertEquals("http://localhost/map", requestUri(httpClient).toString());
		assertEquals("GET", capturedRequestMethod(httpClient));
	}

	@Test
	void aircraftCatalogEnrichesNamesAndCachesResolvedIds() {
		HttpClient httpClient = mock(HttpClient.class);
		HttpResponse<String> mapResponse = response(200, MAP_RESPONSE);
		HttpResponse<String> catalogResponse = response(200, """
				{"id":3,"name":"Cessna 172","fullPath":"/models/aircraft/c172/",
				"isPremium":false,"isCommunity":false,"definition":"ignored"}
				""");
		when(httpClient.sendAsync(isA(HttpRequest.class),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
				.thenReturn(CompletableFuture.completedFuture(mapResponse),
						CompletableFuture.completedFuture(catalogResponse),
						CompletableFuture.completedFuture(mapResponse));
		HttpGmrpClient client = new HttpGmrpClient(
				MAP_URI,
				Duration.ofSeconds(5),
				httpClient,
				new ObjectMapper(),
				mockChatClient(),
				URI.create("http://localhost/models/aircraft/load.php"));

		try {
			User resolved = client.getUsers().join().getFirst();
			User cached = client.getUsers().join().getFirst();

			assertEquals("Cessna 172", resolved.aircraft().name());
			assertEquals("Cessna 172", cached.aircraft().name());
			assertEquals(Boolean.TRUE, resolved.isTraffic());
			org.mockito.ArgumentCaptor<HttpRequest> requests = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
			verify(httpClient, times(3)).sendAsync(requests.capture(),
					org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
			assertTrue(requests.getAllValues().get(1).uri().toString().contains("id=3"));
		} finally {
			client.close();
		}
	}

	@Test
	void fetchCombinesMapUsersAndChatMessagesInOneSnapshot() {
		HttpClient httpClient = mock(HttpClient.class);
		HttpResponse<String> mapResponse = response(200, MAP_RESPONSE);
		HttpResponse<String> chatResponse = response(200, """
				{"myId":"client-7","lastMsgId":18,"serverTime":1700000000000,
				"chatMessages":[{"msg":"hello","cs":"EAGLE1","uid":"client-7","acid":466740,"rs":"message"}]}
				""");
		when(httpClient.sendAsync(isA(HttpRequest.class),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
				.thenReturn(CompletableFuture.completedFuture(mapResponse),
						CompletableFuture.completedFuture(chatResponse));
		ObjectMapper mapper = new ObjectMapper();
		HttpChatClient chatClient = new HttpChatClient(
				URI.create("http://localhost/chat"),
				"test-origin",
				"session-token",
				466740,
				Duration.ofSeconds(5),
				Duration.ofMillis(500),
				httpClient,
				mapper);
		HttpGmrpClient client = new HttpGmrpClient(MAP_URI, Duration.ofSeconds(5), httpClient, mapper, chatClient);

		try {
			InputUpdate update = client.fetch(Map.of()).blockingGet();
			GameSnapshot snapshot = assertInstanceOf(GameSnapshot.class, update.data().getPayload());

			assertEquals(1, snapshot.map().count());
			assertEquals("42", snapshot.map().users().getFirst().id());
			assertEquals(18, snapshot.chat().lastMessageId());
			assertEquals("hello", snapshot.chat().messages().getFirst().message());
			assertTrue(client.hasActiveUpdateStream());
			assertEquals(List.of("GET", "POST"), capturedRequestMethods(httpClient));
		} finally {
			client.close();
		}
	}

	@Test
	void updateStreamPollsChatAndKeepsTheCombinedMapSnapshot() {
		HttpClient httpClient = mock(HttpClient.class);
		HttpResponse<String> mapResponse = response(200, MAP_RESPONSE);
		HttpResponse<String> chatResponse = response(200, """
				{"myId":"client-7","lastMsgId":18,"serverTime":1700000000000,
				"chatMessages":[{"msg":"live","cs":"EAGLE1","uid":"client-7","acid":466740,"rs":"message"}]}
				""");
		when(httpClient.sendAsync(isA(HttpRequest.class),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
				.thenReturn(CompletableFuture.completedFuture(mapResponse),
						CompletableFuture.completedFuture(chatResponse));
		ObjectMapper mapper = new ObjectMapper();
		HttpChatClient chatClient = new HttpChatClient(
				URI.create("http://localhost/chat"),
				"test-origin",
				"session-token",
				466740,
				Duration.ofSeconds(5),
				Duration.ofMillis(500),
				httpClient,
				mapper);
		HttpGmrpClient client = new HttpGmrpClient(MAP_URI, Duration.ofSeconds(5), httpClient, mapper, chatClient);

		try {
			InputUpdate update = client.updates().firstOrError().timeout(3, TimeUnit.SECONDS).blockingGet();
			GameSnapshot snapshot = assertInstanceOf(GameSnapshot.class, update.data().getPayload());

			assertEquals(1, snapshot.map().count());
			assertEquals("42", snapshot.map().users().getFirst().id());
			assertEquals(18, snapshot.chat().lastMessageId());
			assertEquals("live", snapshot.chat().messages().getFirst().message());
			assertEquals(List.of("GET", "POST"), capturedRequestMethods(httpClient));
		} finally {
			client.close();
		}
	}

	@Test
	void fetchFailsWhenEndpointReturnsNonSuccessStatus() {
		HttpClient httpClient = mock(HttpClient.class);
		HttpResponse<String> response = response(503, "unavailable");
		when(httpClient.sendAsync(isA(HttpRequest.class),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
				.thenReturn(CompletableFuture.completedFuture(response));
		HttpGmrpClient client = new HttpGmrpClient(
				MAP_URI, Duration.ofSeconds(5), httpClient, new ObjectMapper(), mockChatClient());

		RuntimeException error = assertThrows(RuntimeException.class, () -> client.fetch(Map.of()).blockingGet());

		assertTrue(error.toString().contains("HTTP status 503"));
	}

	@Test
	void fetchFailsWhenResponseIsNotValidJson() {
		HttpClient httpClient = mock(HttpClient.class);
		HttpResponse<String> response = response(200, "not-json");
		when(httpClient.sendAsync(isA(HttpRequest.class),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
				.thenReturn(CompletableFuture.completedFuture(response));
		HttpGmrpClient client = new HttpGmrpClient(
				MAP_URI, Duration.ofSeconds(5), httpClient, new ObjectMapper(), mockChatClient());

		RuntimeException error = assertThrows(RuntimeException.class, () -> client.fetch(Map.of()).blockingGet());

		assertTrue(error.toString().contains("Failed to parse map response"));
	}

	@SuppressWarnings("unchecked")
	private static HttpResponse<String> response(int status, String body) {
		HttpResponse<String> response = mock(HttpResponse.class);
		when(response.statusCode()).thenReturn(status);
		when(response.body()).thenReturn(body);
		return response;
	}

	private static URI requestUri(HttpClient httpClient) {
		return capturedRequest(httpClient).uri();
	}

	private static String capturedRequestMethod(HttpClient httpClient) {
		return capturedRequest(httpClient).method();
	}

	private static List<String> capturedRequestMethods(HttpClient httpClient) {
		org.mockito.ArgumentCaptor<HttpRequest> request = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
		verify(httpClient, times(2)).sendAsync(request.capture(),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
		return request.getAllValues().stream().map(HttpRequest::method).toList();
	}

	private static HttpRequest capturedRequest(HttpClient httpClient) {
		org.mockito.ArgumentCaptor<HttpRequest> request = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
		verify(httpClient).sendAsync(request.capture(),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
		return request.getValue();
	}

	private static HttpChatClient mockChatClient() {
		HttpChatClient chatClient = mock(HttpChatClient.class);
		when(chatClient.fetch(anyMap())).thenReturn(
				Single.just(new InputUpdate(new DataEnvelope(ChatSnapshot.empty()))));
		when(chatClient.updates()).thenReturn(Flowable.empty());
		return chatClient;
	}
}
