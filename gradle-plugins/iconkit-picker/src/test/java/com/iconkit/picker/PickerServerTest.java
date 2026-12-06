package com.iconkit.picker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PickerServerTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private final HttpClient http = HttpClient.newHttpClient();
    private final PickerServer.Pack outline = new PickerServer.Pack("io.github.jinghu-moon", "iconkit-tabler-outline", "1.2.3");
    private final PickerServer.Pack custom = new PickerServer.Pack("io.github.jinghu-moon", "iconkit-custom", "1.2.3");

    @Test public void rejectsMissingPrivateAndUnresolvedPacks() throws Exception {
        try (PickerServer server = new PickerServer(null, List.of(custom), 0)) {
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
        try (PickerServer server = new PickerServer(root, List.of(outline), 0)) {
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

    private HttpResponse<String> get(URI base, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(base.resolve(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
