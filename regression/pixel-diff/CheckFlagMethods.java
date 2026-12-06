import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.nio.file.Path;
import java.util.jar.JarInputStream;
import java.util.zip.ZipFile;

class CheckFlagMethods {
    public static void main(String[] args) throws Exception {
        if (args.length == 1) {
            var path = Path.of(args[0]);
            inspect(path.getFileName().toString(), ClassFile.of().parse(path), true);
            return;
        }
        try (var aar = new ZipFile(Path.of(args[0]).toFile());
             var classes = new JarInputStream(aar.getInputStream(aar.getEntry("classes.jar")))) {
            var name = args[1] + "Kt.class";
            for (var entry = classes.getNextJarEntry(); entry != null; entry = classes.getNextJarEntry()) {
                if (!entry.getName().endsWith("/" + name)) continue;
                inspect(entry.getName(), ClassFile.of().parse(classes.readAllBytes()), false);
                return;
            }
        }
        throw new AssertionError("Missing flag class " + args[1]);
    }

    private static void inspect(String name, java.lang.classfile.ClassModel type, boolean requireSplit) {
        int largest = 0;
        int pathHelpers = 0;
        int builderHelpers = 0;
        for (var method : type.methods()) {
            var code = method.findAttribute(Attributes.code());
            if (code.isEmpty()) continue;
            var size = code.get().codeLength();
            largest = Math.max(largest, size);
            var methodName = method.methodName().stringValue();
            if (size >= 65536) throw new AssertionError(methodName + " exceeds the JVM limit");
            if (methodName.matches("append[0-9]+Part[0-9]+")) pathHelpers++;
            if (methodName.matches("addPaths[0-9]+")) builderHelpers++;
        }
        if (largest == 0) throw new AssertionError("Missing method bodies in " + name);
        if (requireSplit && (pathHelpers < 3 || builderHelpers < 20)) {
            throw new AssertionError("Missing compiled path or builder helpers in " + name);
        }
        System.out.printf("%s %d (path helpers: %d, builder helpers: %d)%n", name, largest, pathHelpers, builderHelpers);
    }
}
