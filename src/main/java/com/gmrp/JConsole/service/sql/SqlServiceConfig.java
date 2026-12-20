/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.sql;

import com.gmrp.JConsole.service.Service;
import com.gmrp.JConsole.service.ServiceConfig;

import java.util.Locale;

/** Environment configuration for the JDBC output adapter. */
public class SqlServiceConfig implements ServiceConfig {
	static final int DEFAULT_QUERY_TIMEOUT_SECONDS = 10;

	private String jdbcUrl;
	private String username;
	private String password;
	private SqlStorageMode storageMode = SqlStorageMode.HISTORY;
	private int queryTimeoutSeconds = DEFAULT_QUERY_TIMEOUT_SECONDS;

	@Override
	public String getType() {
		return "SQL";
	}

	@Override
	public SqlServiceConfig fromEnv() {
		jdbcUrl = required("SERVICE_SQL_JDBC_URL");
		username = optional("SERVICE_SQL_USERNAME");
		password = optional("SERVICE_SQL_PASSWORD");
		storageMode = SqlStorageMode.valueOf(System.getenv().getOrDefault("SERVICE_SQL_MODE", "HISTORY")
				.trim().toUpperCase(Locale.ROOT));
		queryTimeoutSeconds = Integer.parseInt(System.getenv().getOrDefault(
				"SERVICE_SQL_QUERY_TIMEOUT_SECONDS", Integer.toString(DEFAULT_QUERY_TIMEOUT_SECONDS)));
		return this;
	}

	@Override
	public Service createService() {
		SqlServiceBuilder builder = new SqlServiceBuilder()
				.withJdbcUrl(jdbcUrl)
				.withStorageMode(storageMode)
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
}
