package com.iconkit.picker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PickerServerTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final HttpClient http = HttpClient.newHttpClient();
    private final PickerServer.Pack outline = new PickerServer.Pack("io.github.jinghu-moon", "iconkit-tabler-outline", "1.2.3");
    private final PickerServer.Pack custom = new PickerServer.Pack("io.github.jinghu-moon", "iconkit-custom", "1.2.3");

    @Test public void rejectsMissingPrivateAndUnresolvedPacks() throws Exception {
        try (PickerServer server = new PickerServer(null, List.of(custom), 0, null, null)) {
            URI base = server.start();
            var missing = get(base, custom.directory() + "index.json");
            assertEquals(404, missing.statusCode());
            assertTrue(missing.body().contains(custom.coordinate()));
            assertTrue(missing.body().contains("Private catalog is unavailable"));
            assertEquals(404, get(base, outline.directory() + "index.json").statusCode());
        }
    }

    @Test public void verifiesCoordinateAndServesOnlyIndexedThumbnails() throws Exception {
        Path root = temporary.getRoot().toPath();
        Path directory = Files.createDirectories(root.resolve(outline.directory()));
        Path index = directory.resolve("index.json");
        String catalog = """
            {"schemaVersion":1,"group":"io.github.jinghu-moon","artifact":"iconkit-tabler-outline","version":"%s",
             "icons":[{"iconId":"tabler-outline/outline/Send","thumbnail":"thumbs/outline_Send.png"}]}
            """;
        Files.writeString(index, catalog.formatted("1.2.2"));
        try (PickerServer server = new PickerServer(root, List.of(outline), 0, null, null)) {
            URI base = server.start();
            assertEquals(404, get(base, outline.directory() + "index.json").statusCode());
            Files.writeString(index, catalog.formatted("1.2.3"));
            assertEquals(200, get(base, outline.directory() + "index.json").statusCode());
            assertEquals(404, get(base, outline.directory() + "thumbs/outline_Send.png").statusCode());
            Path thumbs = Files.createDirectories(directory.resolve("thumbs"));
            Files.writeString(thumbs.resolve("outline_Send.png"), "test png body");
            Files.writeString(thumbs.resolve("unexpected.png"), "test png body");
            assertEquals(200, get(base, outline.directory() + "thumbs/outline_Send.png").statusCode());
            assertEquals(404, get(base, outline.directory() + "thumbs/unexpected.png").statusCode());
        }
    }

    @Test public void fetchesOnlyTheRequestedPublicVersionAndThumbnail() throws Exception {
        String index = outline.directory() + "index.json";
        String thumbnail = outline.directory() + "thumbs/outline_Send.png";
        var requests = new ConcurrentLinkedQueue<String>();
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext("/catalog-branch/", exchange -> {
            String path = exchange.getRequestURI().getPath().substring("/catalog-branch/".length());
            requests.add(path);
            String body = path.equals(index) ? """
                {"schemaVersion":1,"group":"io.github.jinghu-moon","artifact":"iconkit-tabler-outline","version":"1.2.3",
                 "icons":[{"iconId":"tabler-outline/outline/Send","thumbnail":"thumbs/outline_Send.png"}]}
                """ : "test png body";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(path.equals(index) || path.equals(thumbnail) ? 200 : 404, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();
        URI upstreamBase = URI.create("http://127.0.0.1:" + upstream.getAddress().getPort() + "/catalog-branch/");
        try (PickerServer server = new PickerServer(null, List.of(outline, custom), 0, null, null, upstreamBase)) {
            URI base = server.start();
            assertEquals(200, get(base, index).statusCode());
            assertEquals(404, get(base, custom.directory() + "index.json").statusCode());
            assertEquals("test png body", get(base, thumbnail).body());
            assertEquals(List.of(index, thumbnail), List.copyOf(requests));
        } finally {
            upstream.stop(0);
        }
    }

    @Test public void requiresIndexedSourceAndResolvesOnlyAllowedEvidenceFiles() throws Exception {
        Path root = temporary.getRoot().toPath();
        String sha = "a".repeat(64);
        Path directory = Files.createDirectories(root.resolve(outline.directory()));
        Files.writeString(directory.resolve("index.json"), """
            {"schemaVersion":1,"group":"io.github.jinghu-moon","artifact":"iconkit-tabler-outline","version":"1.2.3",
             "icons":[{"iconId":"tabler-outline/outline/Send","thumbnail":"thumbs/outline_Send.png",
                       "sourceSha":"%s","upstreamVersion":"v3.55.0"}]}
            """.formatted(sha));
        Path evidence = root.resolve("evidence");
        Path report = Files.createDirectories(evidence.resolve("tabler-outline-0-of-1/tabler-outline_outline_Send"));
        String metadata = """
            {"iconId":"tabler-outline/outline/Send","sourceSha":"%s","version":"%s"}
            """;
        Files.writeString(report.resolve("reference.png"), "reference");
        Files.writeString(report.resolve("compose.png"), "compose");
        Files.writeString(report.resolve("reference-samples.png"), "samples");
        try (PickerServer server = new PickerServer(root, List.of(outline), 0, evidence, null)) {
            URI base = server.start();
            String prefix = outline.directory() + "comparison/";
            var missing = get(base, prefix + "outline_Send/result.json");
            assertEquals(404, missing.statusCode());
            assertTrue(missing.body().contains("No matching pixel report"));
            for (String stale : List.of(metadata.formatted("b".repeat(64), "v3.55.0"),
                                         metadata.formatted(sha, "v3.54.0"))) {
                Files.writeString(report.resolve("result.json"), stale);
                assertEquals(404, get(base, prefix + "outline_Send/compose.png").statusCode());
            }
            Files.writeString(report.resolve("result.json"), metadata.formatted(sha, "v3.55.0"));
            assertEquals(200, get(base, prefix + "outline_Send/result.json").statusCode());
            assertEquals("reference", get(base, prefix + "outline_Send/reference.png").body());
            assertEquals("compose", get(base, prefix + "outline_Send/compose.png").body());
            assertEquals(404, get(base, prefix + "outline_Send/reference-samples.png").statusCode());
            assertEquals(404, get(base, prefix + "outline_Unknown/compose.png").statusCode());
            assertEquals(404, get(base, prefix + "outline_Send/%2e%2e/compose.png").statusCode());
        }
    }

    private HttpResponse<String> get(URI base, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(base.resolve(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
