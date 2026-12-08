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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

final class PickerServer implements AutoCloseable {
    private static final URI PUBLIC_CATALOG = URI.create("https://raw.githubusercontent.com/jinghu-moon/iconkit/catalog/");
    private static final Pattern SEGMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]*");
    private static final Pattern THUMBNAIL = Pattern.compile("thumbs/[A-Za-z0-9_-]+\\.png");
    private static final Pattern COMPARISON = Pattern.compile("comparison/([A-Za-z0-9_-]+)/(result\\.json|reference\\.png|compose\\.png)");
    private static final Pattern WEB_ASSET = Pattern.compile("/assets/[A-Za-z0-9_.-]+\\.(js|css|woff2)");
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

    private record Catalog(byte[] index, Map<String, PixelEvidence.Icon> thumbnails, boolean local) {}

    private final Path root;
    private final URI publicCatalog;
    private final List<Pack> packs;
    private final PixelEvidence publicEvidence;
    private final PixelEvidence privateEvidence;
    private final Map<Pack, Catalog> catalogs = new ConcurrentHashMap<>();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private final HttpServer server;
    private final String host;
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final java.util.concurrent.ExecutorService workers = Executors.newFixedThreadPool(8);

    PickerServer(Path local, List<Pack> packs, int port, Path pixelReports, Path privatePixelReports) throws IOException {
        this(local, packs, port, pixelReports, privatePixelReports, PUBLIC_CATALOG);
    }

    PickerServer(Path local, List<Pack> packs, int port, Path pixelReports, Path privatePixelReports, URI publicCatalog) throws IOException {
        this.root = local == null ? null : local.toRealPath();
        this.publicCatalog = publicCatalog;
        this.packs = List.copyOf(packs);
        this.publicEvidence = new PixelEvidence(pixelReports);
        this.privateEvidence = new PixelEvidence(privatePixelReports);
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
            } else if (path.equals("/") || path.equals("/favicon.svg") || WEB_ASSET.matcher(path).matches()) {
                String resource = path.equals("/") ? "/index.html" : path;
                try (InputStream input = getClass().getResourceAsStream("/picker" + resource)) {
                    if (input == null) {
                        error(exchange, 404, "Picker resource is missing.");
                        return;
                    }
                    String type = switch (resource.substring(resource.lastIndexOf('.') + 1)) {
                        case "js" -> "text/javascript";
                        case "css" -> "text/css";
                        case "woff2" -> "font/woff2";
                        case "svg" -> "image/svg+xml";
                        default -> "text/html";
                    };
                    send(exchange, 200, type, input.readAllBytes(), WEB_ASSET.matcher(path).matches());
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
            var comparison = COMPARISON.matcher(asset);
            boolean isComparison = comparison.matches();
            if (!asset.equals("index.json") && !THUMBNAIL.matcher(asset).matches() && !isComparison) break;
            try {
                Catalog catalog = catalogs.get(pack);
                if (catalog == null) {
                    catalog = loadCatalog(pack);
                    catalogs.put(pack, catalog);
                }
                if (asset.equals("index.json")) {
                    send(exchange, 200, "application/json", catalog.index(), false);
                } else if (isComparison) {
                    String stem = comparison.group(1);
                    var icon = catalog.thumbnails().get("thumbs/" + stem + ".png");
                    if (icon == null) throw new IOException("Unknown icon for this comparison.");
                    var evidence = pack.isPrivate() ? privateEvidence : publicEvidence;
                    var report = evidence.find(pack.artifact().substring("iconkit-".length()), stem, icon);
                    String file = comparison.group(2);
                    if (file.equals("result.json")) {
                        send(exchange, 200, "application/json", report.json(), false);
                    } else {
                        send(exchange, 200, "image/png", evidence.read(report.directory().resolve(file), PNG_LIMIT), false);
                    }
                } else if (catalog.thumbnails().containsKey(asset)) {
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
        Map<String, PixelEvidence.Icon> thumbs = new HashMap<>();
        for (Object item : icons) {
            if (!(item instanceof Map<?, ?> icon) || !(icon.get("iconId") instanceof String id)
                || !(icon.get("thumbnail") instanceof String thumbnail)
                || !THUMBNAIL.matcher(thumbnail).matches() || !ids.add(id) || thumbs.containsKey(thumbnail)) {
                throw new IOException("Catalog contains invalid or duplicate icon entries");
            }
            String sha = icon.get("sourceSha") instanceof String valueSha ? valueSha : "";
            String version = icon.get("upstreamVersion") instanceof String upstream ? upstream : "null";
            thumbs.put(thumbnail, new PixelEvidence.Icon(id, sha, version));
        }
        return new Catalog(bytes, Map.copyOf(thumbs), local);
    }

    private byte[] load(String asset, boolean local, int limit) throws IOException, InterruptedException {
        if (local) {
            Path path = root.resolve(asset).toRealPath();
            if (!path.startsWith(root) || !Files.isRegularFile(path)) throw new IOException("Invalid catalog path");
            try (InputStream input = Files.newInputStream(path)) {
                return read(input, limit);
            }
        }
        var request = HttpRequest.newBuilder(publicCatalog.resolve(asset)).timeout(Duration.ofSeconds(15)).build();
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
        headers.set("Content-Type", type + (type.startsWith("text/") || type.equals("application/json") ? "; charset=utf-8" : ""));
        headers.set("Cache-Control", cache ? "private, max-age=3600" : "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'");
        exchange.sendResponseHeaders(status, data.length);
        exchange.getResponseBody().write(data);
    }
}
