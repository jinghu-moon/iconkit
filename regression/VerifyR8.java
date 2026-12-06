import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

class VerifyR8 {
    public static void main(String[] args) throws Exception {
        Path reports = Path.of(args[0]);
        String unused = "Lcom/iconkit/tabler/outline/AdjustmentsQuestionKt;";
        String selected = "Lcom/iconkit/tabler/outline/SendKt;";
        for (String extension : new String[]{".apk", ".aab"}) {
            String allDex = dex(reports.resolve("all"), extension);
            if (!allDex.contains(unused) || !allDex.contains("_adjustmentsQuestion") || !allDex.contains(selected)) {
                throw new IllegalStateException("Full keep control must contain the selected, sentinel and cache field in " + extension);
            }
            for (String mode : new String[]{"zero", "selected"}) {
                String dex = dex(reports.resolve(mode), extension);
                if (dex.contains(unused) || dex.contains("_adjustmentsQuestion") || dex.contains("AdjustmentsQuestion")) {
                    throw new IllegalStateException("Unused icon code retained in " + mode + extension);
                }
                boolean sends = dex.contains("\004Send\000");
                if (sends != mode.equals("selected")) {
                    throw new IllegalStateException("Expected the Send vector only in the selected " + extension);
                }
            }
        }
        System.out.println("Verified the zero, selected, and full-keep R8 controls in APK and AAB DEX");
    }

    private static String dex(Path directory, String extension) throws Exception {
        Path archive;
        try (var files = Files.list(directory)) {
            archive = files.filter(path -> path.toString().endsWith(extension)).findFirst().orElseThrow();
        }
        try (var zip = new ZipFile(archive.toFile())) {
            var result = new StringBuilder();
            for (var entry : zip.stream().filter(entry -> entry.getName().matches("(base/dex/)?classes[0-9]*\\.dex")).toList()) {
                try (var data = zip.getInputStream(entry)) {
                    result.append(new String(data.readAllBytes(), StandardCharsets.ISO_8859_1));
                }
            }
            if (result.isEmpty()) {
                throw new IllegalStateException("Missing DEX in " + archive);
            }
            return result.toString();
        }
    }
}
