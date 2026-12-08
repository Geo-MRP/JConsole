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
