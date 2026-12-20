/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.sql;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.client.ClientConfig;

import java.time.Duration;

/** Environment configuration for the JDBC input adapter. */
public class SqlClientConfig implements ClientConfig {
	static final Duration DEFAULT_POLL_INTERVAL = Duration.ofSeconds(5);
	static final int DEFAULT_QUERY_TIMEOUT_SECONDS = 10;

	private String jdbcUrl;
	private String username;
	private String password;
	private Duration pollInterval = DEFAULT_POLL_INTERVAL;
	private int queryTimeoutSeconds = DEFAULT_QUERY_TIMEOUT_SECONDS;

	@Override
	public String getType() {
		return "SQL";
	}

	@Override
	public SqlClientConfig fromEnv() {
		jdbcUrl = required("CLIENT_SQL_JDBC_URL");
		username = optional("CLIENT_SQL_USERNAME");
		password = optional("CLIENT_SQL_PASSWORD");
		pollInterval = optionalDuration("CLIENT_SQL_POLL_INTERVAL", DEFAULT_POLL_INTERVAL);
		queryTimeoutSeconds = Integer.parseInt(System.getenv().getOrDefault(
				"CLIENT_SQL_QUERY_TIMEOUT_SECONDS", Integer.toString(DEFAULT_QUERY_TIMEOUT_SECONDS)));
		return this;
	}

	@Override
	public Client createClient() {
		SqlClientBuilder builder = new SqlClientBuilder()
				.withJdbcUrl(jdbcUrl)
				.withPollInterval(pollInterval)
				.withQueryTimeoutSeconds(queryTimeoutSeconds);
		if (username != null) {
			builder.withUsername(username);
		}
		if (password != null) {
			builder.withPassword(password);
		}
		return builder.build();
	}

	private static String required(String key) {
		String value = System.getenv(key);
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(key + " environment variable is not set");
		}
		return value;
	}

	private static String optional(String key) {
		String value = System.getenv(key);
		return value == null || value.isBlank() ? null : value;
	}

	private static Duration optionalDuration(String key, Duration defaultValue) {
		String value = System.getenv(key);
		return value == null || value.isBlank() ? defaultValue : Duration.parse(value);
	}
}
