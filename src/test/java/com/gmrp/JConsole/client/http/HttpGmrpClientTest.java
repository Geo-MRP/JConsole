/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.MapSnapshot;
import com.gmrp.JConsole.model.User;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.mock;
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
			    "st": {"gr": 0, "as": 120},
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
		HttpGmrpClient client = new HttpGmrpClient(MAP_URI, Duration.ofSeconds(5), httpClient, new ObjectMapper());

		InputUpdate update = client.fetch(Map.of("requester", "test")).blockingGet();

		assertTrue(client.supportsFetch());
		MapSnapshot snapshot = assertInstanceOf(MapSnapshot.class, update.data().getPayload());
		List<User> users = snapshot.users();
		assertEquals(1, snapshot.count());
		User user = users.getFirst();
		assertEquals("42", user.id());
		assertEquals("TEST", user.callsign());
		assertEquals("http://localhost/map", requestUri(httpClient).toString());
		assertEquals("GET", capturedRequestMethod(httpClient));
	}

	@Test
	void fetchFailsWhenEndpointReturnsNonSuccessStatus() {
		HttpClient httpClient = mock(HttpClient.class);
		HttpResponse<String> response = response(503, "unavailable");
		when(httpClient.sendAsync(isA(HttpRequest.class),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
				.thenReturn(CompletableFuture.completedFuture(response));
		HttpGmrpClient client = new HttpGmrpClient(MAP_URI, Duration.ofSeconds(5), httpClient, new ObjectMapper());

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
		HttpGmrpClient client = new HttpGmrpClient(MAP_URI, Duration.ofSeconds(5), httpClient, new ObjectMapper());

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

	private static HttpRequest capturedRequest(HttpClient httpClient) {
		org.mockito.ArgumentCaptor<HttpRequest> request = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
		verify(httpClient).sendAsync(request.capture(),
				org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any());
		return request.getValue();
	}
}
