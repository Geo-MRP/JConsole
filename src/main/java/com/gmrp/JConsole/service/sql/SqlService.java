/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.sql;

import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.model.Aircraft;
import com.gmrp.JConsole.model.AircraftState;
import com.gmrp.JConsole.model.AngularVelocity;
import com.gmrp.JConsole.model.ChatMessage;
import com.gmrp.JConsole.model.ChatSnapshot;
import com.gmrp.JConsole.model.Coordinates;
import com.gmrp.JConsole.model.GameSnapshot;
import com.gmrp.JConsole.model.GeoPose;
import com.gmrp.JConsole.model.LinearVelocity;
import com.gmrp.JConsole.model.Livery;
import com.gmrp.JConsole.model.MapSnapshot;
import com.gmrp.JConsole.model.Orientation;
import com.gmrp.JConsole.model.Position;
import com.gmrp.JConsole.model.Twist;
import com.gmrp.JConsole.model.User;
import com.gmrp.JConsole.service.Service;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** Persists normalized map and chat snapshot components through JDBC. */
public class SqlService implements Service {
	private static final Logger LOGGER = LoggerFactory.getLogger(SqlService.class);
	private static final DateTimeFormatter TIMESTAMP_FORMATTER = new DateTimeFormatterBuilder()
			.appendInstant(9)
			.toFormatter();

	private static final String CREATE_MAP_SNAPSHOTS = """
			CREATE TABLE IF NOT EXISTS map_snapshots (
				snapshot_id TEXT PRIMARY KEY,
				run_id TEXT NOT NULL,
				sequence_id BIGINT NOT NULL,
				snapshot_at TEXT NOT NULL,
				user_count INTEGER NOT NULL,
				UNIQUE (run_id, sequence_id))
			""";
	private static final String CREATE_MAP_SNAPSHOT_USERS = """
			CREATE TABLE IF NOT EXISTS map_snapshot_users (
				snapshot_id TEXT NOT NULL REFERENCES map_snapshots(snapshot_id) ON DELETE CASCADE,
				user_id TEXT NOT NULL,
				account_id INTEGER,
				callsign TEXT,
				is_traffic BOOLEAN,
				latitude DOUBLE PRECISION,
				longitude DOUBLE PRECISION,
				altitude DOUBLE PRECISION,
				roll DOUBLE PRECISION,
				pitch DOUBLE PRECISION,
				yaw DOUBLE PRECISION,
				linear_velocity_x DOUBLE PRECISION,
				linear_velocity_y DOUBLE PRECISION,
				linear_velocity_z DOUBLE PRECISION,
				angular_roll_rate DOUBLE PRECISION,
				angular_pitch_rate DOUBLE PRECISION,
				angular_yaw_rate DOUBLE PRECISION,
				airspeed INTEGER,
				aircraft_id INTEGER,
				aircraft_name TEXT,
				livery_aircraft_path TEXT,
				livery_index INTEGER,
				livery_source_url TEXT,
				gear_deployed BOOLEAN,
				accessory_deployed BOOLEAN,
				optional_animated_part_deployed BOOLEAN,
				user_timestamp TEXT,
				PRIMARY KEY (snapshot_id, user_id))
			""";
	private static final String CREATE_CHAT_SNAPSHOTS = """
			CREATE TABLE IF NOT EXISTS chat_snapshots (
				snapshot_id TEXT PRIMARY KEY,
				run_id TEXT NOT NULL,
				sequence_id BIGINT NOT NULL,
				snapshot_at TEXT NOT NULL,
				last_message_id BIGINT NOT NULL,
				message_count INTEGER NOT NULL,
				UNIQUE (run_id, sequence_id))
			""";
	private static final String CREATE_CHAT_SNAPSHOT_MESSAGES = """
			CREATE TABLE IF NOT EXISTS chat_snapshot_messages (
				chat_snapshot_id TEXT NOT NULL REFERENCES chat_snapshots(snapshot_id) ON DELETE CASCADE,
				message_ordinal INTEGER NOT NULL,
				message TEXT,
				callsign TEXT,
				user_id TEXT,
				account_id INTEGER,
				style TEXT,
				payload TEXT NOT NULL,
				PRIMARY KEY (chat_snapshot_id, message_ordinal))
			""";
	private static final String CREATE_MAP_LATEST_INDEX = """
			CREATE INDEX IF NOT EXISTS idx_map_snapshots_latest
			ON map_snapshots (snapshot_at, sequence_id, snapshot_id)
			""";
	private static final String CREATE_CHAT_LATEST_INDEX = """
			CREATE INDEX IF NOT EXISTS idx_chat_snapshots_latest
			ON chat_snapshots (snapshot_at, sequence_id, snapshot_id)
			""";

	private static final String INSERT_MAP_SNAPSHOT = """
			INSERT INTO map_snapshots (snapshot_id, run_id, sequence_id, snapshot_at, user_count)
			VALUES (?, ?, ?, ?, ?)
			""";
	private static final String INSERT_MAP_USER = """
			INSERT INTO map_snapshot_users (
				snapshot_id, user_id, account_id, callsign, is_traffic,
				latitude, longitude, altitude, roll, pitch, yaw,
				linear_velocity_x, linear_velocity_y, linear_velocity_z,
				angular_roll_rate, angular_pitch_rate, angular_yaw_rate,
				airspeed, aircraft_id, aircraft_name,
				livery_aircraft_path, livery_index, livery_source_url,
				gear_deployed, accessory_deployed, optional_animated_part_deployed,
				user_timestamp)
			VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
			""";
	private static final String INSERT_CHAT_SNAPSHOT = """
			INSERT INTO chat_snapshots (
				snapshot_id, run_id, sequence_id, snapshot_at, last_message_id, message_count)
			VALUES (?, ?, ?, ?, ?, ?)
			""";
	private static final String INSERT_CHAT_MESSAGE = """
			INSERT INTO chat_snapshot_messages (
				chat_snapshot_id, message_ordinal, message, callsign, user_id, account_id, style, payload)
			VALUES (?, ?, ?, ?, ?, ?, ?, ?)
			""";
	private static final String DELETE_MAP_USERS = "DELETE FROM map_snapshot_users";
	private static final String DELETE_MAP_SNAPSHOTS = "DELETE FROM map_snapshots";
	private static final String DELETE_CHAT_MESSAGES = "DELETE FROM chat_snapshot_messages";
	private static final String DELETE_CHAT_SNAPSHOTS = "DELETE FROM chat_snapshots";

	private final String jdbcUrl;
	private final Properties connectionProperties;
	private final SqlStorageMode storageMode;
	private final int queryTimeoutSeconds;
	private final String runId = UUID.randomUUID().toString();
	private final AtomicBoolean connected = new AtomicBoolean();
	private final AtomicBoolean closed = new AtomicBoolean();
	private Disposable subscription;
	private MapSnapshot lastMapSnapshot;
	private ChatSnapshot lastChatSnapshot;

	public SqlService(String jdbcUrl, String username, String password, SqlStorageMode storageMode,
			int queryTimeoutSeconds) {
		this.jdbcUrl = requireJdbcUrl(jdbcUrl);
		this.storageMode = Objects.requireNonNull(storageMode);
		if (queryTimeoutSeconds < 1) {
			throw new IllegalArgumentException("Query timeout must be at least one second");
		}
		this.queryTimeoutSeconds = queryTimeoutSeconds;
		connectionProperties = new Properties();
		if (username != null) {
			connectionProperties.setProperty("user", username);
		}
		if (password != null) {
			connectionProperties.setProperty("password", password);
		}
	}

	@Override
	public Map<String, String> subscriberMeta() {
		return Map.of("transport", "sql");
	}

	@Override
	public synchronized void connect(
			Flowable<DataEnvelope> updates,
			Map<String, String> subscriberMeta,
			Function<Map<String, String>, DataEnvelope> pullData) {
		Objects.requireNonNull(updates);
		if (closed.get()) {
			throw new IllegalStateException("SQL service is closed");
		}
		if (connected.get()) {
			throw new IllegalStateException("SQL service is already connected");
		}
		initializeSchema();
		connected.set(true);
		subscription = updates
				.observeOn(Schedulers.io())
				.subscribe(this::persistSafely, error -> LOGGER.error("SQL input update stream failed", error));
	}

	@Override
	public synchronized void close() {
		closed.set(true);
		if (subscription != null) {
			subscription.dispose();
			subscription = null;
		}
	}

	private void initializeSchema() {
		try (Connection connection = openConnection(); Statement statement = connection.createStatement()) {
			connection.setAutoCommit(false);
			executeDdl(statement, CREATE_MAP_SNAPSHOTS);
			executeDdl(statement, CREATE_MAP_SNAPSHOT_USERS);
			executeDdl(statement, CREATE_CHAT_SNAPSHOTS);
			executeDdl(statement, CREATE_CHAT_SNAPSHOT_MESSAGES);
			executeDdl(statement, CREATE_MAP_LATEST_INDEX);
			executeDdl(statement, CREATE_CHAT_LATEST_INDEX);
			connection.commit();
		} catch (SQLException error) {
			throw new IllegalStateException("Could not initialize SQL snapshot schema", error);
		}
	}

	private void executeDdl(Statement statement, String sql) throws SQLException {
		statement.setQueryTimeout(queryTimeoutSeconds);
		statement.execute(sql);
	}

	private void persistSafely(DataEnvelope envelope) {
		if (closed.get()) {
			return;
		}
		try {
			persist(envelope);
		} catch (SQLException | RuntimeException error) {
			LOGGER.error("Could not persist SQL snapshot; a later update will retry current state", error);
		}
	}

	private synchronized void persist(DataEnvelope envelope) throws SQLException {
		Object payload = Objects.requireNonNull(envelope).getPayload();
		if (!(payload instanceof GameSnapshot snapshot)) {
			throw new IllegalArgumentException("SQL service requires a GameSnapshot payload");
		}
		boolean mapChanged = !snapshot.map().equals(lastMapSnapshot);
		boolean chatChanged = !snapshot.chat().equals(lastChatSnapshot);
		if (!mapChanged && !chatChanged) {
			return;
		}

		try (Connection connection = openConnection()) {
			connection.setAutoCommit(false);
			try {
				if (mapChanged) {
					if (storageMode == SqlStorageMode.LATEST) {
						deleteRows(connection, DELETE_MAP_USERS);
						deleteRows(connection, DELETE_MAP_SNAPSHOTS);
					}
					insertMapSnapshot(connection, envelope, snapshot.map());
				}
				if (chatChanged) {
					if (storageMode == SqlStorageMode.LATEST) {
						deleteRows(connection, DELETE_CHAT_MESSAGES);
						deleteRows(connection, DELETE_CHAT_SNAPSHOTS);
					}
					insertChatSnapshot(connection, envelope, snapshot.chat());
				}
				connection.commit();
				if (mapChanged) {
					lastMapSnapshot = snapshot.map();
				}
				if (chatChanged) {
					lastChatSnapshot = snapshot.chat();
				}
			} catch (SQLException | RuntimeException error) {
				rollback(connection, error);
				throw error;
			}
		}
	}

	private void insertMapSnapshot(Connection connection, DataEnvelope envelope, MapSnapshot snapshot)
			throws SQLException {
		String snapshotId = UUID.randomUUID().toString();
		try (PreparedStatement statement = prepare(connection, INSERT_MAP_SNAPSHOT)) {
			statement.setString(1, snapshotId);
			statement.setString(2, runId);
			statement.setLong(3, envelope.getSequenceId());
			statement.setString(4, formatInstant(envelope.getTimestamp()));
			statement.setInt(5, snapshot.count());
			statement.executeUpdate();
		}
		try (PreparedStatement statement = prepare(connection, INSERT_MAP_USER)) {
			for (User user : snapshot.users()) {
				bindUser(statement, snapshotId, user);
				statement.addBatch();
			}
			if (!snapshot.users().isEmpty()) {
				statement.executeBatch();
			}
		}
	}

	private void insertChatSnapshot(Connection connection, DataEnvelope envelope, ChatSnapshot snapshot)
			throws SQLException {
		String snapshotId = UUID.randomUUID().toString();
		try (PreparedStatement statement = prepare(connection, INSERT_CHAT_SNAPSHOT)) {
			statement.setString(1, snapshotId);
			statement.setString(2, runId);
			statement.setLong(3, envelope.getSequenceId());
			statement.setString(4, formatInstant(envelope.getTimestamp()));
			statement.setLong(5, snapshot.lastMessageId());
			statement.setInt(6, snapshot.messages().size());
			statement.executeUpdate();
		}
		try (PreparedStatement statement = prepare(connection, INSERT_CHAT_MESSAGE)) {
			for (int ordinal = 0; ordinal < snapshot.messages().size(); ordinal++) {
				bindChatMessage(statement, snapshotId, ordinal, snapshot.messages().get(ordinal));
				statement.addBatch();
			}
			if (!snapshot.messages().isEmpty()) {
				statement.executeBatch();
			}
		}
	}

	private void bindUser(PreparedStatement statement, String snapshotId, User user) throws SQLException {
		Objects.requireNonNull(user, "Map snapshot contains a null user");
		GeoPose geoPose = user.geoPose();
		Position position = geoPose == null ? null : geoPose.position();
		Coordinates coordinates = position == null ? null : position.coordinates();
		Orientation orientation = geoPose == null ? null : geoPose.orientation();
		Twist twist = user.twist();
		LinearVelocity linear = twist == null ? null : twist.linearVelocity();
		AngularVelocity angular = twist == null ? null : twist.angularVelocity();
		if (geoPose != null && (position == null || coordinates == null || orientation == null)) {
			throw new IllegalArgumentException("SQL schema requires a complete GeoPose or null");
		}
		if (twist != null && (linear == null || angular == null)) {
			throw new IllegalArgumentException("SQL schema requires a complete Twist or null");
		}

		Aircraft aircraft = user.aircraft();
		Livery livery = aircraft == null ? null : aircraft.livery();
		AircraftState state = aircraft == null ? null : aircraft.state();
		int index = 1;
		statement.setString(index++, snapshotId);
		setNullableString(statement, index++, user.id());
		setNullableInteger(statement, index++, user.accountId());
		setNullableString(statement, index++, user.callsign());
		setNullableBoolean(statement, index++, user.isTraffic());
		setNullableDouble(statement, index++, coordinates == null ? null : coordinates.latitude());
		setNullableDouble(statement, index++, coordinates == null ? null : coordinates.longitude());
		setNullableDouble(statement, index++, position == null ? null : position.altitude());
		setNullableDouble(statement, index++, orientation == null ? null : orientation.roll());
		setNullableDouble(statement, index++, orientation == null ? null : orientation.pitch());
		setNullableDouble(statement, index++, orientation == null ? null : orientation.yaw());
		setNullableDouble(statement, index++, linear == null ? null : linear.x());
		setNullableDouble(statement, index++, linear == null ? null : linear.y());
		setNullableDouble(statement, index++, linear == null ? null : linear.z());
		setNullableDouble(statement, index++, angular == null ? null : angular.rollRate());
		setNullableDouble(statement, index++, angular == null ? null : angular.pitchRate());
		setNullableDouble(statement, index++, angular == null ? null : angular.yawRate());
		setNullableInteger(statement, index++, user.airspeed());
		setNullableInteger(statement, index++, aircraft == null ? null : aircraft.id());
		setNullableString(statement, index++, aircraft == null ? null : aircraft.name());
		setNullableString(statement, index++, livery == null ? null : livery.aircraftPath());
		setNullableInteger(statement, index++, livery == null ? null : livery.liveryIndex());
		setNullableString(statement, index++, livery == null ? null : livery.sourceUrl());
		setNullableBoolean(statement, index++, state == null ? null : state.gearDeployed());
		setNullableBoolean(statement, index++, state == null ? null : state.accessoryDeployed());
		setNullableBoolean(statement, index++, state == null ? null : state.optionalAnimatedPartDeployed());
		setNullableString(statement, index, formatInstant(user.timestamp()));
	}

	private void bindChatMessage(PreparedStatement statement, String snapshotId, int ordinal, ChatMessage message)
			throws SQLException {
		statement.setString(1, snapshotId);
		statement.setInt(2, ordinal);
		setNullableString(statement, 3, message.message());
		setNullableString(statement, 4, message.callsign());
		setNullableString(statement, 5, message.userId());
		setNullableInteger(statement, 6, message.accountId());
		setNullableString(statement, 7, message.style());
		statement.setString(8, message.rawPayloadJson());
	}

	private PreparedStatement prepare(Connection connection, String sql) throws SQLException {
		PreparedStatement statement = connection.prepareStatement(sql);
		statement.setQueryTimeout(queryTimeoutSeconds);
		return statement;
	}

	private void deleteRows(Connection connection, String sql) throws SQLException {
		try (Statement statement = connection.createStatement()) {
			statement.setQueryTimeout(queryTimeoutSeconds);
			statement.executeUpdate(sql);
		}
	}

	private Connection openConnection() throws SQLException {
		return DriverManager.getConnection(jdbcUrl, connectionProperties);
	}

	private static void setNullableString(PreparedStatement statement, int index, String value) throws SQLException {
		if (value == null) {
			statement.setNull(index, Types.VARCHAR);
		} else {
			statement.setString(index, value);
		}
	}

	private static void setNullableInteger(PreparedStatement statement, int index, Integer value) throws SQLException {
		if (value == null) {
			statement.setNull(index, Types.INTEGER);
		} else {
			statement.setInt(index, value);
		}
	}

	private static void setNullableDouble(PreparedStatement statement, int index, Double value) throws SQLException {
		if (value == null) {
			statement.setNull(index, Types.DOUBLE);
		} else {
			statement.setDouble(index, value);
		}
	}

	private static void setNullableBoolean(PreparedStatement statement, int index, Boolean value) throws SQLException {
		if (value == null) {
			statement.setNull(index, Types.BOOLEAN);
		} else {
			statement.setBoolean(index, value);
		}
	}

	private static String formatInstant(Instant instant) {
		return instant == null ? null : TIMESTAMP_FORMATTER.format(instant);
	}

	private static void rollback(Connection connection, Exception originalError) {
		try {
			connection.rollback();
		} catch (SQLException rollbackError) {
			originalError.addSuppressed(rollbackError);
		}
	}

	private static String requireJdbcUrl(String jdbcUrl) {
		Objects.requireNonNull(jdbcUrl);
		if (jdbcUrl.isBlank() || !jdbcUrl.startsWith("jdbc:")) {
			throw new IllegalArgumentException("JDBC URL must start with jdbc:");
		}
		return jdbcUrl;
	}
}
