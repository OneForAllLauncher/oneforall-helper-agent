package org.oneforall.eos;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import org.objectweb.asm.*;

final class RealmsGuard {
    private static final String CLIENT = "com/mojang/realmsclient/client/";
    static final String TARGET = CLIENT + "RealmsClient";
    static final String INTERMEDIARY_TARGET = "net/minecraft/class_4341";
    private static final String MESSAGE = "Realms is unavailable with a OneForAll account.";
    private static final Properties PROFILES = readProfiles();

    enum Shape {
        LEGACY(false), MODERN(false), UPLOAD(true), INTERMEDIARY(false);

        private final boolean upload;

        Shape(boolean upload) {
            this.upload = upload;
        }

        String target() {
            return this == INTERMEDIARY ? INTERMEDIARY_TARGET : TARGET;
        }

        String method() {
            return this == INTERMEDIARY ? "method_20998" : "execute";
        }

        String request() {
            return this == INTERMEDIARY ? "net/minecraft/class_4346" : CLIENT + "Request";
        }

        Set<String> descriptors() {
            String request = "(L" + request() + ";";
            String success = ")Ljava/lang/String;";
            return upload ? Set.of(request + success, request + "Z" + success) : Set.of(request + success);
        }

        Set<String> requestOperations() {
            return this == INTERMEDIARY
                    ? Set.of("method_21042", "method_21047", "method_21051")
                    : Set.of("cookie", "responseCode", "text");
        }

        String error() {
            return this == INTERMEDIARY ? "net/minecraft/class_4345" : CLIENT + "RealmsError";
        }

        String authenticationError() {
            return error() + (this == INTERMEDIARY ? "$class_8652" : "$AuthenticationError");
        }

        String exception() {
            return this == INTERMEDIARY ? "net/minecraft/class_4355"
                    : "com/mojang/realmsclient/exception/RealmsServiceException";
        }
    }

    private static Properties readProfiles() {
        Properties result = new Properties();
        try (var input = RealmsGuard.class.getResourceAsStream("/oneforall-realms-profiles.txt")) {
            if (input != null) result.load(input);
        } catch (IOException error) {
            result.clear();
        }
        return result;
    }

    static boolean requiresGameCheck(String name) {
        return isRealmsClass(name) || "net/minecraft/client/main/Main".equals(name);
    }

    static boolean isRealmsClass(String name) {
        return TARGET.equals(name) || INTERMEDIARY_TARGET.equals(name);
    }

    static Shape verifyGame(ClassLoader loader) throws Exception {
        for (String target : new String[]{TARGET, INTERMEDIARY_TARGET}) {
            try (var in = loader.getResourceAsStream(target + ".class")) {
                if (in != null) {
                    Shape profile = verifyBytes(target, in.readNBytes(1 << 20));
                    if (profile == Shape.MODERN || profile == Shape.UPLOAD) {
                        requireConstructor(loader, profile.authenticationError(), "(Ljava/lang/String;)V");
                        requireConstructor(loader, profile.exception(), "(L" + profile.error() + ";)V");
                    }
                    return profile;
                }
            }
        }
        throw new IOException("Minecraft's Realms class resource was not found");
    }

    private static void requireConstructor(ClassLoader loader, String name, String descriptor) throws IOException {
        try (var input = loader.getResourceAsStream(name + ".class")) {
            if (input == null) throw new IOException("Missing Realms error class");
            boolean[] found = {false};
            new ClassReader(input.readNBytes(1 << 20)).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String method, String desc,
                                                           String sig, String[] exceptions) {
                    if ("<init>".equals(method) && desc.equals(descriptor) && (access & Opcodes.ACC_PUBLIC) != 0) found[0] = true;
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
            if (!found[0]) throw new IOException("Unexpected Realms error constructor");
        }
    }

    static Shape verifyBytes(String target, byte[] bytes) throws Exception {
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        String shape = PROFILES.getProperty(digest);
        if (shape != null) {
            Shape profile = Shape.valueOf(shape);
            if (profile.target().equals(target)) return profile;
        }
        // Modern Minecraft uses stable, unobfuscated names. Require the actual
        // request boundary and audit the loaded bytes again before transforming.
        if (TARGET.equals(target)) {
            var methods = new java.util.HashSet<String>();
            var reader = new ClassReader(bytes);
            if (!TARGET.equals(reader.getClassName())) throw new IOException("Unexpected Realms class");
            reader.accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String desc,
                                                           String sig, String[] exceptions) {
                    if ("execute".equals(name)) {
                        if ((access & Opcodes.ACC_PRIVATE) == 0 || (access & (Opcodes.ACC_STATIC | Opcodes.ACC_NATIVE | Opcodes.ACC_ABSTRACT)) != 0)
                            throw new IllegalArgumentException("Unexpected Realms request method");
                        methods.add(desc);
                    }
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            for (Shape candidate : new Shape[]{Shape.MODERN, Shape.UPLOAD}) {
                if (candidate.descriptors().equals(methods)) {
                    audit(bytes, candidate);
                    apply(bytes, candidate);
                    return candidate;
                }
            }
        }
        throw new IOException("Unrecognized Minecraft Realms request boundary " + target);
    }

    static byte[] applyVerified(ClassLoader loader, byte[] loaded) throws Exception {
        Shape profile = verifyGame(loader);
        // Fabric can rewrite the loaded class. Verify the original game resource
        // and require both audited request entry points in the bytes being patched.
        if (!profile.target().equals(new ClassReader(loaded).getClassName())) {
            throw new IOException("Unexpected Minecraft Realms class");
        }
        audit(loaded, profile);
        byte[] guarded = apply(loaded, profile);
        return profile.target().equals(TARGET) ? stripNamedCredentials(guarded) : guarded;
    }

    private static void audit(byte[] loaded, Shape profile) {
        ClassReader reader = new ClassReader(loaded);
        var covered = new java.util.HashSet<String>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       String signature, String[] exceptions) {
                boolean guarded = profile.method().equals(name) && profile.descriptors().contains(descriptor);
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override public void visitMethodInsn(int opcode, String owner, String method,
                                                          String type, boolean isInterface) {
                        if (owner.equals(profile.request()) && profile.requestOperations().contains(method)) {
                            if (!guarded) throw new IllegalArgumentException("Realms has an unguarded request path");
                            covered.add(method);
                        }
                        if (guarded) return;
                        if (profile != Shape.LEGACY && profile != Shape.INTERMEDIARY
                            && (owner.equals("java/net/HttpURLConnection") || owner.equals("java/net/URLConnection"))
                            && !Set.of("setRequestProperty", "addRequestProperty", "setInstanceFollowRedirects").contains(method)) {
                            throw new IllegalArgumentException("Realms has a direct HTTP request path");
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (profile != Shape.LEGACY && profile != Shape.INTERMEDIARY
            && !covered.containsAll(profile.requestOperations())) {
            throw new IllegalArgumentException("Realms request boundary is incomplete");
        }
    }

    // Named Realms code never receives this account's real access token even
    // if a later Minecraft release adds another uploader or HTTP transport.
    static byte[] stripNamedCredentials(byte[] bytes) {
        var reader = new ClassReader(bytes);
        var writer = new ClassWriter(reader, 0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] exceptions) {
                var out = super.visitMethod(access, name, desc, sig, exceptions);
                return new MethodVisitor(Opcodes.ASM9, out) {
                    @Override public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean isInterface) {
                        if (opcode == Opcodes.INVOKEVIRTUAL && owner.equals("net/minecraft/client/User")
                            && Set.of("getAccessToken", "getSessionId").contains(name) && desc.equals("()Ljava/lang/String;")) {
                            super.visitInsn(Opcodes.POP);
                            super.visitLdcInsn("");
                        } else {
                            super.visitMethodInsn(opcode, owner, name, desc, isInterface);
                        }
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }

    private static byte[] apply(byte[] original, Shape profile) {
        return replace(original, profile.method(), profile.descriptors(), out -> {
            out.visitTypeInsn(Opcodes.NEW, profile.exception());
            out.visitInsn(Opcodes.DUP);
            if (profile == Shape.LEGACY) {
                out.visitIntInsn(Opcodes.SIPUSH, 401);
                out.visitLdcInsn(MESSAGE);
                out.visitInsn(Opcodes.ICONST_M1);
                out.visitLdcInsn(MESSAGE);
                out.visitMethodInsn(Opcodes.INVOKESPECIAL, profile.exception(), "<init>",
                        "(ILjava/lang/String;ILjava/lang/String;)V", false);
            } else {
                out.visitTypeInsn(Opcodes.NEW, profile.authenticationError());
                out.visitInsn(Opcodes.DUP);
                out.visitLdcInsn(MESSAGE);
                out.visitMethodInsn(Opcodes.INVOKESPECIAL, profile.authenticationError(), "<init>",
                        "(Ljava/lang/String;)V", false);
                out.visitMethodInsn(Opcodes.INVOKESPECIAL, profile.exception(), "<init>",
                        "(L" + profile.error() + ";)V", false);
            }
            out.visitInsn(Opcodes.ATHROW);
        });
    }

    static byte[] disableEos(byte[] original) {
        // The existing worker settles startup and closes pending calls when the platform stays null.
        return replace(original, "start", Set.of("()V"), out -> out.visitInsn(Opcodes.RETURN));
    }

    private static byte[] replace(byte[] original, String targetMethod, Set<String> descriptors, Consumer<MethodVisitor> body) {
        ClassReader reader = new ClassReader(original);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        var matched = new java.util.HashSet<String>();
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                var out = super.visitMethod(access, name, desc, signature, exceptions);
                if (!targetMethod.equals(name) || !descriptors.contains(desc)) return out;
                if ((access & Opcodes.ACC_PRIVATE) == 0 || (access & Opcodes.ACC_STATIC) != 0) {
                    throw new IllegalArgumentException("Unexpected service method");
                }
                if (!matched.add(desc)) throw new IllegalArgumentException("Duplicate service method");
                out.visitCode();
                body.accept(out);
                out.visitMaxs(0, 0);
                out.visitEnd();
                return null;
            }
        }, 0);
        if (!matched.equals(descriptors)) throw new IllegalArgumentException("Missing service method");
        return writer.toByteArray();
    }
}
