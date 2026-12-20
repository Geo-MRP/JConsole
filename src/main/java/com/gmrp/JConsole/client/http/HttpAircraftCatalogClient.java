/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.client.http.dto.HttpAircraftCatalogRecord;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Resolves aircraft IDs to names using GeoFS's aircraft loader endpoint. */
public class HttpAircraftCatalogClient {
	private final URI endpoint;
	private final Duration timeout;
	private final HttpClient client;
	private final ObjectMapper mapper;
	private final ConcurrentMap<Integer, Optional<String>> cachedNames = new ConcurrentHashMap<>();
	private final ConcurrentMap<Integer, CompletableFuture<Optional<String>>> inFlight = new ConcurrentHashMap<>();

	public HttpAircraftCatalogClient(URI endpoint, Duration timeout, HttpClient client, ObjectMapper mapper) {
		this.endpoint = validateEndpoint(endpoint);
		this.timeout = requirePositive(timeout);
		this.client = java.util.Objects.requireNonNull(client);
		this.mapper = java.util.Objects.requireNonNull(mapper);
	}

	public CompletableFuture<Optional<String>> findName(Integer aircraftId) {
		if (aircraftId == null) {
			return CompletableFuture.completedFuture(Optional.empty());
		}
		Optional<String> cached = cachedNames.get(aircraftId);
		if (cached != null) {
			return CompletableFuture.completedFuture(cached);
		}

		CompletableFuture<Optional<String>> pending = inFlight.get(aircraftId);
		if (pending != null) {
			return pending;
		}

		CompletableFuture<Optional<String>> created = new CompletableFuture<>();
		pending = inFlight.putIfAbsent(aircraftId, created);
		if (pending != null) {
			return pending;
		}

		CompletableFuture<Optional<String>> lookup;
		try {
			lookup = requestName(aircraftId);
		} catch (RuntimeException error) {
			lookup = CompletableFuture.failedFuture(error);
		}
		lookup.whenComplete((name, error) -> {
			if (error == null) {
				cachedNames.put(aircraftId, name);
				created.complete(name);
			} else {
				created.completeExceptionally(error);
			}
			inFlight.remove(aircraftId, created);
		});
		return created;
	}

	private CompletableFuture<Optional<String>> requestName(int aircraftId) {
		URI requestUri = requestUri(aircraftId);
		HttpRequest request = HttpRequest.newBuilder()
				.uri(requestUri)
				.timeout(timeout)
				.header("Accept", "application/json")
				.GET()
				.build();

		return client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
				.thenApply(response -> {
					if (response.statusCode() < 200 || response.statusCode() >= 300) {
						throw new CompletionException(new IllegalStateException(
								"Aircraft catalog returned HTTP status " + response.statusCode()));
					}
					try {
						HttpAircraftCatalogRecord record = mapper.readValue(
								response.body(), HttpAircraftCatalogRecord.class);
						return record == null || !Integer.valueOf(aircraftId).equals(record.id())
								|| record.name() == null || record.name().isBlank()
										? Optional.<String>empty()
										: Optional.of(record.name());
					} catch (JsonProcessingException error) {
						throw new CompletionException(new IllegalStateException(
								"Failed to parse aircraft catalog response", error));
					}
				});
	}

	private URI requestUri(int aircraftId) {
		String separator = endpoint.getRawQuery() == null ? "?" : "&";
		return URI.create(endpoint.toASCIIString() + separator + "id=" + aircraftId);
	}

	private static URI validateEndpoint(URI endpoint) {
		java.util.Objects.requireNonNull(endpoint);
		String scheme = endpoint.getScheme();
		if (!endpoint.isAbsolute() || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
				|| endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null) {
			throw new IllegalArgumentException(
					"Aircraft catalog endpoint must be an absolute HTTP URI without user info or fragment");
		}
		return endpoint;
	}

	private static Duration requirePositive(Duration timeout) {
		java.util.Objects.requireNonNull(timeout);
		if (timeout.isNegative() || timeout.isZero()) {
			throw new IllegalArgumentException("Aircraft catalog timeout must be positive");
		}
		return timeout;
	}
}
