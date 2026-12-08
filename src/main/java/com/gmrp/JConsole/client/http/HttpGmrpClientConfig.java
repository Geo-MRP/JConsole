/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.client.ClientConfig;

import java.net.URI;
import java.time.Duration;

public class HttpGmrpClientConfig implements ClientConfig {
	private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

	private URI mapEndpoint;
	private Duration timeout = DEFAULT_TIMEOUT;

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
		timeout = Duration.parse(System.getenv().getOrDefault("CLIENT_HTTP_TIMEOUT", DEFAULT_TIMEOUT.toString()));
		return this;
	}

	@Override
	public Client createClient() {
		return new HttpGmrpClientBuilder()
				.withTimeout(timeout)
				.withMapEndpoint(mapEndpoint)
				.build();
	}
}
