/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.sql;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.InputUpdate;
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
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Reads the latest normalized map and chat snapshots through JDBC. */
public class SqlClient implements Client {
	private static final Logger LOGGER = LoggerFactory.getLogger(SqlClient.class);

	private static final String LATEST_MAP_SQL = """
			SELECT snapshot_id, run_id, sequence_id, snapshot_at, user_count
			FROM map_snapshots
			ORDER BY snapshot_at DESC, sequence_id DESC, snapshot_id DESC
			LIMIT 1
			""";
	private static final String MAP_USERS_SQL = """
			SELECT user_id, account_id, callsign, is_traffic,
				latitude, longitude, altitude, roll, pitch, yaw,
				linear_velocity_x, linear_velocity_y, linear_velocity_z,
				angular_roll_rate, angular_pitch_rate, angular_yaw_rate,
				airspeed, aircraft_id, aircraft_name,
				livery_aircraft_path, livery_index, livery_source_url,
				gear_deployed, accessory_deployed, optional_animated_part_deployed,
				user_timestamp
			FROM map_snapshot_users
			WHERE snapshot_id = ?
			ORDER BY user_id
			""";
	private static final String LATEST_CHAT_SQL = """
			SELECT snapshot_id, run_id, sequence_id, snapshot_at, last_message_id, message_count
			FROM chat_snapshots
			ORDER BY snapshot_at DESC, sequence_id DESC, snapshot_id DESC
			LIMIT 1
			""";
	private static final String CHAT_MESSAGES_SQL = """
			SELECT message, callsign, user_id, account_id, style, payload
			FROM chat_snapshot_messages
			WHERE chat_snapshot_id = ?
			ORDER BY message_ordinal
			""";

	private final String jdbcUrl;
	private final Properties connectionProperties;
	private final Duration pollInterval;
	private final int queryTimeoutSeconds;
	private final AtomicBoolean closed = new AtomicBoolean();
	private final AtomicInteger activeStreams = new AtomicInteger();

	public SqlClient(String jdbcUrl, String username, String password, Duration pollInterval, int queryTimeoutSeconds) {
		this.jdbcUrl = requireJdbcUrl(jdbcUrl);
		this.pollInterval = requirePollInterval(pollInterval);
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
	public Flowable<InputUpdate> updates() {
		return Flowable.defer(() -> {
			if (closed.get()) {
				return Flowable.empty();
			}
			activeStreams.incrementAndGet();
			return Flowable.interval(0, pollInterval.toMillis(), TimeUnit.MILLISECONDS)
					.takeWhile(ignored -> !closed.get())
					.concatMap(tick -> fetch(Map.of()).toFlowable()
							.onErrorResumeNext(error -> {
								LOGGER.warn("SQL input poll failed; will retry ({})", error.getClass().getSimpleName());
								return Flowable.empty();
							}))
					.doFinally(activeStreams::decrementAndGet);
		});
	}

	@Override
	public Single<InputUpdate> fetch(Map<String, String> callerMeta) {
		Objects.requireNonNull(callerMeta);
		return Single.fromCallable(() -> {
			if (closed.get()) {
				throw new IllegalStateException("SQL client is closed");
			}
			return readSnapshot();
		}).subscribeOn(Schedulers.io());
	}

	@Override
	public boolean hasActiveUpdateStream() {
		return activeStreams.get() > 0;
	}

	@Override
	public boolean supportsFetch() {
		return true;
	}

	@Override
	public void close() {
		closed.set(true);
	}

	private InputUpdate readSnapshot() throws SQLException {
		try (Connection connection = DriverManager.getConnection(jdbcUrl, connectionProperties)) {
			connection.setAutoCommit(false);
			try {
				LoadedMap map = readMapSnapshot(connection);
				LoadedChat chat = readChatSnapshot(connection);
				connection.commit();
				Map<String, String> metadata = new LinkedHashMap<>();
				metadata.put("transport", "sql");
				metadata.put("mapSnapshotId", map.snapshotId());
				metadata.put("chatSnapshotId", chat.snapshotId());
				return new InputUpdate(new DataEnvelope(new GameSnapshot(map.snapshot(), chat.snapshot())), metadata);
			} catch (SQLException | RuntimeException error) {
				rollback(connection, error);
				throw error;
			}
		}
	}

	private LoadedMap readMapSnapshot(Connection connection) throws SQLException {
		String snapshotId;
		int expectedCount;
		try (PreparedStatement statement = prepare(connection, LATEST_MAP_SQL);
				ResultSet result = statement.executeQuery()) {
			if (!result.next()) {
				throw new SQLException("No map snapshot is available");
			}
			snapshotId = requiredString(result, "snapshot_id");
			requiredString(result, "run_id");
			result.getLong("sequence_id");
			parseInstant(requiredString(result, "snapshot_at"));
			expectedCount = result.getInt("user_count");
			if (result.wasNull() || expectedCount < 0) {
				throw new SQLException("Map snapshot has an invalid user_count");
			}
		}

		List<User> users = new ArrayList<>();
		try (PreparedStatement statement = prepare(connection, MAP_USERS_SQL)) {
			statement.setString(1, snapshotId);
			try (ResultSet result = statement.executeQuery()) {
				while (result.next()) {
					users.add(readUser(result));
				}
			}
		}
		if (users.size() != expectedCount) {
			throw new SQLException("Map snapshot user_count does not match its user rows");
		}
		return new LoadedMap(snapshotId, new MapSnapshot(users));
	}

	private LoadedChat readChatSnapshot(Connection connection) throws SQLException {
		String snapshotId;
		long lastMessageId;
		int expectedCount;
		try (PreparedStatement statement = prepare(connection, LATEST_CHAT_SQL);
				ResultSet result = statement.executeQuery()) {
			if (!result.next()) {
				throw new SQLException("No chat snapshot is available");
			}
			snapshotId = requiredString(result, "snapshot_id");
			requiredString(result, "run_id");
			result.getLong("sequence_id");
			parseInstant(requiredString(result, "snapshot_at"));
			lastMessageId = result.getLong("last_message_id");
			if (result.wasNull()) {
				throw new SQLException("Chat snapshot has no last_message_id");
			}
			expectedCount = result.getInt("message_count");
			if (result.wasNull() || expectedCount < 0) {
				throw new SQLException("Chat snapshot has an invalid message_count");
			}
		}

		List<ChatMessage> messages = new ArrayList<>();
		try (PreparedStatement statement = prepare(connection, CHAT_MESSAGES_SQL)) {
			statement.setString(1, snapshotId);
			try (ResultSet result = statement.executeQuery()) {
				while (result.next()) {
					String payload = requiredString(result, "payload");
					messages.add(new ChatMessage(
							result.getString("message"),
							result.getString("callsign"),
							result.getString("user_id"),
							getNullableInteger(result, "account_id"),
							result.getString("style"),
							payload));
				}
			}
		}
		if (messages.size() != expectedCount) {
			throw new SQLException("Chat snapshot message_count does not match its message rows");
		}
		return new LoadedChat(snapshotId, new ChatSnapshot(messages, lastMessageId));
	}

	private User readUser(ResultSet result) throws SQLException {
		String userId = requiredString(result, "user_id");
		GeoPose geoPose = readGeoPose(result);
		Twist twist = readTwist(result);
		Livery livery = readLivery(result);
		AircraftState state = new AircraftState(
				getNullableBoolean(result, "gear_deployed"),
				getNullableBoolean(result, "accessory_deployed"),
				getNullableBoolean(result, "optional_animated_part_deployed"));
		Aircraft aircraft = new Aircraft(
				getNullableInteger(result, "aircraft_id"),
				result.getString("aircraft_name"),
				livery,
				state);
		return new User(
				userId,
				getNullableInteger(result, "account_id"),
				result.getString("callsign"),
				getNullableBoolean(result, "is_traffic"),
				geoPose,
				twist,
				getNullableInteger(result, "airspeed"),
				aircraft,
				nullableInstant(result, "user_timestamp"));
	}

	private GeoPose readGeoPose(ResultSet result) throws SQLException {
		Double latitude = getNullableDouble(result, "latitude");
		Double longitude = getNullableDouble(result, "longitude");
		Double altitude = getNullableDouble(result, "altitude");
		Double roll = getNullableDouble(result, "roll");
		Double pitch = getNullableDouble(result, "pitch");
		Double yaw = getNullableDouble(result, "yaw");
		if (allNull(latitude, longitude, altitude, roll, pitch, yaw)) {
			return null;
		}
		requireComplete("GeoPose", latitude, longitude, altitude, roll, pitch, yaw);
		return new GeoPose(
				new Position(new Coordinates(latitude, longitude), altitude),
				new Orientation(roll, pitch, yaw));
	}

	private Twist readTwist(ResultSet result) throws SQLException {
		Double linearX = getNullableDouble(result, "linear_velocity_x");
		Double linearY = getNullableDouble(result, "linear_velocity_y");
		Double linearZ = getNullableDouble(result, "linear_velocity_z");
		Double rollRate = getNullableDouble(result, "angular_roll_rate");
		Double pitchRate = getNullableDouble(result, "angular_pitch_rate");
		Double yawRate = getNullableDouble(result, "angular_yaw_rate");
		if (allNull(linearX, linearY, linearZ, rollRate, pitchRate, yawRate)) {
			return null;
		}
		requireComplete("Twist", linearX, linearY, linearZ, rollRate, pitchRate, yawRate);
		return new Twist(
				new LinearVelocity(linearX, linearY, linearZ),
				new AngularVelocity(rollRate, pitchRate, yawRate));
	}

	private Livery readLivery(ResultSet result) throws SQLException {
		String aircraftPath = result.getString("livery_aircraft_path");
		Integer liveryIndex = getNullableInteger(result, "livery_index");
		String sourceUrl = result.getString("livery_source_url");
		if (aircraftPath == null && liveryIndex == null && sourceUrl == null) {
			return null;
		}
		return new Livery(aircraftPath, liveryIndex, sourceUrl);
	}

	private PreparedStatement prepare(Connection connection, String sql) throws SQLException {
		PreparedStatement statement = connection.prepareStatement(sql);
		statement.setQueryTimeout(queryTimeoutSeconds);
		return statement;
	}

	private static Integer getNullableInteger(ResultSet result, String column) throws SQLException {
		int value = result.getInt(column);
		return result.wasNull() ? null : value;
	}

	private static Double getNullableDouble(ResultSet result, String column) throws SQLException {
		double value = result.getDouble(column);
		return result.wasNull() ? null : value;
	}

	private static Boolean getNullableBoolean(ResultSet result, String column) throws SQLException {
		boolean value = result.getBoolean(column);
		return result.wasNull() ? null : value;
	}

	private static Instant nullableInstant(ResultSet result, String column) throws SQLException {
		String value = result.getString(column);
		return value == null ? null : parseInstant(value);
	}

	private static Instant parseInstant(String value) throws SQLException {
		String normalized = value.replace(' ', 'T');
		try {
			return Instant.parse(normalized);
		} catch (DateTimeParseException ignored) {
			try {
				return OffsetDateTime.parse(normalized).toInstant();
			} catch (DateTimeParseException offsetError) {
				try {
					return LocalDateTime.parse(normalized).toInstant(ZoneOffset.UTC);
				} catch (DateTimeParseException localError) {
					throw new SQLException("Invalid ISO-8601 timestamp: " + value, localError);
				}
			}
		}
	}

	private static String requiredString(ResultSet result, String column) throws SQLException {
		String value = result.getString(column);
		if (value == null || value.isBlank()) {
			throw new SQLException("Required SQL column is empty: " + column);
		}
		return value;
	}

	private static boolean allNull(Object... values) {
		for (Object value : values) {
			if (value != null) {
				return false;
			}
		}
		return true;
	}

	private static void requireComplete(String field, Object... values) throws SQLException {
		for (Object value : values) {
			if (value == null) {
				throw new SQLException(field + " columns must be either all populated or all null");
			}
		}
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

	private static Duration requirePollInterval(Duration pollInterval) {
		Objects.requireNonNull(pollInterval);
		if (pollInterval.isNegative() || pollInterval.isZero() || pollInterval.toMillis() == 0) {
			throw new IllegalArgumentException("Poll interval must be at least one millisecond");
		}
		return pollInterval;
	}

	private record LoadedMap(String snapshotId, MapSnapshot snapshot) {
	}

	private record LoadedChat(String snapshotId, ChatSnapshot snapshot) {
	}
}
