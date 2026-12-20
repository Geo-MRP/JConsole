# Core architecture

JConsole's core combines ports-and-adapters with an optional plugin kernel.
`Client` and `Service` are protocol-facing ports. Adapters own their sockets,
database connections, polling schedules, and native resources. Input adapters
emit `InputUpdate` values; each value contains a `DataEnvelope` and immutable
source metadata. Output adapters receive envelopes through the reactive update
stream and receive their subscriber metadata separately.

## State and data flow

`Wrapper.putData` is the common ingestion path for push and polled input. It
copies the envelope, runs pre-ingest hooks, suppresses repeated payload and
attribute content, runs enrichment hooks, commits the resulting snapshot, and
then publishes it. `getData` invokes a supported pull input when no stream is
active or the cache has exceeded its configured time-to-live. Pulled data also
goes through `putData`, so filtering and enrichment are consistent.

The cache and change detector are thread-safe. Committed envelopes are frozen;
the core passes defensive copies to plugins, callers, and listeners. Common
collection payloads are copied. Arbitrary domain payload objects should be
immutable, or be created with a payload-copy function, because there is no
general safe way to clone an arbitrary Java object. Non-container attribute
values should also be immutable. Plugins should add derived values to envelope
attributes.

Direct push listeners can register with `subscribe(listener, metadata)` or
`subscribe(id, listener, metadata)`, and remove themselves with
`unsubscribe(id)`. The current snapshot is sent immediately when a listener is
added and a snapshot already exists. `Service` receives its output stream through
the same subscriber registry and dispatch pipeline as direct listeners, plus a
metadata-aware pull handler through `Wrapper.start()`.

Output callbacks run on a single ordered dispatcher, outside the state-pipeline
lock, so slow listeners do not block cache reads or input commits. The queue is
bounded; if it fills, an older pending snapshot dispatch is dropped so the most
recent state can catch up. This is snapshot delivery, not a lossless event log.

## Plugins

`PluginManager` owns plugin registration, ordering, discovery, and lifecycle.
Plugins implement `com.gmrp.JConsole.core.WrapperPlugin`. Register plugins
manually with `Wrapper.registerPlugin` or publish them through Java's
`ServiceLoader`. Discovery happens at startup; it is not hot reload. A plugin
JAR should contain
`META-INF/services/com.gmrp.JConsole.core.WrapperPlugin`, with one implementation
class name per line, and be available on the application's classpath or module
path.

Plugins run in ascending `getOrder()` order. Pipeline hooks execute
synchronously; slow observational work should be submitted to the shared
`ExecutorService` exposed by `CoreContext.executor()`. Hook failures follow
explicit policies: a failed pre-ingest hook rejects the update; a failed
dispatch filter skips delivery to that subscriber; a failed enrichment discards
that plugin's partial changes and continues; and a failed request transform
retains the last successful view. Lifecycle-hook failures are logged and do not
stop other plugins. Failures are passed to other plugins through `onError`, but
an `onError` failure is logged directly to prevent recursive error handling.

The default cache time-to-live is 30 seconds. Configure another value through
the `Wrapper` duration constructor or `WrapperBuilder.withCacheTtl`.

## HTTP adapters and domain API

The HTTP input adapter is `com.gmrp.JConsole.client.http.HttpGmrpClient`. It
fetches map data from the URI supplied in `CLIENT_HTTP_MAP_ENDPOINT` and
continuously polls receive-only chat using the URI in
`CLIENT_HTTP_CHAT_ENDPOINT`. Chat also requires `CLIENT_HTTP_CHAT_ORIGIN`,
`CLIENT_HTTP_CHAT_SESSION_ID`, and numeric `CLIENT_HTTP_CHAT_ACCOUNT_ID`. Both
endpoint values and the other chat settings come from environment variables;
no remote endpoint is embedded in the source. `CLIENT_HTTP_TIMEOUT` and
`CLIENT_HTTP_CHAT_TIMEOUT` are optional ISO-8601 durations and default to ten seconds.
`CLIENT_HTTP_CHAT_POLL_INTERVAL` is an optional ISO-8601 duration that defaults
to 500 milliseconds. The client combines map users and the latest chat batch in
each `GameSnapshot`, keeping chat state separate from its `MapSnapshot`; chat
polling does not replace map state. Chat message wire fields are preserved as
JSON because the remote message schema is not yet stable
in this project. Polling retries transient failures and serializes overlapping
requests to protect cursor state. The wrapper continues to use `CLIENT=HTTP`;
there is no separate chat client mode.

`CLIENT_HTTP_AIRCRAFT_CATALOG_ENDPOINT` is optional and should be an absolute
URI pointing to GeoFS's aircraft loader (for example
`https://www.geo-fs.com/models/aircraft/load.php`). When configured, the client
resolves each distinct aircraft ID with an `id` query parameter and
caches the returned aircraft name. Catalog lookup failures do not block map
updates; aircraft names remain `null` when the endpoint is not configured or a
name cannot be resolved.

The map client converts its wire DTOs into domain `User` records. Unknown map
fields are ignored. String user IDs remain strings; absent or invalid
account/aircraft IDs, aircraft state flags, airspeed, and timestamps remain
`null` rather than being changed to plausible-looking zero values. Coordinates
and velocities are represented by `GeoPose` and `Twist`; timestamps are
represented as `Instant` with nanosecond precision. Livery path, index, and
source URL are retained when available. The map user's `ad` flag is exposed as
`isTraffic`; it marks traffic/ADS-B users in GeoFS. Aircraft names are not
present in the multiplayer map payload and remain `null` until resolved from
the optional catalog. Invalid map entries are omitted, and the domain map count
is calculated from the valid users in the snapshot rather than trusting the
server-reported count. The source `co` vector is interpreted in
`[latitude, longitude, altitude, roll, pitch, yaw]` order, and
`ve` in `[linearX, linearY, linearZ, angularX, angularY, angularZ]` order.
Altitude, velocity components, and airspeed are passed through as numeric
source values without unit conversion; their exact units are not yet asserted
by the domain API.

The HTTP output adapter is `com.gmrp.JConsole.service.http.HttpGmrpService`.
It is a pull service: each `GET` request invokes the wrapper's metadata-aware
`getData` handler, so the response reflects the current core snapshot after
ingest and request plugins. It does not expose the original GeoFS JSON; the
output is the JConsole domain API. A successful response has this shape:

```json
{
  "data": {
    "map": {
      "count": 1,
      "users": [
        {
          "id": "player-id",
          "accountId": null,
          "callsign": "EXAMPLE",
          "isTraffic": null,
          "geoPose": null,
          "twist": null,
          "airspeed": null,
          "aircraft": {
            "id": null,
            "name": null,
            "livery": { "aircraftPath": null, "liveryIndex": null, "sourceUrl": null },
            "state": {
              "gearDeployed": null,
              "accessoryDeployed": null,
              "optionalAnimatedPartDeployed": null
            }
          },
          "timestamp": null
        }
      ]
    },
    "chat": { "lastMessageId": 18, "messages": [] }
  },
  "meta": {
    "apiVersion": 1,
    "attributes": {},
    "snapshotTimestamp": "2026-01-02T03:04:05Z",
    "sequenceId": 1
  }
}
```

`data.map.count` counts valid domain users. `meta.snapshotTimestamp` and
`meta.sequenceId` identify the core snapshot; `meta.attributes` carries
protocol-neutral plugin attributes. The API version is explicitly included so
the response contract can evolve deliberately.

The service is discovered through
`META-INF/services/com.gmrp.JConsole.service.ServiceConfig`; `SERVICE=HTTP` is
the default service. It listens on `127.0.0.1:8080/map` by default. Override
the bind host, port, or path with `SERVICE_HTTP_HOST`, `SERVICE_HTTP_PORT`, or
`SERVICE_HTTP_PATH`. Non-loopback binds require `SERVICE_HTTP_BEARER_TOKEN`,
sent by callers as an `Authorization: Bearer ...` header. The server uses a
bounded worker pool for backpressure and limits each remote address to 120
requests per minute. Do not expose it on an untrusted network without an
appropriate TLS-terminating proxy and a securely managed token.

The output endpoint supports GET only. It returns `404` for unmatched paths,
`405` for other methods, `401` for missing/incorrect bearer credentials, `429`
when a remote address exceeds its request limit, and `503` when the core cannot
provide current data. A response serialization failure returns `500`. Error
bodies contain stable `code` and `error` fields; internal exception details are
logged but not returned to callers. The
`HttpGmrpServiceTest` exercises the HTTP contract through the wrapper as well as
error handling and authentication; client DTO and mapper tests cover the input
boundary.

## SQL input adapter

The JDBC input adapter is `com.gmrp.JConsole.client.sql.SqlClient`. It reads the
latest normalized map and chat snapshots from `map_snapshots`,
`map_snapshot_users`, `chat_snapshots`, and `chat_snapshot_messages`, and polls
them at a configurable interval. It supports SQLite and PostgreSQL JDBC URLs.
The required columns and environment variables are documented in
[`SQL_CLIENT.md`](SQL_CLIENT.md). The adapter is read-only and expects the schema
to be provisioned separately.
