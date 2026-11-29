package com.flower.spirit.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.flower.spirit.entity.ConfigEntity;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

class DtkAdminClientTest {
	private HttpServer server;
	private StubConfigService configService;
	private String baseUrl;
	private final List<String> requestPaths = new ArrayList<>();
	private final AtomicReference<String> receivedKey = new AtomicReference<>();
	private final AtomicReference<String> receivedBody = new AtomicReference<>();
	private final AtomicReference<String> receivedMethod = new AtomicReference<>();

	@BeforeEach
	void setUp() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(Executors.newCachedThreadPool());
		baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
		ConfigEntity config = new ConfigEntity();
		config.setDtkAdminBaseUrl(baseUrl + "/api/v1/admin/");
		config.setDtkAdminApiKey("admin-test-key");
		config.setDtkTimeoutMs("3000");
		configService = new StubConfigService(config);
		server.start();
	}

	@AfterEach
	void tearDown() {
		server.stop(0);
	}

	@Test
	void listsAllPagesUsingAdminKeyAndMetadataHasMore() {
		server.createContext("/api/v1/admin/watchlist", exchange -> {
			capture(exchange);
			String query = exchange.getRequestURI().getRawQuery();
			requestPaths.add(query == null ? "" : query);
			String body = query.contains("offset=0")
					? envelope("{\"items\":[{\"id\":\"entry-1\",\"platform\":\"douyin\",\"kind\":\"author\",\"target_id\":\"sec-1\"}],\"has_more\":true}")
					: envelope("{\"items\":[],\"has_more\":false}");
			write(exchange, 200, body);
		});

		List<DtkAdminClient.WatchEntry> entries = new DtkAdminClient(HttpClient.newHttpClient(), configService).listAll("douyin");

		assertThat(entries).extracting(DtkAdminClient.WatchEntry::id).containsExactly("entry-1");
		assertThat(requestPaths).hasSize(2).allSatisfy(query -> assertThat(query)
				.contains("platform=douyin", "kind=author", "limit=500", "lang=zh"));
		assertThat(requestPaths.get(1)).contains("offset=500");
		assertThat(receivedKey).hasValue("admin-test-key");
		assertThat(receivedMethod).hasValue("GET");
	}

	@Test
	void addsAndDeletesWatchlistEntryWithExpectedPayload() {
		server.createContext("/api/v1/admin/watchlist", exchange -> {
			capture(exchange);
			if ("POST".equals(exchange.getRequestMethod())) {
				write(exchange, 201, envelope("{\"id\":\"entry-2\",\"platform\":\"douyin\",\"kind\":\"author\",\"target_id\":\"sec-2\"}"));
			} else {
				write(exchange, 200, envelope("null"));
			}
		});

		DtkAdminClient client = new DtkAdminClient(HttpClient.newHttpClient(), configService);
		DtkAdminClient.WatchEntry entry = client.add("douyin", "sec-2", "测试作者");
		String postBody = receivedBody.get();
		client.delete(entry.id());

		assertThat(entry.id()).isEqualTo("entry-2");
		assertThat(postBody).contains("\"platform\":\"douyin\"", "\"kind\":\"author\"",
				"\"target_id\":\"sec-2\"", "\"label\":\"测试作者\"");
		assertThat(receivedMethod).hasValue("DELETE");
		assertThat(receivedBody).hasValue("");
		assertThat(receivedKey).hasValue("admin-test-key");
	}

	@Test
	void retriesTransientGetOnceAndReturnsSuccess() {
		AtomicInteger calls = new AtomicInteger();
		server.createContext("/api/v1/admin/watchlist", exchange -> {
			capture(exchange);
			if (calls.incrementAndGet() == 1) {
				write(exchange, 429, envelope("null", "{\"code\":\"RATE_LIMITED\",\"message\":\"retry\",\"retryable\":true,\"retry_after\":0}"));
			} else {
				write(exchange, 200, envelope("[]"));
			}
		});

		List<DtkAdminClient.WatchEntry> entries = new DtkAdminClient(HttpClient.newHttpClient(), configService).listAll("douyin");

		assertThat(entries).isEmpty();
		assertThat(calls).hasValue(2);
	}

	@Test
	void rejectsSuccessfulEnvelopeWithUnknownWatchlistShape() {
		server.createContext("/api/v1/admin/watchlist", exchange -> write(exchange, 200,
				envelope("{\"unexpected\":[]}")));

		assertThatThrownBy(() -> new DtkAdminClient(HttpClient.newHttpClient(), configService).listAll("douyin"))
				.isInstanceOf(DtkAdminClient.DtkAdminException.class)
				.satisfies(error -> assertThat(((DtkAdminClient.DtkAdminException) error).getErrorCode())
						.isEqualTo("DTK_ADMIN_SCHEMA"));
	}

	private void capture(HttpExchange exchange) throws IOException {
		receivedMethod.set(exchange.getRequestMethod());
		receivedKey.set(exchange.getRequestHeaders().getFirst("X-API-Key"));
		receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
	}

	private static String envelope(String data) {
		return envelope(data, "null");
	}

	private static String envelope(String data, String error) {
		return "{\"success\":true,\"data\":" + data + ",\"error\":" + error + ",\"meta\":{}}";
	}

	private static void write(HttpExchange exchange, int status, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length);
		try (var output = exchange.getResponseBody()) {
			output.write(bytes);
		}
	}

	private static final class StubConfigService extends ConfigService {
		private final ConfigEntity config;

		private StubConfigService(ConfigEntity config) {
			this.config = config;
		}

		@Override
		public ConfigEntity getData() {
			return config;
		}
	}
}
