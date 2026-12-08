package com.iconkit.picker;

import groovy.json.JsonException;
import groovy.json.JsonSlurper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class PixelEvidence {
    private static final Pattern SHARD = Pattern.compile("[a-z0-9-]+-[0-9]+-of-[0-9]+");
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private final Path root;
    private final List<Path> shards;

    record Icon(String id, String sourceSha, String upstreamVersion) {}
    record Report(Path directory, byte[] json) {}

    PixelEvidence(Path directory) throws IOException {
        root = directory == null ? null : directory.toRealPath();
        if (root == null) {
            shards = List.of();
        } else {
            try (var entries = Files.list(root)) {
                shards = entries.filter(path -> SHARD.matcher(path.getFileName().toString()).matches())
                    .filter(Files::isDirectory).sorted().toList();
            }
        }
    }

    Report find(String pack, String stem, Icon icon) throws IOException {
        if (root == null) {
            throw new IOException("No local pixel report directory configured for this pack.");
        }
        if (!icon.id().equals(pack + "/" + stem.replaceFirst("_", "/"))
            || !SHA.matcher(icon.sourceSha()).matches()) {
            throw new IOException("This catalog does not identify the source for this comparison.");
        }
        boolean stale = false;
        for (Path shard : shards) {
            if (!shard.getFileName().toString().matches(Pattern.quote(pack) + "-[0-9]+-of-[0-9]+")) continue;
            Path directory = shard.resolve(pack + "_" + stem);
            Path metadata = directory.resolve("result.json");
            if (!Files.isRegularFile(metadata)) continue;
            byte[] bytes = read(metadata, 256 * 1024);
            Object value;
            try {
                value = new JsonSlurper().parseText(new String(bytes, StandardCharsets.UTF_8));
            } catch (JsonException error) {
                throw new IOException("Invalid pixel report JSON.", error);
            }
            if (!(value instanceof Map<?, ?> report) || !icon.id().equals(report.get("iconId"))
                || !icon.sourceSha().equals(report.get("sourceSha"))
                || !icon.upstreamVersion().equals(report.get("version"))) {
                stale = true;
                continue;
            }
            return new Report(directory, bytes);
        }
        throw new IOException(stale ? "The available pixel report is for a different source revision."
            : "No matching pixel report was found for this icon.");
    }

    byte[] read(Path file, int limit) throws IOException {
        Path path = file.toRealPath();
        if (!path.startsWith(root) || !Files.isRegularFile(path)) throw new IOException("Invalid pixel report path.");
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("Pixel report exceeds the supported size.");
            return bytes;
        }
    }
}
