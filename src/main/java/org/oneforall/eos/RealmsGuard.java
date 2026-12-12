package org.oneforall.eos;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import java.util.function.Consumer;
import org.objectweb.asm.*;

final class RealmsGuard {
    private static final String CLIENT = "com/mojang/realmsclient/client/";
    static final String TARGET = CLIENT + "RealmsClient";
    private static final Set<String> EXECUTE = Set.of(
            "(L" + CLIENT + "Request;)Ljava/lang/String;",
            "(L" + CLIENT + "Request;Z)Ljava/lang/String;");
    private static final String AUTH_ERROR = CLIENT + "RealmsError$AuthenticationError";
    private static final String EXCEPTION = "com/mojang/realmsclient/exception/RealmsServiceException";
    private static final String ORIGINAL = "a8cdc79b70244d2d862e950ae1be0033ab08cef12d7516f5cabd9293923ae27b";

    static boolean requiresGameCheck(String name) {
        return TARGET.equals(name) || "net/minecraft/client/main/Main".equals(name);
    }

    static void verifyGame(ClassLoader loader) throws Exception {
        try (var in = loader.getResourceAsStream(TARGET + ".class")) {
            if (in == null) {
                throw new IOException("Unrecognized Minecraft Realms implementation");
            }
            verifyBytes(in.readAllBytes());
        }
    }

    private static void verifyBytes(byte[] bytes) throws Exception {
        if (!ORIGINAL.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))) {
            throw new IOException("Unrecognized Minecraft Realms implementation");
        }
    }

    static byte[] applyVerified(ClassLoader loader, byte[] loaded) throws Exception {
        verifyGame(loader);
        // Fabric can rewrite the loaded class. Verify the original game resource
        // and require both audited request entry points in the bytes being patched.
        if (!TARGET.equals(new ClassReader(loaded).getClassName())) {
            throw new IOException("Unexpected Minecraft Realms class");
        }
        ClassReader reader = new ClassReader(loaded);
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                       String signature, String[] exceptions) {
                if ("execute".equals(name) && EXECUTE.contains(descriptor)) return null;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override public void visitMethodInsn(int opcode, String owner, String method,
                                                          String type, boolean isInterface) {
                        if (owner.equals(CLIENT + "Request")
                                && Set.of("cookie", "responseCode", "text").contains(method)) {
                            throw new IllegalArgumentException("Realms has an unguarded request path");
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return apply(loaded);
    }

    static byte[] apply(byte[] original) {
        return replace(original, "execute", EXECUTE, out -> {
            out.visitTypeInsn(Opcodes.NEW, EXCEPTION);
            out.visitInsn(Opcodes.DUP);
            out.visitTypeInsn(Opcodes.NEW, AUTH_ERROR);
            out.visitInsn(Opcodes.DUP);
            out.visitLdcInsn("Realms is unavailable with a OneForAll account.");
            out.visitMethodInsn(Opcodes.INVOKESPECIAL, AUTH_ERROR, "<init>", "(Ljava/lang/String;)V", false);
            out.visitMethodInsn(Opcodes.INVOKESPECIAL, EXCEPTION, "<init>", "(L" + CLIENT + "RealmsError;)V", false);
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
