/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.http;

import com.gmrp.JConsole.service.ServiceBuilder;

import java.util.Objects;

public class HttpServiceBuilder extends ServiceBuilder {
	private String bindHost = HttpServiceConfig.DEFAULT_HOST;
	private int port = HttpServiceConfig.DEFAULT_PORT;
	private String path = HttpServiceConfig.DEFAULT_PATH;
	private String bearerToken;

	public HttpServiceBuilder withBindHost(String bindHost) {
		this.bindHost = Objects.requireNonNull(bindHost);
		if (bindHost.isBlank()) {
			throw new IllegalArgumentException("Bind host must not be blank");
		}
		return this;
	}

	public HttpServiceBuilder withPort(int port) {
		if (port < 0 || port > 65535) {
			throw new IllegalArgumentException("Port must be between 0 and 65535");
		}
		this.port = port;
		return this;
	}

	public HttpServiceBuilder withPath(String path) {
		this.path = Objects.requireNonNull(path);
		if (!path.startsWith("/") || path.contains("?") || path.contains("#")) {
			throw new IllegalArgumentException("Path must be an absolute URL path without query or fragment");
		}
		return this;
	}

	public HttpServiceBuilder withBearerToken(String bearerToken) {
		this.bearerToken = Objects.requireNonNull(bearerToken);
		if (bearerToken.isBlank()) {
			throw new IllegalArgumentException("Bearer token must not be blank");
		}
		return this;
	}

	@Override
	public HttpGmrpService build() {
		return new HttpGmrpService(bindHost, port, path, bearerToken);
	}
}
