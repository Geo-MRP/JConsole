/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.core;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

/**
 * Protocol-neutral data with extensible attributes and identity metadata.
 * Common container values are defensively copied. Arbitrary payload objects and
 * non-container attribute values should be immutable; a payload copier can be
 * supplied for mutable domain payloads.
 */
public final class DataEnvelope {
	private static final AtomicLong NEXT_SEQUENCE = new AtomicLong();

	private final Object payload;
	private final Map<String, Object> attributes;
	private final Instant timestamp;
	private final long sequenceId;
	private final UnaryOperator<Object> payloadCopier;
	private volatile boolean frozen;

	public DataEnvelope(Object payload) {
		this(payload, Map.of());
	}

	public DataEnvelope(Object payload, Map<String, Object> attributes) {
		this(payload, attributes, Instant.now(), NEXT_SEQUENCE.incrementAndGet());
	}

	public DataEnvelope(Object payload, Map<String, Object> attributes, Instant timestamp, long sequenceId) {
		this(payload, attributes, timestamp, sequenceId, DataEnvelope::copyDefaultValue);
	}

	/**
	 * Creates an envelope with a caller-provided payload copier. The copier must
	 * return an independent value whenever the payload is mutable.
	 */
	public DataEnvelope(
			Object payload,
			Map<String, Object> attributes,
			Instant timestamp,
			long sequenceId,
			UnaryOperator<Object> payloadCopier) {
		this.payloadCopier = Objects.requireNonNull(payloadCopier);
		this.payload = copyPayload(payload);
		this.attributes = Collections.synchronizedMap(copyStringMap(Objects.requireNonNull(attributes)));
		this.timestamp = Objects.requireNonNull(timestamp);
		this.sequenceId = sequenceId;
	}

	public Object getPayload() {
		return copyPayload(payload);
	}

	public Instant getTimestamp() {
		return timestamp;
	}

	public long getSequenceId() {
		return sequenceId;
	}

	public Map<String, Object> getAttributes() {
		synchronized (attributes) {
			return Collections.unmodifiableMap(copyStringMap(attributes));
		}
	}

	public Object getAttribute(String key) {
		return copyValue(attributes.get(key), new IdentityHashMap<>());
	}

	public void putAttribute(String key, Object value) {
		synchronized (attributes) {
			if (frozen) {
				throw new IllegalStateException("Envelope snapshot is immutable");
			}
			attributes.put(Objects.requireNonNull(key), copyValue(value, new IdentityHashMap<>()));
		}
	}

	public DataEnvelope copy() {
		return new DataEnvelope(payload, getAttributes(), timestamp, sequenceId, payloadCopier);
	}

	/**
	 * Marks this instance read-only and returns it for convenient cache commits.
	 */
	public DataEnvelope freeze() {
		synchronized (attributes) {
			frozen = true;
		}
		return this;
	}

	public boolean isFrozen() {
		return frozen;
	}

	/** Compares payload and attributes, excluding timestamp and sequence ID. */
	public boolean hasSameContent(DataEnvelope other) {
		return other != null && Objects.equals(payload, other.payload) && getAttributes().equals(other.getAttributes());
	}

	private static HashMap<String, Object> copyStringMap(Map<String, ?> source) {
		HashMap<String, Object> copy = new HashMap<>();
		IdentityHashMap<Object, Object> copies = new IdentityHashMap<>();
		copies.put(source, copy);
		source.forEach((key, value) -> copy.put(key, copyValue(value, copies)));
		return copy;
	}

	private Object copyPayload(Object value) {
		return payloadCopier.apply(value);
	}

	private static Object copyDefaultValue(Object value) {
		return copyValue(value, new IdentityHashMap<>());
	}

	private static Object copyValue(Object value, IdentityHashMap<Object, Object> copies) {
		if (value == null || value instanceof String || value instanceof Byte || value instanceof Short
				|| value instanceof Integer || value instanceof Long || value instanceof Float
				|| value instanceof Double
				|| value instanceof BigDecimal || value instanceof BigInteger || value instanceof Boolean
				|| value instanceof Character || value instanceof Enum<?> || value instanceof Instant) {
			return value;
		}
		Object existing = copies.get(value);
		if (existing != null) {
			return existing;
		}
		if (value instanceof Map<?, ?> map) {
			Map<Object, Object> copy = new HashMap<>();
			copies.put(value, copy);
			map.forEach((key, nestedValue) -> copy.put(copyValue(key, copies), copyValue(nestedValue, copies)));
			return copy;
		}
		if (value instanceof Set<?> set) {
			Set<Object> copy = new LinkedHashSet<>();
			copies.put(value, copy);
			set.forEach(item -> copy.add(copyValue(item, copies)));
			return copy;
		}
		if (value instanceof Collection<?> collection) {
			Collection<Object> copy = new ArrayList<>();
			copies.put(value, copy);
			collection.forEach(item -> copy.add(copyValue(item, copies)));
			return copy;
		}
		if (value.getClass().isArray()) {
			int length = Array.getLength(value);
			Object copy = Array.newInstance(value.getClass().getComponentType(), length);
			copies.put(value, copy);
			for (int index = 0; index < length; index++) {
				Array.set(copy, index, copyValue(Array.get(value, index), copies));
			}
			return copy;
		}
		return value;
	}
}
