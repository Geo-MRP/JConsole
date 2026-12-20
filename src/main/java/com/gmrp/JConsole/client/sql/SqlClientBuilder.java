/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.sql;

import com.gmrp.JConsole.client.ClientBuilder;

import java.time.Duration;
import java.util.Objects;

/**
 * Builder for a JDBC client that reads JConsole's normalized snapshot tables.
 */
public class SqlClientBuilder extends ClientBuilder {
	private String jdbcUrl;
	private String username;
	private String password;
	private Duration pollInterval = SqlClientConfig.DEFAULT_POLL_INTERVAL;
	private int queryTimeoutSeconds = SqlClientConfig.DEFAULT_QUERY_TIMEOUT_SECONDS;

	public SqlClientBuilder withJdbcUrl(String jdbcUrl) {
		this.jdbcUrl = Objects.requireNonNull(jdbcUrl);
		if (jdbcUrl.isBlank() || !jdbcUrl.startsWith("jdbc:")) {
			throw new IllegalArgumentException("JDBC URL must start with jdbc:");
		}
		return this;
	}

	public SqlClientBuilder withUsername(String username) {
		this.username = Objects.requireNonNull(username);
		return this;
	}

	public SqlClientBuilder withPassword(String password) {
		this.password = Objects.requireNonNull(password);
		return this;
	}

	public SqlClientBuilder withPollInterval(Duration pollInterval) {
		this.pollInterval = Objects.requireNonNull(pollInterval);
		if (pollInterval.isNegative() || pollInterval.isZero() || pollInterval.toMillis() == 0) {
			throw new IllegalArgumentException("Poll interval must be at least one millisecond");
		}
		return this;
	}

	public SqlClientBuilder withQueryTimeoutSeconds(int queryTimeoutSeconds) {
		if (queryTimeoutSeconds < 1) {
			throw new IllegalArgumentException("Query timeout must be at least one second");
		}
		this.queryTimeoutSeconds = queryTimeoutSeconds;
		return this;
	}

	@Override
	public SqlClient build() {
		if (jdbcUrl == null) {
			throw new IllegalStateException("JDBC URL must be configured");
		}
		return new SqlClient(jdbcUrl, username, password, pollInterval, queryTimeoutSeconds);
	}
}
