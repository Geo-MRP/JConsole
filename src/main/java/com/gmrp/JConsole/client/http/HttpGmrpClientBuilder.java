/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.client.ClientBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;

public class HttpGmrpClientBuilder extends ClientBuilder {
	private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

	private URI mapUri;
	private URI aircraftCatalogUri;
	private Duration timeout = DEFAULT_TIMEOUT;
	private HttpChatClient chatClient;

	public HttpGmrpClientBuilder withMapEndpoint(URI uri) {
		this.mapUri = Objects.requireNonNull(uri);
		return this;
	}

	public HttpGmrpClientBuilder withAircraftCatalogEndpoint(URI uri) {
		this.aircraftCatalogUri = Objects.requireNonNull(uri);
		return this;
	}

	public HttpGmrpClientBuilder withTimeout(Duration timeout) {
		this.timeout = Objects.requireNonNull(timeout);
		if (timeout.isNegative() || timeout.isZero()) {
			throw new IllegalArgumentException("Timeout must be positive");
		}
		return this;
	}

	public HttpGmrpClientBuilder withChatClient(HttpChatClient chatClient) {
		this.chatClient = Objects.requireNonNull(chatClient);
		return this;
	}

	public HttpGmrpClient build() {
		if (mapUri == null) {
			throw new IllegalStateException("Map endpoint must be configured");
		}
		if (chatClient == null) {
			throw new IllegalStateException("Chat client must be configured");
		}
		return new HttpGmrpClient(
				mapUri, timeout, HttpClient.newHttpClient(), new ObjectMapper(), chatClient, aircraftCatalogUri);
	}
}
