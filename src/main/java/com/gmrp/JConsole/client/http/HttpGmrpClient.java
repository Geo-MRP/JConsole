/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.client.http.dto.HttpMap;
import com.gmrp.JConsole.client.http.mapper.HttpUserMapper;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.MapSnapshot;
import com.gmrp.JConsole.model.User;
import io.reactivex.rxjava3.core.Single;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public class HttpGmrpClient implements Client {
	private final URI mapUri;
	private final Duration timeout;
	private final HttpClient client;
	private final ObjectMapper mapper;

	public HttpGmrpClient(URI mapUri, Duration timeout, HttpClient client, ObjectMapper mapper) {
		this.mapUri = Objects.requireNonNull(mapUri);
		this.timeout = Objects.requireNonNull(timeout);
		this.client = Objects.requireNonNull(client);
		this.mapper = Objects.requireNonNull(mapper);
	}

	public CompletableFuture<List<User>> getUsers() {
		HttpRequest httpRequest = HttpRequest.newBuilder()
				.uri(mapUri)
				.timeout(timeout)
				.header("Accept", "application/json")
				.GET()
				.build();

		return client.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
				.thenApply(response -> {
					if (response.statusCode() < 200 || response.statusCode() >= 300) {
						throw new CompletionException(new IllegalStateException(
								"Map endpoint returned HTTP status " + response.statusCode()));
					}
					try {
						HttpMap httpMap = mapper.readValue(response.body(), HttpMap.class);
						if (httpMap == null || httpMap.users() == null) {
							return List.<User>of();
						}
						return httpMap.users().stream()
								.filter(Objects::nonNull)
								.map(HttpUserMapper::toDomain)
								.toList();
					} catch (JsonProcessingException e) {
						throw new CompletionException(new IllegalStateException("Failed to parse map response", e));
					}
				});
	}

	@Override
	public Single<InputUpdate> fetch(Map<String, String> callerMeta) {
		Objects.requireNonNull(callerMeta);
		return Single.defer(() -> Single.fromFuture(getUsers())
				.map(users -> new InputUpdate(new DataEnvelope(new MapSnapshot(users)))));
	}

	@Override
	public boolean supportsFetch() {
		return true;
	}
}
