/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.sql;

import com.gmrp.JConsole.service.ServiceBuilder;

import java.util.Objects;

/** Builder for the JDBC snapshot output adapter. */
public class SqlServiceBuilder extends ServiceBuilder {
	private String jdbcUrl;
	private String username;
	private String password;
	private SqlStorageMode storageMode = SqlStorageMode.HISTORY;
	private int queryTimeoutSeconds = SqlServiceConfig.DEFAULT_QUERY_TIMEOUT_SECONDS;

	public SqlServiceBuilder withJdbcUrl(String jdbcUrl) {
		this.jdbcUrl = Objects.requireNonNull(jdbcUrl);
		if (jdbcUrl.isBlank() || !jdbcUrl.startsWith("jdbc:")) {
			throw new IllegalArgumentException("JDBC URL must start with jdbc:");
		}
		return this;
	}

	public SqlServiceBuilder withUsername(String username) {
		this.username = Objects.requireNonNull(username);
		return this;
	}

	public SqlServiceBuilder withPassword(String password) {
		this.password = Objects.requireNonNull(password);
		return this;
	}

	public SqlServiceBuilder withStorageMode(SqlStorageMode storageMode) {
		this.storageMode = Objects.requireNonNull(storageMode);
		return this;
	}

	public SqlServiceBuilder withQueryTimeoutSeconds(int queryTimeoutSeconds) {
		if (queryTimeoutSeconds < 1) {
			throw new IllegalArgumentException("Query timeout must be at least one second");
		}
		this.queryTimeoutSeconds = queryTimeoutSeconds;
		return this;
	}

	@Override
	public SqlService build() {
		if (jdbcUrl == null) {
			throw new IllegalStateException("JDBC URL must be configured");
		}
		return new SqlService(jdbcUrl, username, password, storageMode, queryTimeoutSeconds);
	}
}
