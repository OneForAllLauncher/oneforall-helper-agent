package org.oneforall.eos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.jar.JarFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

public final class AgentContractTest {
    public static void main(String[] args) throws Exception {
        Path instance = Files.createTempDirectory("oneforall-eos-test").toRealPath();
        try {
            testConfig(instance);
            SdkGuardTest.verify();
            if (args.length >= 1) testReleasedBridge(Path.of(args[0]));
            if (args.length == 2) testRealms(Path.of(args[1]));
        } finally {
            try (var paths = Files.walk(instance)) {
                for (Path file : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static void testConfig(Path instance) throws Exception {
        var config = new java.util.Properties();
        config.setProperty("apiUrl", "http://127.0.0.1:8080");
        config.setProperty("productId", "1".repeat(32));
        config.setProperty("sandboxId", "2".repeat(32));
        config.setProperty("deploymentId", "3".repeat(32));
        config.setProperty("clientId", "client");
        config.setProperty("clientSecret", "key");
        AgentProfile anonymous = AgentProfile.load(config, instance, null);
        if (anonymous.cache().equals(AgentProfile.load(config, instance, null).cache())) {
            throw new AssertionError("Anonymous cache reused");
        }
        String player = java.util.UUID.randomUUID().toString();
        String cache = AgentProfile.load(config, instance, player).cache();
        if (!cache.equals(AgentProfile.load(config, instance, player).cache())) throw new AssertionError("Lost account cache");
        if (cache.equals(AgentProfile.load(config, instance, java.util.UUID.randomUUID().toString()).cache())) {
            throw new AssertionError("Cross-account cache");
        }
        config.setProperty("deploymentId", "4".repeat(32));
        if (cache.equals(AgentProfile.load(config, instance, player).cache())) throw new AssertionError("Cross-deployment cache");

        for (String bad : new String[]{"http://public.example.org", "https://user@elsewhere.example",
                "https://elsewhere.example?q=1"}) {
            try {
                AgentProfile.apiUri(bad);
                throw new AssertionError("Invalid endpoint accepted");
            } catch (IllegalArgumentException expected) {
                // Rejected before attaching the transformer.
            }
        }
    }

    private static void testRealms(Path minecraft) throws Exception {
        try (var loader = new java.net.URLClassLoader(new java.net.URL[]{minecraft.toUri().toURL()}, null)) {
            RealmsGuard.verifyGame(loader);
            byte[] original;
            try (var in = loader.getResourceAsStream(RealmsGuard.TARGET + ".class")) {
                original = in.readAllBytes();
            }
            var called = new java.util.ArrayList<String>();
            int[] throwsLocal = {0};
            var loaded = new org.objectweb.asm.ClassWriter(0);
            new ClassReader(original).accept(new ClassVisitor(Opcodes.ASM9, loaded) {
                @Override public void visitSource(String source, String debug) {
                    super.visitSource("FabricTransformed.java", debug);
                }
            }, 0);
            new ClassReader(RealmsGuard.applyVerified(loader, loaded.toByteArray())).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int flags, String name, String desc, String sig, String[] exceptions) {
                    if (!name.equals("execute")) return null;
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override public void visitMethodInsn(int opcode, String owner, String method, String descriptor, boolean itf) {
                            called.add(owner + "." + method);
                        }
                        @Override public void visitInsn(int opcode) {
                            if (opcode == Opcodes.ATHROW) throwsLocal[0]++;
                        }
                    };
                }
            }, 0);
            var localError = java.util.List.of("com/mojang/realmsclient/client/RealmsError$AuthenticationError.<init>",
                    "com/mojang/realmsclient/exception/RealmsServiceException.<init>");
            if (throwsLocal[0] != 2 || !called.equals(java.util.stream.Stream.concat(
                    localError.stream(), localError.stream()).toList())) {
                throw new AssertionError("Realms request path is reachable");
            }
        }
    }

    private static void testReleasedBridge(Path path) throws Exception {
        byte[] original;
        try (JarFile jar = new JarFile(path.toFile()); var in = jar.getInputStream(jar.getJarEntry(BridgePatch.TARGET + ".class"))) {
            original = in.readAllBytes();
            try (var oidc = jar.getInputStream(jar.getJarEntry(OidcGate.TARGET + ".class"))) {
                if (OidcGate.apply(oidc.readAllBytes()).length == 0) throw new AssertionError("EOS OIDC guard missing");
            }
        }
        var profile = new AgentProfile("product", "sandbox", "deployment", "id", "key", "cache");
        var reader = new ClassReader(BridgePatch.apply(original, profile));
        int[] hooks = new int[1];
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public MethodVisitor visitMethod(int flags, String name, String desc, String signature, String[] exceptions) {
                if (!name.equals("start") || !desc.equals("()V")) return null;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override public void visitMethodInsn(int opcode, String owner, String method, String descriptor, boolean itf) {
                        if (owner.equals(BridgePatch.TARGET) && method.equals("oneforall$configureEos")) hooks[0]++;
                    }
                };
            }
        }, 0);
        if (hooks[0] != 2) throw new AssertionError("Expected both SDK platform creation paths");
    }
}
