package com.goodcontent.poweredchunkloaders;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.File;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ReflectionBoundaryTest {
    private static final List<String> SOURCE_MARKERS = List.of(
            "java.lang.reflect", "kotlin.reflect", "Class.forName(", ".getMethod(",
            ".getDeclaredMethod(", ".getField(", ".getDeclaredField(", ".getConstructor(",
            ".getDeclaredConstructor(", ".setAccessible(", ".trySetAccessible(",
            "Proxy.newProxyInstance(", "MethodHandles", "VarHandle", "sun.misc.Unsafe",
            "jdk.internal.misc.Unsafe");
    private static final List<String> BINARY_MARKERS = List.of(
            "java/lang/reflect", "kotlin/reflect", "java/lang/invoke/VarHandle",
            "sun/misc/Unsafe", "jdk/internal/misc/Unsafe");
    private static final List<String> REFLECTION_METHODS = List.of(
            "forName", "getMethod", "getMethods", "getDeclaredMethod", "getDeclaredMethods",
            "getField", "getFields", "getDeclaredField", "getDeclaredFields",
            "getConstructor", "getConstructors", "getDeclaredConstructor", "getDeclaredConstructors",
            "setAccessible", "trySetAccessible", "newProxyInstance");

    private record MethodRef(int owner, int pair) {}
    private record NameAndType(int name) {}
    private record ClassRef(int name) {}
    private record ClassTokens(List<String> text, List<String> forbiddenCalls) {}

    private static ClassTokens classTokens(byte[] bytes) throws IOException {
        var text = new ArrayList<String>();
        var calls = new ArrayList<String>();
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (input.readInt() != 0xCAFEBABE) throw new IOException("Invalid class file");
            input.readUnsignedShort(); input.readUnsignedShort();
            int size = input.readUnsignedShort();
            var pool = new Object[size];
            for (int i = 1; i < size; i++) {
                switch (input.readUnsignedByte()) {
                    case 1 -> { String value = input.readUTF(); pool[i] = value; text.add(value); }
                    case 3, 4, 9, 17, 18 -> input.skipNBytes(4);
                    case 5, 6 -> { input.skipNBytes(8); i++; }
                    case 7 -> pool[i] = new ClassRef(input.readUnsignedShort());
                    case 8, 16, 19, 20 -> input.skipNBytes(2);
                    case 10, 11 -> pool[i] = new MethodRef(input.readUnsignedShort(), input.readUnsignedShort());
                    case 12 -> { pool[i] = new NameAndType(input.readUnsignedShort()); input.skipNBytes(2); }
                    case 15 -> input.skipNBytes(3);
                    default -> throw new IOException("Unknown constant-pool tag");
                }
            }
            for (Object constant : pool) {
                if (constant instanceof MethodRef ref) {
                    String owner = (String) pool[((ClassRef) pool[ref.owner()]).name()];
                    String name = (String) pool[((NameAndType) pool[ref.pair()]).name()];
                    if (REFLECTION_METHODS.contains(name) && (owner.equals("java/lang/Class")
                            || owner.startsWith("java/lang/reflect/"))) calls.add(owner + "." + name);
                }
            }
        }
        return new ClassTokens(text, calls);
    }

    private static List<Path> runtimeRoots(String kind) {
        String value = System.getProperty("bc.anchors.reflection." + kind + "Roots");
        assertTrue(value != null && !value.isBlank(), "Missing declared runtime audit roots: " + kind);
        var roots = Arrays.stream(value.split(Pattern.quote(File.pathSeparator))).map(Path::of).toList();
        assertTrue(roots.stream().anyMatch(path -> path.toString().contains("main")), "Main output is mandatory");
        assertTrue(roots.stream().anyMatch(path -> path.toString().contains("nativeFixture")), "Native runtime hooks remain audited");
        assertFalse(roots.stream().anyMatch(path -> path.toString().contains("nativeFixtureTest")), "JUnit ABI controls are not runtime classes");
        return roots;
    }

    private static List<String> findings(List<Path> roots, List<String> markers, boolean binary) throws IOException {
        var result = new ArrayList<String>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) continue;
            try (var paths = Files.walk(root)) {
                for (Path path : paths.filter(Files::isRegularFile)
                        .filter(file -> !binary || file.toString().endsWith(".class")).toList()) {
                    byte[] bytes = Files.readAllBytes(path);
                    var tokens = binary ? classTokens(bytes)
                            : new ClassTokens(List.of(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)), List.of());
                    for (String body : tokens.text()) {
                        for (String marker : markers) if (body.contains(marker)) result.add(path + ": " + marker);
                    }
                    for (String call : tokens.forbiddenCalls()) result.add(path + ": " + call);
                }
            }
        }
        return result;
    }

    @Test
    void productionSourcesDoNotUseReflection() throws IOException {
        assertEquals(List.of(), findings(runtimeRoots("source"), SOURCE_MARKERS, false));
    }

    @Test
    void compiledProductionClassesDoNotReferenceReflection() throws IOException {
        assertEquals(List.of(), findings(runtimeRoots("class"), BINARY_MARKERS, true));
    }

    private static final class ForbiddenForName {
        static Class<?> find(String name) throws ClassNotFoundException { return Class.forName(name); }
    }
    private static final class AllowedStackMetadata {
        static String name(StackWalker.StackFrame frame) { return frame.getMethodName(); }
        static String getFields() { return "getMethod"; }
        static String label() { return getFields(); }
    }

    @Test
    void stackMethodNameMetadataIsNotAReflectionLookup() throws IOException {
        Path root = Path.of("build/reflection-boundary-controls/allowed");
        Files.createDirectories(root);
        try (var input = ReflectionBoundaryTest.class.getResourceAsStream("ReflectionBoundaryTest$AllowedStackMetadata.class")) {
            Files.write(root.resolve("Allowed.class"), input.readAllBytes());
        }
        assertEquals(List.of(), findings(List.of(root), BINARY_MARKERS, true));
    }

    @Test
    void auditRejectsReflectionInBothMainAndNativeRuntimeRoles() throws IOException {
        // Retained pure controls outside class outputs; no authored input or prior evidence is removed.
        for (String role : List.of("main", "nativeFixture")) {
            Path root = Path.of("build/reflection-boundary-controls", role);
            Files.createDirectories(root);
            Files.writeString(root.resolve("Reflected.java"), "Class.forName(\"example\");");
            try (var input = ReflectionBoundaryTest.class.getResourceAsStream("ReflectionBoundaryTest$ForbiddenForName.class")) {
                Files.write(root.resolve("Reflected.class"), input.readAllBytes());
            }
            assertFalse(findings(List.of(root), SOURCE_MARKERS, false).isEmpty(), role);
            assertFalse(findings(List.of(root), BINARY_MARKERS, true).isEmpty(), role);
        }
    }
}
