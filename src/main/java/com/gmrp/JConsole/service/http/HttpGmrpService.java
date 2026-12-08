/*
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package com.gmrp.JConsole.service.http;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.gmrp.JConsole.core.DataEnvelope;
import com.gmrp.JConsole.service.Service;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.reactivex.rxjava3.core.Flowable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** Serves the current wrapper snapshot to HTTP GET callers. */
public class HttpGmrpService implements Service {
	private static final Logger LOGGER = LoggerFactory.getLogger(HttpGmrpService.class);
	private static final String JSON_CONTENT_TYPE = "application/json; charset=utf-8";
	private static final int API_VERSION = 1;
	private static final int RATE_LIMIT_REQUESTS_PER_WINDOW = 120;
	private static final int MAX_RATE_LIMIT_CLIENTS = 1024;
	private static final long RATE_LIMIT_WINDOW_NANOS = TimeUnit.MINUTES.toNanos(1);

	private final InetSocketAddress address;
	private final String path;
	private final String bearerToken;
	private final ObjectMapper mapper;
	private final Map<String, RateWindow> rateWindows = new LinkedHashMap<>(16, 0.75f, true);
	private HttpServer server;
	private ExecutorService executor;
	private Function<Map<String, String>, DataEnvelope> pullData;

	public HttpGmrpService(String bindHost, int port, String path) {
		this(bindHost, port, path, null, createMapper());
	}

	public HttpGmrpService(String bindHost, int port, String path, String bearerToken) {
		this(bindHost, port, path, bearerToken, createMapper());
	}

	HttpGmrpService(String bindHost, int port, String path, String bearerToken, ObjectMapper mapper) {
		this.address = new InetSocketAddress(Objects.requireNonNull(bindHost), port);
		this.path = Objects.requireNonNull(path);
		this.bearerToken = bearerToken;
		this.mapper = Objects.requireNonNull(mapper);
		InetAddress bindAddress = address.getAddress();
		if (bindAddress == null || !bindAddress.isLoopbackAddress() && isBlank(bearerToken)) {
			throw new IllegalArgumentException("A bearer token is required when binding beyond loopback");
		}
	}

	@Override
	public synchronized void connect(
			Flowable<DataEnvelope> updates,
			Map<String, String> subscriberMeta,
			Function<Map<String, String>, DataEnvelope> pullData) {
		if (server != null) {
			throw new IllegalStateException("HTTP service is already connected");
		}
		this.pullData = Objects.requireNonNull(pullData);
		try {
			HttpServer newServer = HttpServer.create(address, 0);
			newServer.createContext(path, this::handle);
			executor = new ThreadPoolExecutor(
					4,
					8,
					60,
					TimeUnit.SECONDS,
					new ArrayBlockingQueue<>(64),
					daemonThreadFactory(),
					new ThreadPoolExecutor.CallerRunsPolicy());
			newServer.setExecutor(executor);
			newServer.start();
			server = newServer;
			LOGGER.info("HTTP output service listening on {}:{}{}", address.getHostString(), getPort(), path);
		} catch (IOException | RuntimeException error) {
			if (executor != null) {
				executor.shutdownNow();
				executor = null;
			}
			throw new IllegalStateException("Could not start HTTP output service", error);
		}
	}

	public synchronized int getPort() {
		return server == null ? address.getPort() : server.getAddress().getPort();
	}

	private void handle(HttpExchange exchange) throws IOException {
		try {
			if (!path.equals(exchange.getRequestURI().getPath())) {
				sendJson(exchange, 404, new ErrorResponse("not_found", "Not found"));
				return;
			}
			String remoteAddress = exchange.getRemoteAddress().getAddress().getHostAddress();
			if (!isWithinRateLimit(remoteAddress)) {
				exchange.getResponseHeaders().set("Retry-After", "60");
				sendJson(exchange, 429, new ErrorResponse("rate_limited", "Too many requests"));
				return;
			}
			if (!isAuthorized(exchange)) {
				exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
				sendJson(exchange, 401, new ErrorResponse("unauthorized", "Authentication required"));
				return;
			}
			if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
				exchange.getResponseHeaders().set("Allow", "GET");
				sendJson(exchange, 405, new ErrorResponse("method_not_allowed", "Method not allowed"));
				return;
			}

			DataEnvelope current;
			try {
				current = pullData.apply(requestMetadata(exchange));
			} catch (RuntimeException error) {
				LOGGER.warn("Could not load data for HTTP output request", error);
				sendJson(exchange, 503, new ErrorResponse("data_unavailable", "Current data is unavailable"));
				return;
			}
			if (current == null) {
				sendJson(exchange, 503, new ErrorResponse("data_unavailable", "No data is available yet"));
				return;
			}
			try {
				sendJson(exchange, 200, new ApiResponse(
						current.getPayload(),
						new ResponseMetadata(
								API_VERSION, current.getAttributes(), current.getTimestamp(),
								current.getSequenceId())));
			} catch (JsonProcessingException error) {
				LOGGER.error("Could not serialize HTTP output response", error);
				sendJson(exchange, 500, new ErrorResponse("serialization_error", "Could not serialize response"));
			}
		} finally {
			exchange.close();
		}
	}

	private Map<String, String> requestMetadata(HttpExchange exchange) {
		Map<String, String> metadata = new LinkedHashMap<>();
		metadata.put("transport", "http");
		metadata.put("method", exchange.getRequestMethod());
		metadata.put("path", path);
		metadata.put("remoteAddress", exchange.getRemoteAddress().getAddress().getHostAddress());
		return Map.copyOf(metadata);
	}

	private void sendJson(HttpExchange exchange, int status, Object body) throws IOException {
		byte[] response = mapper.writeValueAsBytes(body);
		exchange.getResponseHeaders().set("Content-Type", JSON_CONTENT_TYPE);
		exchange.getResponseHeaders().set("Cache-Control", "no-store");
		exchange.sendResponseHeaders(status, response.length);
		exchange.getResponseBody().write(response);
	}

	private boolean isAuthorized(HttpExchange exchange) {
		if (isBlank(bearerToken)) {
			return true;
		}
		String authorization = exchange.getRequestHeaders().getFirst("Authorization");
		if (authorization == null || !authorization.startsWith("Bearer ")) {
			return false;
		}
		byte[] expected = bearerToken.getBytes(StandardCharsets.UTF_8);
		byte[] supplied = authorization.substring("Bearer ".length()).getBytes(StandardCharsets.UTF_8);
		return MessageDigest.isEqual(expected, supplied);
	}

	private synchronized boolean isWithinRateLimit(String remoteAddress) {
		long now = System.nanoTime();
		RateWindow window = rateWindows.get(remoteAddress);
		if (window == null || now - window.startedAtNanos() >= RATE_LIMIT_WINDOW_NANOS) {
			if (window == null && rateWindows.size() >= MAX_RATE_LIMIT_CLIENTS) {
				Iterator<String> clients = rateWindows.keySet().iterator();
				clients.next();
				clients.remove();
			}
			rateWindows.put(remoteAddress, new RateWindow(now, 1));
			return true;
		}
		if (window.requestCount() >= RATE_LIMIT_REQUESTS_PER_WINDOW) {
			return false;
		}
		rateWindows.put(remoteAddress, new RateWindow(window.startedAtNanos(), window.requestCount() + 1));
		return true;
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

	private static ObjectMapper createMapper() {
		SimpleModule timeModule = new SimpleModule();
		timeModule.addSerializer(Instant.class, ToStringSerializer.instance);
		return new ObjectMapper().registerModule(timeModule);
	}

	private static ThreadFactory daemonThreadFactory() {
		AtomicInteger threadNumber = new AtomicInteger();
		return runnable -> {
			Thread thread = new Thread(runnable, "jconsole-http-service-" + threadNumber.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		};
	}

	@Override
	public synchronized void close() {
		if (server != null) {
			server.stop(0);
			server = null;
		}
		if (executor != null) {
			executor.shutdownNow();
			executor = null;
		}
	}

	private record ResponseMetadata(
			int apiVersion,
			Map<String, Object> attributes,
			Instant snapshotTimestamp,
			long sequenceId) {
	}

	private record ApiResponse(Object data, ResponseMetadata meta) {
	}

	private record ErrorResponse(String code, String error) {
	}

	private record RateWindow(long startedAtNanos, int requestCount) {
	}
}
