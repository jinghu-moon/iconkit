import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

class VerifyColorScreenshot {
    public static void main(String[] args) throws Exception {
        try (var files = Files.walk(Path.of(args[0]))) {
            for (var file : files.filter(path -> path.toString().endsWith(".png")).toList()) {
                var png = ImageIO.read(file.toFile());
                if (png != null && hasExpectedIcon(png)) {
                    System.out.println("Rendered two colors on a 2:1 canvas: " + file);
                    return;
                }
            }
        }
        throw new IllegalStateException("No PNG contains the red/blue 2:1 Compose icon");
    }

    private static boolean hasExpectedIcon(BufferedImage png) {
        int red = 0;
        int blue = 0;
        int left = png.getWidth();
        int right = -1;
        int top = png.getHeight();
        int bottom = -1;
        for (int y = 0; y < png.getHeight(); y++) {
            for (int x = 0; x < png.getWidth(); x++) {
                int argb = png.getRGB(x, y);
                if (argb == 0xffff0000) {
                    red++;
                } else if (argb == 0xff0000ff) {
                    blue++;
                } else {
                    continue;
                }
                left = Math.min(x, left);
                right = Math.max(x, right);
                top = Math.min(y, top);
                bottom = Math.max(y, bottom);
            }
        }
        // The renderer rounds dp and may blend a pixel at the boundary between the two colors.
        return red > 20 && blue > 20 && Math.abs(right - left + 1 - 2 * (bottom - top + 1)) <= 1;
    }
}
