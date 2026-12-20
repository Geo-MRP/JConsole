/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.client.ClientConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

public class HttpGmrpClientConfig implements ClientConfig {
	private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

	private URI mapEndpoint;
	private URI aircraftCatalogEndpoint;
	private Duration timeout = DEFAULT_TIMEOUT;
	private URI chatEndpoint;
	private String chatOrigin;
	private String sessionId;
	private int accountId;
	private Duration chatTimeout = DEFAULT_TIMEOUT;
	private Duration chatPollInterval = Duration.ofMillis(500);

	@Override
	public String getType() {
		return "HTTP";
	}

	@Override
	public HttpGmrpClientConfig fromEnv() {
		String endpoint = System.getenv("CLIENT_HTTP_MAP_ENDPOINT");
		if (endpoint == null || endpoint.isBlank()) {
			throw new IllegalArgumentException("CLIENT_HTTP_MAP_ENDPOINT environment variable is not set");
		}

		mapEndpoint = URI.create(endpoint);
		aircraftCatalogEndpoint = optionalUri("CLIENT_HTTP_AIRCRAFT_CATALOG_ENDPOINT");
		timeout = Duration.parse(System.getenv().getOrDefault("CLIENT_HTTP_TIMEOUT", DEFAULT_TIMEOUT.toString()));
		chatEndpoint = requiredUri("CLIENT_HTTP_CHAT_ENDPOINT");
		chatOrigin = required("CLIENT_HTTP_CHAT_ORIGIN");
		sessionId = required("CLIENT_HTTP_CHAT_SESSION_ID");
		accountId = Integer.parseInt(required("CLIENT_HTTP_CHAT_ACCOUNT_ID"));
		chatTimeout = optionalDuration("CLIENT_HTTP_CHAT_TIMEOUT", DEFAULT_TIMEOUT);
		chatPollInterval = optionalDuration("CLIENT_HTTP_CHAT_POLL_INTERVAL", Duration.ofMillis(500));
		return this;
	}

	@Override
	public Client createClient() {
		HttpChatClient chatClient = new HttpChatClient(
				chatEndpoint,
				chatOrigin,
				sessionId,
				accountId,
				chatTimeout,
				chatPollInterval,
				HttpClient.newHttpClient(),
				new ObjectMapper());
		HttpGmrpClientBuilder builder = new HttpGmrpClientBuilder()
				.withTimeout(timeout)
				.withMapEndpoint(mapEndpoint)
				.withChatClient(chatClient);
		if (aircraftCatalogEndpoint != null) {
			builder.withAircraftCatalogEndpoint(aircraftCatalogEndpoint);
		}
		return builder.build();
	}

	private static URI requiredUri(String key) {
		return URI.create(required(key));
	}

	private static URI optionalUri(String key) {
		String value = System.getenv(key);
		return value == null || value.isBlank() ? null : URI.create(value);
	}

	private static String required(String key) {
		String value = System.getenv(key);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(key + " environment variable is not set");
		}
		return value;
	}

	private static Duration optionalDuration(String key, Duration defaultValue) {
		String value = System.getenv(key);
		return value == null || value.isBlank() ? defaultValue : Duration.parse(value);
	}
}
