# SQL client and service

The SQL input adapter reads the latest JConsole-shaped map and chat snapshots
using standard JDBC. SQLite and PostgreSQL drivers are bundled. The adapter
does not create or alter tables; the source database must already contain the
tables below. Grant the configured database user read access only.

Select the adapter with `CLIENT=SQL`. Configure its connection with:

| Environment variable | Required | Default | Description |
| --- | --- | --- | --- |
| `CLIENT_SQL_JDBC_URL` | Yes | — | JDBC URL, such as `jdbc:sqlite:./jconsole.db` or `jdbc:postgresql://localhost:5432/jconsole` |
| `CLIENT_SQL_USERNAME` | No | — | Database username |
| `CLIENT_SQL_PASSWORD` | No | — | Database password |
| `CLIENT_SQL_POLL_INTERVAL` | No | `PT5S` | ISO-8601 interval for input polling |
| `CLIENT_SQL_QUERY_TIMEOUT_SECONDS` | No | `10` | Timeout applied to each SQL query |

The client supports both `fetch()` and a polling `updates()` stream. Each read
loads the most recent map snapshot and most recent chat snapshot independently;
the core suppresses repeated identical combined payloads.

## Required tables

Identifiers and column names are fixed in this initial adapter. `UUID` means a
UUID value (text is suitable for SQLite). To keep SQLite ordering chronological,
timestamps stored as text should use UTC `Z` and fixed nine-digit fractional
seconds, for example `2026-12-20T14:02:12.000000000Z`. PostgreSQL readers may
also use native UUID and timestamp columns.

### `map_snapshots`

One header row per complete map state. The latest row is selected by
`snapshot_at`, then `sequence_id`, then `snapshot_id`, descending.

```text
snapshot_id UUID PRIMARY KEY
run_id UUID NOT NULL
sequence_id BIGINT NOT NULL
snapshot_at TIMESTAMP_TZ NOT NULL
user_count INTEGER NOT NULL
```

### `map_snapshot_users`

One row per user in a map snapshot. Primary key: `(snapshot_id, user_id)`;
`snapshot_id` references `map_snapshots.snapshot_id`.

```text
snapshot_id UUID NOT NULL
user_id TEXT NOT NULL
account_id INTEGER NULL
callsign TEXT NULL
is_traffic BOOLEAN NULL
latitude DOUBLE NULL
longitude DOUBLE NULL
altitude DOUBLE NULL
roll DOUBLE NULL
pitch DOUBLE NULL
yaw DOUBLE NULL
linear_velocity_x DOUBLE NULL
linear_velocity_y DOUBLE NULL
linear_velocity_z DOUBLE NULL
angular_roll_rate DOUBLE NULL
angular_pitch_rate DOUBLE NULL
angular_yaw_rate DOUBLE NULL
airspeed INTEGER NULL
aircraft_id INTEGER NULL
aircraft_name TEXT NULL
livery_aircraft_path TEXT NULL
livery_index INTEGER NULL
livery_source_url TEXT NULL
gear_deployed BOOLEAN NULL
accessory_deployed BOOLEAN NULL
optional_animated_part_deployed BOOLEAN NULL
user_timestamp TIMESTAMP_TZ NULL
```

For `GeoPose` and `Twist`, their component columns must be either all populated
or all null. `user_count` must match the number of child user rows. A snapshot
with zero users is represented by its header row and no child rows.

### `chat_snapshots`

One header row per received GeoFS chat batch. Empty batches are valid and can
advance `last_message_id` without child rows.

```text
snapshot_id UUID PRIMARY KEY
run_id UUID NOT NULL
sequence_id BIGINT NOT NULL
snapshot_at TIMESTAMP_TZ NOT NULL
last_message_id BIGINT NOT NULL
message_count INTEGER NOT NULL
```

### `chat_snapshot_messages`

One row per message in that batch. Primary key:
`(chat_snapshot_id, message_ordinal)`; `chat_snapshot_id` references
`chat_snapshots.snapshot_id`. `payload` contains the original GeoFS message
object as JSON text, preserving fields not currently mapped by JConsole.

```text
chat_snapshot_id UUID NOT NULL
message_ordinal INTEGER NOT NULL
message TEXT NULL
callsign TEXT NULL
user_id TEXT NULL
account_id INTEGER NULL
style TEXT NULL
payload TEXT NOT NULL
```

`message_count` must match the number of child message rows. The SQL service
creates these tables with `TEXT` for timestamps and `payload`, keeping its DDL
portable across SQLite and PostgreSQL. Consumers can cast the payload text to
`JSONB` in PostgreSQL queries when desired.

## SQL output service

Select the output adapter with `SERVICE=SQL`. It creates the tables and indexes
above if absent, then writes map and chat component changes transactionally.
Configuration:

| Environment variable | Required | Default | Description |
| --- | --- | --- | --- |
| `SERVICE_SQL_JDBC_URL` | Yes | — | JDBC URL for SQLite or PostgreSQL |
| `SERVICE_SQL_USERNAME` | No | — | Database username |
| `SERVICE_SQL_PASSWORD` | No | — | Database password |
| `SERVICE_SQL_MODE` | No | `HISTORY` | `HISTORY` appends distinct component changes; `LATEST` replaces the current map/chat component rows |
| `SERVICE_SQL_QUERY_TIMEOUT_SECONDS` | No | `10` | Timeout applied to SQL statements |

`HISTORY` records state changes observed by JConsole, not periodic samples.
Unchanged map state is not written again just because chat changed, and vice
versa. `LATEST` keeps only the newest stored map and chat component. The service
does not prune history or support custom table/query mappings in this initial
version.
