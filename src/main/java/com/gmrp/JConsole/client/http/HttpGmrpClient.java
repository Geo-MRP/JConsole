/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.client.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.gmrp.JConsole.client.Client;
import com.gmrp.JConsole.client.http.dto.HttpMap;
import com.gmrp.JConsole.client.http.mapper.HttpUserMapper;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.core.InputUpdate;
import com.gmrp.JConsole.model.ChatSnapshot;
import com.gmrp.JConsole.model.Aircraft;
import com.gmrp.JConsole.model.GameSnapshot;
import com.gmrp.JConsole.model.MapSnapshot;
import com.gmrp.JConsole.model.User;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class HttpGmrpClient implements Client {
	private static final Logger LOGGER = LoggerFactory.getLogger(HttpGmrpClient.class);

	private final URI mapUri;
	private final Duration timeout;
	private final HttpClient client;
	private final ObjectMapper mapper;
	private final HttpChatClient chatClient;
	private final HttpAircraftCatalogClient aircraftCatalogClient;
	private final AtomicReference<List<User>> latestUsers = new AtomicReference<>(List.of());
	private final AtomicReference<ChatSnapshot> latestChat = new AtomicReference<>(ChatSnapshot.empty());
	private final AtomicBoolean mapLoaded = new AtomicBoolean();

	public HttpGmrpClient(
			URI mapUri,
			Duration timeout,
			HttpClient client,
			ObjectMapper mapper,
			HttpChatClient chatClient) {
		this(mapUri, timeout, client, mapper, chatClient, null);
	}

	public HttpGmrpClient(
			URI mapUri,
			Duration timeout,
			HttpClient client,
			ObjectMapper mapper,
			HttpChatClient chatClient,
			URI aircraftCatalogEndpoint) {
		this.mapUri = Objects.requireNonNull(mapUri);
		this.timeout = Objects.requireNonNull(timeout);
		this.client = Objects.requireNonNull(client);
		this.mapper = Objects.requireNonNull(mapper);
		this.chatClient = Objects.requireNonNull(chatClient);
		this.aircraftCatalogClient = aircraftCatalogEndpoint == null
				? null
				: new HttpAircraftCatalogClient(aircraftCatalogEndpoint, timeout, client, mapper);
	}

	public CompletableFuture<List<User>> getUsers() {
		HttpRequest httpRequest = HttpRequest.newBuilder()
				.uri(mapUri)
				.timeout(timeout)
				.header("Accept", "application/json")
				.GET()
				.build();

		return client.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
				.thenApply(response -> {
					if (response.statusCode() < 200 || response.statusCode() >= 300) {
						throw new CompletionException(new IllegalStateException(
								"Map endpoint returned HTTP status " + response.statusCode()));
					}
					try {
						HttpMap httpMap = mapper.readValue(response.body(), HttpMap.class);
						if (httpMap == null || httpMap.users() == null) {
							return List.<User>of();
						}
						return httpMap.users().stream()
								.filter(Objects::nonNull)
								.map(HttpUserMapper::toDomain)
								.toList();
					} catch (JsonProcessingException e) {
						throw new CompletionException(new IllegalStateException("Failed to parse map response", e));
					}
				})
				.thenCompose(this::enrichAircraftNames);
	}

	@Override
	public Single<InputUpdate> fetch(Map<String, String> callerMeta) {
		Objects.requireNonNull(callerMeta);
		return Single.defer(() -> Single.zip(
				Single.fromFuture(getUsers()), chatClient.fetch(callerMeta), this::combineUpdates));
	}

	@Override
	public Flowable<InputUpdate> updates() {
		return Flowable.defer(() -> Single.fromFuture(getUsers())
				.doOnSuccess(users -> {
					latestUsers.set(List.copyOf(users));
					mapLoaded.set(true);
				})
				.onErrorReturn(error -> {
					LOGGER.warn("Initial map fetch failed; continuing chat polling ({})",
							error.getClass().getSimpleName());
					return latestUsers.get();
				})
				.toFlowable()
				.flatMap(ignored -> chatClient.updates())
				.map(chatUpdate -> {
					ChatSnapshot chat = (ChatSnapshot) chatUpdate.data().getPayload();
					updateLatestChat(chat);
					return new InputUpdate(new DataEnvelope(new GameSnapshot(
							new MapSnapshot(latestUsers.get()), latestChat.get())));
				}));
	}

	@Override
	public boolean hasActiveUpdateStream() {
		return mapLoaded.get();
	}

	@Override
	public boolean supportsFetch() {
		return true;
	}

	@Override
	public void close() {
		chatClient.close();
	}

	private InputUpdate combineUpdates(List<User> users, InputUpdate chatUpdate) {
		latestUsers.set(List.copyOf(users));
		mapLoaded.set(true);
		updateLatestChat((ChatSnapshot) chatUpdate.data().getPayload());
		return new InputUpdate(new DataEnvelope(new GameSnapshot(
				new MapSnapshot(latestUsers.get()), latestChat.get())));
	}

	private void updateLatestChat(ChatSnapshot incoming) {
		latestChat.updateAndGet(current -> incoming.lastMessageId() < current.lastMessageId() ? current : incoming);
	}

	private CompletableFuture<List<User>> enrichAircraftNames(List<User> users) {
		if (aircraftCatalogClient == null) {
			return CompletableFuture.completedFuture(users);
		}

		List<CompletableFuture<User>> enrichedUsers = users.stream()
				.map(user -> enrichAircraftName(user).exceptionally(error -> {
					LOGGER.debug("Could not resolve aircraft name for aircraft {} ({})",
							user.aircraft().id(), error.getClass().getSimpleName());
					return user;
				}))
				.toList();
		return CompletableFuture.allOf(enrichedUsers.toArray(CompletableFuture[]::new))
				.thenApply(ignored -> enrichedUsers.stream().map(CompletableFuture::join).toList());
	}

	private CompletableFuture<User> enrichAircraftName(User user) {
		Aircraft aircraft = user.aircraft();
		if (aircraft == null || aircraft.id() == null || aircraft.name() != null) {
			return CompletableFuture.completedFuture(user);
		}
		return aircraftCatalogClient.findName(aircraft.id())
				.thenApply(name -> name.map(value -> withAircraftName(user, value)).orElse(user));
	}

	private static User withAircraftName(User user, String name) {
		Aircraft original = user.aircraft();
		Aircraft named = new Aircraft(original.id(), name, original.livery(), original.state());
		return new User(
				user.id(),
				user.accountId(),
				user.callsign(),
				user.isTraffic(),
				user.geoPose(),
				user.twist(),
				user.airspeed(),
				named,
				user.timestamp());
	}
}
