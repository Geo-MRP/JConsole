/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.sql;

import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.GameSnapshot;
import com.gmrp.JConsole.model.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlClientTest {
	@TempDir
	Path tempDirectory;

	@Test
	void fetchMapsLatestRelationalMapAndChatSnapshots() throws Exception {
		String jdbcUrl = "jdbc:sqlite:" + tempDirectory.resolve("jconsole.db");
		createSchemaAndRows(jdbcUrl);
		SqlClient client = new SqlClient(jdbcUrl, null, null, Duration.ofSeconds(1), 5);

		try {
			InputUpdate update = client.fetch(Map.of()).blockingGet();
			GameSnapshot snapshot = (GameSnapshot) update.data().getPayload();
			User user = snapshot.map().users().getFirst();

			assertEquals(1, snapshot.map().count());
			assertEquals("player-42", user.id());
			assertEquals(123, user.accountId());
			assertEquals("EAGLE1", user.callsign());
			assertEquals(37.62, user.geoPose().position().coordinates().latitude());
			assertEquals(1.57, user.geoPose().orientation().yaw());
			assertEquals(120.0, user.twist().linearVelocity().x());
			assertEquals(5, user.aircraft().id());
			assertEquals("F-16", user.aircraft().name());
			assertEquals(Instant.parse("2026-12-20T14:02:12Z"), user.timestamp());
			assertEquals(18, snapshot.chat().lastMessageId());
			assertEquals(1, snapshot.chat().messages().size());
			assertEquals("hello + world", snapshot.chat().messages().getFirst().message());
			assertEquals("EAGLE1", snapshot.chat().messages().getFirst().callsign());
			assertEquals("player-42", snapshot.chat().messages().getFirst().userId());
			assertEquals("{\"msg\":\"hello%20%2B%20world\",\"cs\":\"EAGLE1\",\"uid\":\"player-42\","
					+ "\"acid\":123,\"rs\":\"message\"}",
					snapshot.chat().messages().getFirst().rawPayloadJson());
			assertEquals("sql", update.sourceMeta().get("transport"));
			assertTrue(client.supportsFetch());
			assertFalse(client.hasActiveUpdateStream());
		} finally {
			client.close();
		}
	}

	@Test
	void updatesPollAndCanBeClosed() throws Exception {
		String jdbcUrl = "jdbc:sqlite:" + tempDirectory.resolve("poll.db");
		createSchemaAndRows(jdbcUrl);
		SqlClient client = new SqlClient(jdbcUrl, null, null, Duration.ofMillis(25), 5);

		try {
			GameSnapshot snapshot = (GameSnapshot) client.updates()
					.firstOrError()
					.timeout(3, java.util.concurrent.TimeUnit.SECONDS)
					.blockingGet()
					.data()
					.getPayload();
			assertEquals(18, snapshot.chat().lastMessageId());
			assertFalse(client.hasActiveUpdateStream());
		} finally {
			client.close();
		}
	}

	@Test
	void rejectsInvalidConfiguration() {
		org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
				() -> new SqlClient("not-a-jdbc-url", null, null, Duration.ofSeconds(1), 5));
		org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
				() -> new SqlClient("jdbc:sqlite::memory:", null, null, Duration.ZERO, 5));
	}

	private static void createSchemaAndRows(String jdbcUrl) throws Exception {
		try (Connection connection = DriverManager.getConnection(jdbcUrl);
				Statement statement = connection.createStatement()) {
			statement.execute("""
					CREATE TABLE map_snapshots (
						snapshot_id TEXT PRIMARY KEY, run_id TEXT NOT NULL, sequence_id INTEGER NOT NULL,
						snapshot_at TEXT NOT NULL, user_count INTEGER NOT NULL)
					""");
			statement.execute("""
					CREATE TABLE map_snapshot_users (
						snapshot_id TEXT NOT NULL, user_id TEXT NOT NULL, account_id INTEGER, callsign TEXT,
						is_traffic BOOLEAN, latitude REAL, longitude REAL, altitude REAL, roll REAL, pitch REAL,
						yaw REAL, linear_velocity_x REAL, linear_velocity_y REAL, linear_velocity_z REAL,
						angular_roll_rate REAL, angular_pitch_rate REAL, angular_yaw_rate REAL, airspeed INTEGER,
						aircraft_id INTEGER, aircraft_name TEXT, livery_aircraft_path TEXT, livery_index INTEGER,
						livery_source_url TEXT, gear_deployed BOOLEAN, accessory_deployed BOOLEAN,
						optional_animated_part_deployed BOOLEAN, user_timestamp TEXT,
						PRIMARY KEY (snapshot_id, user_id))
					""");
			statement.execute("""
					CREATE TABLE chat_snapshots (
						snapshot_id TEXT PRIMARY KEY, run_id TEXT NOT NULL, sequence_id INTEGER NOT NULL,
						snapshot_at TEXT NOT NULL, last_message_id INTEGER NOT NULL, message_count INTEGER NOT NULL)
					""");
			statement.execute(
					"""
							CREATE TABLE chat_snapshot_messages (
								chat_snapshot_id TEXT NOT NULL, message_ordinal INTEGER NOT NULL,
								message TEXT, callsign TEXT, user_id TEXT, account_id INTEGER, style TEXT, payload TEXT NOT NULL,
								PRIMARY KEY (chat_snapshot_id, message_ordinal))
							""");
		}

		try (Connection connection = DriverManager.getConnection(jdbcUrl)) {
			try (PreparedStatement statement = connection.prepareStatement(
					"INSERT INTO map_snapshots VALUES (?, ?, ?, ?, ?)")) {
				statement.setString(1, "map-1");
				statement.setString(2, "run-1");
				statement.setLong(3, 10);
				statement.setString(4, "2026-12-20T14:02:12Z");
				statement.setInt(5, 1);
				statement.executeUpdate();
			}
			try (PreparedStatement statement = connection.prepareStatement("""
					INSERT INTO map_snapshot_users VALUES (
						?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					""")) {
				statement.setString(1, "map-1");
				statement.setString(2, "player-42");
				statement.setInt(3, 123);
				statement.setString(4, "EAGLE1");
				statement.setInt(5, 0);
				statement.setDouble(6, 37.62);
				statement.setDouble(7, -122.38);
				statement.setDouble(8, 1200.0);
				statement.setDouble(9, 0.01);
				statement.setDouble(10, 0.02);
				statement.setDouble(11, 1.57);
				statement.setDouble(12, 120.0);
				statement.setDouble(13, 0.0);
				statement.setDouble(14, 0.0);
				statement.setDouble(15, 0.0);
				statement.setDouble(16, 0.0);
				statement.setDouble(17, 0.01);
				statement.setInt(18, 120);
				statement.setInt(19, 5);
				statement.setString(20, "F-16");
				statement.setString(21, "/aircraft/f16");
				statement.setInt(22, 2);
				statement.setString(23, "https://example.test/livery.png");
				statement.setInt(24, 1);
				statement.setInt(25, 0);
				statement.setInt(26, 1);
				statement.setString(27, "2026-12-20T14:02:12Z");
				statement.executeUpdate();
			}
			try (PreparedStatement statement = connection.prepareStatement(
					"INSERT INTO chat_snapshots VALUES (?, ?, ?, ?, ?, ?)")) {
				statement.setString(1, "chat-1");
				statement.setString(2, "run-1");
				statement.setLong(3, 11);
				statement.setString(4, "2026-12-20T14:02:13Z");
				statement.setLong(5, 18);
				statement.setInt(6, 1);
				statement.executeUpdate();
			}
			try (PreparedStatement statement = connection.prepareStatement(
					"INSERT INTO chat_snapshot_messages VALUES (?, ?, ?, ?, ?, ?, ?, ?)")) {
				statement.setString(1, "chat-1");
				statement.setInt(2, 0);
				statement.setString(3, "hello + world");
				statement.setString(4, "EAGLE1");
				statement.setString(5, "player-42");
				statement.setInt(6, 123);
				statement.setString(7, "message");
				statement.setString(8,
						"{\"msg\":\"hello%20%2B%20world\",\"cs\":\"EAGLE1\",\"uid\":\"player-42\","
								+ "\"acid\":123,\"rs\":\"message\"}");
				statement.executeUpdate();
			}
		}
	}
}
