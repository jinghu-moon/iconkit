package com.iconkit.picker;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import groovy.json.JsonException;
import groovy.json.JsonOutput;
import groovy.json.JsonSlurper;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

final class PickerServer implements AutoCloseable {
    private static final String PAGES = "https://jinghu-moon.github.io/iconkit/";
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]*");
    private static final Pattern THUMBNAIL = Pattern.compile("thumbs/[A-Za-z0-9_-]+\\.png");
    private static final Pattern WEB_ASSET = Pattern.compile("/assets/[A-Za-z0-9_.-]+\\.(js|css)");
    private static final int INDEX_LIMIT = 16 * 1024 * 1024;
    private static final int PNG_LIMIT = 1024 * 1024;

    record Pack(String group, String artifact, String version) {
        Pack {
            if (!SEGMENT.matcher(group).matches() || !SEGMENT.matcher(artifact).matches()
                || !SEGMENT.matcher(version).matches()) {
                throw new IllegalArgumentException("Invalid catalog coordinate " + group + ":" + artifact + ":" + version);
            }
        }

        String coordinate() {
            return group + ":" + artifact + ":" + version;
        }

        String directory() {
            return "catalog/v1/" + group + "/" + artifact + "/" + version + "/";
        }

        boolean isPrivate() {
            return artifact.equals("iconkit-custom");
        }
    }

    private record Catalog(byte[] index, Set<String> thumbnails, boolean local) {}

    private final Path root;
    private final List<Pack> packs;
    private final Map<Pack, Catalog> catalogs = new ConcurrentHashMap<>();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final HttpServer server;
    private final String host;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final java.util.concurrent.ExecutorService workers = Executors.newFixedThreadPool(8);

    PickerServer(Path local, List<Pack> packs, int port) throws IOException {
        this.root = local == null ? null : local.toRealPath();
        this.packs = List.copyOf(packs);
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.host = "127.0.0.1:" + server.getAddress().getPort();
        server.setExecutor(workers);
        server.createContext("/", this::handle);
    }

    URI start() {
        server.start();
        return URI.create("http://" + host + "/");
    }

    void awaitShutdown() throws InterruptedException {
        stopped.await();
    }

    @Override
    public void close() {
        server.stop(0);
        workers.shutdownNow();
        stopped.countDown();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            if (!"GET".equals(exchange.getRequestMethod()) || !host.equals(exchange.getRequestHeaders().getFirst("Host"))) {
                error(exchange, 403, "Open the local picker address printed by Gradle.");
                return;
            }
            String path = exchange.getRequestURI().getRawPath();
            if (path.equals("/api/packs")) {
                var items = packs.stream().map(pack -> Map.of(
                    "artifact", pack.artifact(), "version", pack.version(),
                    "label", pack.artifact().substring("iconkit-".length()),
                    "index", "/" + pack.directory() + "index.json"
                )).toList();
                send(exchange, 200, "application/json", json(items), false);
            } else if (path.equals("/") || WEB_ASSET.matcher(path).matches()) {
                String resource = path.equals("/") ? "/index.html" : path;
                try (InputStream input = getClass().getResourceAsStream("/picker" + resource)) {
                    if (input == null) {
                        error(exchange, 404, "Picker resource is missing.");
                        return;
                    }
                    String type = resource.endsWith(".js") ? "text/javascript" :
                        resource.endsWith(".css") ? "text/css" : "text/html";
                    send(exchange, 200, type, input.readAllBytes(), false);
                }
            } else {
                serveCatalog(exchange, path);
            }
        } finally {
            exchange.close();
        }
    }

    private void serveCatalog(HttpExchange exchange, String path) throws IOException {
        for (Pack pack : packs) {
            String prefix = "/" + pack.directory();
            if (!path.startsWith(prefix)) continue;
            String asset = path.substring(prefix.length());
            if (!asset.equals("index.json") && !THUMBNAIL.matcher(asset).matches()) break;
            try {
                Catalog catalog = catalogs.get(pack);
                if (catalog == null) {
                    catalog = loadCatalog(pack);
                    catalogs.put(pack, catalog);
                }
                if (asset.equals("index.json")) {
                    send(exchange, 200, "application/json", catalog.index(), false);
                } else if (catalog.thumbnails().contains(asset)) {
                    byte[] bytes = load(pack.directory() + asset, catalog.local(), PNG_LIMIT);
                    send(exchange, 200, "image/png", bytes, true);
                } else {
                    error(exchange, 404, "Unknown thumbnail for " + pack.coordinate());
                }
            } catch (IOException | IllegalArgumentException error) {
                error(exchange, 404, pack.coordinate() + " · " + error.getMessage());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                error(exchange, 503, "Picker is stopping.");
            }
            return;
        }
        error(exchange, 404, "Unknown picker path.");
    }

    private Catalog loadCatalog(Pack pack) throws IOException, InterruptedException {
        String index = pack.directory() + "index.json";
        boolean local = root != null && Files.isRegularFile(root.resolve(index));
        if (!local && pack.isPrivate()) {
            throw new IOException("Private catalog is unavailable in -PiconkitPickerCatalogDir");
        }
        byte[] bytes = load(index, local, INDEX_LIMIT);
        Object parsed;
        try {
            parsed = new JsonSlurper().parseText(new String(bytes, StandardCharsets.UTF_8));
        } catch (JsonException error) {
            throw new IOException("Catalog contains invalid JSON", error);
        }
        if (!(parsed instanceof Map<?, ?> value)
            || !Integer.valueOf(1).equals(value.get("schemaVersion"))
            || !pack.group().equals(value.get("group"))
            || !pack.artifact().equals(value.get("artifact"))
            || !pack.version().equals(value.get("version"))
            || !(value.get("icons") instanceof List<?> icons)) {
            throw new IOException("Catalog schema or Maven coordinate does not match");
        }
        Set<String> ids = new HashSet<>();
        Set<String> thumbs = new HashSet<>();
        for (Object item : icons) {
            if (!(item instanceof Map<?, ?> icon) || !(icon.get("iconId") instanceof String id)
                || !(icon.get("thumbnail") instanceof String thumbnail)
                || !THUMBNAIL.matcher(thumbnail).matches() || !ids.add(id) || !thumbs.add(thumbnail)) {
                throw new IOException("Catalog contains invalid or duplicate icon entries");
            }
        }
        return new Catalog(bytes, Set.copyOf(thumbs), local);
    }

    private byte[] load(String asset, boolean local, int limit) throws IOException, InterruptedException {
        if (local) {
            Path path = root.resolve(asset).toRealPath();
            if (!path.startsWith(root) || !Files.isRegularFile(path)) throw new IOException("Invalid catalog path");
            try (InputStream input = Files.newInputStream(path)) {
                return read(input, limit);
            }
        }
        var request = HttpRequest.newBuilder(URI.create(PAGES + asset)).timeout(Duration.ofSeconds(15)).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream input = response.body()) {
            if (response.statusCode() != 200) {
                throw new IOException("Catalog asset unavailable (HTTP " + response.statusCode() + ")");
            }
            return read(input, limit);
        }
    }

    private static byte[] read(InputStream input, int limit) throws IOException {
        byte[] bytes = input.readNBytes(limit + 1);
        if (bytes.length > limit) throw new IOException("Catalog asset exceeds the supported size");
        return bytes;
    }

    private static void error(HttpExchange exchange, int status, String message) throws IOException {
        send(exchange, status, "application/json", json(Map.of("error", message)), false);
    }

    private static byte[] json(Object value) {
        return JsonOutput.toJson(value).getBytes(StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange exchange, int status, String type, byte[] data, boolean cache) throws IOException {
        var headers = exchange.getResponseHeaders();
        headers.set("Content-Type", type + (type.startsWith("image/") ? "" : "; charset=utf-8"));
        headers.set("Cache-Control", cache ? "private, max-age=3600" : "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'");
        exchange.sendResponseHeaders(status, data.length);
        exchange.getResponseBody().write(data);
    }
}
