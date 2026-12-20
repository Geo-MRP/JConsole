/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.sql;

import com.gmrp.JConsole.client.sql.SqlClient;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.model.ChatMessage;
import com.gmrp.JConsole.model.ChatSnapshot;
import com.gmrp.JConsole.model.GameSnapshot;
import com.gmrp.JConsole.model.MapSnapshot;
import com.gmrp.JConsole.model.User;
import io.reactivex.rxjava3.core.Flowable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SqlServiceTest {
	@TempDir
	Path tempDirectory;

	@Test
	void historyModeStoresOnlyChangedMapAndChatComponentsAndIsReadableBySqlClient() throws Exception {
		String jdbcUrl = "jdbc:sqlite:" + tempDirectory.resolve("history.db");
		SqlService service = service(jdbcUrl, SqlStorageMode.HISTORY);
		User firstUser = new User("player-1", 1, "ONE", null, null, null, null, null, null);
		User secondUser = new User("player-2", 2, "TWO", null, null, null, null, null, null);
		ChatMessage firstMessage = message("hello", "player-1");
		ChatMessage secondMessage = message("welcome", "player-2");
		Instant start = Instant.parse("2026-12-20T14:02:12Z");
		Flowable<DataEnvelope> input = Flowable.just(
				envelope(new MapSnapshot(List.of(firstUser)), new ChatSnapshot(List.of(firstMessage), 10), start, 1),
				envelope(new MapSnapshot(List.of(firstUser)), new ChatSnapshot(List.of(secondMessage), 11),
						start.plusSeconds(1), 2),
				envelope(new MapSnapshot(List.of(secondUser)), new ChatSnapshot(List.of(secondMessage), 11),
						start.plusSeconds(2), 3));

		service.connect(input, Map.of(), ignored -> null);
		try {
			awaitCounts(jdbcUrl, 2, 2);
			assertEquals(2, count(jdbcUrl, "map_snapshot_users"));
			assertEquals(2, count(jdbcUrl, "chat_snapshot_messages"));

			SqlClient client = new SqlClient(jdbcUrl, null, null, Duration.ofSeconds(1), 5);
			try {
				GameSnapshot latest = (GameSnapshot) client.fetch(Map.of()).blockingGet().data().getPayload();
				assertEquals("player-2", latest.map().users().getFirst().id());
				assertEquals("welcome", latest.chat().messages().getFirst().message());
				assertEquals(11, latest.chat().lastMessageId());
			} finally {
				client.close();
			}
		} finally {
			service.close();
		}
	}

	@Test
	void latestModeReplacesOldRowsForEachChangedComponent() throws Exception {
		String jdbcUrl = "jdbc:sqlite:" + tempDirectory.resolve("latest.db");
		SqlService service = service(jdbcUrl, SqlStorageMode.LATEST);
		Instant start = Instant.parse("2026-12-20T14:02:12Z");
		service.connect(Flowable.just(
				envelope(new MapSnapshot(List.of(new User("old", null, null, null, null, null, null, null, null))),
						new ChatSnapshot(List.of(message("old", "old")), 10), start, 1),
				envelope(new MapSnapshot(List.of(new User("new", null, null, null, null, null, null, null, null))),
						new ChatSnapshot(List.of(message("new", "new")), 11), start.plusSeconds(1), 2)),
				Map.of(), ignored -> null);

		try {
			awaitCounts(jdbcUrl, 1, 1);
			assertEquals(1, count(jdbcUrl, "map_snapshot_users"));
			assertEquals(1, count(jdbcUrl, "chat_snapshot_messages"));
			assertEquals("new", firstString(jdbcUrl,
					"SELECT user_id FROM map_snapshot_users ORDER BY user_id"));
			assertEquals("new", firstString(jdbcUrl,
					"SELECT message FROM chat_snapshot_messages ORDER BY message_ordinal"));
		} finally {
			service.close();
		}
	}

	@Test
	void builderRequiresJdbcUrlAndValidQueryTimeout() {
		assertThrows(IllegalStateException.class, () -> new SqlServiceBuilder().build());
		assertThrows(IllegalArgumentException.class,
				() -> new SqlServiceBuilder().withJdbcUrl("jdbc:sqlite::memory:").withQueryTimeoutSeconds(0));
		assertThrows(IllegalArgumentException.class,
				() -> new SqlServiceBuilder().withJdbcUrl("not-jdbc"));
	}

	private static SqlService service(String jdbcUrl, SqlStorageMode mode) {
		return new SqlServiceBuilder()
				.withJdbcUrl(jdbcUrl)
				.withStorageMode(mode)
				.withQueryTimeoutSeconds(5)
				.build();
	}

	private static DataEnvelope envelope(MapSnapshot map, ChatSnapshot chat, Instant time, long sequence) {
		return new DataEnvelope(new GameSnapshot(map, chat), Map.of(), time, sequence);
	}

	private static ChatMessage message(String text, String userId) {
		return new ChatMessage(text, userId.toUpperCase(), userId, null, "message",
				"{\"msg\":\"" + text + "\",\"uid\":\"" + userId + "\"}");
	}

	private static void awaitCounts(String jdbcUrl, int mapCount, int chatCount) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
		while (System.nanoTime() < deadline) {
			if (count(jdbcUrl, "map_snapshots") == mapCount
					&& count(jdbcUrl, "chat_snapshots") == chatCount) {
				return;
			}
			Thread.sleep(10);
		}
		throw new AssertionError("Timed out waiting for SQL service writes");
	}

	private static int count(String jdbcUrl, String table) throws Exception {
		return firstInt(jdbcUrl, "SELECT COUNT(*) FROM " + table);
	}

	private static int firstInt(String jdbcUrl, String sql) throws Exception {
		try (Connection connection = DriverManager.getConnection(jdbcUrl);
				Statement statement = connection.createStatement();
				ResultSet result = statement.executeQuery(sql)) {
			result.next();
			return result.getInt(1);
		}
	}

	private static String firstString(String jdbcUrl, String sql) throws Exception {
		try (Connection connection = DriverManager.getConnection(jdbcUrl);
				Statement statement = connection.createStatement();
				ResultSet result = statement.executeQuery(sql)) {
			result.next();
			return result.getString(1);
		}
	}
}
