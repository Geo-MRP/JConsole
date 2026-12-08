/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.http;

import com.gmrp.JConsole.service.Service;
import com.gmrp.JConsole.service.ServiceConfig;

public class HttpServiceConfig implements ServiceConfig {
	static final String DEFAULT_HOST = "127.0.0.1";
	static final int DEFAULT_PORT = 8080;
	static final String DEFAULT_PATH = "/map";

	private String host = DEFAULT_HOST;
	private int port = DEFAULT_PORT;
	private String path = DEFAULT_PATH;
	private String bearerToken;

	@Override
	public String getType() {
		return "HTTP";
	}

	@Override
	public HttpServiceConfig fromEnv() {
		host = System.getenv().getOrDefault("SERVICE_HTTP_HOST", DEFAULT_HOST);
		port = Integer.parseInt(System.getenv().getOrDefault("SERVICE_HTTP_PORT", Integer.toString(DEFAULT_PORT)));
		path = System.getenv().getOrDefault("SERVICE_HTTP_PATH", DEFAULT_PATH);
		bearerToken = System.getenv("SERVICE_HTTP_BEARER_TOKEN");
		return this;
	}

	@Override
	public Service createService() {
		HttpServiceBuilder builder = new HttpServiceBuilder()
				.withBindHost(host)
				.withPort(port)
				.withPath(path);
		if (bearerToken != null) {
			builder.withBearerToken(bearerToken);
		}
		return builder.build();
	}
}
