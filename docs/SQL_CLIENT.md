# SQL client and service

JConsole has two JDBC adapters that share a fixed relational schema:

- **SQL client (input):** reads the latest map and chat snapshots from an
  existing database.
- **SQL service (output):** writes snapshots to a database and creates the
  required tables and indexes if absent.

Both use standard JDBC and include SQLite and PostgreSQL drivers. Table names
and columns are fixed in this initial version; arbitrary queries or external
table mappings are not supported. Use a read-only database account for the
client and a database account with create/write permissions for the service.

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
it does not replay the history. The polling stream performs an immediate read,
then repeats at `CLIENT_SQL_POLL_INTERVAL`. It reads both components each time;
the core suppresses repeated identical combined payloads. A client poll error
is logged and the stream retries on the next interval. Direct `fetch()` reports
the error to its caller.

## Quick setup

For example, to read GeoFS over HTTP and write distinct changes to PostgreSQL:

```sh
CLIENT=HTTP
SERVICE=SQL
SERVICE_SQL_JDBC_URL=jdbc:postgresql://localhost:5432/jconsole
SERVICE_SQL_USERNAME=jconsole_writer
SERVICE_SQL_PASSWORD="${DB_PASSWORD}"
SERVICE_SQL_MODE=HISTORY
```

Supply `DB_PASSWORD` through the process environment or a secret manager; do
not store credentials in the repository. The HTTP client also requires its own
`CLIENT_HTTP_*` settings. For a local
SQLite database, set the output URL to `jdbc:sqlite:./data/jconsole.db`; the
database file is created by the SQLite driver (the parent directory must
already exist).

To read from that same PostgreSQL schema and serve HTTP instead, select
`CLIENT=SQL` and `SERVICE=HTTP`, then configure `CLIENT_SQL_JDBC_URL` and the
HTTP service/client settings required by the chosen adapters. Do not commit
database passwords to source control.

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

### Storage behavior

The service receives the wrapper's ordered stream of distinct `GameSnapshot`s.
It compares map and chat components independently and writes only the component
that changed. Parent and child rows for an update are written in one transaction.
The service stores the envelope timestamp and sequence ID; each process run has
its own `run_id`.

- **`HISTORY`** (default) appends each distinct component change delivered to
  the SQL service. This is change-based snapshot history, not periodic sampling
  and not a durable event log. JConsole's dispatcher is bounded and may discard
  older pending snapshots if a slow consumer falls behind.
- **`LATEST`** deletes the previous rows for a changed component and inserts
  its replacement. A map-only change leaves the latest chat rows intact, and a
  chat-only change leaves the map rows intact. This mode is global to the
  database, so use only one writer at a time.

The client orders snapshots by `snapshot_at`, `sequence_id`, then
`snapshot_id`, descending. The service stores UTC timestamps with fixed
nanosecond precision so text ordering is chronological in SQLite as well as
PostgreSQL. Empty map snapshots and empty chat batches have a parent row and a
`user_count`/`message_count` of zero, with no child rows. `last_message_id` is
the GeoFS chat poll cursor; JConsole does not infer a per-message ID.

### Provisioning, failures, and limits

The service uses `CREATE TABLE IF NOT EXISTS`; it does not migrate or repair an
existing incompatible schema. The client never creates tables. Create the
schema by starting the SQL service once, or provision the documented tables
yourself before starting the client. A client read also requires at least one
map snapshot and one chat snapshot; until both exist, `fetch()` fails and the
polling stream logs the error and retries on its next interval.

Each write is transactional. On a write error, the service logs it and leaves
its component cache unchanged, so a later input update will retry the then-
current component state. There is no durable retry queue; if no later update
arrives, the failed write is not retried. SQL errors are logged locally and are
not returned to GeoFS or to a caller. The initial implementation does not
support retention/pruning, custom schemas/table names, arbitrary SQL queries,
or periodic sampling.
