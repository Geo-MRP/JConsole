/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.client.http.dto.HttpChatPollRequest;
import com.gmrp.JConsole.client.http.dto.HttpChatPollResponse;
import com.gmrp.JConsole.client.http.mapper.HttpChatMapper;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.ChatSnapshot;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** Asynchronously polls chat and emits received message snapshots. */
public class HttpChatClient implements Client {
	private static final Logger LOGGER = LoggerFactory.getLogger(HttpChatClient.class);
	private static final Duration RETRY_DELAY = Duration.ofSeconds(5);
	private static final double OFFSET_SMOOTHING = 0.2;

	private final URI chatEndpoint;
	private final String origin;
	private final String sessionId;
	private final int accountId;
	private final Duration timeout;
	private final Duration pollInterval;
	private final HttpClient client;
	private final ObjectMapper mapper;
	private final List<Double> coordinates;

	private String myId = "";
	private long lastMessageId;
	private double serverTimeOffset;
	private CompletableFuture<ChatSnapshot> inFlightPoll;

	public HttpChatClient(
			URI chatEndpoint,
			String origin,
			String sessionId,
			int accountId,
			Duration timeout,
			Duration pollInterval,
			HttpClient client,
			ObjectMapper mapper) {
		this.chatEndpoint = validateEndpoint(chatEndpoint);
		this.origin = requireNonBlank(origin, "origin");
		this.sessionId = validateSessionId(sessionId);
		if (accountId < 0) {
			throw new IllegalArgumentException("Chat account ID must not be negative");
		}
		this.accountId = accountId;
		this.timeout = requirePositive(timeout, "timeout");
		this.pollInterval = requirePositive(pollInterval, "poll interval");
		this.client = Objects.requireNonNull(client);
		this.mapper = Objects.requireNonNull(mapper);
		this.coordinates = List.of(
				ThreadLocalRandom.current().nextDouble(-90, 90),
				ThreadLocalRandom.current().nextDouble(-180, 180),
				ThreadLocalRandom.current().nextDouble(0, 50_000),
				ThreadLocalRandom.current().nextDouble(0, 359),
				ThreadLocalRandom.current().nextDouble(-10, 10),
				ThreadLocalRandom.current().nextDouble(-10, 10));
	}

	@Override
	public Flowable<InputUpdate> updates() {
		return Flowable.defer(() -> Flowable
				.interval(0, pollInterval.toMillis(), TimeUnit.MILLISECONDS, Schedulers.io())
				.onBackpressureDrop()
				.concatMapSingle(ignored -> Single.fromFuture(poll()))
				.map(snapshot -> new InputUpdate(new DataEnvelope(snapshot)))
				.distinctUntilChanged((previous, current) -> previous.data().hasSameContent(current.data())))
				.retryWhen(errors -> errors
						.doOnNext(error -> LOGGER.warn(
								"Chat poll failed; retrying in {} ms ({})",
								RETRY_DELAY.toMillis(), error.getClass().getSimpleName()))
						.flatMap(error -> Flowable.timer(RETRY_DELAY.toMillis(), TimeUnit.MILLISECONDS)));
	}

	@Override
	public Single<InputUpdate> fetch(Map<String, String> callerMeta) {
		Objects.requireNonNull(callerMeta);
		return Single.defer(() -> Single.fromFuture(poll())
				.map(snapshot -> new InputUpdate(new DataEnvelope(snapshot))));
	}

	@Override
	public boolean hasActiveUpdateStream() {
		return true;
	}

	@Override
	public boolean supportsFetch() {
		return true;
	}

	@Override
	public synchronized void close() {
		if (inFlightPoll != null) {
			inFlightPoll.cancel(true);
			inFlightPoll = null;
		}
	}

	private synchronized CompletableFuture<ChatSnapshot> poll() {
		if (inFlightPoll != null && !inFlightPoll.isDone()) {
			return inFlightPoll;
		}

		long requestTime = System.currentTimeMillis();
		HttpChatPollRequest body = new HttpChatPollRequest(
				origin,
				accountId,
				sessionId,
				myId,
				Map.of("ad", 1),
				"1",
				coordinates,
				List.of(0, 0, 0, 0, 0, 0),
				new HttpChatPollRequest.State(false, false, false, 200),
				requestTime - (long) serverTimeOffset,
				"",
				lastMessageId);

		try {
			String requestJson = mapper.writeValueAsString(body);
			HttpRequest request = HttpRequest.newBuilder()
					.uri(chatEndpoint)
					.timeout(timeout)
					.header("Accept", "application/json")
					.header("Content-Type", "application/json")
					.header("Cookie", "PHPSESSID=" + sessionId)
					.POST(HttpRequest.BodyPublishers.ofString(requestJson))
					.build();

			CompletableFuture<ChatSnapshot> requestFuture = client
					.sendAsync(request, HttpResponse.BodyHandlers.ofString())
					.thenApply(response -> handleResponse(response, requestTime));
			inFlightPoll = requestFuture;
			requestFuture.whenComplete((snapshot, error) -> clearInFlight(requestFuture));
			return requestFuture;
		} catch (JsonProcessingException error) {
			return CompletableFuture.failedFuture(new IllegalStateException("Could not serialize chat poll", error));
		}
	}

	private ChatSnapshot handleResponse(HttpResponse<String> response, long requestTime) {
		if (response.statusCode() < 200 || response.statusCode() >= 300) {
			throw new CompletionException(new IllegalStateException(
					"Chat poll returned HTTP status " + response.statusCode()));
		}
		try {
			HttpChatPollResponse body = mapper.readValue(response.body(), HttpChatPollResponse.class);
			if (body == null) {
				throw new IllegalStateException("Chat poll response was empty");
			}
			if (body.myId() != null) {
				myId = body.myId();
			}
			if (body.lastMsgId() != null) {
				lastMessageId = body.lastMsgId();
			}
			if (body.serverTime() != null) {
				long midpoint = requestTime + (System.currentTimeMillis() - requestTime) / 2;
				double measuredOffset = midpoint - body.serverTime();
				serverTimeOffset = serverTimeOffset * (1 - OFFSET_SMOOTHING)
						+ measuredOffset * OFFSET_SMOOTHING;
			}
			return HttpChatMapper.toDomain(body, lastMessageId);
		} catch (JsonProcessingException error) {
			throw new CompletionException(new IllegalStateException("Failed to parse chat poll response", error));
		}
	}

	private synchronized void clearInFlight(CompletableFuture<ChatSnapshot> requestFuture) {
		if (inFlightPoll == requestFuture) {
			inFlightPoll = null;
		}
	}

	private static URI validateEndpoint(URI endpoint) {
		Objects.requireNonNull(endpoint);
		String scheme = endpoint.getScheme();
		if (!endpoint.isAbsolute() || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
				|| endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null) {
			throw new IllegalArgumentException(
					"Chat endpoint must be an absolute HTTP URI without user info or fragment");
		}
		return endpoint;
	}

	private static String validateSessionId(String value) {
		String session = requireNonBlank(value, "session ID");
		if (session.chars().anyMatch(character -> character <= 0x20 || character == 0x7f || character == ';')) {
			throw new IllegalArgumentException("Session ID contains invalid cookie characters");
		}
		return session;
	}

	private static String requireNonBlank(String value, String name) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Chat " + name + " must be configured");
		}
		return value;
	}

	private static Duration requirePositive(Duration value, String name) {
		Objects.requireNonNull(value);
		if (value.isNegative() || value.isZero() || value.toMillis() == 0) {
			throw new IllegalArgumentException("Chat " + name + " must be at least one millisecond");
		}
		return value;
	}
}
