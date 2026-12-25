// Run with the packaging JDK. Only the staged copies are ever modified.
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

class TrimDesktopNatives {
    private static final String INDEX = "META-INF/nucleus/native-libraries/";

    private static final Pattern SIGNATURE = Pattern.compile("META-INF/([^/]+\\.(SF|RSA|DSA|EC)|SIG-[^/]+|INDEX\\.LIST)");

    // Each loader uses its own platform names. Keep both Linux C library variants.
    static Predicate<String> exclusions(String os, String arch) {
        if (!Set.of("linux", "windows", "macos").contains(os) || !Set.of("x64", "arm64").contains(arch)) {
            throw new IllegalArgumentException("Unsupported desktop target " + os + "-" + arch);
        }
        boolean arm = arch.equals("arm64");
        String platform = switch (os) {
            case "windows" -> "win32";
            case "macos" -> "darwin";
            default -> "linux";
        };
        String jna = platform + "-" + (arm ? "aarch64" : "x86-64");
        String tray = arm && os.equals("windows") ? "win32-arm64" : jna;
        String nucleus = platform + "-" + (arm ? "aarch64" : "x64");
        String sqliteArch = arm ? "aarch64" : "x86_64";
        String sqlite = switch (os) {
            case "macos" -> "Mac";
            case "windows" -> "Windows";
            default -> "Linux";
        };
        String zstd = switch (os) {
            case "macos" -> "jni/" + sqliteArch + "/libzstd-kmp.dylib";
            case "windows" -> "jni/" + (arm ? "aarch64" : "amd64") + "/zstd-kmp.dll";
            default -> "jni/" + (arm ? "aarch64" : "amd64") + "/libzstd-kmp.so";
        };
        return name -> {
            if (!(name.endsWith(".so") || name.endsWith(".dll") || name.endsWith(".dylib")
                    || name.endsWith(".jnilib") || name.endsWith(".a") || name.endsWith(".exe"))) {
                return false;
            }
            if (name.startsWith("nucleus/native/")) return !name.startsWith("nucleus/native/" + nucleus + "/");
            if (name.startsWith("composetray/native/")) return !name.startsWith("composetray/native/" + tray + "/");
            if (name.startsWith("org/sqlite/native/")) {
                return !name.startsWith("org/sqlite/native/" + sqlite + "/" + sqliteArch + "/")
                        && !(os.equals("linux") && name.startsWith("org/sqlite/native/Linux-Musl/" + sqliteArch + "/"));
            }
            if (name.startsWith("com/sun/jna/") && name.contains("jnidispatch.")) {
                return !name.startsWith("com/sun/jna/" + jna + "/");
            }
            return name.startsWith("jni/") && name.contains("zstd-kmp.") && !name.equals(zstd);
        };
    }

    static void trim(Path input, Path output, Predicate<String> exclude) throws IOException {
        try (ZipFile source = new ZipFile(input.toFile())) {
            if (source.stream().noneMatch(e -> exclude.test(e.getName()) || e.getName().startsWith(INDEX))
                    || source.stream().anyMatch(e -> SIGNATURE.matcher(e.getName().toUpperCase(Locale.ROOT)).matches())) {
                Files.copy(input, output);
                return;
            }
            try (ZipOutputStream target = new ZipOutputStream(Files.newOutputStream(output))) {
                var entries = source.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    String name = entry.getName();
                    if (exclude.test(name)) continue;
                    var copy = new ZipEntry(entry);
                    boolean index = name.startsWith(INDEX) && !entry.isDirectory();
                    if (index) copy.setMethod(ZipEntry.DEFLATED);
                    if (copy.getMethod() == ZipEntry.DEFLATED) copy.setCompressedSize(-1);
                    target.putNextEntry(copy);
                    try (var data = source.getInputStream(entry)) {
                        if (index) {
                            // The window-runtime index also lists ANGLE from another JAR.
                            String lines = new String(data.readAllBytes(), StandardCharsets.UTF_8);
                            String filtered = lines.lines().filter(exclude.negate())
                                    .map(line -> line + "\n").collect(Collectors.joining());
                            target.write(filtered.getBytes(StandardCharsets.UTF_8));
                        } else {
                            data.transferTo(target);
                        }
                    }
                    target.closeEntry();
                }
            }
        }
    }

    public static void main(String[] args) throws IOException {
        var exclude = exclusions(args[0], args[1]);
        Path directory = Files.createDirectories(Path.of(args[2]));
        for (int i = 3; i < args.length; i++) {
            Path input = Path.of(args[i]);
            trim(input, directory.resolve(input.getFileName()), exclude);
        }
    }
}
